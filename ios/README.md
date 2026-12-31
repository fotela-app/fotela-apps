# ios

The iOS app: sync of the phone's photos to a fotela server (0.1.0 or newer), and the server's
libraries to look at, read online. Its first release is 0.2.0 (see "Releasing" and, for what was
and was not tried, "Tested and not" below).

Swift 6 and SwiftUI, iOS 26.1 and newer. The extension speaks both of Apple's protocols:
`PHBackgroundResourceUploadJobExtension` on iOS 27, the deprecated
`PHBackgroundResourceUploadExtension` before it. Several PhotoKit calls arrived later in 26.x;
where one is missing the app falls back (the event log stands in for the job list before 26.5,
the server's answer headers are read only from 26.4). Two targets:

- `FotelaBackup` (`app.fotela.ios`): opens on the phone's own photos, with no server needed. The
  avatar at the top of Photos sets up sync: log in as a device, then (once) choose what to back
  up. The server's connection matters only for sync and for what the server keeps; with no
  server set up, Albums and Search say "Set up sync". Once set up, the server's tabs read the
  library viewed (chosen in the account sheet; backup always goes to the library chosen at
  login). Nothing of the server's is kept on the phone beyond the HTTP cache.
  - **Photos**: the phone's photos and videos from PhotoKit, newest first, days in justified rows
    as on the web page with a month scrubber, read again when the phone's library changes; a tap
    opens a viewer that swipes, zooms, plays videos and, while held, Live Photos, and shares the
    file. Once sync is set up, a crossed cloud marks each photo sync is meant to send whose file the
    event log does not know to be on the server; it goes when the file arrives. Once sync is set up, the
    menu under the title switches to a library on the server: months loaded as they come into
    view, and Select (or "Select day") to share originals, add to an album, favourite, tag or
    move to the trash. A tap there opens the server's viewer: it swipes, zooms, plays videos and
    Live Photos (while held) from `/o/`, and its Details sheet changes the title and the time taken.
  - **Albums**: the People strip when the library finds faces, Favourites and the albums, one
    album with Rename, Delete, Remove from album and its sharing sheet ("Shown to": chosen
    people and groups, while its switch is on; and a collect link: anyone with it adds photos without an account,
    which wait, in a card on the sheet and a screen of their own, until someone who may change
    the library lets them in or leaves them out to the Trash for 30 days); then Shared with you, Tags, No date and Trash (restore only: nothing is
    deleted for good from the phone). A person in photos can be linked to a member of the family.
  - **Logging in**: "Scan a code" reads the QR code a signed-in browser shows: click your
    name, then find "Add a phone" (`fotela://phone#o=<server>&c=<code>`, from servers newer than 0.1.0); the
    Camera app opens the same link in the app. Either way the app first asks "Log in to photos.example?", and nothing goes to that
    server before the yes. The camera is asked for when "Scan a code" is tapped; refused, switched off
    or missing, the button says so, and the server's address, a login name and a password can be typed
    below it. The scanner (VisionKit, QR codes only) goes on after a code that is not one of "Add a
    phone" and says what it was. A phone that is logged in says so and leaves the code unused. "Log
    in again" takes a code too: of the same server, told before it is used, and of the same account,
    told after; a device made with someone else's code is removed again and the phone keeps its own
    account and what waits. The setup screen names the account and the server before anything is
    sent. The code is not saved, logged or shown.
  - **Family & friends** (from the account sheet, for every account): the people on the server
    and the family's members without an account, with their relationship to you and a filter by
    group. An administrator invites (a link and its QR code, shown again until it is taken back
    or used), and for each account changes the role and the end date, turns it off and on, makes
    a reset link and removes it, choosing who takes the libraries it owned. Making
    someone an administrator, inviting one and making a reset link ask for the administrator's own
    password once the server answers that it wants it (`current_needed`), so a server from before it
    asked works as it did; the link of an administrator's invitation is then shown only when it is
    made. A library's row in
    the account sheet shares it with people and groups; Shared with you lists what others share
    with this account, marks what is new and leaves it. After the first login, "Is one of these
    you?" offers the people the library found, once.
  - **Search**: where the server lists the feature `search` (fotela 0.1.0), the photos nearest to
    what is typed, as the web page's search panel shows them: Filters (From, To, a named person,
    favourites only), how many were found and how many search has not looked at yet, square tiles
    opening the viewer, Show more, and why search cannot be used when it cannot. Only the likely
    matches are shown at first (the server's `likely`, since 2026-12-18; an older server's answer
    counts every photo), then "Show less likely matches" shows the rest under a heading. The words are
    searched once typing rests half a second, or at once on Search, and are never logged. The names
    of tags, albums and months that match follow, found on the phone; a server without the
    feature gets the names alone.
  - The avatar opens the account sheet: the backup's state and switches, the library viewed, the
    server, and logging out. Backup asks for access to all photos and switches background upload
    on, and shows what happened: when the last photo reached the server, what is being sent,
    held back by the system, waiting, and what failed (D23 S6). Switching on asks once: photos
    from now on, or everything. With everything, older photos are checked against the server's
    `has` while the app is open, so what the server already holds (from Takeout, a watched
    folder) is not sent again; an original only in iCloud is sent unchecked. When the server
    stops accepting the phone's token, backup stops and says so, and "Log in again" keeps what
    is waiting. With access limited to selected photos, or background upload off, the app sends
    photos itself while it is open, through a background `URLSession`. The event log is shown in
    debug builds only.
  - Organise actions appear only where the account may write to the library viewed.
  - **Signing a browser in**: the login page of a fotela server shows a QR code of
    `fotela://sign-in#o=<server>&c=<code>` (and the same link as a button on a phone); the Camera
    opens it in the app (the URL scheme `fotela`). The sheet says which browser asks, from which
    address and when, and offers three numbers: the person taps the one the browser shows, after
    Face ID, Touch ID or the passcode, and the browser is signed in as this phone's account. A
    wrong number ends the request; "Not me" refuses it. A link for another server, an ended code
    and a phone without sync set up each say so. The code is kept only in the sheet's state.
  - **New password** (account sheet, under Account): after Face ID, a new password; without
    the old one on a phone that logged in with it, for a person who forgot it, and with the current
    one on a phone a code added. Every other device and browser of the account is signed out; this
    phone keeps its token.
