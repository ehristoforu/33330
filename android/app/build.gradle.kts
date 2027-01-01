import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val framecraftKeystore = System.getenv("FRAMECRAFT_KEYSTORE")
val framecraftRepo = providers.gradleProperty("framecraft.repo").get().trim()
check(framecraftRepo.isNotBlank()) { "framecraft.repo is empty" }
val slipnetConfigKey = run {
    val fromEnv = System.getenv("CONFIG_ENCRYPTION_KEY")?.trim().orEmpty()
    val raw = if (fromEnv.isNotEmpty()) {
        fromEnv
    } else {
        val props = Properties()
        val file = rootProject.file("local.properties")
        if (file.exists()) file.inputStream().use { props.load(it) }
        props.getProperty("CONFIG_ENCRYPTION_KEY")?.trim().orEmpty()
    }
    if (raw.isNotEmpty() && !raw.matches(Regex("[0-9a-fA-F]{64}"))) {
        throw org.gradle.api.GradleException("CONFIG_ENCRYPTION_KEY must be 64 hex characters")
    }
    raw
}

android {
    namespace = "dev.framecraft.app"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (framecraftKeystore != null) {
            create("release") {
                storeFile = file(framecraftKeystore)
                storePassword = System.getenv("FRAMECRAFT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FRAMECRAFT_KEY_ALIAS")
                keyPassword = System.getenv("FRAMECRAFT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (framecraftKeystore != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
        }
    }

    defaultConfig {
        applicationId = "dev.framecraft.app"
        minSdk = 28
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 8)
        versionName = run {
            System.getenv("FRAMECRAFT_VERSION")?.takeIf { it.isNotBlank() }
                ?: rootProject.file("../VERSION").takeIf { it.exists() }?.readText()?.trim()
                ?: "0.6.0"
        }
        buildConfigField("String", "SLIPNET_CONFIG_ENCRYPTION_KEY", "\"$slipnetConfigKey\"")
        buildConfigField("String", "REPO", "\"$framecraftRepo\"")
        ndk {
            abiFilters.add("arm64-v8a")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
            assets.srcDir(rootProject.file("../strategies"))
        }
    }

    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.pickFirsts += "**/libc++_shared.so"
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/cpp/Android.mk")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.github.mwiede:jsch:2.28.10")
    implementation("com.google.zxing:core:3.6.0")
    implementation("info.guardianproject:tor-android:0.4.9.18.1")
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation("com.netzarchitekten:IPtProxy:5.11.0")
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
