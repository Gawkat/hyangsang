@file:OptIn(ExperimentalTime::class)

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.aboutlibraries.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.kettu.hyangsang"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.kettu.hyangsang"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // generateLocaleConfig is still @Incubating in AGP, but it is the supported way to do this
    @Suppress("UnstableApiUsage")
    androidResources {
        generateLocaleConfig = true
    }

    // The release key is configured in keystore.properties, which isn't committed. Without it,
    // release builds are left unsigned.
    val keystoreProperties = rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

    signingConfigs {
        if (keystoreProperties != null) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            val currentTime = Clock.System.now().toString()
            buildConfigField("String", "BUILD_TIME", "\"${currentTime}\"")
        }
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "BUILD_TIME", "\"2007-12-03T10:15:30.00Z\"")
        }
    }
    bundle {
        // The app language can be changed in the app, so every install needs every language
        language {
            enableSplit = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets {
        // Exported Room schemas are needed by MigrationTestHelper
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }

    testOptions {
        unitTests.all { test ->
            // -PlexContext=<counts file> runs LookupEvaluationTest with other counts for the analyzer
            providers.gradleProperty("lexContext").orNull?.let { test.systemProperty("lex.context", it) }
        }
    }

    lint {
        // Also checks parser and analyzer
        checkDependencies = true
        // Issues from before lint ran in CI. Only new ones fail the build.
        baseline = file("lint-baseline.xml")
        // These look up the latest versions online, so the same code would start failing as
        // libraries are released
        disable += setOf("GradleDependency", "NewerVersionAvailable")
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

aboutLibraries {
    collect {
        // Licenses of what doesn't come from Maven, such as ONNX Runtime
        configPath = file("config")
    }
}

/**
 * Downloads [url] to [output] unless it's already there, and fails unless the file has the SHA-256
 * hash [sha256].
 */
abstract class DownloadVerified : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val output: RegularFileProperty

    @TaskAction
    fun download() {
        val target = output.get().asFile
        if (target.isFile && hash(target) == sha256.get()) return
        target.parentFile.mkdirs()
        val partial = File(target.path + ".part")
        URI(url.get()).toURL().openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
        val actual = hash(partial)
        if (actual != sha256.get()) {
            partial.delete()
            throw GradleException("${url.get()} has SHA-256 $actual, not ${sha256.get()}")
        }
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

// ONNX Runtime for reading aloud with Supertonic: a minimal build with only the operators the
// model uses, from this repository's releases (see tools/supertonic). It's downloaded once into
// Gradle's home, so a clean build doesn't fetch it again. -PonnxruntimeAar=<path> builds with
// another AAR instead.
val onnxruntimeRelease = "supertonic-2"
val onnxruntimeFile = "onnxruntime-android-minimal-1.32.0-2.aar"
val onnxruntimeSha256 = "a151c764fde91545d4f2ff8c048ce7ac3952d9ed183bbe8f7cdb3c6412b1bbb0"
val downloadOnnxRuntime = tasks.register<DownloadVerified>("downloadOnnxRuntime") {
    url = "https://github.com/Gawkat/hyangsang/releases/download/$onnxruntimeRelease/$onnxruntimeFile"
    sha256 = onnxruntimeSha256
    output = File(gradle.gradleUserHomeDir, "caches/hyangsang/$onnxruntimeSha256/$onnxruntimeFile")
}
val onnxruntime: Any = providers.gradleProperty("onnxruntimeAar").orNull?.let(::file) ?: downloadOnnxRuntime

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    // Reads the bundled dictionary in LookupEvaluationTest
    testImplementation(libs.sqlite.jdbc)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Retrofit
    implementation(libs.retrofit)
    implementation(libs.logging.interceptor)

    //Jsoup
    implementation(libs.jsoup)

    // Parser
    implementation(project(":parser"))

    // Dictionary-driven analyzer for word lookups
    implementation(project(":analyzer"))

    // For OSS licensing
    implementation(libs.aboutlibraries.compose.m3)

    // Runs Supertonic
    implementation(files(onnxruntime))
}