- `UploadExtension` (`app.fotela.ios.upload`): the system calls it, also while the phone is
  locked. It retries and acknowledges finished upload jobs, reading the server's
  `Fotela-Outcome` from the response headers, and makes jobs for photos taken after background
  upload was switched on.
- `Shared/`: compiled into both, with the core's Swift bindings. Settings and the event logs
  live in the App Group `group.app.fotela.ios`; the device token in the keychain under the same
  group. There is one event log for each server, login and library (`events-<hash>.jsonl`), so
  a photo sent to one is still sent to another, and logging in again to the same one finds its
  record. The single `events.jsonl` of earlier builds goes to the account logged in when the
  new build first runs, or is put aside (`events-before-0.1.0.jsonl`) if nobody is.
- An upload counts as sent only when fotela's answer says so (`Fotela-Outcome`): a 2xx without
  it came from something between, such as a hotel's login page, and the photo is sent again.
  Before iOS 26.4 a system job's answer cannot be read, and its "succeeded" is believed. Only
  fotela's `log_in` asks the person to log in again; a 401 without it is a server that did not
  answer.
- `FotelaBackupTests`: unit tests of those decisions, which run in the simulator.

The server address is `https://`, or `http://` when it stays off the internet: a private or
link-local address (10.x, 172.16–31.x, 192.168.x, 169.254.x, fc00::/7, fe80::/10), a `.local`
name, or a Tailscale address (100.64.0.0/10), so `fotela serve` can be reached on the home
network or over Tailscale with no proxy in front. The rule is the core's
`check_server_address`; iOS's own https requirement is off (`NSAllowsArbitraryLoads`), because
its local-network exception does not cover Tailscale's addresses (seen in the 27.2 simulator:
with only `NSAllowsLocalNetworking`, http to 192.168.x and `.local` loaded and to 100.x was
refused). The phone asks for local network access the first time it reaches a home-network
address.

