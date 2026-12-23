plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.smarttrader.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.smarttrader.app"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        // Supabase public client configuration; CI properties can override these defaults.
        val configuredSupabaseUrl = (project.findProperty("SUPABASE_URL") as String?)
            ?.takeIf { it.isNotBlank() }
            ?: "https://dqlkxpizevxynsauipgq.supabase.co"
        val configuredSupabasePublicKey = (project.findProperty("SUPABASE_ANON_KEY") as String?)
            ?.takeIf { it.isNotBlank() }
            ?: "sb_publishable_Yq-vMOHQwQ-c54dnYB1zVg_agGkgFd_"
        buildConfigField("String", "SUPABASE_URL", "\"$configuredSupabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$configuredSupabasePublicKey\"")
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
