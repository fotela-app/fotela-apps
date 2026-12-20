// The Rust core as Kotlin sees it: the bindings build-core.sh generates. Plain Kotlin, so what is
// built on it can be tested on a computer; the app adds the library for each processor type.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    sourceSets.main { kotlin.srcDir("generated/kotlin") }
}

dependencies {
    // JNA comes as a jar for a computer and as an aar for Android: each side brings its own.
    compileOnly(libs.jna)
    implementation(libs.coroutines.core)
    testImplementation(libs.jna)
    testImplementation(libs.junit)
}

tasks.test {
    val library = rootProject.file("../target/release")
    inputs.dir(library).withPropertyName("core").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("jna.library.path", library.path)
}
