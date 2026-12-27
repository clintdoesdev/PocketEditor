plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    // The desktop build of ONNX Runtime has the same classes as the Android one, so :app brings its own copy.
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.32.0")
}

tasks.test {
    // The speech tests need the real models. They are skipped when this folder is not given.
    systemProperty("models", providers.gradleProperty("models").getOrElse(""))
    maxHeapSize = "2g"
}
