import java.util.Properties

val kitnaLocalSettings = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}
android {
    namespace = "app.kitna"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.kitna"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        versionName = "0.8.6"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // A local copy of the existing signing key lets updates replace the installed
    // APK without uninstalling it. The private keystore is never part of Git.
    val localSettings = kitnaLocalSettings
    defaultConfig {
        buildConfigField("String", "SUPABASE_URL", "\"${localSettings.getProperty("kitna.supabaseUrl", "")}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${localSettings.getProperty("kitna.supabasePublishableKey", "")}\"")
        val inviteHost = localSettings.getProperty("kitna.inviteHost", "mt-studio-dev.github.io").trim().lowercase()
        require(inviteHost.isEmpty() || inviteHost.matches(Regex("[a-z0-9]+(?:[a-z0-9.-]*[a-z0-9])?\\.[a-z]{2,}"))) { "kitna.inviteHost must be an HTTPS hostname." }
        buildConfigField("String", "INVITE_HOST", "\"$inviteHost\"")
        manifestPlaceholders["kitnaInviteHost"] = inviteHost.ifEmpty { "kitna-links.invalid" }
    }
    localSettings.getProperty("kitna.signingStore")?.let { keyPath ->
        signingConfigs.getByName("debug") {
            storeFile = file(keyPath)
            storePassword = localSettings.getProperty("kitna.signingStorePassword", "android")
            keyAlias = localSettings.getProperty("kitna.signingKeyAlias", "androiddebugkey")
            keyPassword = localSettings.getProperty("kitna.signingKeyPassword", "android")
        }
        signingConfigs.create("existingUpdates") {
            storeFile = file(keyPath)
            storePassword = localSettings.getProperty("kitna.signingStorePassword", "android")
            keyAlias = localSettings.getProperty("kitna.signingKeyAlias", "androiddebugkey")
            keyPassword = localSettings.getProperty("kitna.signingKeyPassword", "android")
        }
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            isJniDebuggable = false
            // Direct APK distribution keeps the established update certificate.
            // Play distribution requires its own deliberate signing setup.
            signingConfig = signingConfigs.findByName("existingUpdates")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED"
            )
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        }
    }
}
val validateKitnaRelease by tasks.registering {
    doLast {
        val keyPath = kitnaLocalSettings.getProperty("kitna.signingStore")?.trim().orEmpty()
        check(keyPath.isNotEmpty() && file(keyPath).isFile) {
            "Release signing requires the existing Kitna update keystore in ignored local.properties. Do not generate a replacement key."
        }
        check(kitnaLocalSettings.getProperty("kitna.supabaseUrl", "").startsWith("https://") &&
            kitnaLocalSettings.getProperty("kitna.supabasePublishableKey", "").isNotBlank()) {
            "Configure Kitna's public Supabase URL and publishable key before building the release."
        }
    }
}
tasks.configureEach {
    if (name == "preReleaseBuild") dependsOn(validateKitnaRelease)
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
