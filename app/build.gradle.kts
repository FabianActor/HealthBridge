plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.fabian.healthbridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fabian.healthbridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "IS_DEV", "false")
        }
        create("dev") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildConfigField("boolean", "IS_DEV", "true")
        }
        release {
            isMinifyEnabled = false
            buildConfigField("boolean", "IS_DEV", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // 版本按 compileSdk 36 的上限挑选：core 1.19+ 要求 compileSdk 37，不升 AGP 就不能用
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // Health Connect 的读取接口是 suspend 函数，CoroutineWorker 也要它；work-runtime-ktx 已传递引入，这里显式钉版本
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // 仅用于 JVM 单元测试（CSV 拼装这类纯逻辑），不会打进 APK；8.4 白名单外的最小补充
    testImplementation("junit:junit:4.13.2")
}

/**
 * 中文路径下 Gradle 自带的 testDebugUnitTest 会 ClassNotFoundException（测试 worker 起不来），
 * 这里直接用 java 跑同一批测试类，作为本机的验证入口：.\gradlew.bat :app:verifyCsv
 */
tasks.register<JavaExec>("verifyCsv") {
    group = "verification"
    description = "用 JUnitCore 直接跑纯逻辑单测（绕过中文路径下坏掉的测试 worker）"
    dependsOn("compileDebugUnitTestKotlin", "compileDebugKotlin")
    classpath = files(
        layout.buildDirectory.dir("tmp/kotlin-classes/debugUnitTest"),
        layout.buildDirectory.dir("tmp/kotlin-classes/debug"),
        configurations.getByName("debugUnitTestRuntimeClasspath"),
    )
    mainClass.set("org.junit.runner.JUnitCore")
    args("com.fabian.healthbridge.CsvWriterTest", "com.fabian.healthbridge.LatestJsonTest")
}
