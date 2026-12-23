package com.numberlocator.callerid.blockspam.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.LayoutRes
import androidx.annotation.StringRes
import com.cscmobi.libraryads.ads.banner_ads.CSCBanner
import com.cscmobi.libraryads.ads.inter_ads.CSCInter
import com.cscmobi.libraryads.ads.native_ads.CSCNativeManager
import com.cscmobi.libraryads.ads.native_ads.callback.INativeAdCallback
import com.cscmobi.libraryads.ads.open_ads.CSCOpenAds
import com.cscmobi.libraryads.ads.utils.StatusShowAd
import com.cscmobi.libraryads.commons.remote.ValueRemoteConfigModule
import com.cscmobi.libraryads.commons.sharepreference.CSCSPFHolder
import com.numberlocator.callerid.blockspam.R

object AdsManager {
    private const val TAG = "AdsManager"

    private var openAdsInstance: CSCOpenAds? = null

    /**
     * True while using Google's official test AdMob App ID (`ca-app-pub-3940256099942544~...`).
     * Test ads always report `valueMicros = 0`, which causes library-gma's Adjust revenue hook
     * to mark `is_organic = true` and suppress full/home ads during QA.
     */
    @Volatile
    var isTestAdsMode: Boolean = false

    @Volatile
    private var lastInterClosedAtMs: Long = 0L

    @Volatile
    private var isInterShowingOrLoading: Boolean = false

    fun interCappingMs(): Long = runCatching {
        ValueRemoteConfigModule.ad_full_capping_time.toLong().coerceAtLeast(0L)
    }.getOrDefault(DEFAULT_INTER_COOLDOWN_MS)

