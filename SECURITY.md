# Security policy

The fotela apps put a phone's photos on a server the person runs themselves, and keep a login to
that server on the phone. They have never been audited, their releases are early ones (0.x), and
they are one person's project. Treat them accordingly when you decide what to trust them with.

## Reporting a vulnerability

Do **not** open a public issue. Report privately, through one channel, not both:

1. **GitHub private vulnerability reporting**: the [Security
   tab](https://github.com/fotela-app/fotela-apps/security/advisories/new) of this repository. This
   is the preferred way: the report, the fix and the advisory stay in one place, and it is private
   until the fix ships.
2. **Email**: security@fotela.app. Use it if GitHub is not workable for you; the Security tab above
   reaches the same person.

A problem in the server (`fotela serve`, its routes, the web page) goes to
[fotela's Security tab](https://github.com/fotela-app/fotela/security/advisories/new) instead. If
you are not sure which side it is on, report it here and say so.

## What a report needs

- What an attacker gains, and what they need in order to gain it: the phone in their hand, locked
  or unlocked; another app on the same phone; a place on the same network; control of a server the
  person logs in to; or nothing at all.
- Steps that reproduce it, and confirmation that you ran them.
- The app's version and where it came from (App Store, TestFlight, the APK from a release, or built
  from source), the phone and its iOS or Android version, and the server's version.

Remove private photos, real addresses and account details from anything you attach.

### How to write it

1. **Overview first, written for the public**: what is affected and what an attacker can do, in a
   few sentences. If the report is confirmed, this text becomes the description of the advisory,
   so write it without code names or private details.
2. **Then the details**: the reproduction steps, the code you looked at, and a fix if you have one.

Give the severity the issue really has. A high score does not make the fix arrive sooner.

## What happens next

- The report is read and answered. One maintainer, so expect days, not hours.
- A confirmed problem is fixed on `main` and ships in the next release of the app it affects. Older
  releases get no backports. A store's review can add days before an iPhone release reaches people.
- An advisory is published when the fixed release is out, or earlier if the problem is already
  public.
- Credit is given unless you ask otherwise. There is no bug bounty, and no payment.

## Scope

**In scope.** Anything in this repository: the iPhone app and its upload extension, the Android app,
and the Rust core they share. That includes how they keep the login, which addresses they will talk
to, what they send and to where, signing a browser in with the phone, and a way for another app or
another person to reach the photos or the login.

**Out of scope.**

- **Plain http on the person's own network.** The apps accept `http://` only for a private or
  link-local address, a `.local` name or a Tailscale address (the core's `check_server_address`),
  so that a server at home needs no proxy. Every other address must be `https://`. That http on such
  a network can be read by others on it is a documented choice, not a vulnerability; a way to make
  the apps send over http to any other address is.
- **The upload address in the iPhone app.** iOS requires one fixed `BackgroundUploadURLBase`, so the
  app names `https://fotela.app` there and each upload goes to the person's own server
  ([`ios/README.md`](ios/README.md)). This is known; a way for a photo to actually reach
  `fotela.app` or any server other than the person's is in scope.
- **A phone that is unlocked in the attacker's hands, jailbroken or rooted.** The apps rely on the
  phone's own protection of its storage. A way around the unlock the apps ask for before signing a
  browser in or setting a new password is in scope.
- **A server the person chose to log in to.** That server receives their photos by design. A way for
  a server to reach more than the app sends it, or to run code on the phone, is in scope.
- **A vulnerability in a dependency**, unless the apps use it in a way that makes it exploitable
  here. Report those upstream.
- **Automated scanner output with no demonstrated impact.**

## Everything the apps already assume

These are documented and are not secrets. A report about one of them gets a doc fix, not an
advisory.

- The login to the server is a device token. On iPhone it is in the keychain, for this phone only; on Android it is kept
  encrypted with a key in the Android Keystore, in a file Android is told to leave out of its
  backups. The password is sent once, to log in, and is not kept.
- Before signing a browser in, and before setting a new password, the app asks for what unlocks the
  phone: Face ID, Touch ID or the passcode on iPhone, the phone's screen lock on Android.
- The apps talk only to the server the person set up: no analytics, no crash reporting service, no
  remote configuration.
- The Android app sends every request through one client that never follows a redirect.

## Reports written by an AI agent

AI tools are fine for finding a problem. You are responsible for the report either way.

- Reproduce it yourself, and say that you did.
- Read it before you send it. A report you have not read will be closed.
- Keep it short and specific. A wall of generated text is not a report.
- Do not mass-submit generated reports.

## Disclosure

Tell the maintainer before you publish, and before you request a CVE. Sixty days from the report is
the expectation; if a fix takes longer, the maintainer will say so and why. If a fix ships sooner
and people can update, publishing sooner is fine.
