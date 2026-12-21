# Contributing to fotela-apps

The iPhone and Android apps of fotela are a small project with one maintainer. Bug reports, ideas
and proposed fixes are welcome as issues. Pull requests are open to collaborators only: GitHub
refuses a pull request from anyone else. Please read this page first: it says what saves a round
trip, and what gets a pull request closed.

`CLAUDE.md`, `ios/README.md` and `android/README.md` hold the rules this page points at. Read them
when a change touches code; this page is the short version.

## Before you start

- **If you are not a collaborator, an issue is the whole contribution.** Describe the bug or the
  change, and how you would fix it. The maintainer writes the change, or asks you questions in the
  issue.
- **Collaborators open an issue first** for anything larger than a small fix: a new screen, a
  change to how backup works, a new dependency. Wait for a yes before you write it. A bug report
  is not a go-ahead.
- **A change the server does not offer starts in the server.** The apps use only what
  [the app contract](https://github.com/fotela-app/fotela/blob/main/docs/reference/app-contract.md)
  names. If the app needs a route, a field or a status code the contract does not have, open the
  issue in [fotela](https://github.com/fotela-app/fotela) first.
- A problem with the server itself (the web page, `fotela serve`, the install) belongs in
  [fotela's issues](https://github.com/fotela-app/fotela/issues), not here.

## Set up and check

The core is a Rust crate (Rust 1.91 or newer) that both apps call through UniFFI. The checks that
CI runs, and that a pull request is expected to pass:

```sh
cargo fmt --all --check
cargo clippy --all-targets --all-features -- -D warnings
cargo test
cargo deny check                                     # licences and advisories

android/build-core.sh                                # the core for Android; again after core/ changes
(cd android && ./gradlew test :app:lintDebug :app:assembleDebug)
```

The iPhone app is built with Xcode and XcodeGen on a Mac; the steps are under "Building" in
[`ios/README.md`](ios/README.md). CI does not build it, so a change to `ios/` says in the pull
request what was built and run, and where (simulator or phone, and which iOS).

Some tests need an emulator, a phone or a running `fotela serve`. They say `NOT TESTED` when that is
missing, so a pass that skipped them is visible in the log. [`android/README.md`](android/README.md)
says how to give them one.

## What makes a good pull request

This section and [Review](#review) are for collaborators.

- **One change per pull request.** Unrelated reformatting, a second fix or a dependency bump in the
  same branch makes the diff hard to read and it will be sent back.
- **A test with the change**, unless the change is documentation or only moves pixels. Tests state
  the property in the name: `a_photo_the_server_already_has_is_not_sent_again`, not `testUpload`.
- **The README changes in the same pull request** when the change alters what it says: what the
  app does, how it is built, or what was tried and where.
- **The apps share no UI code.** Shared logic goes in `core/`, shared data in `shared/`, and nothing
  platform-specific goes in either.
- **No new dependency without a word first.** `deny.toml` is an allow-list of licences, and a new
  licence is the maintainer's decision. This holds for Swift packages and Gradle libraries too.
- **No new connection.** The apps talk only to the server the person set up: no analytics, no crash
  reporting service, no remote configuration.
- **A backup failure is never silent.** A change to sending keeps the app saying when the last photo
  reached the server, what is waiting, and what failed.
- **`fotela-protocol` stays pinned.** Moving its pin in `Cargo.toml` is a commit of its own that
  says why.
- **The pull request title is the message.** History is merge commits, so write the title as a
  sentence about the change.

## AI use

AI tools are allowed as a tool. The person who signs the pull request is responsible for it.

- **Read the whole diff.** You must be able to answer questions about every line, including lines
  written by an agent. A pull request that looks like unreviewed agent output may be closed without
  review.
- **Disclose it** in the pull request template. One line is enough: what was generated, and what
  you reviewed.
- **Do not send agent-written issues, comments or review replies** on another person's behalf.
- **Do not have an agent open pull requests on its own.** Autonomous agents may be used as a tool by
  you; they may not act as a contributor.

## Review

- One maintainer reads pull requests. Expect days, not hours, and do not tag for speed.
- A review may ask for a smaller change, or say no. That is not a comment on the report.
- A pull request with no activity for about a month may be closed. Reopen it or open a new one when
  you come back; nothing is lost.
- The maintainer merges, and merges when it suits the project.

## Reporting a bug

Open an issue with:

- what you did, what you expected, and what happened instead, with the words the app showed;
- the app's version (under About) and where it came from (App Store, TestFlight, the APK
  from a release, or built from source);
- the phone, and its iOS or Android version;
- if a server is set up, its version (`fotela --version`) and how the phone reaches it: the home network,
  Tailscale, or https through a proxy (which one);
- for backup: whether the app was open, closed or the phone locked, and what the app's backup status
  said.

Do not attach private photos, or screenshots that show a real library or real people. A screenshot
of the problem against a library of a few synthetic or free photos is better.

## Security

Do not open a public issue for a vulnerability. See [SECURITY.md](SECURITY.md).

## Code of conduct

[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).

## Licence

The project is AGPL-3.0-only ([LICENSE](LICENSE)), with one additional permission for app stores
([APP-STORE-PERMISSION](APP-STORE-PERMISSION)). By sending a pull request you agree it may be
distributed under those terms, the additional permission included. There is no CLA and no DCO
sign-off today, so the project cannot be relicensed later without asking every contributor.
