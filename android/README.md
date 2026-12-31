# android

The Android app: the phone's photos, sync to a fotela server (0.1.0 or newer), and the server's
libraries to look at. Its first release, 0.1.0, is a test release on GitHub (tag `android-v0.1.0`). It does what the iPhone app does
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

The tests of logging in with a code need a server newer than 0.1.0, which makes no codes.

From an emulator this computer is `10.0.2.2`: start the server with
`--listen 127.0.0.1:8470 --origin http://10.0.2.2:8470`. A link from its page opens on the emulator
with the command below; its virtual scene (`-camera-back virtualscene`, then `adb emu
virtualscene-image wall <picture>`) shows the scanner a QR code.

```sh
adb -s emulator-5554 shell "am start -a android.intent.action.VIEW -d 'fotela://phone#o=…&c=…'"
```

Every build reads the licence of each library that ships (`../scripts/android-licences.py`) and
stops at one that is not on the list in `../deny.toml`. CameraX is Apache-2.0 but for libyuv
(BSD-3-Clause), which is accepted for CameraX only, in that script.

## Releasing

A release is an APK signed with the release key, made by `android/release.sh` into
`android/build/fotela-<version>.apk`. The key is made once and kept outside the repository; with
another key a phone refuses the update, and the only way back is to uninstall the app. Keep a copy
of the key file and its password somewhere safe besides this computer. `keytool` is the JDK's, the one
the build uses: macOS's own `/usr/bin/keytool` only says there is no Java.

```sh
mkdir -p ~/.android-keys && chmod 700 ~/.android-keys
"$JAVA_HOME/bin/keytool" -genkeypair -keystore ~/.android-keys/fotela-release.p12 -storetype PKCS12 \
    -alias fotela -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=fotela"
```

Then, for each release (with `versionCode` and `versionName` in `app/build.gradle.kts` raised):

```sh
android/release.sh   # asks for the release key's password, then the upload key's
```

It builds the core again, builds the app, aligns it and signs it, and checks that the key's
certificate is the one in `release-certificate.sha256`: a release signed with another key is not
made. The first run prints the certificate to check in there.

The same script makes `android/build/fotela-<version>.aab`, an app bundle, when there is an upload key.
The bundle is for Google Play and the APK for GitHub. Both come from one build, so they have the same
`versionCode`. Without an upload key only the APK is made, and the script says so.

The upload key is another key than the release key: Google can replace a lost upload key, while the
release key is what phones check. Make it once, and keep it as safe as the release key:

```sh
"$JAVA_HOME/bin/keytool" -genkeypair -keystore ~/.android-keys/fotela-upload.p12 -storetype PKCS12 \
    -alias fotela-upload -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=fotela"
```

## Sending in the background

`engine`'s `Runner` sends while anybody wants it: the open app, or one of Android's jobs
(`app/.../background/`).

- **A new photo** wakes a job by itself; another looks every hour for what that one missed. Both are
  short and show no notification.
- **Many older photos** are a transfer that goes on after the app is closed, with a notification that
  can pause it: a user-initiated job on Android 14 and newer, a foreground service before.
  Left while there is no network to send over, the job of Android 14 waits for one; before 14 the
  jobs for new photos and the hourly look go on with it, a few minutes at a time.
- **After a restart of the phone** both go on without the app being opened.
- Doze and battery saver hold new photos back until they end; a transfer goes on in Doze.
- When nothing reached the server for a day, or the server logged the phone out, a notification says so.

## Rules the code keeps

- Every request goes through `Server` (`engine`), which takes plain `http` only on the person's own
  network, never follows a redirect, and talks to no other address.
- A photo is sent as it is on the phone or not at all: never a copy Android took the location out of.
- A code that logs in is a password: it is in memory only, and gone with the answer to the question
  before it is used. `LinkActivity` takes the links, so that none stays in an intent Android keeps.
- The person's own password is sent as `current` only after the server asked for it. Server 0.1.0
  refuses a request with a field it does not know.
- Who a sign-in service signs in (`outside` in the app contract) has no password on the server: they log in
  with a code, and are offered no new password and no reset link. An administrator among them makes or
  invites an administrator, and makes a reset link, on fotela's web page only: the server answers a phone
  403 `sign_in_again`, and the app says where to do it.
- Libraries are aligned for phones with 16 KB pages; `build-core.sh` checks the core's.

## Tested and not

On emulators with Android 9, 14 and 16 (the last with 16 KB pages), against a real `fotela serve`
and synthetic photos (2026-12-20):

- Sending in the background: the app closed, its process killed, the phone started again, the network
  or only Wi-Fi away and back, Pause. On 16 also the phone's storage full, and another library chosen
  with a large file half sent. Doze on 14 and 16; battery saver, notifications refused, a day
  with nothing sent and a login ended by the server on 14.
- The screens, on Android 14 or 16: an invitation made and accepted, a library shared and read by
  somebody who may only view it, a guest's photos let in and left out, a name and a password changed
  (the password behind the phone's screen lock), a device revoked, a browser signed in, logging out.
- Light, dark and the largest text. Everything that can be pressed has a name for TalkBack; nobody has
  listened to it.
- A library of 30,000 photos with a release build: 17 to 26 ms a frame, also with the month scrubber.
- During a walk through the screens, no connection to any address but the server's.

On an emulator with Android 16, against a real `fotela serve` (2026-12-21):

- Logging in with a code, from a link and from the scanner, which read a QR code in the emulator's
  virtual scene, upright and sideways. A used code, a browser's code, some other QR code, an app that
  is logged in. Logging in again with the code of another server, of another account, and the right
  one, with a photo waiting.
- The same scan and login on Android 9.
- The camera refused once, refused for good, and allowed. The code was in nothing the app stores, nor
  in Android's activities, its list of apps or its log.
- A new password from a phone a code added. Somebody made an administrator, an administrator invited
  and a reset link made, with the administrator's own password, against a server that asks for it
  and against 0.1.0, which does not.

On an emulator with Android 14, against a server whose administrator a sign-in service signs in, with a
stand-in for the service (2026-12-25): a password typed first, which is refused and points to the code; the
code scanned from the server's page; photos sent; and under More, where the password is changed. Such a
person logging in again was not tried there.

On an emulator with Android 14, against a real `fotela serve` (2026-12-30): a synthetic Live Photo on the
server, played by holding it and by the Motion button. Android's mixer shows the sound of a held one at full
volume; nobody has listened to it.

Not tried: the scanner with a real camera and a real screen, a camera another app is using, a phone
without a camera, and the links as another app's camera opens them. Also a real phone, Android 10 to
13 and 15, mobile data, a server that is full, a Motion Photo from a real camera, a Live Photo from a
real iPhone, search by description with a model installed, and a right-to-left language.
