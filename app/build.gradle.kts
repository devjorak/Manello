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

/** An app of the same code under another name. The [name] is under its icon, on its screens and in the watermark. */
class Brand(val name: String, val id: String, val line: String, val about: String = "")

/** Pick one with "-Pbrand=himanade". Each has its icon in src/<brand>/res. This is the only place to change a name. */
val brands = mapOf(
    "manello" to Brand("Manello", "com.manello.piano", "See the best finger for every note."),
    "himanade" to Brand(
        "Himanade", "com.himanade.piano", "Himig, mano, kanade. Hands that play a melody.",
        "Himanade is made of three words: himig, Filipino for melody. Mano, Italian for hand. Kanade, from the Japanese word for playing music. " +
            "Together: hands that play a melody. Its icon joins them too, with the eight rays of the Philippine sun, an H as in old Rome, and a wave as from a Japanese brush.",
    ),
)
val brandName = (findProperty("brand") ?: "manello").toString()
val brand = brands.getValue(brandName)

android {
    namespace = "com.manello.piano"
    compileSdk = 36

    defaultConfig {
        applicationId = brand.id
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.6"
        resValue("string", "app_name", brand.name)
        buildConfigField("String", "APP_NAME", "\"${brand.name}\"")
        buildConfigField("String", "LINE", "\"${brand.line}\"")
        buildConfigField("String", "ABOUT", "\"${brand.about}\"")
        buildConfigField("boolean", "TRIAL", "false")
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
        debug { buildConfigField("boolean", "TRIAL", "true") }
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

    sourceSets["main"].res.srcDir("src/$brandName/res")

    testOptions { unitTests.isIncludeAndroidResources = true }

    androidResources { noCompress += "mp3" }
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
