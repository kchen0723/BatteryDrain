plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.lab.batterydrain"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lab.batterydrain"
        minSdk = 26
        targetSdk = 28 // 内部工具：较低的目标版本对后台运行的限制更少
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        // 实验室内部工具，不上架应用商店
        disable += listOf("BatteryLife", "ExpiredTargetSdkVersion")
    }
}
