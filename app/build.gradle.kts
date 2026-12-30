plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.github.mohammed_mahmoudzadeh.meow.vpn"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.github.mohammed_mahmoudzadeh.meow.vpn"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        val store = providers.gradleProperty("MEOW_STORE_FILE").orNull
        if (store != null) create("release") {
            storeFile = file(store)
            storePassword = providers.gradleProperty("MEOW_PASSWORD").get()
            keyAlias = "meow"
            keyPassword = storePassword
        }
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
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

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation(files("libs/libXray.aar"))
    implementation(files("libs/hev-socks5-tunnel.aar"))
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}

// The plain-text default configs must never end up in the APK; only default_configs.txt.enc ships.
val guardPlainDefaultConfigs = tasks.register("guardPlainDefaultConfigs") {
    val plain = layout.projectDirectory.file("src/main/assets/default_configs.txt")
    doFirst {
        if (plain.asFile.exists()) {
            throw GradleException(
                "app/src/main/assets/default_configs.txt would be packaged into the APK. " +
                    "Move it to tools/private/ and encrypt it with tools/configs/meow_crypt.py."
            )
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(guardPlainDefaultConfigs) }

// The geo databases are not in git; see tools/geo/download_geo.sh.
val checkGeoAssets = tasks.register("checkGeoAssets") {
    val files = listOf("geoip.dat", "geosite.dat").map { layout.projectDirectory.file("src/main/assets/geo/$it").asFile }
    doFirst {
        val missing = files.filterNot { it.isFile && it.length() > 0 }
        if (missing.isNotEmpty()) {
            throw GradleException("Missing ${missing.joinToString { it.name }}. Run: bash tools/geo/download_geo.sh")
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(checkGeoAssets) }
