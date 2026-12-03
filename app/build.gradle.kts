plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
}

android {
    namespace = "io.github.igrigat.karooeclips"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.igrigat.karooeclips"
        minSdk = 23
        targetSdk = 34
        versionCode = 3
        versionName = "0.1.2"
    }

    // Release-Signierung: Schlüssel und Passwörter kommen aus der lokalen gradle.properties
    // (eclips.storeFile/storePassword/keyAlias/keyPassword), nie aus dem Repo.
    val releaseStoreFile = providers.gradleProperty("eclips.storeFile").orNull
    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = providers.gradleProperty("eclips.storePassword").get()
                keyAlias = providers.gradleProperty("eclips.keyAlias").get()
                keyPassword = providers.gradleProperty("eclips.keyPassword").get()
            }
        }
    }

    buildTypes {
        release {
            if (releaseStoreFile != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.hammerhead.karoo.ext)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
