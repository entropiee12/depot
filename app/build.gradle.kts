// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "org.depot.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.depot.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha01"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Supported native ABIs for the Depot ecosystem.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // Distribution flavors:
    // - "apk": self-contained depot.apk bundling libdepot and libdepot_jni.so per ABI.
    // - "dpk": depot.dpk declaring libdepot as a versioned runtime dependency (does not bundle it).
    flavorDimensions += "distribution"
    productFlavors {
        create("apk") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION_MODE", "\"depot.apk\"")
            buildConfigField("boolean", "BUNDLES_LIBDEPOT", "true")
        }
        create("dpk") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION_MODE", "\"depot.dpk\"")
            buildConfigField("boolean", "BUNDLES_LIBDEPOT", "false")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
