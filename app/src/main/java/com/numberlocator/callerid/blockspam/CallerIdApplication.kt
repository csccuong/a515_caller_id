package com.numberlocator.callerid.blockspam

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewTreeObserver
import android.webkit.WebView
import com.cscmobi.libraryads.CSCApplication
import com.cscmobi.libraryads.ads.open_ads.CSCOpenAds
import com.cscmobi.libraryads.commons.sharepreference.CSCSPFHolder
import com.cscmobi.libraryads.data.AdsLanguageConfig
import com.cscmobi.libraryads.data.AdsOBConfig
import com.cscmobi.libraryads.data.AdsSplashConfig
import com.cscmobi.libraryads.data.LanguageConfig
import com.cscmobi.libraryads.data.LanguageSetting
import com.cscmobi.libraryads.data.OBConfig
import com.cscmobi.libraryads.data.OnActivityCallBack
import com.cscmobi.libraryads.data.SplashConfig
import com.cscmobi.libraryads.data.UiLanguageConfig
import com.cscmobi.libraryads.data.UiOBConfig
import com.cscmobi.libraryads.data.UiSplashConfig
import com.facebook.FacebookSdk
import com.google.firebase.FirebaseApp
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.ads.RemoteConfigs
import com.numberlocator.callerid.blockspam.data.repository.CallerDataRepository
import com.numberlocator.callerid.blockspam.data.repository.DeviceContactsDataSource
import com.numberlocator.callerid.blockspam.data.repository.DeviceSmsDataSource
import com.numberlocator.callerid.blockspam.data.repository.SharedPrefsCallerDataRepository
import com.numberlocator.callerid.blockspam.data.sync.SystemSyncManager
import com.numberlocator.callerid.blockspam.service.CallStateCoordinator
import com.numberlocator.callerid.blockspam.ui.incall.InCallActivity
import com.numberlocator.callerid.blockspam.ui.main.MainActivity
import com.numberlocator.callerid.blockspam.ui.onboarding.OnboardingActivity
import com.numberlocator.callerid.blockspam.ui.postcall.PostCallActivity
import com.numberlocator.callerid.blockspam.util.EnumSelectLanguage
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.SystemBarsHelper
import com.numberlocator.callerid.blockspam.util.ThemeHelper
import java.util.WeakHashMap

class CallerIdApplication : Application() {

    lateinit var contactsDataSource: DeviceContactsDataSource
        private set

    lateinit var smsDataSource: DeviceSmsDataSource
        private set

    lateinit var repository: CallerDataRepository
        private set

    lateinit var syncManager: SystemSyncManager
        private set

    private var callProtectedActivitiesActive = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private val reEnableAoaRunnable = Runnable {
        if (callProtectedActivitiesActive == 0 && CallStateCoordinator.activeCall.value == null) {
            AdsManager.enableAOA()
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(base))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LocaleHelper.applySavedLocale(this)
        refreshDynamicShortcuts(this)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        LocaleHelper.applySavedLocale(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val processName = getProcessName()
            if (packageName != processName) {
                runCatching { WebView.setDataDirectorySuffix(processName) }
            }
        }

        runCatching { FirebaseApp.initializeApp(this) }
        runCatching {
            val fbClientToken = getString(R.string.facebook_client_token)
            if (fbClientToken.isNotBlank()) {
                FacebookSdk.setClientToken(fbClientToken)
            }
        }

        contactsDataSource = DeviceContactsDataSource(this)
        smsDataSource = DeviceSmsDataSource(this)
        repository = SharedPrefsCallerDataRepository(this, contactsDataSource)
        syncManager = SystemSyncManager(this, contactsDataSource, repository)
        ThemeHelper.applyTheme(repository.settings.value.themeMode)
        CallStateCoordinator.initialize(this, repository)
        createNotificationChannels()
        syncManager.triggerImmediateSystemSync()

        val appAdMobId = getString(R.string.app_id)
        AdsManager.isTestAdsMode = appAdMobId.startsWith(GOOGLE_TEST_AD_ID_PREFIX)
        initFO()
        LocaleHelper.syncAndApplyLocale(this)
        createNotificationChannels()
        clearFalseOrganicFlagForTestAds()
        registerLifecycleGuards()
        refreshDynamicShortcuts(this)
    }

