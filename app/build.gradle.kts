plugins { id("com.android.application") }

android {
    namespace = "jp.local.timeguard"
    compileSdk = 37
    defaultConfig {
        applicationId = "jp.local.timeguard"
        minSdk = 30
        targetSdk = 36
        versionCode = 8
        versionName = "1.7"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies { testImplementation("junit:junit:4.13.2") }
