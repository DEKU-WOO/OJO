package com.ojo.app

import android.app.Application
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.ojo.app.data.cache.CachePreferencesRepository
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.OjoCacheManager
import com.ojo.app.data.db.OjoDatabase
import com.ojo.app.data.detail.PostDetailRepository
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.feed.LongTextPreloader
import com.ojo.app.data.media.MediaQualityConfig
import com.ojo.app.data.media.MediaQualityManager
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

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        OjoAppLogger.init(this)
        OjoCrashHandler.install(this)

        themePreferences = ThemePreferencesRepository(this)
        cachePreferences = CachePreferencesRepository(this)
        feedPreferences = FeedPreferencesRepository(this)
        updatePreferences = UpdatePreferencesRepository(this)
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

        OjoAppLogger.i(
            "App",
            "OJO 启动完成 (${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE})",
        )

        // Apply persisted media disk cache limit, clean legacy cache dir, ensure default feed group, and prune expired Room posts
        appScope.launch {
            runCatching { OjoCacheManager.cleanupLegacyMediaCacheDir(this@OjoApplication) }
            runCatching { feedRepository.ensureDefaultGroup() }
            val savedConfig = runCatching { cachePreferences.cacheConfig.first() }.getOrNull()
            if (savedConfig != null) {
                if (savedConfig.mediaDiskCacheLimit != MediaDiskCacheLimit.LIMIT_500M) {
                    OjoCacheManager.applyDiskCacheLimit(this@OjoApplication, savedConfig.mediaDiskCacheLimit)
                }
                runCatching { feedRepository.pruneDatabase(savedConfig) }
                    .onFailure { t -> OjoAppLogger.e("DBPrune", "启动期数据库淘汰巡检失败", t) }
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        OjoCacheManager.buildImageLoader(this, MediaDiskCacheLimit.LIMIT_500M)
}
