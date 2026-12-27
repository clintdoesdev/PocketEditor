import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/** The one place the version lives. tools/release.sh reads it too. */
val version = (findProperty("release") as String?) ?: "1.0.0"
val repo = "https://github.com/clintdoesdev/PocketEditor"

/** Signing details live outside the repository. local.properties holds only the path to them. */
val signingFile: File? = rootProject.file("local.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) }.getProperty("signing") }?.let(::File)?.takeIf { it.exists() }
val signing: Properties? = signingFile?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.clintdoes.pocketeditor"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.clintdoes.pocketeditor"
        minSdk = 29
        targetSdk = 36
        versionName = version
        versionCode = version.split('.').let { (a, b, c) -> a.toInt() * 10000 + b.toInt() * 100 + c.toInt() }
        buildConfigField("String", "FEED", "\"${findProperty("feed") ?: "$repo/releases/latest/download/update.json"}\"")
        buildConfigField("String", "LATEST", "\"${findProperty("latest") ?: "https://api.github.com/repos/${repo.removePrefix("https://github.com/")}/releases/latest"}\"")
        buildConfigField("String", "DOWNLOADS", "\"${findProperty("downloads") ?: "$repo/releases/"}\"")
        buildConfigField("String", "REPO", "\"$repo\"")
        manifestPlaceholders["cleartext"] = findProperty("feed") != null
    }
    signingConfigs {
        if (signing != null) create("release") {
            storeFile = signingFile!!.resolveSibling(signing.getProperty("storeFile")); storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias"); keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            ndk { abiFilters += (findProperty("abis") as String? ?: "arm64-v8a").split(',') }
        }
        debug { applicationIdSuffix = ".debug" }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += listOf("META-INF/**", "kotlin/**", "**.bin", "DebugProbesKt.bin") }
    androidResources { noCompress += "onnx" }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}