    fun canShowInterNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isFullAdsEnabled()) return false
        if (isInterShowingOrLoading) return false
        val last = lastInterClosedAtMs
        if (last == 0L) return true
        return nowMs - last >= interCappingMs()
    }

    fun registerOpenAds(openAds: CSCOpenAds?) {
        this.openAdsInstance = openAds
    }

    fun disableAOA() {
        try {
            openAdsInstance?.disableShowAOA()
        } catch (e: Exception) {
            Log.e(TAG, "Error disabling AOA", e)
        }
    }

    fun enableAOA() {
        try {
            openAdsInstance?.enableShowAOA()
        } catch (e: Exception) {
            Log.e(TAG, "Error enabling AOA", e)
        }
    }

    fun isOrganicUser(): Boolean {
        if (isTestAdsMode) return false
        val shouldCheck = runCatching {
            RemoteConfigs.check_organic_user && ValueRemoteConfigModule.check_organic_user
        }.getOrDefault(true)
        if (!shouldCheck) return false

        return runCatching {
            CSCSPFHolder.get().is_organic
        }.getOrDefault(false)
    }

    fun isFullAdsEnabled(): Boolean = !isOrganicUser()

    fun showBanner(
        activity: Activity,
        container: ViewGroup?,
        adUnitId: String = activity.getString(R.string.banner_splash),
        isEnabled: Boolean = true,
        isCollapsible: Boolean = false,
        onLoaded: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null
    ) {
        if (container == null) return
        if (!isEnabled || adUnitId.isBlank() || activity.isFinishing || activity.isDestroyed) {
            container.visibility = View.GONE
            onFailed?.invoke()
            return
        }

        try {
            val frameLayout = resolveFrameLayout(activity, container, R.id.flBannerContainer)
            container.visibility = View.VISIBLE
            val bannerType = if (isCollapsible) {
                CSCBanner.TypeAds.BANNER_COLLAPSIBLE_BOTTOM
            } else {
                CSCBanner.TypeAds.BANNER_ADAPTIVE
            }
            CSCBanner.requestBanner(
                activity = activity,
                id = adUnitId,
                typeAds = bannerType,
                adFrame = frameLayout,
                canShowAd = isEnabled,
                onResult = { adView ->
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        if (adView != null) {
                            container.visibility = View.VISIBLE
                            onLoaded?.invoke()
                        } else {
                            container.visibility = View.GONE
                            onFailed?.invoke()
                        }
                    }
                },
                onShown = {
                    Log.d(TAG, "Banner impression recorded")
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error requesting banner", e)
            container.visibility = View.GONE
            onFailed?.invoke()
        }
    }

    fun destroyBanner(activity: Activity) {
        try {
            CSCBanner.destroyBannerAds(activity)
        } catch (e: Exception) {
            Log.e(TAG, "Error destroying banner ad", e)
        }
    }

    fun showNativeHome(
        activity: Activity,
        container: ViewGroup?,
        onLoaded: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null
    ) {
        loadAndShowNative(
            activity = activity,
            container = container,
            placementKey = "native_home",
            adUnitIdRes = R.string.native_home,
            layoutRes = R.layout.layout_native_banner,
            isEnabled = RemoteConfigs.native_home,
            requireFullAds = true,
            onLoaded = onLoaded,
            onFailed = onFailed
        )
    }

    fun showNativeAllFixed(
        activity: Activity,
        container: ViewGroup?,
        screenTag: String,
        onLoaded: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null
    ) {
        loadAndShowNative(
            activity = activity,
            container = container,
            placementKey = "native_all_$screenTag",
            adUnitIdRes = R.string.native_all,
            layoutRes = R.layout.layout_native_small_media,
            isEnabled = RemoteConfigs.native_all,
            requireFullAds = true,
            onLoaded = onLoaded,
            onFailed = onFailed
        )
    }

    fun bindNativeListItem(
        container: FrameLayout,
        slotKey: String,
        isEnabled: Boolean = RemoteConfigs.native_item
    ) {
        val context = container.context
        val activity = findActivity(context)
        if (!isEnabled || !isFullAdsEnabled() || activity == null || activity.isFinishing || activity.isDestroyed) {
            container.visibility = View.GONE
            container.tag = null
            return
        }

        val adUnitId = context.getString(R.string.native_item)
            .ifBlank { context.getString(R.string.native_all) }
        if (adUnitId.isBlank()) {
            container.visibility = View.GONE
            container.tag = null
            return
        }

        if (container.tag == slotKey && container.childCount > 0 && container.visibility == View.VISIBLE) {
            return
        }
        container.tag = slotKey
        container.visibility = View.VISIBLE

        try {
            CSCNativeManager.loadAndShowNative(
                adFrame = container,
                adName = slotKey,
                adId = adUnitId,
                adLayout = R.layout.layout_native_list_item,
                isPreload = false,
                canShowAd = true,
                callback = object : INativeAdCallback {
                    override fun onAdLoaded(adName: String) {
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (container.tag == slotKey) {
                                container.visibility = View.VISIBLE
                            }
                        }
                    }

                    override fun onAdFailedToLoad(adName: String, errorMessage: String) {
                        Log.e(TAG, "Native list item failed: $adName, error=$errorMessage")
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (container.tag == slotKey) {
                                container.visibility = View.GONE
                            }
                        }
                    }

                    override fun onAdShowFailed(adName: String, reason: String) {
                        Log.e(TAG, "Native list item show failed: $adName, reason=$reason")
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (container.tag == slotKey) {
                                container.visibility = View.GONE
                            }
                        }
                    }

                    override fun onAdDismissed(adName: String) {
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (container.tag == slotKey) {
                                container.visibility = View.GONE
                            }
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error loading native list item: $slotKey", e)
            container.visibility = View.GONE
        }
    }

    fun showBannerAll(
        activity: Activity,
        container: ViewGroup?,
        onLoaded: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null
    ) {
        showBanner(
            activity = activity,
            container = container,
            adUnitId = activity.getString(R.string.banner_all),
            isEnabled = RemoteConfigs.banner_all && isFullAdsEnabled(),
            isCollapsible = false,
            onLoaded = onLoaded,
            onFailed = onFailed
        )
    }

    fun showInterHome(activity: Activity, onNext: () -> Unit) {
        showCappedInter(
            activity = activity,
            isEnabled = RemoteConfigs.inter_all && RemoteConfigs.inter_home,
            onNext = onNext
        )
    }

    fun showInterTab(activity: Activity, onNext: () -> Unit) {
        showCappedInter(
            activity = activity,
            isEnabled = RemoteConfigs.inter_all && RemoteConfigs.inter_tab,
            onNext = onNext
        )
    }

    fun showInterBack(activity: Activity, onNext: () -> Unit) {
        showCappedInter(
            activity = activity,
            isEnabled = RemoteConfigs.inter_all && RemoteConfigs.inter_back,
            onNext = onNext
        )
    }

    private fun showCappedInter(
        activity: Activity,
        isEnabled: Boolean,
        timeout: Long = 6_000L,
        onNext: () -> Unit
    ) {
        if (!isEnabled || !canShowInterNow() || activity.isFinishing || activity.isDestroyed) {
            onNext()
            return
        }
        loadAndShowInter(
            activity = activity,
            adUnitId = activity.getString(R.string.inter_all),
            isEnabled = true,
            timeout = timeout,
            onNext = onNext
        )
    }

    fun loadAndShowNative(
        activity: Activity,
        container: ViewGroup?,
        placementKey: String = "native_all",
        @StringRes adUnitIdRes: Int = R.string.native_all,
        @LayoutRes layoutRes: Int = R.layout.layout_native_banner,
        isEnabled: Boolean = RemoteConfigs.native_all,
        requireFullAds: Boolean = false,
        onLoaded: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null
    ) {
        val effectiveEnabled = isEnabled && (!requireFullAds || isFullAdsEnabled())
        loadAndShowNative(
            activity = activity,
            container = container,
            placementKey = placementKey,
            adUnitId = activity.getString(adUnitIdRes),
            layoutRes = layoutRes,
            isEnabled = effectiveEnabled,
            onLoaded = onLoaded,
            onFailed = onFailed
        )
    }

    fun loadAndShowNative(
        activity: Activity,
        container: ViewGroup?,
        placementKey: String,
        adUnitId: String,
        @LayoutRes layoutRes: Int = R.layout.layout_native_banner,
        isEnabled: Boolean = true,
        onLoaded: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null
    ) {
        if (container == null) return
        if (!isEnabled || adUnitId.isBlank() || activity.isFinishing || activity.isDestroyed) {
            container.visibility = View.GONE
            onFailed?.invoke()
            return
        }

        try {
            val frameLayout = resolveFrameLayout(activity, container, R.id.flNativeContainer)
            val effectiveKey = if (placementKey.isNotBlank()) {
                if (placementKey.contains(activity.javaClass.simpleName)) placementKey else "${placementKey}_${activity.javaClass.simpleName}"
            } else {
                "native_${activity.javaClass.simpleName}"
            }

            container.visibility = View.VISIBLE
            CSCNativeManager.loadAndShowNative(
                adFrame = frameLayout,
                adName = effectiveKey,
                adId = adUnitId,
                adLayout = layoutRes,
                isPreload = false,
                canShowAd = isEnabled,
                callback = object : INativeAdCallback {
                    override fun onAdLoaded(adName: String) {
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            container.visibility = View.VISIBLE
                            onLoaded?.invoke()
                        }
                    }

                    override fun onAdFailedToLoad(adName: String, errorMessage: String) {
                        Log.e(TAG, "Native onAdFailedToLoad: $adName, error=$errorMessage")
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            container.visibility = View.GONE
                            onFailed?.invoke()
                        }
                    }

                    override fun onAdShowFailed(adName: String, reason: String) {
                        Log.e(TAG, "Native onAdShowFailed: $adName, reason=$reason")
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            container.visibility = View.GONE
                            onFailed?.invoke()
                        }
                    }

                    override fun onAdDismissed(adName: String) {
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            container.visibility = View.GONE
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error loading native ad: $placementKey", e)
            container.visibility = View.GONE
            onFailed?.invoke()
        }
    }

    fun showInter(
        activity: Activity,
        adUnitId: String,
        isEnabled: Boolean = true,
        onNext: () -> Unit
    ) {
        if (!isEnabled || adUnitId.isBlank() || activity.isFinishing || activity.isDestroyed) {
            onNext()
            return
        }

        var executed = false
        val safeNext: () -> Unit = {
            if (!executed) {
                executed = true
                runCatching { StatusShowAd.isInterstitialShown = false }
                activity.runOnUiThread { onNext() }
            }
        }

        try {
            CSCInter.showInter(
                activity = activity,
                adName = adUnitId,
                nextAction = { _: Boolean -> safeNext() },
                onShown = null,
                preload = true,
                canShowAd = isEnabled
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error showing inter ad", e)
            safeNext()
        }
    }

    fun loadAndShowInter(
        activity: Activity,
        @StringRes adUnitIdRes: Int = R.string.inter_all,
        isEnabled: Boolean = RemoteConfigs.inter_all,
        requireFullAds: Boolean = true,
        timeout: Long = 6_000L,
        onNext: () -> Unit
    ) {
        val effectiveEnabled = isEnabled && (!requireFullAds || isFullAdsEnabled())
        loadAndShowInter(
            activity = activity,
            adUnitId = activity.getString(adUnitIdRes),
            isEnabled = effectiveEnabled,
            timeout = timeout,
            onNext = onNext
        )
    }

    fun loadAndShowInter(
        activity: Activity,
        adUnitId: String,
        isEnabled: Boolean = true,
        timeout: Long = 6_000L,
        onNext: () -> Unit
    ) {
        if (!isEnabled || adUnitId.isBlank() || !canShowInterNow() || activity.isFinishing || activity.isDestroyed) {
            onNext()
            return
        }

        isInterShowingOrLoading = true
        var executed = false
        var adWasShown = false
        val safeNext: (Boolean) -> Unit = { shown ->
            if (!executed) {
                executed = true
                if (shown || adWasShown) {
                    lastInterClosedAtMs = System.currentTimeMillis()
                }
                isInterShowingOrLoading = false
                AdLoadingDialog.dismiss()
                runCatching { StatusShowAd.isInterstitialShown = false }
                activity.runOnUiThread { onNext() }
            }
        }

        try {
            AdLoadingDialog.show(activity)

            CSCInter.loadAndShowInter(
                activity = activity,
                adId = adUnitId,
                timeDelay = 0L,
                timeOut = timeout,
                nextAction = { shown: Boolean ->
                    AdLoadingDialog.dismiss()
                    safeNext(shown)
                },
                onShown = {
                    adWasShown = true
                    AdLoadingDialog.dismiss()
                },
                canShowId = isEnabled,
                onLoadFailed = {
                    AdLoadingDialog.dismiss()
                    safeNext(false)
                },
                showLoading = false
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error loadAndShowInter", e)
            AdLoadingDialog.dismiss()
            safeNext(false)
        }
    }

    private fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    private const val DEFAULT_INTER_COOLDOWN_MS = 15_000L

    private fun resolveFrameLayout(
        activity: Activity,
        container: ViewGroup,
        wrapperId: Int
    ): FrameLayout {
        if (container is FrameLayout) return container
        val existing = container.findViewById<FrameLayout>(wrapperId)
        if (existing != null) return existing
        return FrameLayout(activity).apply { id = wrapperId }.also { fl ->
            container.removeAllViews()
            container.addView(
                fl,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }
}
