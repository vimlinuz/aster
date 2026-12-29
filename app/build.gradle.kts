import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.net.URI
import java.security.MessageDigest
import javax.imageio.ImageIO

plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
    id("com.google.devtools.ksp") version "2.3.16"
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

// Launchers cannot run the Compose lighting filter. Render the same glass
// artwork into the 108dp adaptive foreground at xxxhdpi during the build.
val iconResources = layout.buildDirectory.dir("generated/launcher/res")
val renderNightIcon =
    tasks.register("renderNightIcon") {
        val source = layout.projectDirectory.file("src/main/res/drawable-xxxhdpi/home_glass.jpg")
        val output = iconResources.map { it.file("drawable-xxxhdpi/aster_night_glass.png") }
        inputs.file(source)
        outputs.file(output)
        doLast {
            val image = ImageIO.read(source.asFile)
            val size = 432
            val height = size * image.height / image.width
            val layer = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val canvas = layer.createGraphics()
            canvas.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BICUBIC,
            )
            canvas.drawImage(image, 0, (size - height) / 2, size, height, null)
            canvas.dispose()
            for (y in 0 until size) for (x in 0 until size) {
                val pixel = layer.getRGB(x, y)
                if (pixel ushr 24 == 0) continue
                val sum = (pixel shr 16 and 255) + (pixel shr 8 and 255) + (pixel and 255)
                val distance = Math.hypot(x - size / 2.0, y - size / 2.0) / size
                val fade = ((.284 - distance) / .012).coerceIn(0.0, 1.0)
                val alpha = ((1296 - 1.8 * sum).coerceIn(0.0, 255.0) * fade).toInt()
                layer.setRGB(x, y, if (alpha < 12) 0 else (alpha shl 24) or (pixel and 0xffffff))
            }
            val file = output.get().asFile
            file.parentFile.mkdirs()
            check(ImageIO.write(layer, "png", file))
        }
    }

tasks.named("preBuild") { dependsOn(bundleEngine, renderNightIcon) }

android {
    sourceSets["main"].res.directories.add(engineResources.get().asFile.path)
    sourceSets["main"].res.directories.add(iconResources.get().asFile.path)
    namespace = "dev.aster"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    splits {
        abi {
            isEnable = true
            reset()
            // Aster distributes only the ARM64 phone build.
            //noinspection ChromeOsAbiSupport
            include("arm64-v8a")
            isUniversalApk = false
        }
    }
    defaultConfig {
        applicationId = "dev.aster"
        minSdk = 29
        targetSdk = 37
        versionCode = 4
        buildConfigField("String", "ENGINE_SHA256", "\"$ytDlpSha256\"")
        versionName = "0.4.0"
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
val robolectricSdk = configurations.create("robolectricSdk")
val prepareRobolectricSdk =
    tasks.register<Sync>("prepareRobolectricSdk") {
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
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-paging:2.8.5")
    implementation("androidx.paging:paging-compose:3.5.3")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    wrapperAar("io.github.junkfood02.youtubedl-android:library:$wrapperVersion")
    implementation(files(trimPython))
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$wrapperVersion")
    // Local AARs lose Maven metadata. FFmpeg supplies the shared dependencies.
    runtimeOnly("com.fasterxml.jackson.core:jackson-databind:2.23.1")
    runtimeOnly("com.fasterxml.jackson.core:jackson-annotations:2.23")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("junit:junit:4.13.2")
}
