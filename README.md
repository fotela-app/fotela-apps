<p align="center">
  <img src="docs/assets/icon.svg" width="72" height="72" alt="">
</p>

<h1 align="center">fotela for iPhone and Android</h1>

<p align="center">
  <strong>Your phone's photos, backed up to the fotela server you run yourself.</strong>
</p>

<p align="center">
  <a href="https://github.com/fotela-app/fotela-apps/releases/tag/android-v0.1.0"><img src="https://img.shields.io/badge/android-0.1.0-2f5d50" alt="Android 0.1.0"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-AGPL--3.0-2f5d50" alt="Licence: AGPL-3.0"></a>
</p>

<p align="center">
  <a href="https://github.com/fotela-app/fotela">The fotela server</a> ·
  <a href="https://fotela.app">Website</a> ·
  <a href="#get-the-app">Get the app</a> ·
  <a href="#build-from-source">Build from source</a>
</p>

<p align="center">
  <img src="docs/assets/iphone-photos.webp" width="31%" alt="The iPhone app's Photos tab: the phone's photos by day, in justified rows, with the Photos, Albums and Search tabs below.">&nbsp;
  <img src="docs/assets/iphone-albums.webp" width="31%" alt="The Albums tab: Favourites and the library's albums as square covers with their names and counts.">&nbsp;
  <img src="docs/assets/iphone-family.webp" width="31%" alt="Family & friends: the people on the server, an administrator, one who can add and one who can view.">
</p>

The phone apps of [fotela](https://github.com/fotela-app/fotela), a photo library a household
keeps on a computer it owns. Their first job is backup: the phone's photos and videos go to your
fotela server, also while the app is closed. They also show, organise and search the libraries on
that server, and share them with the family.

> [!IMPORTANT]
> These are first releases. Background backup has been tried on few phones so far, and not yet
> over days: keep another copy of your photos, and tell us what goes wrong.

## Get the app

Both apps need a fotela server, 0.1.0 or newer, to log in to:
[install one](https://github.com/fotela-app/fotela#install) on a Mac, a Linux computer or a NAS.

### Android

Android 9 or later. On the phone, download `fotela-0.1.0.apk` from
[the 0.1.0 release](https://github.com/fotela-app/fotela-apps/releases/tag/android-v0.1.0) and open
it; Android asks you to allow installs from your browser or file manager. Every release is signed
with the same key; its certificate's SHA-256 fingerprint is in
[`android/release-certificate.sha256`](android/release-certificate.sha256).

### iPhone

iOS 26.1 or later. The first release, 0.1.0, is on its way to the App Store. Until it is there,
the app can be built from source ([`ios/README.md`](ios/README.md)).

## What the apps do

- **Back up in the background.** New photos go to the server on their own. Older ones can be sent
  too, once, and what the server already holds is not sent again. The app shows what reached the
  server, what is waiting and what failed.
- **Photos are sent as they are.** The original, at full quality; never a smaller copy.
- **Your server, nobody else's.** The apps log in to your fotela server. There is no fotela account
  and no cloud in between.
- **The whole library on the phone.** Browse the server's libraries by day, open albums and
  people, search by describing a picture, and favourite, tag or move to the trash where you may
  change the library.
- **The family, from the phone.** An administrator invites people with a link or its QR code.
  Share a library or an album, and let in the photos guests add through a collect link.
- **Sign a browser in with the phone.** Scan the QR code on the server's login page, confirm on the
  phone, and the browser is signed in.

## Build from source

| Folder | What it holds |
|---|---|
| `ios/` | The iPhone app (Swift, SwiftUI): building it, releasing it and what was tried, in [`ios/README.md`](ios/README.md) |
| `android/` | The Android app (Kotlin, Jetpack Compose): the same, in [`android/README.md`](android/README.md) |
| `core/` | The Rust crate both apps call through [UniFFI](https://mozilla.github.io/uniffi-rs/): the upload request and its answer, the backup's event log and ledger, hashing. It reads the server's formats from `fotela-protocol` in the server repository, pinned in `Cargo.toml` |
| `shared/` | Data both apps use: design tokens, strings, contract fixtures |

The two apps share no UI code. They share the core, the data in `shared/`, and the server's API:
they rely only on what the server promises in
[the app contract](https://github.com/fotela-app/fotela/blob/main/docs/reference/app-contract.md),
asking `GET /api/v1` first and using only the versions and features listed there.

The core needs Rust 1.91 or newer:

```sh
cargo test
cargo clippy --all-targets --all-features -- -D warnings
cargo deny check

# Bindings, from a built library:
cargo build --release
cargo run --features bindgen --bin uniffi-bindgen -- generate \
  --library target/release/libfotela_app_core.dylib --language swift --out-dir <dir>   # or kotlin
```

The apps ship to their stores at different times, so each platform has its own tags,
`android-v<version>` and `ios-v<version>`. The core is not released on its own.

## Contributing

There is one maintainer. Bug reports and ideas are welcome as issues; pull requests are for
collaborators. [CONTRIBUTING.md](CONTRIBUTING.md) says what a report needs and what the checks are.
A vulnerability goes through [SECURITY.md](SECURITY.md), never a public issue. Everyone here keeps to
the [code of conduct](CODE_OF_CONDUCT.md).

## Licence

Copyright (C) 2026 The fotela authors.

AGPL-3.0-only ([LICENSE](LICENSE)), like the server, with one additional permission under section 7
([APP-STORE-PERMISSION](APP-STORE-PERMISSION)): the apps, or a work based on them, may be
distributed through app stores as long as their source is offered free of the store's
restrictions. By sending a pull request you agree it may be distributed under those terms, the
additional permission included. What may ship inside the apps is held to an
allow-list in `deny.toml`; UniFFI (MPL-2.0) is the one exception.
