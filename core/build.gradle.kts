plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(libs.junit)
}

tasks.register<JavaExec>("plans") {
    description = "Works out the fingering of the songs that come with the app. Run it after a change to the songs or the fingering."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.manello.core.MakePlansKt")
    args(rootProject.file("app/src/main/assets/songs"))
}
