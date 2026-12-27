import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 帳務規則與計算，不依賴 Android：改這裡只需編譯並測試這個模組
plugins {
    `java-library`
    `java-test-fixtures`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    id("investlife.affected-tests")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        // 只能使用 Android 也有的 Java 17 API
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

affectedTests {
    fullTestTask = "test"
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.javax.inject)
    implementation(libs.kotlinx.serialization.json)
    // 只用 @Immutable 標註，讓 Compose 畫面知道這些資料不會變動
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.runtime.annotation)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
