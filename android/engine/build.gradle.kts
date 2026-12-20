// What the app does without a screen: talking to the server, and sending the phone's photos. Plain
// Kotlin: it knows nothing of Android, so all of it is tested on a computer.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

dependencies {
    api(project(":core"))
    api(libs.okhttp)
    api(libs.coroutines.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.jna)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    val library = rootProject.file("../target/release")
    inputs.dir(library).withPropertyName("core").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("jna.library.path", library.path)
    // The tests against a real server need its program: FOTELA_BIN, an absolute path. Without it
    // they say NOT TESTED; with FOTELA_TEST_SERVER=works they fail instead.
    for (name in listOf("FOTELA_BIN", "FOTELA_TEST_SERVER")) {
        inputs.property(name, providers.environmentVariable(name)).optional(true)
    }
    testLogging { showStandardStreams = true }
}
