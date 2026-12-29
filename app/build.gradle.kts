import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Upload key for Google Play. See README. Never commit keystore.properties or the key itself.
val signing = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use(::load) }
}

/** The name of the app: under its icon, on its screens and in the watermark. This is the only place to change it. */
val appName = "Himanade"

android {
    namespace = "com.manello.piano"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.himanade.piano"
        minSdk = 26
        targetSdk = 36
        // Goes up by one with every upload to Google Play.
        versionCode = 9
        versionName = "1.0"
        resValue("string", "app_name", appName)
        buildConfigField("String", "APP_NAME", "\"${appName}\"")
        buildConfigField("boolean", "TRIAL", "false")
        buildConfigField("boolean", "TESTER", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (signing != null) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            buildConfigField("boolean", "TRIAL", "true")
            // "-Ptester" shows the version for testers in the screen tests.
            if (project.hasProperty("tester")) buildConfigField("boolean", "TESTER", "true")
        }
        // For the test tracks of Google Play: a large watermark behind the notes, and nothing to buy.
        create("beta") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "TESTER", "true")
        }
        // To try on a phone: as fast as the one on Google Play, which a debug build is not, and nothing has to be bought.
        create("trial") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            buildConfigField("boolean", "TRIAL", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    // "-Ptrial" runs the tests on a phone with the trial build.
    if (project.hasProperty("trial")) testBuildType = "trial"

    testOptions { unitTests.isIncludeAndroidResources = true }

    androidResources { noCompress += "mp3" }
}

// Google Play takes every number once, and the real app has to replace the one for testers.
androidComponents {
    onVariants(selector().withBuildType("release")) { v -> v.outputs.forEach { it.versionCode.set(it.versionCode.get() + 1) } }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.billing)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
    if (project.hasProperty("trial")) "trialImplementation"(libs.compose.ui.test.manifest)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.androidx.test.runner)
}
