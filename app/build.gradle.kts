plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.simtv.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.simtv.app"
        minSdk = 23
        targetSdk = 34
        versionCode = 2
        versionName = "1.1.0"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("tv") {
            dimension = "edition"
            resValue("string", "app_name", "模拟电视 TV")
            buildConfigField("boolean", "EDITION_PHONE", "false")
        }
        create("phone") {
            dimension = "edition"
            applicationIdSuffix = ".phone"
            resValue("string", "app_name", "模拟电视 手机版")
            buildConfigField("boolean", "EDITION_PHONE", "true")
        }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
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

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

// 将两个版本的正式包复制到项目根目录 apk/ 下，分别命名为 SimTV-TV / SimTV-android
val exportReleaseApks by tasks.registering(Copy::class) {
    dependsOn("assembleTvRelease", "assemblePhoneRelease")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(layout.buildDirectory.file("outputs/apk/tv/release/app-tv-release.apk")) {
        rename { "SimTV-TV-v1.1.0.apk" }
    }
    from(layout.buildDirectory.file("outputs/apk/phone/release/app-phone-release.apk")) {
        rename { "SimTV-android-v1.1.0.apk" }
    }
    into(rootProject.layout.projectDirectory.dir("apk"))
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")

    testImplementation("junit:junit:4.13.2")
}
