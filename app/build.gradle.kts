import org.gradle.api.GradleException
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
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
    )?.trim()?.toIntOrNull() ?: phaseRunOffset.coerceAtLeast(1)

val versionPatch = (runNumber - phaseRunOffset).coerceAtLeast(0)
val runNumberPadded = runNumber.toString().padStart(3, '0')
val computedVersionName = "v${versionMajor}.${versionPhase}.${versionPatch}-r${runNumberPadded}"

val isCiEnvironment = System.getenv("CI") == "true"
val releaseKeystorePath = System.getenv("OJO_KEYSTORE_PATH")?.trim().orEmpty()
val releaseKeystorePassword = System.getenv("OJO_KEYSTORE_PASSWORD").orEmpty()
val releaseKeyAlias = System.getenv("OJO_KEY_ALIAS")?.trim().orEmpty()
val releaseKeyPassword = System.getenv("OJO_KEY_PASSWORD").orEmpty()
val releaseKeystoreFile = releaseKeystorePath.takeIf { it.isNotEmpty() }?.let(::file)
val hasCompleteReleaseSigningConfig = releaseKeystorePath.isNotEmpty() &&
    releaseKeystorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty() &&
    releaseKeystoreFile != null &&
    releaseKeystoreFile.isFile

if (isCiEnvironment) {
    val missingSigningVars = buildList {
        if (releaseKeystorePath.isEmpty()) add("OJO_KEYSTORE_PATH")
        if (releaseKeystorePassword.isEmpty()) add("OJO_KEYSTORE_PASSWORD")
        if (releaseKeyAlias.isEmpty()) add("OJO_KEY_ALIAS")
        if (releaseKeyPassword.isEmpty()) add("OJO_KEY_PASSWORD")
    }
    if (missingSigningVars.isNotEmpty()) {
        throw GradleException(
            "CI Release 构建缺少正式签名环境变量：${missingSigningVars.joinToString(", ")}，禁止降级为 Debug 签名。"
        )
    }
    if (releaseKeystoreFile == null || !releaseKeystoreFile.isFile) {
        throw GradleException(
            "CI Release 构建正式签名密钥库文件不存在：$releaseKeystorePath，禁止降级为 Debug 签名。"
        )
    }
}

base {
    archivesName.set("OJO-${computedVersionName}")
}

android {
    namespace = "com.ojo.app"
    compileSdk = 37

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
        create("release") {
            if (hasCompleteReleaseSigningConfig) {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("ojoFixed")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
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
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)
    implementation(libs.androidx.media3.ui)

    implementation(libs.jsoup)
    implementation(libs.zxing.core)
    implementation(libs.telephoto.zoomable.image.coil3)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
