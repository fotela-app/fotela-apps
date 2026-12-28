#!/bin/sh
# Builds the app for release and signs it with the release key: android/build/fotela-<version>.apk.
# With an upload key there, also the app bundle for Google Play: android/build/fotela-<version>.aab.
# The keys are kept outside the repository, and a password is typed when apksigner or jarsigner
# asks for it: it is never in a file, a variable or the build. Making the keys: README, "Releasing".
#
#   android/release.sh
#   FOTELA_ANDROID_KEYSTORE=/path/to/key.p12 android/release.sh   another key file
#   FOTELA_ANDROID_KEY_ALIAS                                     its alias (fotela)
#   FOTELA_ANDROID_UPLOAD_KEYSTORE                               the upload key (~/.android-keys/fotela-upload.p12)
#   FOTELA_ANDROID_UPLOAD_KEY_ALIAS                              its alias (fotela-upload)
set -eu
here=$(cd "$(dirname "$0")" && pwd)
keystore=${FOTELA_ANDROID_KEYSTORE:-$HOME/.android-keys/fotela-release.p12}
alias=${FOTELA_ANDROID_KEY_ALIAS:-fotela}
upload_keystore=${FOTELA_ANDROID_UPLOAD_KEYSTORE:-$HOME/.android-keys/fotela-upload.p12}
upload_alias=${FOTELA_ANDROID_UPLOAD_KEY_ALIAS:-fotela-upload}
[ -f "$keystore" ] || { echo "no release key at $keystore: README, Releasing, says how to make one" >&2; exit 2; }
: "${ANDROID_HOME:?set ANDROID_HOME, as for every build}"
tools="$ANDROID_HOME/build-tools/$(sed -n 's/^buildTools = "\(.*\)"/\1/p' "$here/gradle/libs.versions.toml")"
version=$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' "$here/app/build.gradle.kts")
bundle=
if [ -f "$upload_keystore" ]; then
    bundle="$here/build/fotela-$version.aab"
    # Asked now, not after the long build. macOS's own jarsigner only says there is no Java.
    [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/jarsigner" ] || { echo "there is an upload key at $upload_keystore: set JAVA_HOME to the JDK, whose jarsigner signs the bundle" >&2; exit 2; }
fi
# One left by an earlier run would pass for this run's.
rm -f "$here/build/fotela-$version.aab"

# The core again: a release never ships one built from older code.
"$here/build-core.sh"
# One build for both, so that they have the same versionCode.
# Without watching the files: Gradle has missed an edit to the strings that way, and built the old ones.
(cd "$here" && ./gradlew --no-watch-fs :app:assembleRelease ${bundle:+:app:bundleRelease})

unsigned="$here/app/build/outputs/apk/release/app-release-unsigned.apk"
aligned="$here/build/fotela-$version-unsigned.apk"
out="$here/build/fotela-$version.apk"
mkdir -p "$here/build"
# Native libraries on 16 KB pages, as Android 15 and later phones want them.
"$tools/zipalign" -f -P 16 4 "$unsigned" "$aligned"
"$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$alias" --v4-signing-enabled false --out "$out" "$aligned"
rm "$aligned"

# Signed with the key every earlier release was signed with: a phone refuses an update signed
# with another, and the only way back is to uninstall, which loses the app's record.
digest=$("$tools/apksigner" verify --print-certs "$out" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
expected="$here/release-certificate.sha256"
if [ ! -f "$expected" ]; then
    echo "NOT CHECKED: $expected is missing. This key's certificate is $digest; check that file in." >&2
elif [ "$(cat "$expected")" != "$digest" ]; then
    rm "$out"
    echo "signed with another key ($digest) than every release before ($(cat "$expected")): nothing made" >&2
    exit 1
fi
echo "$out"

if [ -z "$bundle" ]; then
    echo "NOT MADE: the app bundle for Google Play. There is no upload key at $upload_keystore: README, Releasing." >&2
    exit 0
fi

# Google Play takes a bundle, which apksigner cannot sign. It has its name only once it is checked.
part="$bundle.part"
if ! "$JAVA_HOME/bin/jarsigner" -keystore "$upload_keystore" -storetype PKCS12 -sigalg SHA256withRSA -digestalg SHA-256 \
    -signedjar "$part" "$here/app/build/outputs/bundle/release/app-release.aab" "$upload_alias" >&2; then
    rm -f "$part"
    echo "the bundle could not be signed with $upload_keystore: no bundle made, run again" >&2
    exit 1
fi
# jarsigner exits 0 for a file that is not signed: only its words say that it is.
if ! check=$(LC_ALL=C "$JAVA_HOME/bin/jarsigner" -J-Duser.language=en -verify "$part" 2>&1) ||
    ! printf '%s\n' "$check" | grep -qx 'jar verified\.'; then
    rm -f "$part"
    printf '%s\n' "$check" >&2
    echo "the signed bundle did not pass jarsigner -verify: no bundle made" >&2
    exit 1
fi
mv "$part" "$bundle"
echo "$bundle"