Background uploads need the server's resumable upload routes and its `104`; `fotela serve` sends
the `104` itself, and a proxy in front must forward it (Caddy, Tailscale serve), not nginx (see the
app contract). iOS requires a `BackgroundUploadURLBase` in the extension's `Info.plist`, fixed when
the app is built. Nobody's server can be in an app for everyone, so it is `https://fotela.app`
(`FOTELA_UPLOAD_URL_BASE` in `project.yml`), and each job goes to the person's own server. Apple says
only that the key is for "network access validation"; on iOS 27.2.1 uploads went through with another
host there (2026-12-02). It must be tried on a phone before each release and on each new iOS: if Apple
ever holds jobs to it, background sync stops and only sync with the app open is left.

## Building

The Rust core is built into `Generated/` (an XCFramework and the Swift bindings UniFFI writes),
and XcodeGen generates the project; neither is checked in. You need the Rust targets
`aarch64-apple-ios` and `aarch64-apple-ios-sim` (`rustup target add …`).

```sh
brew install xcodegen
cd ios && cp Local.example.xcconfig Local.xcconfig   # then fill in the team
./build-core.sh                                      # again after core/ changes
xcodegen generate
xcodebuild -project FotelaBackup.xcodeproj -scheme FotelaBackup -destination 'generic/platform=iOS Simulator' build CODE_SIGN_IDENTITY=- CODE_SIGN_STYLE=Manual DEVELOPMENT_TEAM=
# the unit tests (FotelaBackupTests), in a simulator:
xcodebuild test -project FotelaBackup.xcodeproj -scheme FotelaBackup -destination 'platform=iOS Simulator,name=iPhone 17' CODE_SIGN_IDENTITY=- CODE_SIGN_STYLE=Manual DEVELOPMENT_TEAM=
```

(Signed ad hoc rather than not at all: without its entitlements the app stops at launch, having no App
Group.)

For a phone, build with `-allowProvisioningUpdates`.

## Releasing

`./testflight.sh` builds the core, generates the project, archives a Release build and uploads it
to App Store Connect (`--no-upload` exports the `.ipa` into `build/export` instead). It signs as
the Apple account in Xcode › Settings › Accounts, or as an App Store Connect API key when
`FOTELA_ASC_KEY_ID` and `FOTELA_ASC_ISSUER` are set; the app record for `app.fotela.ios` must
already exist in App Store Connect. The build number is the UTC time (`YYYYMMDDHHMM`) unless
`FOTELA_BUILD` says otherwise, and must be higher than every one before. It uploads only what is
committed. The same build goes to TestFlight and to the App Store.

1. The version is the same in `Cargo.toml` (`[workspace.package]`) and `project.yml`
   (`MARKETING_VERSION`). The server's release comes first: pin `fotela-protocol` to its tag.
2. `cargo fmt --all --check`, clippy, `cargo test` and `cargo deny check`, then `./testflight.sh`.
3. On a phone, with that build from TestFlight: log in, sync a photo with the app closed, browse,
   and sync again from an update of the version before.
4. Push the commit the build was made from and tag it `ios-v<version>`: the licence asks that the
   source of what is shipped can be had, and About fotela in the app points at this repository.
5. In App Store Connect choose the build, fill in the page from
   [`app-store/listing.md`](app-store/listing.md), and send it to review.

The licence texts in About fotela come from `build-core.sh`: `LICENSE`, `APP-STORE-PERMISSION` and, from
`scripts/crate-licences.py`, those of the Rust crates in the app. A crate with no text stops the
build.

