plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.gnsic.eleventhsec"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.gnsic.eleventhsec"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Geliştirme anahtarı: güncellemeler üst üste kurulabilsin diye depoda durur.
        // Herkese açık olduğundan yalnızca kişisel kurulum içindir; mağaza sürümünde kullanılmamalı.
        getByName("debug") {
            storeFile = file("dev.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            // Cihaz testleri projeleri siler; telefondaki asıl uygulamanınkilere dokunamasınlar.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    lint {
        warningsAsErrors = true
        // Android sürümü, üzerinde denenerek bilerek yükseltilir; yenisi çıktı diye derleme bozulmasın.
        disable += listOf("OldTargetApi", "GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
