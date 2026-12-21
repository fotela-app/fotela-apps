#!/bin/sh
# Builds the app for release and signs it with the release key: android/build/fotela-<version>.apk.
# The key is kept outside the repository, and its password is typed when apksigner asks for it:
# it is never in a file, a variable or the build. Making the key: README, "Releasing".
#
#   android/release.sh
#   FOTELA_ANDROID_KEYSTORE=/path/to/key.p12 android/release.sh   another key file
set -eu
here=$(cd "$(dirname "$0")" && pwd)
keystore=${FOTELA_ANDROID_KEYSTORE:-$HOME/.android-keys/fotela-release.p12}
alias=${FOTELA_ANDROID_KEY_ALIAS:-fotela}
[ -f "$keystore" ] || { echo "no release key at $keystore: README, Releasing, says how to make one" >&2; exit 2; }
: "${ANDROID_HOME:?set ANDROID_HOME, as for every build}"
tools="$ANDROID_HOME/build-tools/$(sed -n 's/^buildTools = "\(.*\)"/\1/p' "$here/gradle/libs.versions.toml")"
version=$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' "$here/app/build.gradle.kts")

# The core again: a release never ships one built from older code.
"$here/build-core.sh"
(cd "$here" && ./gradlew :app:assembleRelease)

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
