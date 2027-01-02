plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 正式发布签名：仅从环境变量读取，不硬编码密码或 keystore 路径
val releaseSigningKeys = listOf(
    "ANDROID_KEYSTORE_PATH",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD"
)
val releaseSigningEnv = releaseSigningKeys.associateWith { key ->
    System.getenv(key)?.takeIf { it.isNotBlank() }
}
val releaseKeystoreFile = releaseSigningEnv["ANDROID_KEYSTORE_PATH"]?.let { file(it) }
val hasReleaseSigning = releaseKeystoreFile != null && releaseKeystoreFile.isFile &&
    releaseSigningEnv.values.all { it != null }

if (releaseSigningEnv.values.any { it != null } && !hasReleaseSigning) {
    throw GradleException(
        "Release signing configuration is incomplete: set all of " +
            releaseSigningKeys.joinToString() +
            " and ensure ANDROID_KEYSTORE_PATH points to an existing keystore file."
    )
}
if (!hasReleaseSigning) {
    logger.warn("Release signing env vars are not set; assembleRelease will produce an unsigned APK.")
}

android {
    namespace = "com.julao.smanga"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.julao.smanga"
        minSdk = 24
        targetSdk = 35
        versionCode = 10208
        versionName = "1.2.8"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseSigningEnv["ANDROID_KEYSTORE_PASSWORD"]
                keyAlias = releaseSigningEnv["ANDROID_KEY_ALIAS"]
                keyPassword = releaseSigningEnv["ANDROID_KEY_PASSWORD"]
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // 发布包保持未混淆，避免 WebView JS 桥接与反射被裁剪；如需开启请复核 proguard-rules.pro
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("com.google.android.material:material:1.12.0")
}
