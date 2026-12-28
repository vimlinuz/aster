import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("com.google.devtools.ksp") version "2.3.9"
}

// The Android wrapper's bundled extractor predates current YouTube formats.
val ytDlpVersion = "2026.12.12"
val ytDlpSha256 = "64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf"
val engineResources = layout.buildDirectory.dir("generated/engine/res")
val bundleEngine =
    tasks.register("bundleEngine") {
        inputs.property("version", ytDlpVersion)
        inputs.property("sha256", ytDlpSha256)
        outputs.dir(engineResources)
        val cache = gradle.gradleUserHomeDir.resolve("caches/aster/yt-dlp-$ytDlpVersion")
        val offline = gradle.startParameter.isOffline
        doLast {
            val url = "https://github.com/yt-dlp/yt-dlp/releases/download/$ytDlpVersion/yt-dlp"
            val bytes =
                if (cache.exists()) cache.readBytes()
                else {
                    check(!offline) { "Run Gradle online once to cache yt-dlp $ytDlpVersion" }
                    URI(url).toURL().openStream().use { it.readBytes() }
                }
            val hash =
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                    "%02x".format(it)
                }
            check(hash == ytDlpSha256) { "Invalid yt-dlp checksum for $ytDlpVersion" }
            if (!cache.exists()) {
                cache.parentFile.mkdirs()
                cache.writeBytes(bytes)
            }
            val output = engineResources.get().file("raw/ytdlp").asFile
            output.parentFile.mkdirs()
            output.writeBytes(bytes)
        }
    }

tasks.named("preBuild") { dependsOn(bundleEngine) }

android {
    sourceSets["main"].res.directories.add(engineResources.get().asFile.path)
    namespace = "dev.aster"
    compileSdk = 36
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }
    defaultConfig {
        applicationId = "dev.aster"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        buildConfigField("String", "ENGINE_SHA256", "\"$ytDlpSha256\"")
        versionName = "0.3.0"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("optimized") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    packaging.jniLibs.useLegacyPackaging = true
}

// Resolve the API 34 runtime through Gradle so test workers need no network access.
val robolectricSdk by configurations.creating
val prepareRobolectricSdk by
    tasks.registering(Sync::class) {
        from(robolectricSdk)
        into(layout.buildDirectory.dir("robolectric-sdk"))
    }

tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdk)
    systemProperty(
        "robolectric.dependency.dir",
        layout.buildDirectory.dir("robolectric-sdk").get().asFile,
    )
}

val wrapperVersion = "0.18.1"
val wrapperAar = configurations.create("wrapperAar") { isTransitive = false }
val trimmedWrapper = layout.buildDirectory.file("generated/wrapper/aster-wrapper.aar")
val trimPython =
    tasks.register<Exec>("trimPython") {
        val script = file("tools/trim_python.py")
        inputs.file(script)
        inputs.files(wrapperAar)
        outputs.file(trimmedWrapper)
        doFirst {
            commandLine("python3", script, wrapperAar.singleFile, trimmedWrapper.get().asFile)
        }
    }

dependencies {
    robolectricSdk("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7@jar")
    implementation(platform("androidx.compose:compose-bom:2026.05.00"))
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-paging:2.8.5")
    implementation("androidx.paging:paging-compose:3.4.2")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    wrapperAar("io.github.junkfood02.youtubedl-android:library:$wrapperVersion")
    implementation(files(trimPython))
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$wrapperVersion")
    // Local AARs lose Maven metadata. FFmpeg supplies the shared dependencies.
    runtimeOnly("com.fasterxml.jackson.core:jackson-databind:2.11.1")
    runtimeOnly("com.fasterxml.jackson.core:jackson-annotations:2.11.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("junit:junit:4.13.2")
}
