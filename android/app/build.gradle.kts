plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val framecraftKeystore = System.getenv("FRAMECRAFT_KEYSTORE")

android {
    namespace = "dev.framecraft.app"
    compileSdk = 35
    // hev-socks5-tunnel (C) собирается ndk-build вместе с приложением.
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
                ?: "0.4.4"
        }
        ndk {
            abiFilters += listOf("arm64-v8a")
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
            jniLibs.srcDirs("src/main/jniLibs", "src/main/tglibs")
            assets.srcDir(rootProject.file("../strategies"))
        }
    }

    packaging {
        jniLibs.useLegacyPackaging = true
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/cpp/Android.mk")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation("com.google.zxing:core:3.5.3")
    // Tor и pluggable transports (как в Orbot, GPL-3.0).
    implementation("info.guardianproject:tor-android:0.4.8.16")
    implementation("net.java.dev.jna:jna:5.14.0@aar")
    implementation("com.netzarchitekten:IPtProxy:5.10.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