    private fun initFO() {
        val cscLibrary = CSCApplication(
            this,
            RemoteConfigs,
            getString(R.string.app_id),
            BuildConfig.DEBUG
        )

        cscLibrary.initSdk(
            adjustAppToken = getString(R.string.adjust_app_token),
            gsmAppId = getString(R.string.gsm_app_id),
            splashConfig = SplashConfig(
                uiSplashConfig = UiSplashConfig(
                    resLayout = R.layout.activity_splash,
                    showFOForever = true,
                    homeActivity = MainActivity::class.java,
                    timeout = 45_000L
                ),
                adsSplashConfig = AdsSplashConfig(
                    bannerId = getString(R.string.banner_splash),
                    interHighId = getString(R.string.inter_splash_high),
                    interAllId = getString(R.string.inter_splash),
                    admobAOAId = getString(R.string.resume_open_app),
                    isCheckOrganicUser = true
                )
            ),
            languageConfig = LanguageConfig(
                uiLanguageConfig = UiLanguageConfig(
                    resLayout = R.layout.activity_language_app,
                    itemLangDefault = R.layout.item_select_language_default,
                    itemLangSelected = R.layout.item_select_language_selected,
                    listLanguage = EnumSelectLanguage.toLanguageModelList(),
                    languageSetting = object : LanguageSetting {
                        override fun onDone(activity: Activity) {
                            val selectedCode = runCatching {
                                CSCSPFHolder.get().language_code_selected
                            }.getOrNull().orEmpty()
                            val previousCode = LocaleHelper.getAppSavedLanguage(activity)
                            val previousUiLang = resources.configuration.locales
                                .takeIf { !it.isEmpty }
                                ?.get(0)
                                ?.language
                                .orEmpty()
                            val finalCode = selectedCode.ifBlank { previousCode }
                            val targetLang = LocaleHelper.resolveLocale(finalCode).language
                            val languageChanged = finalCode.isNotBlank() && (
                                !previousCode.equals(finalCode, ignoreCase = true) ||
                                    !previousUiLang.equals(targetLang, ignoreCase = true)
                                )
                            activity.finish()
                            if (finalCode.isNotBlank()) {
                                LocaleHelper.changeLanguage(this@CallerIdApplication, finalCode)
                                createNotificationChannels()
                                refreshDynamicShortcuts(this@CallerIdApplication)
                            }
                            if (languageChanged) {
                                val mainIntent = Intent(this@CallerIdApplication, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                                }
                                startActivity(mainIntent)
                            }
                        }
                    }
                ),
                adsLanguageConfig = AdsLanguageConfig(
                    nativeLangHighId = getString(R.string.native_language_high),
                    nativeLangId = getString(R.string.native_language),
                    nativeLangClickHighId = getString(R.string.native_language_high_click),
                    nativeLangClickId = getString(R.string.native_language_click),
                    layoutNative = R.layout.layout_native_media,
                    layoutNativeClick = R.layout.layout_native_media_click
                )
            ),
            obConfig = OBConfig(
                uiOBConfig = UiOBConfig(
                    resFragmentOB1 = R.layout.fragment_intro1,
                    resFragmentOB2 = R.layout.fragment_intro2,
                    resFragmentOB3 = R.layout.fragment_intro3,
                    resFragmentOB4 = R.layout.fragment_intro4,
                    activityCallback = object : OnActivityCallBack {
                        override fun onNextActivity(activity: Activity, inSession2: Boolean) {
                            val savedLang = CSCSPFHolder.get().language_code_selected
                            if (!savedLang.isNullOrBlank()) {
                                LocaleHelper.changeLanguage(activity, savedLang)
                                refreshDynamicShortcuts(activity)
                            }
                            if (inSession2) {
                                val target = if (repository.settings.value.onboardingCompleted) {
                                    MainActivity::class.java
                                } else {
                                    OnboardingActivity::class.java
                                }
                                val intent = Intent(activity, target).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                }
                                activity.startActivity(intent)
                            }
                        }
                    },
                    nextOBActivity = OnboardingActivity::class.java
                ),
                adsOBConfig = AdsOBConfig(
                    nativeOB1Id = getString(R.string.native_onboarding_1),
                    nativeOB2Id = "",
                    nativeOB3Id = "",
                    nativeOB4Id = getString(R.string.native_onboarding_4),
                    nativeOBFull12Id = getString(R.string.native_onboarding_full_1_2),
                    nativeOBFull34Id = getString(R.string.native_onboarding_full_3_4),
                    layoutNativeOB1 = R.layout.layout_native_media_fo,
                    layoutNativeOB4 = R.layout.layout_native_media_fo,
                    layoutNativeFullOB = R.layout.admob_layout_native_full,
                    isLoadNativeOBInLanguage = true
                )
            )
        )

