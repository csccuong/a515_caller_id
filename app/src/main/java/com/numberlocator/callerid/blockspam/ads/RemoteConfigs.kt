package com.numberlocator.callerid.blockspam.ads

import com.cscmobi.libraryads.commons.remote.CSCKonfigModel
import com.cscmobi.libraryads.commons.remote.konfig
import com.numberlocator.callerid.blockspam.BuildConfig

object RemoteConfigs : CSCKonfigModel {
    // Registered before ValueRemoteConfigModule so local defaults stay enabled
    // until Firebase Remote Config publishes server-side overrides.
    val check_organic_user by konfig("check_organic_user", !BuildConfig.DEBUG)
    val ad_full_capping_time by konfig("ad_full_capping_time", 15_000)
    val native_full_high_inter_splash by konfig("native_full_high_inter_splash", false)
    val native_full_inter_splash by konfig("native_full_inter_splash", false)
    val native_onboarding_1 by konfig("native_onboarding_1", true)
    val native_onboarding_4 by konfig("native_onboarding_4", true)
    val native_onboarding_full_1_2 by konfig("native_onboarding_full_1_2", true)
    val native_onboarding_full_3_4 by konfig("native_onboarding_full_3_4", true)
    val native_home by konfig("native_home", true)
    val native_all by konfig("native_all", true)
    val native_item by konfig("native_item", true)
    val inter_all by konfig("inter_all", true)
    val inter_home by konfig("inter_home", true)
    val inter_tab by konfig("inter_tab", true)
    val inter_back by konfig("inter_back", true)
    val banner_all by konfig("banner_all", true)
    val adjustAppToken by konfig("adjustAppToken", "")
}
