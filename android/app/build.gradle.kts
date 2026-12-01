plugins { id("com.android.application") }

// Public client configuration only. Never put a Supabase secret/service-role key here.
val supabaseUrl = providers.gradleProperty("SUPABASE_URL")
    .orElse(providers.environmentVariable("SUPABASE_URL"))
    .orElse("https://ohuoklfmbxhsqngjkxdn.supabase.co").get()
val supabaseAnonKey = providers.gradleProperty("SUPABASE_ANON_KEY")
    .orElse(providers.environmentVariable("SUPABASE_ANON_KEY"))
    .orElse("sb_publishable_Oh3eEoPgCRcVKN7PE0IqPA_RJxkkiOp").get()
val mediaGatewayUrl = providers.gradleProperty("MEDIA_GATEWAY_URL")
    .orElse(providers.environmentVariable("MEDIA_GATEWAY_URL"))
    .orElse("https://riwaq-media-gateway.osaid-siam12.workers.dev").get()

android {
    namespace = "com.riwaq.vod"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.riwaq.vod"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "0.2.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
        buildConfigField("String", "MEDIA_GATEWAY_URL", "\"$mediaGatewayUrl\"")
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

configurations.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
}

dependencies {
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // VideoLAN LibVLC native playback engine.
    implementation("org.videolan.android:libvlc-all:3.6.5") {
        // Avoid duplicate classes from legacy split Kotlin stdlib dependencies.
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
    }
}
