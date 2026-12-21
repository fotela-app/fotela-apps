#!/bin/sh
# Builds the Rust core (core/) for iOS into ios/Generated/, which is not checked in:
#   FotelaCore.xcframework   the static library for the phone and the simulator, with its C header
#   Swift/fotela_app_core.swift   the Swift bindings UniFFI writes, compiled into both targets
#   Licences/   what About fotela shows: LICENSE, APP-STORE-PERMISSION and the crates' licence texts
# Run it before `xcodegen generate`, and again after the core changes.
set -eu
cd "$(dirname "$0")/.."
export PATH="$HOME/.cargo/bin:$PATH"
# Paths in the library (a panic's file name) say "~", not this computer's home folder and so its
# user name: the library ships.
export RUSTFLAGS="--remap-path-prefix=$HOME=~${RUSTFLAGS:+ $RUSTFLAGS}"
# The same floor as project.yml, for rustc and for the C that blake3 compiles.
export IPHONEOS_DEPLOYMENT_TARGET=26.1
# A folder per floor: cargo does not rebuild when the floor changes, and would link the old objects.
export CARGO_TARGET_DIR="target/ios-$IPHONEOS_DEPLOYMENT_TARGET"

out=ios/Generated
rm -rf "$out"
mkdir -p "$out/Swift" "$out/Headers" "$out/Licences"

for target in aarch64-apple-ios aarch64-apple-ios-sim; do
	cargo build --release --locked -p fotela-app-core --lib --target "$target"
done

cargo run --release --locked --features bindgen --bin uniffi-bindgen -- generate \
	--library "$CARGO_TARGET_DIR"/aarch64-apple-ios/release/libfotela_app_core.a \
	--language swift --out-dir "$out/bindgen"
mv "$out/bindgen/fotela_app_core.swift" "$out/Swift/"
mv "$out/bindgen/fotela_app_coreFFI.h" "$out/Headers/"
mv "$out/bindgen/fotela_app_coreFFI.modulemap" "$out/Headers/module.modulemap"
rm -rf "$out/bindgen"

cp LICENSE "$out/Licences/LICENSE.txt"
cp APP-STORE-PERMISSION "$out/Licences/APP-STORE-PERMISSION.txt"
# Stops the build when a crate has no licence text.
python3 -I scripts/crate-licences.py Cargo.toml aarch64-apple-ios fotela-app-core >"$out/Licences/rust-crates.txt"

xcodebuild -create-xcframework \
	-library "$CARGO_TARGET_DIR"/aarch64-apple-ios/release/libfotela_app_core.a -headers "$out/Headers" \
	-library "$CARGO_TARGET_DIR"/aarch64-apple-ios-sim/release/libfotela_app_core.a -headers "$out/Headers" \
	-output "$out/FotelaCore.xcframework" >/dev/null
echo "built $out/FotelaCore.xcframework and $out/Swift/fotela_app_core.swift"
