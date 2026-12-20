# android

The Android app: the phone's photos, sync to a fotela server (0.1.0 or newer), and the server's
libraries to look at. Being built; not released. It will do what the iPhone app does
(`ios/README.md`), with Android's own parts.

Kotlin and Jetpack Compose, Android 9 and newer. Three modules:

- `core`: the Rust core (`../core`) as Kotlin sees it. Its bindings and libraries are generated.
- `engine`: what the app does without a screen: the one client that talks to the server, and the
  sender of the phone's photos. Plain Kotlin that knows nothing of Android, so its tests run on a
  computer, also against a real `fotela serve`.
- `app`: the screens, and Android's photos, jobs and notifications. Application id
  `app.fotela.android`; a debug build is `app.fotela.android.debug` and fits beside it.

## Building

Needed: JDK 17, Rust with the targets `aarch64-linux-android`, `armv7-linux-androideabi` and
`x86_64-linux-android`, and from Android's `sdkmanager` the platform, build-tools and NDK named in
`gradle/libs.versions.toml`, with `ANDROID_HOME` set.

```sh
android/build-core.sh          # the core; again after every change to ../core
cd android
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew test :app:lintDebug  # the tests on this computer, and lint
./gradlew connectedDebugAndroidTest   # the tests on a phone or an emulator
```

The tests against a real server need its program, as an absolute path, and say NOT TESTED without
it. `FOTELA_TEST_SERVER=works` makes them fail instead:

```sh
FOTELA_BIN=/path/to/fotela FOTELA_TEST_SERVER=works ./gradlew test
```

From an emulator this computer is `10.0.2.2`: start the server with
`--listen 127.0.0.1:8470 --origin http://10.0.2.2:8470`.

Every build reads the licence of each library that ships (`../scripts/android-licences.py`) and
stops at one that is not on the list in `../deny.toml`.

## Rules the code keeps

- Every request goes through `Server` (`engine`), which takes plain `http` only on the person's own
  network, never follows a redirect, and talks to no other address.
- A photo is sent as it is on the phone or not at all: never a copy Android took the location out of.
- Libraries are aligned for phones with 16 KB pages; `build-core.sh` checks the core's.

## Tested and not

On the Android 16 emulator with 16 KB pages: the core answers, and the four places open. Nothing
has run on a phone.
