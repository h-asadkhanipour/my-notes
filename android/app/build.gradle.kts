plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The version comes from the Git tag, through -PversionName and -PversionCode
// (see RELEASING.md). A build without them is a development build.
val appVersionName: String = providers.gradleProperty("versionName").orElse("0.0.0-dev").get()
val appVersionCode: Int = providers.gradleProperty("versionCode").map { it.toInt() }.orElse(1).get()

android {
    namespace = "app.snotes"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.snotes"
        minSdk = 30
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        // Only present when the release workflow hands over the keystore through the
        // environment. The key itself is never stored in the repository.
        val keystore = System.getenv("SNOTES_KEYSTORE")
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("SNOTES_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SNOTES_KEY_ALIAS")
                keyPassword = System.getenv("SNOTES_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Development builds use the release key when the workflow provides it, so they
            // install over a release build and over each other without uninstalling.
            val debugSigning = signingConfigs.findByName("release")
            if (debugSigning != null) signingConfig = debugSigning
        }
        release {
            isMinifyEnabled = false
            val releaseSigning = signingConfigs.findByName("release")
            if (releaseSigning != null) signingConfig = releaseSigning
        }
    }

    // The release build is checked by the tests and by the signature check in the workflow.
    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

}

// No app dependencies on purpose: plain Android views, and the Rust library
// (built by cargo-ndk into src/main/jniLibs) does all the real work.
// JUnit is the only dependency, and only the unit tests use it (it never reaches the APK).
dependencies {
    testImplementation("junit:junit:4.13.2")
}
