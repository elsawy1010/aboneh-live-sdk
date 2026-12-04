plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

android {
    namespace = "com.aboneh.live"
    compileSdk = 34
    defaultConfig { minSdk = 24; consumerProguardFiles("consumer-rules.pro") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    // WebRTC engine. The SDK hides it: the host app only uses com.aboneh.live.*
    api("io.livekit:livekit-android:2.31.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.core:core-ktx:1.13.1")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.aboneh"
            artifactId = "live"
            version = "0.1.0"
            afterEvaluate { from(components["release"]) }
        }
    }
}