## Tested and not

On the maintainer's iPhone, with TestFlight builds up to 2026-12-18 and as they reported it: new
photos synced with the app closed; Photos, Albums, the viewer and Details against their server; a
browser signed in from its QR code; search, Family & friends and sharing.

On iOS 26.1, in the simulator only (2026-12-18, Debug build, by screenshot): the app starts, logs in
and shows Photos and the viewer with the phone's photos, Albums, Search, the account sheet and its
pages, and with the app open it sent all 8 photos to a local server. **Not on any phone with iOS 26**: the upload extension's older entry point, which the simulator
cannot run, has never run at all.

Not yet tried for a release: background sync with `https://fotela.app` as the upload address, the redesigned
account sheet and About fotela tapped through, and VoiceOver.

Sync answers and one log per account (2026-12-20, iOS 27.2 simulator, Debug build, two scratch
servers from fotela's `main` on plain http, logged in with `FOTELA_DEBUG_LOGIN`): the simulator's
12 files went to the first server, each logged `imported` in that account's own log; with the
settings and keychain cleared and a login to the second server, the same 12 went there too; a
login again to the first found its log and sent nothing. A log left by an earlier build, with
nobody logged in, was put aside. `FotelaBackupTests` pass in the 26.1 and 27.2 simulators. Not
tried: logging out with the account sheet (the walk cleared the settings instead), a 401 or a
2xx from a proxy, the upload extension's jobs, and whether a job's answer on a phone carries
`Fotela-Outcome` (if iOS drops it, every background upload is sent again on each run).

Live Photos (2026-12-30, iOS 27.2 simulator, Debug build, one synthetic Live Photo on the phone and on
a local server, by UI tests that press the screen): held, it played in both viewers, and lifting
brought back the still and left the bars; a swipe still turned the page, and in the phone's viewer a tap,
a double tap, a pinch and a pull down did what they did before. The system's log shows its sound played
at full volume in both; nobody has listened to it. Not tried: a phone, with its silent switch and with
music playing; a Live Photo that is only in iCloud; and a hold that starts on a face's box.

The rest of this section is dated notes from building each part; "nothing on a phone" in them is
older than the paragraph above.

In the iOS 27.2 simulator, against a
local server with synthetic pictures behind a TLS proxy, these were walked through: logging in,
setting up, Photos, Albums, one album, the viewer, Details (a title set and recorded), Search,
the account sheet, Trash and restoring from it, and selecting photos to favourite them. Not yet:
the revoked-token
path (it needs a server with `Fotela-Code`, fotela's `fotela-code-header` change), the check of
older photos, the app's own uploads, the other selection actions, the sharing sheet, and album
rename and delete. It is also not
measured whether the system keeps a job's `Authorization` header readable (the job loop reads it
to tell jobs made with an older token).

The phone's own photos (Photos with no server, and the "Set up sync" sheet) were seen in the iOS
27.2 simulator with 14 and with 3,006 photos (read in 95 ms and laid out in 154 ms for 3,006, off
the main thread, Debug build): the grid, the viewer, the sheet logging in and moving on to "Sync
this phone", sync sending all 14 to a local server, the server stopped (Photos unchanged, the
avatar marked), the server's library chosen instead, Albums and Search before setup, and access
denied; with 1,006 photos, new photos marked while the server was down and the marks gone, with
the app open, once it answered again. Not yet: scrolling and the month scrubber with that many photos, a real phone's library
(iCloud-only originals, tens of thousands of photos), the in-app request for access, access
limited to some photos, Share from the phone's viewer, the title menu and logging out tapped by
hand.

