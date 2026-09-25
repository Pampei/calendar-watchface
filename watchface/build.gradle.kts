plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "ru.pampei.calendarface"
    compileSdk = 34

    defaultConfig {
        applicationId = "ru.pampei.calendarface"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}
