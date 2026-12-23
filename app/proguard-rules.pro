# Preserve source file and line numbers for Crashlytics stack traces
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Keep Caller ID services and data models
-keep class com.numberlocator.callerid.blockspam.service.** { *; }
-keep class com.numberlocator.callerid.blockspam.domain.model.** { *; }

# AppsFlyer SDK intentionally excluded
-dontwarn com.appsflyer.**

# ---------------------- CSC App Library & Configs ----------------------
-keep class com.cscapp.** { *; }
-keep class com.cscmobi.libraryads.** { *; }
-keep interface com.cscmobi.libraryads.** { *; }
-keepclassmembers class * implements com.cscmobi.libraryads.commons.remote.CSCKonfigModel { *; }
-keep class com.numberlocator.callerid.blockspam.ads.RemoteConfigs { *; }
-keepclassmembers class com.numberlocator.callerid.blockspam.ads.RemoteConfigs { *; }
-dontwarn com.cscapp.**
-dontwarn com.cscmobi.libraryads.**

# ---------------------- Adjust SDK ----------------------
-keep class com.adjust.sdk.** { *; }
-dontwarn com.adjust.sdk.**

# ---------------------- Ads Mediation Adapters ----------------------
# Meta / Facebook Audience Network
-keep class com.google.ads.mediation.facebook.** { *; }
-keep class com.facebook.ads.** { *; }
-keep class com.facebook.internal.** { *; }
-dontwarn com.facebook.ads.**
-dontwarn com.facebook.internal.**

# AppLovin Mediation
-keep class com.google.ads.mediation.applovin.** { *; }
-keep class com.applovin.** { *; }
-dontwarn com.applovin.**

# InMobi Mediation
-keep class com.google.ads.mediation.inmobi.** { *; }
-keep class com.inmobi.** { *; }
-dontwarn com.inmobi.**
-dontwarn com.squareup.picasso.**

# Pangle SDK
-keep class com.bytedance.sdk.** { *; }
-keep interface com.bytedance.sdk.** { *; }
-keep class com.bytedance.adsdk.** { *; }
-keep class com.bytedance.mobsec.** { *; }
-keep class com.bytedance.applog.** { *; }
-keep class com.apm.insight.** { *; }
-keep class com.bykv.vk.** { *; }
-keep interface com.bykv.vk.** { *; }
-keep class com.com.bytedance.overseas.sdk.** { *; }
-keep class com.iab.omid.library.bytedance2.** { *; }
-keep class com.pgl.ssdk.** { *; }
-keep class com.tiktok.** { *; }
-keep class com.bytedance.sdk.openadsdk.** { *; }
-keep class com.bykv.vk.openvk.** { *; }
-keepclassmembers class **.R$* {
    public static <fields>;
}

# Pangle JNI & Native Security (Crucial for Bidding Token Generation)
-keep class ms.bd.o.Pgl.** { *; }
-keep class ms.bd.c.** { *; }
-keep class ms.bd.o.** { *; }
-keep class com.pgl.sys.ces.** { *; }

# Google AdMob Mediation Adapter for Pangle
-keep class com.google.ads.mediation.pangle.** { *; }

# Mintegral SDK
-keep class com.mbridge.** { *; }
-dontwarn com.mbridge.**
-keep interface com.mbridge.** { *; }
-keep class * extends com.mbridge.msdk.out.BaseExtraInterfaceForHandler { *; }
-keep class com.google.ads.mediation.mintegral.** { *; }

# Unity Ads Mediation
-keep class com.google.ads.mediation.unity.** { *; }
-keep class com.unity3d.ads.** { *; }
-dontwarn com.unity3d.ads.**
-keep class com.unity3d.services.** { *; }
-dontwarn com.unity3d.services.**

# Pubscale Adapter
-keep class com.pubscale.** { *; }
-dontwarn com.pubscale.**

# ---------------------- Gson Serialization ----------------------
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