Family and friends, sharing and collect links were walked through in the iOS 27.2 simulator
(light, Debug build) against a local server with three accounts, faces on, and synthetic
pictures: "Is one of these you?" after the first login; the family list with its group filter;
an invitation made (QR code and link), shown again and taken back, and one joined; an account
turned off and on, a reset link made, an end date shown; a library shared with a group, seen as
another account in Shared with you with its dot, and left; a person in photos shown linked to a
member and then unlinked; a collect link made, two photos added as a guest, one let in, one left
out to the Trash, the link switched off and the guest refused. In dark mode the family list and
one person read well. Not yet: anything on a phone; the pop-up menus (relationship, role, end
date, a person's "Who is this?"), which the simulator window used could not tap, so linking a
person was done through the server (the half-height sheets, choosing who takes a removed account's
libraries and picking whom to share a library with, take a tap once dragged to full height, and
were walked that way up to the last question); refusing to leave
the library the phone syncs to; joining in Safari.

Text follows the text size chosen in Settings throughout the app (`scaledFont` in
`Design/Theme.swift`: the designed size at the default, scaled with the nearest system text style
otherwise); only glyphs inside shapes of a set size (avatars, badges on thumbnails, the month
scrubber) keep a fixed size, each marked `// fixed:`. An end date (a collect link, an invitation,
an account) is the start of a day on the phone's calendar, and is shown as the phone's day. Seen in
the simulator at the default size in light and at the largest accessibility size in dark: Photos,
the viewer, Albums, the album's share sheet with its link on and off and photos waiting (Look, and
the Leave out question), the account sheet, the family list and a family member's page, the
invitation form, People and a person, the Trash and Search. At the accessibility sizes a family row
and a person's heading put the picture above the name, People is two across, an end's title goes
above its menu, the Trash's restore button no longer covers the last photos, and the viewer's and
the selection's icon bars stop growing at the largest standard size. Not seen at the largest size:
the review screens, setup and login, the invitation's sheet, Shared with you and Devices; VoiceOver
was not tried. No end was chosen in the simulator (its menu cannot be tapped there); the core's tests
cover the day it picks.

The screens were then compared with their design side by side in the simulator (default size,
light) and brought to it: the title on the row of Photos' and Albums' buttons, Search's field at the
bottom with a close button (the app's own: the tab bar's search field does not show on every iOS),
Trash's restore button and an album without the tab bar, the family pages, the invite form, the
account sheet's head, "Is one of these you?" and "Who is this?". The changed screens were seen
again at the largest size. Debug builds open pages without taps: `FOTELA_DEBUG_TAB` (photos,
albums, search), `FOTELA_DEBUG_SEARCH` (words already typed in Search), `FOTELA_DEBUG_GROUP` (with `FOTELA_DEBUG_OPEN=family`: `new`, or a group's name to edit it), `FOTELA_DEBUG_ACCOUNT`, `FOTELA_DEBUG_SETUP`, and with the account sheet
`FOTELA_DEBUG_OPEN` (family, shared, devices, password, notsent, about, licences, name, server, `share:<slug>`, `person:<account id>`, invite, review,
isthisyou, link, trash, people, album), `FOTELA_DEBUG_SCROLL` (library, server) and `FOTELA_DEBUG_SYNC` (stopped, paused,
unreachable, sending, held, access, noaccess, choose, failed, synced, nothing: the sync card in that state); `FOTELA_DEBUG_SIGN_IN=<link>` opens a sign-in link as
the Camera would, once logged in (`simctl openurl` stops at the system's "Open in fotela?"
question; a link opened by a UI test, `XCUIDevice.shared.system.open`, does not); `FOTELA_DEBUG_SCAN=<texts>`
stands in for the camera, which the simulator lacks: texts separated by spaces, read one every two seconds,
the last staying in view; `FOTELA_DEBUG_CAMERA` (refused, restricted) says the camera cannot be used;
`FOTELA_DEBUG_SLOW_READ=<seconds>` makes each status read
that slow, as on a phone with a big library. Not compared: login, the review screens with questions, the
relationship menu's items, shared albums' covers in the account sheet, and Search with the
on-screen keyboard up.

Signing a browser in and setting a new password (2026-12-15) were seen in the iOS 27.2 simulator
against a local server from fotela's `main` behind Caddy: the link opened (`simctl openurl`
reaches the system's "Open in fotela?" question, so the scheme is registered; the sheet itself was
opened with `FOTELA_DEBUG_SIGN_IN`), the browser named "Chrome on Windows" with its address and
time, three numbers one of them the browser's, the sheet at the largest text size in dark, a
link for another server with its message, and the new-password page. Not yet, because nothing
could be tapped in that session: Face ID, a number tapped and the browser signed in, a wrong
number, "Not me", an ended code, and a password set; and nothing on a phone (the Camera reading
the QR code above all). The core's tests cover the link, the bodies and the answers; the server's
cover the routes.

