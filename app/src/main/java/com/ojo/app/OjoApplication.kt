package com.ojo.app

import android.app.Application
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.ojo.app.data.ai.AiChatEngine
import com.ojo.app.data.ai.AiHealthChecker
import com.ojo.app.data.ai.AiHttpClient
import com.ojo.app.data.ai.AiPreferencesRepository
import com.ojo.app.data.ai.AiRoutingEngine
import com.ojo.app.data.backup.BackupRepository
import com.ojo.app.data.cache.CachePreferencesRepository
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.OjoCacheManager
import com.ojo.app.data.db.OjoDatabase
import com.ojo.app.data.detail.PostDetailRepository
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.emoji.WeiboEmojiRepository
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.feed.LongTextPreloader
import com.ojo.app.data.media.MediaQualityConfig
import com.ojo.app.data.media.MediaQualityManager
import com.ojo.app.data.media.OjoMediaSaveManager
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.data.message.MessagePollingManager
import com.ojo.app.data.message.MessageRepository
import com.ojo.app.data.network.CaptchaManager
import com.ojo.app.data.network.PostChangeBus
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.data.preferences.FeedPreferencesRepository
import com.ojo.app.data.preferences.ThemePreferencesRepository
import com.ojo.app.data.profile.UserProfileRepository
import com.ojo.app.data.session.SessionStorage
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.UpdatePreferencesRepository
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.diagnostics.OjoCrashHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

class OjoApplication : Application(), SingletonImageLoader.Factory {
    lateinit var themePreferences: ThemePreferencesRepository
        private set

    lateinit var cachePreferences: CachePreferencesRepository
        private set

    lateinit var feedPreferences: FeedPreferencesRepository
        private set

    lateinit var updatePreferences: UpdatePreferencesRepository
        private set

    lateinit var aiPreferences: AiPreferencesRepository
        private set

    lateinit var aiHttpClient: AiHttpClient
        private set

    lateinit var aiHealthChecker: AiHealthChecker
        private set

    lateinit var aiRoutingEngine: AiRoutingEngine
        private set

    lateinit var aiChatEngine: AiChatEngine
        private set

    lateinit var mediaQualityManager: MediaQualityManager
        private set

    lateinit var appUpdateManager: AppUpdateManager
        private set

    lateinit var sessionStorage: SessionStorage
        private set

    lateinit var captchaManager: CaptchaManager
        private set

    lateinit var postChangeBus: PostChangeBus
        private set

    lateinit var weiboHttpClient: WeiboHttpClient
        private set

    lateinit var database: OjoDatabase
        private set

    lateinit var longTextPreloader: LongTextPreloader
        private set

    lateinit var feedRepository: FeedRepository
        private set

    lateinit var postDetailRepository: PostDetailRepository
        private set

    lateinit var userProfileRepository: UserProfileRepository
        private set

    lateinit var discoverRepository: DiscoverRepository
        private set

    lateinit var messageRepository: MessageRepository
        private set

    lateinit var messagePollingManager: MessagePollingManager
        private set

    lateinit var backupRepository: BackupRepository
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        OjoAppLogger.init(this)
        OjoCrashHandler.install(this)

        themePreferences = ThemePreferencesRepository(this)
        cachePreferences = CachePreferencesRepository(this)
        feedPreferences = FeedPreferencesRepository(this)
        updatePreferences = UpdatePreferencesRepository(this)
        aiPreferences = AiPreferencesRepository(this)
        aiHttpClient = AiHttpClient()
        aiHealthChecker = AiHealthChecker(
            aiHttpClient = aiHttpClient,
            aiPreferences = aiPreferences,
        )
        aiRoutingEngine = AiRoutingEngine(aiPreferences = aiPreferences)
        aiChatEngine = AiChatEngine(
            aiHttpClient = aiHttpClient,
            aiRoutingEngine = aiRoutingEngine,
        )
        mediaQualityManager = MediaQualityManager(this)
        appUpdateManager = AppUpdateManager()

