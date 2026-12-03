# android

The Android app. Not started.

The stack is chosen in the server repository's survey
(`docs/plans/2026-12-02-android-app-stack-survey.md`): Kotlin, Jetpack Compose and Coroutines,
the core through UniFFI (JNA), `minSdk = 28`, NDK r28 or newer for 16 KB pages. Background work
on Android is capped (six hours of `dataSync` a day) and there is no push wake-up without Google's
servers; the survey's §3.2 says what that means for backup. The first prototype is one screen and one job: pick a folder, list its photos, hash and
upload them, and show the queue.

To build it you need JDK 17, the Android SDK with build-tools 36, NDK r29, and the Rust targets
`aarch64-linux-android`, `armv7-linux-androideabi` and `x86_64-linux-android`.
