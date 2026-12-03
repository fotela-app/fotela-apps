# ios

The iOS app, first version (plan P9): backup of the phone's photos to a fotela server, and the
server's libraries to look at, read online. It is not a release, and it has run on no phone yet
in this form (see "Not tested" below).

Swift 6 and SwiftUI, iOS 26.1 and newer. The extension speaks both of Apple's protocols:
`PHBackgroundResourceUploadJobExtension` on iOS 27, the deprecated
`PHBackgroundResourceUploadExtension` before it. Several PhotoKit calls arrived later in 26.x;
where one is missing the app falls back (the event log stands in for the job list before 26.5,
the server's answer headers are read only from 26.4). Two targets:

- `FotelaBackup` (`app.fotela.ios`), two tabs:
  - **Photos**: a library the account can read, newest first by month, from the server's months
    routes; thumbnails from `/t/` through the URL cache; a viewer that swipes, zooms, plays
    videos and Live Photos from `/o/`, and shows an asset's details. Nothing is kept on the
    phone beyond the HTTP cache.
  - **Backup**: log in as a device, ask for access to all photos, switch background upload on,
    and show what happened: when the last photo reached the server, how many are being sent and
    how many the system has held back, what is waiting, and what failed (D23 S6). Switching on
    asks once: photos from now on, or everything. With everything, older photos are checked
    against the server's `has` while the app is open, so what the server already holds (from
    Takeout, a watched folder) is not sent again; an original only in iCloud is sent unchecked.
    When the server stops accepting the phone's token, backup stops and says so, and "Log in
    again" keeps what is waiting. With access limited to selected photos, or background upload
    off, the app sends photos itself while it is open, through a background `URLSession`.
- `UploadExtension` (`app.fotela.ios.upload`): the system calls it, also while the phone is
  locked. It retries and acknowledges finished upload jobs, reading the server's
  `Fotela-Outcome` from the response headers, and makes jobs for photos taken after background
  upload was switched on.
- `Shared/`: compiled into both, with the core's Swift bindings. Settings and `events.jsonl`
  live in the App Group `group.app.fotela.ios`; the device token in the keychain under the same
  group.

Background uploads need the server's resumable upload routes and its `104`, so the server must
sit behind a proxy that forwards a `104` (Caddy, Tailscale serve), not nginx (see the app
contract). `BackgroundUploadURLBase` in the extension's `Info.plist` comes from the build setting
`FOTELA_UPLOAD_URL_BASE` in `Local.xcconfig`.

## Building

The Rust core is built into `Generated/` (an XCFramework and the Swift bindings UniFFI writes),
and XcodeGen generates the project; neither is checked in. You need the Rust targets
`aarch64-apple-ios` and `aarch64-apple-ios-sim` (`rustup target add …`).

```sh
brew install xcodegen
cd ios && cp Local.example.xcconfig Local.xcconfig   # then fill in the team and the server
./build-core.sh                                      # again after core/ changes
xcodegen generate
xcodebuild -project FotelaBackup.xcodeproj -scheme FotelaBackup -destination 'generic/platform=iOS Simulator' build CODE_SIGNING_ALLOWED=NO
```

For a phone, build with `-allowProvisioningUpdates`.

## Not tested

Built for the simulator only. Nothing of the first version has run on a phone or against a
server yet: the extension on iOS 27 through its new entry point, everything on iOS 26.x, the
revoked-token path (it needs a server with `Fotela-Code`, fotela's `fotela-code-header` change),
the check of older photos, the app's own uploads, the Photos tab and the viewer. It is also not
measured whether the system keeps a job's `Authorization` header readable (the job loop reads it
to tell jobs made with an older token).

Known gap: with access limited to selected photos and "everything", the older photos are listed
once, from those selected then. Photos selected later, or full access granted later, do not add
older photos to the list.
Measure from a Release build that is not attached to Xcode: background work behaves differently
under the debugger.

What both apps must do alike lives in the core, not here: the upload headers and route, reading
the server's answer, the event log's format and what it says (`Ledger`: what is on the server,
what failed, when the last photo arrived), and the content hash. The Swift side talks to Photos,
the keychain, the network and the screen.
