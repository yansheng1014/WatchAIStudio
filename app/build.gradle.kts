import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.yansheng.watchaistudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yansheng.watchaistudio"
        minSdk = 30
        targetSdk = 34
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "1.0.0"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = false
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("WATCHAISTUDIO_KEYSTORE")
            if (!keystorePath.isNullOrBlank() && File(keystorePath).exists()) {
                storeFile = File(keystorePath)
                storeType = "PKCS12"
                storePassword = System.getenv("WATCHAISTUDIO_STORE_PASS") ?: "watchaistudio"
                keyAlias = System.getenv("WATCHAISTUDIO_KEY_ALIAS") ?: "yansheng"
                keyPassword = System.getenv("WATCHAISTUDIO_KEY_PASS") ?: "watchaistudio"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val releaseSign = signingConfigs.getByName("release")
            signingConfig = if (releaseSign.storeFile != null) releaseSign else signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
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
        jniLibs {
            // 必须开启：确保 libaistudio2api.so 被解压到 nativeLibraryDir 并具备可执行权限
            useLegacyPackaging = true
            // 跳过 AGP 二次 strip：Go 已静态编译并 strip，避免 32 位工具链处理 64 位静态 ELF 报错
            keepDebugSymbols += "**/libaistudio2api.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "DebugProbesKt.bin"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)

    // Wear OS Compose Material 3 原生组件（与 WatchMeta 对齐）
    implementation("androidx.wear.compose:compose-foundation:1.5.3")
    implementation("androidx.wear.compose:compose-material3:1.5.3")
    implementation("androidx.wear.compose:compose-navigation:1.5.3")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    // Wear OS Ongoing Activity（表盘底部持续运行图标）
    implementation("androidx.wear:wear-ongoing:1.0.0")

    // Wear OS Tile 磁贴
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.wear.protolayout:protolayout-material:1.2.1")
    implementation("androidx.wear.protolayout:protolayout-expression:1.2.1")
    implementation("com.google.guava:guava:33.3.1-android")

    // 协程与序列化
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // 局域网安全账户导入服务与二维码（本机 API 探测使用原生 HttpURLConnection 严控 APK 体积）
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")
}
