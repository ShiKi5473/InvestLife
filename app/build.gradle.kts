import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.room)
    id("investlife.affected-tests")
}

// 發佈新版時只需修改這裡，並推送同名標籤（例如 v1.1.0）；次版號與修訂號須小於 100
val appVersionName = "1.4.1"
val appVersionCode = appVersionName.split(".").map(String::toInt)
    .let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }

android {
    namespace = "tw.com.investlife"
    compileSdk = 36

    defaultConfig {
        applicationId = "tw.com.investlife"
        minSdk = 36
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val localProps = Properties().apply {
            val propsFile = rootProject.file("local.properties")
            if (propsFile.exists()) {
                propsFile.inputStream().use(::load)
            }
        }
        // 資料包由公開的 InvestLife-data 每日發布；local.properties 只用於改指向其他測試來源
        val rawBundleUrl = localProps.getProperty("investlife.dataBundleBaseUrl", "")
            .ifBlank { "https://github.com/ShiKi5473/InvestLife-data/releases/download/data-latest" }
            .trim()
            .trimEnd('/')
        val escapedBundleUrl = rawBundleUrl
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "DATA_BUNDLE_BASE_URL", "\"$escapedBundleUrl\"")
        buildConfigField("String", "UPDATE_REPOSITORY", "\"ShiKi5473/InvestLife\"")
    }

    signingConfigs {
        // 發佈金鑰只從環境變數讀取，不放進版本庫；未設定時 release 不簽章
        val keystorePath = System.getenv("INVESTLIFE_KEYSTORE_FILE")
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("INVESTLIFE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("INVESTLIFE_KEY_ALIAS")
                keyPassword = System.getenv("INVESTLIFE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            // minSdk 36 的手機都是 arm64；不包模擬器用的程式庫可大幅縮小下載大小
            ndk {
                abiFilters += "arm64-v8a"
            }
            isMinifyEnabled = true
            isShrinkResources = true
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        // Robolectric 需要資源與 assets，MigrationTest 從 assets 讀取各版本的資料庫結構
        unitTests.isIncludeAndroidResources = true
    }

    sourceSets {
        getByName("debug").assets.directories.add("$projectDir/schemas")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

affectedTests {
    fullTestTask = "testDebugUnitTest"
    // 掃描原始碼的測試（TaipeiTodayTest）
    watch("src/main/java", "src/main/java", "../domain/src/main/java")
    watch("androidx/room/testing/MigrationTestHelper", "schemas")
    // 以 Robolectric 執行的測試會讀取真正的資源
    watch(
        "androidx/test/ext/junit/runners/AndroidJUnit4",
        "src/main/res", "src/main/AndroidManifest.xml", "src/main/assets", "src/debug", "build.gradle.kts",
    )
    // SnapshotParityTest 可用自己手機的備份對帳
    watch("INVESTLIFE_BACKUP_JSON", listOfNotNull(providers.environmentVariable("INVESTLIFE_BACKUP_JSON").orNull))
}

dependencies {
    implementation(project(":domain"))

    // Core & Lifecycle
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Compose (Material 3 + Edge-to-Edge)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.compose.material.icons.extended)

    // Navigation Compose
    implementation(libs.navigation.compose)

    // Hilt + WorkManager + Biometric
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.biometric)

    // Room (SQLite)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // DataStore (Preferences)
    implementation(libs.datastore.preferences)

    // Ktor Client & kotlinx.serialization
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.client.logging)
    implementation(libs.kotlinx.serialization.json)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // Vico Charts
    implementation(libs.vico.core)
    implementation(libs.vico.compose)
    implementation(libs.vico.compose.m3)

    // On-Device AI (LiteRT-LM) & Bundled Chinese OCR (ML Kit)
    implementation(libs.litertlm.android)
    implementation(libs.mlkit.text.recognition.chinese)

    // Testing
    testImplementation(testFixtures(project(":domain")))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.room.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core) {
        exclude(group = "org.hamcrest", module = "hamcrest-library")
    }
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
