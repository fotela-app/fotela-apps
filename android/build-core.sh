#!/bin/sh
# Builds the Rust core (core/) for Android into android/core/generated/, which is not checked in:
#   kotlin/     the Kotlin bindings UniFFI writes
#   jniLibs/    the library for each processor type
#   assets/licences/   what About fotela shows: LICENSE, APP-STORE-PERMISSION and the crates' licence texts
# The core for this computer is built as well: the unit tests run on it.
# Run it before Gradle, and again after the core changes.
#
#   android/build-core.sh          everything; needs the NDK named in gradle/libs.versions.toml
#   android/build-core.sh --host   only what the unit tests need; no Android tools
set -eu
cd "$(dirname "$0")/.."
export PATH="$HOME/.cargo/bin:$PATH"
# Paths in the library (a panic's file name) say "~", not this computer's home folder and so its
# user name: the library ships.
export RUSTFLAGS="--remap-path-prefix=$HOME=~${RUSTFLAGS:+ $RUSTFLAGS}"

out=android/core/generated
case "$(uname -s)" in
Darwin) library=libfotela_app_core.dylib tools=darwin-x86_64 ;;
Linux) library=libfotela_app_core.so tools=linux-x86_64 ;;
*) echo "build this on macOS or Linux" >&2; exit 2 ;;
esac

cargo build --release --locked -p fotela-app-core --lib
rm -rf "$out"
mkdir -p "$out/kotlin" "$out/assets/licences"
cargo run --release --locked --features bindgen --bin uniffi-bindgen -- generate \
	--library "target/release/$library" --language kotlin --no-format --out-dir "$out/kotlin"

if [ "${1:-}" = --host ]; then
	echo "built $out/kotlin and target/release/$library; nothing for a phone"
	exit 0
fi

# The same floor and NDK as the app.
version() { sed -n "s/^$1 = \"\(.*\)\"/\1/p" android/gradle/libs.versions.toml; }
api=$(version minSdk)
sdk=${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}
ndk=$sdk/ndk/$(version ndk)
bin=$ndk/toolchains/llvm/prebuilt/$tools/bin
[ -x "$bin/clang" ] || { echo "no NDK at $ndk: sdkmanager 'ndk;$(version ndk)'" >&2; exit 2; }

# A folder per floor: cargo does not rebuild when the floor changes, and would link the old objects.
export CARGO_TARGET_DIR="target/android-$api"
for pair in arm64-v8a:aarch64-linux-android:aarch64-linux-android \
	armeabi-v7a:armv7-linux-androideabi:armv7a-linux-androideabi \
	x86_64:x86_64-linux-android:x86_64-linux-android; do
	abi=${pair%%:*} rest=${pair#*:}
	target=${rest%%:*} clang=$bin/${rest#*:}$api-clang
	name=$(echo "$target" | tr - _)
	upper=$(echo "$name" | tr '[:lower:]' '[:upper:]')
	env "CC_$name=$clang" "AR_$name=$bin/llvm-ar" "CARGO_TARGET_${upper}_LINKER=$clang" \
		cargo build --release --locked -p fotela-app-core --lib --target "$target"
	mkdir -p "$out/jniLibs/$abi"
	"$bin/llvm-strip" -o "$out/jniLibs/$abi/libfotela_app_core.so" \
		"$CARGO_TARGET_DIR/$target/release/libfotela_app_core.so"
	# Phones with 16 KB pages load only a library whose segments are aligned to them.
	if [ "$abi" != armeabi-v7a ]; then
		"$bin/llvm-readelf" -lW "$out/jniLibs/$abi/libfotela_app_core.so" |
			awk '$1 == "LOAD" { n++; if ($NF != "0x4000") bad = 1 } END { exit !(n && !bad) }' ||
			{ echo "$abi: a segment is not aligned to 16 KB" >&2; exit 1; }
	fi
done

cp LICENSE "$out/assets/licences/LICENSE.txt"
cp APP-STORE-PERMISSION "$out/assets/licences/APP-STORE-PERMISSION.txt"
# Stops the build when a crate has no licence text.
python3 -I scripts/crate-licences.py Cargo.toml aarch64-linux-android fotela-app-core >"$out/assets/licences/rust-crates.txt"
echo "built $out"
