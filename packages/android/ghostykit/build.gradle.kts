import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    `maven-publish`
}

// La versión: la etiqueta que pide JitPack (`-Pversion` o VERSION); si no, la del paquete de npm, para que vayan juntos.
val npm = providers.fileContents(rootProject.layout.projectDirectory.file("../ghostykit/package.json")).asText
    .map { Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(it)!!.groupValues[1] }
group = "com.github.blissito"
version = (findProperty("version") as String?)?.takeUnless { it == "unspecified" } ?: System.getenv("VERSION") ?: npm.get()

android {
    namespace = "studio.ghosty.kit"
    compileSdk = 37
    defaultConfig { minSdk = 24; consumerProguardFiles("consumer-rules.pro") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
    kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(platform("androidx.compose:compose-bom:2026.09.00"))
    api("androidx.compose.ui:ui")
    api("androidx.compose.foundation:foundation")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.24.0")
    testImplementation("junit:junit:4.13.2")
    // org.json de verdad: el de android.jar es de mentiras en las pruebas
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "ghostykit"
            afterEvaluate { from(components["release"]) }
            pom {
                name = "ghostykit"
                description = "AG-UI chat engine, paced Markdown and calendar gestures for Jetpack Compose."
                url = "https://github.com/blissito/ghostykit"
            }
        }
    }
}
