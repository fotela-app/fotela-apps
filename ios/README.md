# ios

The iOS app. Not started.

Swift and SwiftUI, with the core as an XCFramework built from `core/` (the Rust targets
`aarch64-apple-ios` and `aarch64-apple-ios-sim`). Background backup uses Apple's background
upload extension, which needs the server's resumable upload routes and its `104` answer; the
server must sit behind Caddy, not nginx (see the app contract).