        runCatching {
            val field = CSCApplication::class.java.getDeclaredField("cscOpenAds").apply {
                isAccessible = true
            }
            AdsManager.registerOpenAds(field.get(cscLibrary) as? CSCOpenAds)
        }
    }

    /**
     * Automatically disable App Open Ads (AOA) during active calls, Post-Call sheet,
     * and Onboarding permission/role prompts so ads never interrupt phone calls.
     */
    fun suppressAoaTemporarilyForShortcut() {
        mainHandler.removeCallbacks(reEnableAoaRunnable)
        AdsManager.disableAOA()
        mainHandler.postDelayed(reEnableAoaRunnable, SHORTCUT_AOA_SUPPRESS_MS)
    }

    private fun registerLifecycleGuards() {
        val focusListeners = WeakHashMap<Activity, ViewTreeObserver.OnWindowFocusChangeListener>()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {

            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                LocaleHelper.applySavedLocale(this@CallerIdApplication)
                clearFalseOrganicFlagForTestAds()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                clearFalseOrganicFlagForTestAds()
                if (isFullscreenAppActivity(activity)) {
                    SystemBarsHelper.applyImmersiveSticky(activity)
                }
            }

            override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (isFullscreenAppActivity(activity)) {
                    SystemBarsHelper.applyImmersiveSticky(activity)
                    val decorView = activity.window?.decorView ?: return
                    if (!focusListeners.containsKey(activity)) {
                        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                            if (hasFocus && !activity.isFinishing && !activity.isDestroyed) {
                                SystemBarsHelper.applyImmersiveSticky(activity)
                            }
                        }
                        focusListeners[activity] = listener
                        decorView.viewTreeObserver.addOnWindowFocusChangeListener(listener)
                    }
                }
            }

            override fun onActivityStarted(activity: Activity) {
                if (isAoaProtectedActivity(activity)) {
                    callProtectedActivitiesActive++
                    AdsManager.disableAOA()
                }
            }

            override fun onActivityResumed(activity: Activity) {
                clearFalseOrganicFlagForTestAds()
                if (isFullscreenAppActivity(activity)) {
                    SystemBarsHelper.applyImmersiveSticky(activity)
                }
            }

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                if (isAoaProtectedActivity(activity)) {
                    callProtectedActivitiesActive = (callProtectedActivitiesActive - 1).coerceAtLeast(0)
                    if (callProtectedActivitiesActive == 0 && CallStateCoordinator.activeCall.value == null) {
                        AdsManager.enableAOA()
                    }
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                val listener = focusListeners.remove(activity) ?: return
                val observer = activity.window?.decorView?.viewTreeObserver ?: return
                if (observer.isAlive) {
                    observer.removeOnWindowFocusChangeListener(listener)
                }
            }
        })
    }

    private fun isFullscreenAppActivity(activity: Activity): Boolean {
        val className = activity.javaClass.name
        return className.startsWith("com.numberlocator.callerid.blockspam.") ||
            className.startsWith("com.cscmobi.libraryads.views.")
    }

    private fun clearFalseOrganicFlagForTestAds() {
        if (!AdsManager.isTestAdsMode) return
        runCatching {
            val prefs = CSCSPFHolder.get()
            if (prefs.is_organic) {
                prefs.is_organic = false
            }
        }
    }

    private fun isAoaProtectedActivity(activity: Activity): Boolean {
        return activity is InCallActivity ||
            activity is PostCallActivity ||
            activity is OnboardingActivity
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return

        val overlayChannel = NotificationChannel(
            CHANNEL_CALLER_ID_OVERLAY,
            getString(R.string.channel_overlay_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_overlay_desc)
        }

        val callAlertsChannel = NotificationChannel(
            CHANNEL_CALL_ALERTS,
            getString(R.string.channel_calls_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.channel_calls_desc)
        }

        val remindersChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            getString(R.string.channel_reminders_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.channel_reminders_desc)
        }

        manager.createNotificationChannel(overlayChannel)
        manager.createNotificationChannel(callAlertsChannel)
        manager.createNotificationChannel(remindersChannel)
    }

    companion object {
        private const val GOOGLE_TEST_AD_ID_PREFIX = "ca-app-pub-3940256099942544"
        private const val SHORTCUT_AOA_SUPPRESS_MS = 1_500L
        const val CHANNEL_CALLER_ID_OVERLAY = "caller_id_overlay"
        const val CHANNEL_CALL_ALERTS = "caller_id_alerts"
        const val CHANNEL_REMINDERS = "caller_id_reminders"

        const val SHORTCUT_ID_OPEN_DIALPAD = "shortcut_open_dialpad"
        const val SHORTCUT_ID_VIEW_CONTACTS = "shortcut_view_contacts"
        const val SHORTCUT_ID_VIEW_MESSAGES = "shortcut_view_messages"
        const val SHORTCUT_ID_BLOCK_SETTING = "shortcut_block_setting"

        @Volatile
        private var instance: CallerIdApplication? = null

        fun get(): CallerIdApplication =
            checkNotNull(instance) { "CallerIdApplication is not initialized yet" }

        fun refreshDynamicShortcuts(context: Context) {
            val shortcutManager = context.getSystemService(ShortcutManager::class.java) ?: return
            val localizedContext = LocaleHelper.wrapContext(context)

            val shortcuts = listOf(
                buildMainShortcut(
                    context = context,
                    shortcutId = SHORTCUT_ID_OPEN_DIALPAD,
                    shortcutExtra = MainActivity.SHORTCUT_OPEN_DIALPAD,
                    label = localizedContext.getString(R.string.shortcut_open_dialpad),
                    iconRes = R.drawable.ic_shortcut_dialpad,
                    rank = 0
                ),
                buildMainShortcut(
                    context = context,
                    shortcutId = SHORTCUT_ID_VIEW_CONTACTS,
                    shortcutExtra = MainActivity.SHORTCUT_VIEW_CONTACTS,
                    label = localizedContext.getString(R.string.shortcut_view_contacts),
                    iconRes = R.drawable.ic_shortcut_contacts,
                    rank = 1
                ),
                buildMainShortcut(
                    context = context,
                    shortcutId = SHORTCUT_ID_VIEW_MESSAGES,
                    shortcutExtra = MainActivity.SHORTCUT_VIEW_MESSAGES,
                    label = localizedContext.getString(R.string.shortcut_view_messages),
                    iconRes = R.drawable.ic_shortcut_messages,
                    rank = 2
                ),
                buildMainShortcut(
                    context = context,
                    shortcutId = SHORTCUT_ID_BLOCK_SETTING,
                    shortcutExtra = MainActivity.SHORTCUT_BLOCK_SETTING,
                    label = localizedContext.getString(R.string.shortcut_block_setting),
                    iconRes = R.drawable.ic_shortcut_block,
                    rank = 3
                )
            )

            runCatching {
                shortcutManager.dynamicShortcuts = shortcuts
                if (shortcutManager.pinnedShortcuts.isNotEmpty()) {
                    shortcutManager.updateShortcuts(shortcuts)
                }
            }
        }

        private fun buildMainShortcut(
            context: Context,
            shortcutId: String,
            shortcutExtra: String,
            label: String,
            iconRes: Int,
            rank: Int
        ): ShortcutInfo {
            val shortcutIntent = Intent(context, MainActivity::class.java).apply {
                action = "${context.packageName}.shortcut.$shortcutExtra"
                putExtra(MainActivity.EXTRA_SHORTCUT, shortcutExtra)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return ShortcutInfo.Builder(context, shortcutId)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithResource(context, iconRes))
                .setIntent(shortcutIntent)
                .setRank(rank)
                .build()
        }
    }
}