Plain http (2026-12-17): in the 27.2 simulator a build with this setting loaded
`/api/v1` over plain http at a home-network address and at a Tailscale address, from a fotela `serve`
listening on 0.0.0.0; the core's tests cover which addresses the login takes. Not yet: logging in
over http by hand (the simulator window could not be driven in that session), anything on a
phone (the local network question above all), and whether Apple's background uploads accept an
`http://` `BackgroundUploadURLBase`.

Photo search (2026-12-17) was seen in the iOS 27.2 simulator against a scratch server from fotela's
`main` with the EmbeddingGemma 2 pack and ten synthetic pictures, over plain http, opened with
`FOTELA_DEBUG_LOGIN`, `FOTELA_DEBUG_TAB=search` and `FOTELA_DEBUG_SEARCH`: "a red picture" put the
red picture first, "一张蓝色的图片" the blue one; photos sent from the phone a moment before were
counted as not searched yet; with the model taken away, "Search cannot be used now:" and the
server's reason, with the administrator's note; dark at the largest accessibility size ("flower"
put the flowers first). The server's answers to the filters (a From day kept the six dated photos,
a range before them none), a second page, a person it does not have (404) and a cursor of another
model (410) were checked with curl; the
core's tests cover the requests and how each answer is read. Not yet, because this machine has no
Simulator window to tap: the Filters opened and set, a result opened in the viewer, Show more, and
a search started again after a 410; and nothing on a phone.

Likely matches (2026-12-18): the core reads `likely` (tests with and without it) and the app builds;
the same rule was seen working on the web page in Chrome against a server holding 3,600 photos
("bird": 60 likely, the most counted, then the rest; pages of 60 so they come at once). Not seen in the app, for the same reason: nothing could be tapped.

Groups (2026-12-18): an administrator makes, renames, fills and removes groups of accounts from
Family & friends, as on the web page: a "New group" chip after the group chips, the group's note
and "Edit the group" when one is chosen, and a sheet with the name, who is in it, Make the group or
Save, and Remove the group after a question saying what stops being shared. A name another group
has (409) is said so. Seen in the iOS 27.2 simulator against a scratch server from fotela's `main`:
the chips with "New group", the edit sheet with the members ticked, the new sheet in dark. The
server's answers to the bodies the core builds (make, a taken name, change the members, remove)
were checked with curl; the core's tests cover the bodies (only what changed is sent, nothing when
nothing did). Not yet, because nothing could be tapped: Save, Make the group and Remove pressed in
the app; and nothing on a phone. The Family page is now read again once the server is reached, so
opened at launch it no longer waits for the next change.

