import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.stronger"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "app.stronger"
        minSdk = 33
        targetSdk = 37
        versionCode = 14
        versionName = "1.0.13"
        // Only the e2e build type (see below) turns this on, so the app can reach a local server.
        buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "false")
    }

    // Release key comes from keystore.properties (gitignored);
    // falls back to the debug key when that file is missing.
    val keystoreProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (keystoreProps != null) create("release") {
            storeFile = file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        // For the end-to-end tests on an emulator: the shipped (R8-shrunk) build, under its own id so a
        // test flow can't touch the real app's data. It talks to the Worker on the host at 10.0.2.2.
        create("e2e") {
            initWith(getByName("release"))
            applicationIdSuffix = ".e2e"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Lets MigrationTest (Robolectric) read the exported schemas; debug builds only.
    sourceSets.getByName("debug").assets.directories.add("$projectDir/schemas")

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
        )
    }
}

// -PslimIcons (the GitHub workflows): only the icons the code imports, out of the 11,000 classes of
// material-icons-extended, which R8 would otherwise read just to throw away. The APK comes out the same.
// Import each icon by name: this finds them by their import lines.
@CacheableTask
abstract class SlimIcons : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val aar: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val sources: ConfigurableFileCollection
    @get:OutputFile abstract val jar: RegularFileProperty

    @TaskAction
    fun run() {
        // import androidx.compose.material.icons.filled.Add -> androidx/compose/material/icons/filled/AddKt.class
        val import = Regex("^import (androidx\\.compose\\.material\\.icons\\.\\S+)", RegexOption.MULTILINE)
        val wanted = sources.files.flatMap { f -> import.findAll(f.readText()).map { it.groupValues[1].replace('.', '/') + "Kt.class" } }.toSet()
        ZipFile(aar.singleFile).use { zip ->
            ZipInputStream(zip.getInputStream(zip.getEntry("classes.jar"))).use { classes ->
                ZipOutputStream(jar.get().asFile.outputStream()).use { out ->
                    for (entry in generateSequence { classes.nextEntry }) {
                        if (entry.name !in wanted && !entry.name.endsWith(".kotlin_module")) continue
                        out.putNextEntry(ZipEntry(entry.name).apply { time = 0 })
                        classes.copyTo(out)
                    }
                }
            }
        }
    }
}

val iconsAar = configurations.create("iconsAar")
val slimIcons = tasks.register<SlimIcons>("slimIcons") {
    aar.from(iconsAar)
    sources.from(fileTree("src") { include("**/*.kt") })
    jar = layout.buildDirectory.file("slim-icons/icons.jar")
}

dependencies {
    iconsAar(platform(libs.androidx.compose.bom))
    iconsAar("androidx.compose.material:material-icons-extended-android@aar")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    if (providers.gradleProperty("slimIcons").isPresent) {
        implementation(libs.androidx.compose.material.icons.core)
        implementation(files(slimIcons.flatMap { it.jar }))
    } else {
        implementation(libs.androidx.compose.material.icons.extended)
    }
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.health.connect)
    implementation(libs.androidx.work.runtime)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    // scripts/screenshot.sh
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
}

// Robolectric downloads its android-all jar from Maven Central, which rate-limits cloud IPs (429).
tasks.withType<Test>().configureEach {
    // -PtestForks=3 (the GitHub workflows): that many test classes at a time, each in its own JVM.
    providers.gradleProperty("testForks").orNull?.let { maxParallelForks = it.toInt() }
    systemProperty(
        "robolectric.dependency.repo.url",
        "https://maven-central.storage-download.googleapis.com/maven2/",
    )
    systemProperty("robolectric.dependency.repo.id", "central-mirror")
}
