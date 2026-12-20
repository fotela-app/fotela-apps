# fotela-apps

The iOS and Android apps of [fotela](https://github.com/fotela-app/fotela), a file-first personal
photo library. Their first job is automatic backup of the phone's photos to a fotela server you
run yourself.

**Status:** the iPhone app is being prepared for its first release, 0.1.0, to go with fotela 0.1.0. It
syncs the phone's photos and shows, organises and searches the server's libraries; what was tried and
where is in [`ios/README.md`](ios/README.md). The Android app is being built: [`android/README.md`](android/README.md).

## Layout

| Folder | What it holds |
|---|---|
| `core/` | The Rust crate both apps call through [UniFFI](https://mozilla.github.io/uniffi-rs/): the upload request and its answer, the backup's event log and ledger, hashing; later following the changes feed. It reads the server's formats from `fotela-protocol` in the server repository, pinned in `Cargo.toml` |
| `shared/` | Data both apps use: design tokens, strings, contract fixtures |
| `android/` | The Android app (Kotlin, Jetpack Compose) |
| `ios/` | The iOS app (Swift, SwiftUI) |

The two apps share no UI code. They share the core, the data in `shared/`, and the server's API.

## The contract with the server

The apps rely only on what the server promises:
[docs/reference/app-contract.md](https://github.com/fotela-app/fotela/blob/main/docs/reference/app-contract.md)
in the server repository. A client asks `GET /api/v1` first and uses only the versions and
features listed there.

## Building the core

Rust 1.91 or newer.

```sh
cargo test
cargo clippy --all-targets --all-features -- -D warnings
cargo deny check

# Bindings, from a built library:
cargo build --release
cargo run --features bindgen --bin uniffi-bindgen -- generate \
  --library target/release/libfotela_app_core.dylib --language swift --out-dir <dir>   # or kotlin
```

## Releases

The apps ship to their stores at different times, so each platform has its own tags:
`android-v<version>` and `ios-v<version>`. The core is not released on its own.

## Licence

Copyright (C) 2026 The fotela authors.

AGPL-3.0-only ([LICENSE](LICENSE)), like the server, with one additional permission under section 7
([APP-STORE-PERMISSION](APP-STORE-PERMISSION)): the apps, or a work based on them, may be
distributed through app stores as long as their source is offered free of the store's
restrictions. By sending a pull request you agree it may be distributed under those terms, the
additional permission included. What may ship inside the apps is held to an
allow-list in `deny.toml`; UniFFI (MPL-2.0) is the one exception.
