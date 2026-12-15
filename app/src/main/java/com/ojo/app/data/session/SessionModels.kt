package com.ojo.app.data.session

import kotlinx.serialization.Serializable

@Serializable
data class UserProfile(
    val uid: String = "",
    val screenName: String = "",
    val avatarUrl: String = "",
    val description: String = "",
    val followingCount: Long = 0L,
    val followersCount: Long = 0L,
    val statusesCount: Long = 0L,
    val verified: Boolean = false,
    val verifiedReason: String = "",
)

@Serializable
data class WeiboSession(
    val mobileCookies: String = "",
    val desktopCookies: String = "",
    val xsrfToken: String = "",
    val userProfile: UserProfile = UserProfile(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
) {
    val isUsable: Boolean
        get() = mobileCookies.isNotBlank() && userProfile.uid.isNotBlank()
}

sealed interface AuthState {
    data object Unauthenticated : AuthState
    data class Authenticated(val session: WeiboSession) : AuthState
    data class Expired(val reason: String) : AuthState
}
