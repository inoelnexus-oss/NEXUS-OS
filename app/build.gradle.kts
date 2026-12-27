plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "me.champdev.weblock"
    compileSdk = 34

    defaultConfig {
        applicationId = "me.champdev.weblock"
        minSdk = 26
        targetSdk = 34
        versionCode = 22102
        versionName = "1.0.0"

        ndk {
            val nexusAbi = (project.findProperty("nexusAbi") as? String)?.trim().orEmpty()
            if (nexusAbi.isNotEmpty()) {
                abiFilters += nexusAbi.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            } else {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            }
        }
    }

    splits {
        abi {
            isEnable = false
        }
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("src/main/AndroidManifest.xml")
            java.setSrcDirs(listOf("../android-2.21.0/src"))
            res.setSrcDirs(listOf("../android-2.21.0/res"))
            assets.setSrcDirs(listOf("../android-2.21.0/assets"))
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

configurations.configureEach {
    exclude(group = "androidx.concurrent", module = "concurrent-futures")
    exclude(group = "androidx.annotation", module = "annotation-experimental")
    exclude(group = "com.google.guava", module = "listenablefuture")
}

dependencies {
    implementation(fileTree(mapOf("dir" to "../android-2.21.0/libs", "include" to listOf("*.jar"))))
    implementation("org.libtorrent4j:libtorrent4j:2.0.6-26")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.0.6-26")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.0.6-26")
    implementation("org.libtorrent4j:libtorrent4j-android-x86:2.0.6-26")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:2.0.6-26")
    implementation("com.google.zxing:core:3.5.3")
    // LibVLC removed to cut ~183 MB uncompressed; ExoPlayer/Media3 + libtorrent4j handle streaming,
    // while ExternalPlayers recommends VLC / Next Player (FFmpeg) / mpv / MX / Nova for rare codecs.
    // #1 On-Demand Modularization: FFmpeg codecs fetched dynamically per-ABI in OnDemandModules.
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    // ML Kit Translate (~62 MB) and unused ML Kit OCR (~38 MB) removed so the APK stays lightweight;
    // TextTranslator uses fast keyless online engines + optional GPU server, and Google Translate / Lens are offered in Módulos.

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.appwrite:sdk-for-android:8.1.0")

    // #2 Jetpack Compose + Material 3 + Type-safe Navigation
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