Settings (2026-12-18): the account sheet and the pages it opens were redesigned the way the web
page's Settings were: the person on one row, then a status card for sync (a badge in its tone, one
line, a line more, and the one action the state needs: Log in again, Resume sync, Send what's
missing, Allow access, Open Settings, Choose…), then rows with a symbol, a label, a short hint and
a value or switch. The shared albums' covers left the sheet (Shared with you keeps its count and
dot); "Sync this phone" and "Background upload" became one switch, "Sync in the background"; with
one library, the library shown and the one this phone syncs to are one row; Server status opens
from the Server row. Not sent, Devices, Server status and New password lost their paragraphs: what
matters stays as a hint or beside its button (password change, Revoke). Failures not yet retried
turn the card red ("2 photos failed", See what failed) instead of "Up to date". Seen in the iOS
27.2 simulator against a scratch server, Debug build, by screenshot only: every card state (forced
with `FOTELA_DEBUG_SYNC`) in light, the sheet and the four pages in light and dark, the library
menu with two libraries (closed), and at the largest accessibility size the sheet from top to
bottom and all four pages: there the card's badge, the person's initial, a device's badge and the
memory and disk figures go above their words, and a row's hint stays under its title. Not yet:
anything tapped (the switches, the library menu opened, the dialogs, Resume, Open Settings), the
states reached for real rather than forced, VoiceOver, and anything on a phone.

Logging in with a code, the current password and an administrator's own password (2026-12-21) were
walked through in the iOS 27.2 simulator (Debug build) by a UI test that taps, against local servers
of fotela over plain http, one of them a build that asks for the administrator's own password. Links were
opened as the system opens them: with the app closed, over the login screen, over the scanner, over the
account sheet and over an open question. Tried:

- Logging in with a code: a used code; a server that does not answer; too many attempts, and the same
  code used after the wait; a link the app does not know; a logged-in phone, whose code still worked
  elsewhere; no connection to the server before the yes; the code in none of the app's files or log
  lines; the question cancelled, swiped away, and kept while the phone turned dark and its text grew.
- "Log in again" with another server's code, another account's (its device was gone again from that
  account), its own code and the typed password, after which the photos that waited were sent. The typed
  first login, wrong and right.
- The scanner's screen and sentences with `FOTELA_DEBUG_SCAN`, and the refused and restricted camera with
  `FOTELA_DEBUG_CAMERA`.
- A new password on a phone added by a code: wrong, right, too many attempts, and the field appearing when
  only the server asks; and without the field on a phone that typed its password.
- The role: cancelled, swiped away, wrong, too many attempts and right. The reset link: cancelled, wrong and
  right. An administrator's invitation: cancelled and right, its link gone when opened again. The roles and
  invitations were compared with the server's own lists. All three also on a server that refuses `current`
  as an unknown key, where nothing is asked.

The screens and messages were seen in light, dark and at the largest text size; there the scanner's own
words stop growing before the accessibility sizes, or they would cover what the camera sees.

People a sign-in service signs in, who have no password on the server (2026-12-25), in the same simulator
with a UI test that taps, against fotela's `main` with a stand-in for the service: a typed password points
to the code, at the first login and at "Log in again"; a code logs in, also after the phone was revoked; the
account sheet says where the password is changed; an administrator is offered no reset link for them. Someone
with a password on the same server is still offered both. `FOTELA_DEBUG_SCAN` stood in for the camera.
Such an administrator who makes or invites an administrator, or makes a reset link, is told to do it on
fotela's web page, on the page that was open, and nothing is changed; that was against a server which asks
for it (403 `sign_in_again`).

Not yet, because the simulator has no camera: **the scanner itself**, that is VisionKit reading the code
off a screen, the system's camera question, and Open Settings after a refusal; the Camera app opening the
link and its "Open in fotela?" question. Nor: a code of an account that may not upload to any library, a
device that cannot be removed again after someone else's code, 50 devices on one account, VoiceOver, https,
and anything on a phone.

Known gap: with access limited to selected photos and "everything", the older photos are listed
once, from those selected then. Photos selected later, or full access granted later, do not add
older photos to the list.
Measure from a Release build that is not attached to Xcode: background work behaves differently
under the debugger.

What both apps must do alike lives in the core, not here: the upload headers and route, reading
the server's answer, the event log's format and what it says (`Ledger`: what is on the server,
what failed, when the last photo arrived), and the content hash. The Swift side talks to Photos,
the keychain, the network and the screen.
