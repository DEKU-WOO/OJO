import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val versionProps = Properties().apply {
    val file = rootProject.file("version.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val versionMajor = versionProps.getProperty("MAJOR", "0").trim().toInt()
val versionPhase = versionProps.getProperty("PHASE", "0").trim().toInt()
val phaseRunOffset = versionProps.getProperty("PHASE_RUN_OFFSET", "0").trim().toInt()

val runNumber = (
    providers.gradleProperty("runNumber").orNull
        ?: System.getenv("GITHUB_RUN_NUMBER")
    )?.trim()?.toIntOrNull() ?: 11

val versionPatch = (runNumber - phaseRunOffset).coerceAtLeast(1)
val runNumberPadded = runNumber.toString().padStart(3, '0')
val computedVersionName = "v${versionMajor}.${versionPhase}.${versionPatch}-r${runNumberPadded}"

android {
    namespace = "com.ojo.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ojo.app"
        minSdk = 26
        targetSdk = 36
        versionCode = runNumber
        versionName = computedVersionName

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("ojoFixed") {
            storeFile = rootProject.file("keystore/ojo-debug.jks")
            storeType = "PKCS12"
            storePassword = "ojo-debug-keystore"
            keyAlias = "ojo"
            keyPassword = "ojo-debug-keystore"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("ojoFixed")
        }
        release {
            signingConfig = signingConfigs.getByName("ojoFixed")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    applicationVariants.all {
        val buildTypeName = buildType.name
        outputs.all {
            val apkOutput = this as BaseVariantOutputImpl
            apkOutput.outputFileName = "OJO-${computedVersionName}-${buildTypeName}.apk"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)

    implementation(libs.jsoup)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