        sessionStorage = SessionStorage(this)
        captchaManager = CaptchaManager()
        postChangeBus = PostChangeBus()
        weiboHttpClient = WeiboHttpClient(
            sessionStorage = sessionStorage,
            captchaManager = captchaManager,
            postChangeBus = postChangeBus,
        )
        WeiboEmojiRepository.init(
            context = this,
            httpClient = weiboHttpClient,
            sessionStorage = sessionStorage,
            scope = appScope,
        )
        database = OjoDatabase.getInstance(this)
        longTextPreloader = LongTextPreloader(
            httpClient = weiboHttpClient,
            postDao = database.postDao(),
            scope = appScope,
        )
        feedRepository = FeedRepository(
            database = database,
            httpClient = weiboHttpClient,
            longTextPreloader = longTextPreloader,
            repoScope = appScope,
        )
        postDetailRepository = PostDetailRepository(
            postDao = database.postDao(),
            httpClient = weiboHttpClient,
            feedRepository = feedRepository,
            postChangeBus = postChangeBus,
        )
        userProfileRepository = UserProfileRepository(
            httpClient = weiboHttpClient,
            feedRepository = feedRepository,
        )
        discoverRepository = DiscoverRepository(
            httpClient = weiboHttpClient,
            feedRepository = feedRepository,
            blockRuleDao = database.blockRuleDao(),
        )
        messageRepository = MessageRepository(
            httpClient = weiboHttpClient,
            readStateDao = database.messageReadStateDao(),
        )
        messagePollingManager = MessagePollingManager(
            repository = messageRepository,
            scope = appScope,
        )
        backupRepository = BackupRepository(
            context = this,
            database = database,
            themePreferences = themePreferences,
            cachePreferences = cachePreferences,
            feedPreferences = feedPreferences,
            updatePreferences = updatePreferences,
            aiPreferences = aiPreferences,
            okHttpClient = weiboHttpClient.okHttpClient,
        )

        val latestMediaQualityConfig = AtomicReference(MediaQualityConfig())
        var lastAppliedDefaultSpeed = 1.0f
        appScope.launch {
            mediaQualityManager.config.collect { cfg ->
                latestMediaQualityConfig.set(cfg)
                if (cfg.defaultPlaybackSpeed != lastAppliedDefaultSpeed) {
                    lastAppliedDefaultSpeed = cfg.defaultPlaybackSpeed
                    withContext(Dispatchers.Main) {
                        OjoPlayerPool.setDefaultPlaybackSpeed(cfg.defaultPlaybackSpeed)
                    }
                }
            }
        }
        OjoPlayerPool.configure(
            scope = appScope,
            refresher = { postId -> postDetailRepository.refreshVideoMediaForPost(postId) },
            variantSelector = { variants ->
                MediaQualityManager.selectPreferredVideoVariant(
                    variants = variants,
                    config = latestMediaQualityConfig.get(),
                    networkType = mediaQualityManager.networkType.value,
                )
            },
        )
        OjoMediaSaveManager.configureLivePhotoRefresher { item, fallbackPostId ->
            postDetailRepository.refreshLivePhotoVideoUrl(item, fallbackPostId)
        }

        OjoAppLogger.i(
            "App",
            "OJO 启动完成 (${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE})",
        )

        // Immediate lightweight startup setup: clean legacy dir, ensure default group, init AI engine mode & sync saved disk cache limit
        appScope.launch {
            runCatching { OjoCacheManager.cleanupLegacyMediaCacheDir(this@OjoApplication) }
            runCatching { feedRepository.ensureDefaultGroup() }
            runCatching { aiPreferences.ensureDefaultEngineModeInitialized() }
            val savedConfig = runCatching { cachePreferences.cacheConfig.first() }.getOrNull()
            if (savedConfig != null && savedConfig.mediaDiskCacheLimit != MediaDiskCacheLimit.LIMIT_500M) {
                OjoCacheManager.applyDiskCacheLimit(this@OjoApplication, savedConfig.mediaDiskCacheLimit)
            }
        }

        // Delayed 4000ms cold-start cache auto-eviction & temp-file sweep patrol on Dispatchers.IO
        appScope.launch {
            delay(4_000L)
            val savedConfig = runCatching { cachePreferences.cacheConfig.first() }.getOrNull() ?: return@launch
            val pruneStats = runCatching { feedRepository.pruneDatabase(savedConfig) }
                .onFailure { t -> OjoAppLogger.e("Cache", "启动期数据库自动淘汰巡检失败", t) }
                .getOrNull()
            val tempRemoved = runCatching { OjoCacheManager.cleanAutoTempFiles(this@OjoApplication) }
                .onFailure { t -> OjoAppLogger.w("Cache", "启动期临时文件清扫失败: ${t.message}") }
                .getOrDefault(0)
            if (pruneStats != null) {
                runCatching {
                    cachePreferences.recordAutoCleanResult(
                        removedPostsCount = pruneStats.totalDeleted,
                        removedTempFilesCount = tempRemoved,
                    )
                }
                OjoAppLogger.i(
                    "Cache",
                    "自动清理巡检完成: 过期=${pruneStats.expiredDeleted}, 超量=${pruneStats.overflowDeleted}, " +
                        "白名单保护=${pruneStats.protectedCount}, 临时文件=$tempRemoved, 剩余=${pruneStats.remainingPosts}",
                )
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        OjoCacheManager.buildImageLoader(this, MediaDiskCacheLimit.LIMIT_500M)
}
