import javax.inject.Inject
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.fotela.android"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }
    buildToolsVersion = libs.versions.buildTools.get()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        // Never changes: it is how a phone knows the app.
        applicationId = "app.fotela.android"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // What build-core.sh builds. JNA's aar has more.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    buildTypes {
        // Beside the released app on one phone.
        debug { applicationIdSuffix = ".debug" }
    }

    buildFeatures { compose = true }

    sourceSets.named("main") {
        jniLibs.directories.add(rootProject.file("core/generated/jniLibs").path)
        assets.directories.add(rootProject.file("core/generated/assets").path)
    }

    packaging {
        // CameraX's code to convert and turn frames, which the scanner does not ask for. It has libyuv
        // in it, under BSD-3-Clause, which is not on the list in deny.toml.
        jniLibs.excludes += "**/libimage_processing_util_jni.so"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jdk.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jdk.get())
    }

    lint {
        warningsAsErrors = true
        // New versions of libraries are looked at when the app is worked on, not when a check runs.
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(variantOf(libs.jna) { artifactType("aar") })
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.okhttp)
    implementation(libs.exifinterface)
    implementation(libs.zxing.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.compose) {
        // Annotations for compilers, which guava names and Media3 leaves out as well.
        exclude("org.checkerframework", "checker-qual")
        exclude("com.google.errorprone", "error_prone_annotations")
        exclude("com.google.code.findbugs", "jsr305")
        exclude("com.google.j2objc", "j2objc-annotations")
    }

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.test.runner)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.test.manifest)
}

/** Checks the licence of every library in the released app, and writes the texts About shows. */
@CacheableTask
abstract class LibraryLicences @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val root: Property<ResolvedComponentResult>
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val script: ConfigurableFileCollection
    /** The app's own licence, and the permission added to it. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val own: ConfigurableFileCollection
    @get:Internal abstract val gradleHome: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction
    fun write() {
        val seen = mutableSetOf<ResolvedComponentResult>()
        fun walk(component: ResolvedComponentResult) {
            if (!seen.add(component)) return
            component.dependencies.filterIsInstance<ResolvedDependencyResult>().filter { !it.isConstraint }.forEach { walk(it.selected) }
        }
        walk(root.get())
        val list = temporaryDir.resolve("libraries.txt")
        list.writeText(
            seen.mapNotNull { it.id as? ModuleComponentIdentifier }
                .map { "${it.group}:${it.module}:${it.version}" }.sorted().joinToString("\n"),
        )
        val file = assets.file("licences/android-libraries.txt").get().asFile
        file.parentFile.mkdirs()
        own.forEach { it.copyTo(file.resolveSibling("${it.name}.txt"), overwrite = true) }
        file.outputStream().use { out ->
            exec.exec {
                commandLine("python3", "-I", script.files.first().path, list.path, gradleHome.get().asFile.path)
                standardOutput = out
            }
        }
    }
}

val libraryLicences = tasks.register<LibraryLicences>("libraryLicences") {
    root = configurations.named("releaseRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }
    script.from(rootProject.file("../scripts/android-licences.py"), rootProject.file("../scripts/libffi.txt"), rootProject.file("../deny.toml"))
    own.from(rootProject.file("../LICENSE"), rootProject.file("../APP-STORE-PERMISSION"))
    gradleHome = gradle.gradleUserHomeDir
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(libraryLicences, LibraryLicences::assets) }
}
