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
        versionCode = 22100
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
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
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
    implementation("org.videolan.android:libvlc-all:3.6.2")
    // #1 On-Demand Modularization: removed ~189 MB static AAR payloads (moved to OnDemandModules).
    // ROLLBACK #1 (evacuación): uncomment the next 2 lines to re-bundle yt-dlp + FFmpeg statically:
    // implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    // implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")

    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:translate:17.0.3")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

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
