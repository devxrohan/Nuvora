plugins { id("com.android.library") }

android {
    namespace = "dev.devxrohan.cs3engine.android"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("android/consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main").apply {
        manifest.srcFile("android/src/main/AndroidManifest.xml")
        kotlin.srcDirs(
            "android/src/main/kotlin",
            "engine/engine-core/src/main/kotlin",
            "engine/app-shims/src/main/kotlin",
            "engine/ui-core/src/main/kotlin",
        )
    }
}

kotlin {
    compilerOptions {
        optIn.addAll("com.lagradost.cloudstream3.InternalAPI", "com.lagradost.cloudstream3.Prerelease")
    }
}

dependencies {
    implementation("com.lagradost.api:library:1.0.1")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("com.github.Blatzar:NiceHttp:0.4.18")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.3")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.google.code.gson:gson:2.13.2")
    api("androidx.appcompat:appcompat:1.7.1")
    api("androidx.preference:preference-ktx:1.2.1")
    api("com.google.android.material:material:1.14.0")
    api("androidx.recyclerview:recyclerview:1.4.0")
}
