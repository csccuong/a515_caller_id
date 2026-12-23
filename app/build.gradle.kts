import com.android.build.api.variant.impl.VariantOutputImpl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

plugins {
    id("com.android.application")
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
}

val formattedDate: String = SimpleDateFormat("ddMMyyyy", Locale.US).format(Date())

android {
    namespace = "com.numberlocator.callerid.blockspam"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.numberlocator.callerid.blockspam"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    bundle {
        language {
            enableSplit = false
        }
    }


    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/raptorstudio.jks")
            storePassword = "raptorstudio"
            keyAlias = "raptorstudio"
            keyPassword = "raptorstudio"
        }
    }


    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

androidComponents {
    onVariants { variant ->
        val versionName = android.defaultConfig.versionName ?: "0.0.1"
        val versionCode = android.defaultConfig.versionCode ?: 1
        val type = variant.buildType ?: variant.name

        if (type == "release") {
            variant.outputs.forEach { output ->
                (output as? VariantOutputImpl)?.outputFileName?.set(
                    "A515_CallerId_${versionName}_${versionCode}_${formattedDate}.apk"
                )
            }
        }
    }
}

tasks.matching { it.name.startsWith("bundle") && it.name.endsWith("Release") }.configureEach {
    val versionName = android.defaultConfig.versionName ?: "0.0.1"
    val versionCode = android.defaultConfig.versionCode ?: 1
    val targetName = "A515_CallerId_${versionName}_${versionCode}_${formattedDate}.aab"
    val bundleDirProvider = layout.buildDirectory.dir("outputs/bundle/release")
    doLast {
        val bundleDir = bundleDirProvider.get().asFile
        bundleDir.listFiles { f -> f.extension == "aab" }?.forEach { aab ->
            if (aab.name != targetName) {
                val targetFile = File(aab.parent, targetName)
                aab.copyTo(targetFile, overwrite = true)
                println("AAB successfully copied to: ${targetFile.name}")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("androidx.fragment:fragment-ktx:1.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // UI helpers for FO & Ads layouts
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("com.facebook.shimmer:shimmer:0.5.0")
    implementation("com.airbnb.android:lottie:6.5.0")

    // Free offline Caller ID & phone intelligence (Apache 2.0)
    implementation("com.googlecode.libphonenumber:libphonenumber:9.0.44")
    implementation("com.googlecode.libphonenumber:geocoder:3.44")
    implementation("com.googlecode.libphonenumber:carrier:2.43")

    // Ads SDK (GMA Next-Gen) + Mediation
    implementation("com.cscapp:library-gma:0.1.3")
    implementation("com.facebook.android:facebook-android-sdk:18.3.0")
    implementation("com.google.ads.mediation:facebook:6.22.0.0")
    implementation("com.google.ads.mediation:applovin:13.6.4.0")
    implementation("com.google.ads.mediation:inmobi:11.4.0.0")
    implementation("com.google.ads.mediation:pangle:8.2.0.4.0")
    implementation("com.google.ads.mediation:mintegral:17.1.71.0")
    implementation("com.unity3d.ads:unity-ads:4.20.0")
    implementation("com.google.ads.mediation:unity:4.19.0.1")
    implementation("com.pubscale.ads:admob-adapter:1.0.5")

    // Firebase
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("com.google.firebase:firebase-config")
    implementation("com.google.firebase:firebase-database")

    testImplementation("junit:junit:4.13.2")
}

configurations.configureEach {
    exclude(group = "com.google.android.gms", module = "play-services-ads")
    exclude(group = "com.google.android.gms", module = "play-services-ads-lite")
    exclude(group = "com.google.android.gms", module = "play-services-ads-base")
    exclude(group = "com.google.android.gms", module = "play-services-ads-api")
}
