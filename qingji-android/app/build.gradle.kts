plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "cn.jkp.qingji"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "cn.jkp.qingji"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")
    // R2 契约测试直接读取协议文档，防止文档示例与 Kotlin 模型各自漂移；只进测试 APK。
    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/../../docs/需求分析")
    // R8 复跑 R1 语料时读取同一份 60 例输入；只进测试 APK。
    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/../../tools/r1")

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = false
    }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.room.runtime)
    implementation(libs.datastore.preferences)
    ksp(libs.room.compiler)
    kspAndroidTest(libs.room.compiler)
    debugImplementation(libs.androidx.compose.ui.tooling)
    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit)
    // JVM 测试没有 Android 平台的 JSON 实现。
    testImplementation(libs.json.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.room.testing)
    // API 37 removed the reflection entry point used by Compose's older transitive Espresso.
    androidTestImplementation(libs.androidx.test.espresso.core)
}
