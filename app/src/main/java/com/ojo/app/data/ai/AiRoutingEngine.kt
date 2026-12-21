package com.ojo.app.data.ai

import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicInteger

/**
 * Content-aware smart routing engine for custom OpenAI-compatible AI nodes.
 *
 * Designed for direct consumption by Phase 4C floating AI sheet with seamless
 * failover across the returned ordered candidate chain:
 * - [AiRoutingMode.MANUAL_LOCK]: returns strictly the locked node (falls back to first enabled node if missing).
 * - [AiRoutingMode.AUTO_FAILOVER]: filters enabled & non-RED nodes (keeps RED as last-resort fallback),
 *   restricts to `supportsVision == true` when `requiresVision == true`, sorts by health tier
 *   (`GREEN` > `UNTESTED` > `YELLOW` > `RED`), priority ascending, then latency ascending.
 * - [AiRoutingMode.AUTO_ROUND_ROBIN]: same filtering and tiering, rotating the leading healthy tier
 *   via an atomic round-robin cursor so successive requests balance load while preserving failover order.
 */
class AiRoutingEngine(
    private val aiPreferences: AiPreferencesRepository,
) {
    private val roundRobinCursor = AtomicInteger(0)

    suspend fun selectCandidateChain(requiresVision: Boolean): List<AiProviderConfig> {
        val state = aiPreferences.state.first()
        return selectCandidateChain(state = state, requiresVision = requiresVision)
    }

    fun selectCandidateChain(
        state: AiPreferencesState,
        requiresVision: Boolean,
    ): List<AiProviderConfig> {
        if (state.customApiNodes.isEmpty()) return emptyList()
        val enabledNodes = state.customApiNodes.filter { it.isEnabled }
        if (enabledNodes.isEmpty()) return emptyList()

        return when (state.routingMode) {
            AiRoutingMode.MANUAL_LOCK -> {
                val locked = state.lockedNodeId?.let { targetId ->
                    enabledNodes.firstOrNull { it.id == targetId }
                        ?: state.customApiNodes.firstOrNull { it.id == targetId }
                }
                val chosen = locked ?: enabledNodes.first()
                listOf(chosen)
            }

            AiRoutingMode.AUTO_FAILOVER, AiRoutingMode.AUTO_ROUND_ROBIN -> {
                val modalityPool = if (requiresVision) {
                    enabledNodes.filter { it.supportsVision }
                } else {
                    enabledNodes
                }
                if (modalityPool.isEmpty()) return emptyList()

                val nonRed = modalityPool.filter { it.healthStatus != AiHealthStatus.RED }
                val candidatePool = if (nonRed.isNotEmpty()) nonRed else modalityPool

                val sorted = candidatePool.sortedWith(
                    compareBy<AiProviderConfig>(
                        { healthTierRank(it.healthStatus) },
                        { it.priority },
                        { it.latencyMs ?: Long.MAX_VALUE },
                    ),
                )

                if (state.routingMode == AiRoutingMode.AUTO_ROUND_ROBIN && sorted.size >= 2) {
                    // Rotate only the highest available health tier so slower/unhealthy tiers remain fallbacks
                    val topTier = healthTierRank(sorted.first().healthStatus)
                    val topTierCount = sorted.indexOfFirst { healthTierRank(it.healthStatus) != topTier }
                        .takeIf { it >= 0 }
                        ?: sorted.size
                    if (topTierCount >= 2) {
                        val topSlice = sorted.subList(0, topTierCount)
                        val restSlice = sorted.subList(topTierCount, sorted.size)
                        val offset = (roundRobinCursor.getAndIncrement() and Int.MAX_VALUE) % topTierCount
                        val rotated = topSlice.drop(offset) + topSlice.take(offset)
                        rotated + restSlice
                    } else {
                        sorted
                    }
                } else {
                    sorted
                }
            }
        }
    }

    companion object {
        private fun healthTierRank(status: AiHealthStatus): Int = when (status) {
            AiHealthStatus.GREEN -> 0
            AiHealthStatus.UNTESTED -> 1
            AiHealthStatus.YELLOW -> 2
            AiHealthStatus.RED -> 3
        }

        /**
         * Returns true when custom API mode is active, at least one node is enabled,
         * yet NONE of the enabled nodes supports vision/multimodal understanding.
         */
        fun isAllEnabledTextOnly(state: AiPreferencesState): Boolean {
            if (!state.aiEnabled || state.aiEngineMode != AiEngineMode.CUSTOM_API) return false
            val enabled = state.customApiNodes.filter { it.isEnabled }
            return enabled.isNotEmpty() && enabled.none { it.supportsVision }
        }
    }
}
