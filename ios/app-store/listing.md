# The App Store page

What App Store Connect asks for, ready to paste. It must match what the app does: a change here
follows a change in the app, not the other way round.

| Field | Value |
|---|---|
| Name | fotela |
| Subtitle (30) | Your photos, on your server |
| Bundle id | `app.fotela.ios` |
| Primary category | Photo & Video |
| Secondary category | Utilities |
| Price | Free, no in-app purchases |
| Privacy policy | https://fotela.app/privacy |
| Support URL | https://github.com/fotela-app/fotela-apps/issues |
| Marketing URL | https://fotela.app |
| Copyright | 2026 The fotela authors |
| Devices | iPhone, iOS 26.1 and newer |

## Promotional text (170)

Back up your iPhone's photos to a computer you own, and look through your family's library from
anywhere that computer can be reached.

## Keywords (100, separated by commas)

photo backup,self hosted,photo library,family photos,private,gallery,sync,home server,NAS,albums

## Description

fotela keeps your family's photos on a computer you own. This app copies the photos on your iPhone to your fotela server, and shows you everything that is there.

You need a fotela server of your own. It is free and open source, and runs on a Mac, a Linux computer or a home server: see fotela.app. Without a server the app shows the photos on this iPhone and nothing more.

SYNC
• New photos and videos go to your server by themselves, also while the app is closed
• Choose everything on the phone, or only what you take from now on
• Originals are sent as they are, Live Photos included
• See when the last photo arrived, how many are waiting and what failed

YOUR LIBRARY
• Browse by day and month, zoom, play videos and Live Photos
• Albums, favourites and tags
• Search by describing what is in a photo, when your server has search set up
• People found in your photos, when your server has faces switched on

FAMILY
• An account for each person, invited with a link or a QR code
• Share a library or an album with the people you choose
• Let guests add photos to an album with a link, and look at them before they go in

PRIVATE
• The app talks to your server and to nobody else
• No account with us, no ads, no analytics, no tracking
• The source code is public, under the AGPL

Things deleted in the app go to your library's trash on the server and can be put back. The app never deletes photos from your iPhone.

## What's new in 0.1.0

The first release.

## App Privacy

**Data Not Collected.** Apple's question is about data the developer or its partners can reach.
Photos, the login name and the password go only to the server the person set up, which the
developer cannot reach. It agrees with `Shared/PrivacyInfo.xcprivacy`.

## Export compliance

Answered in the build (`ITSAppUsesNonExemptEncryption` is NO): the only encryption is the
system's HTTPS.

## Notes for App Review

Fill in the server, the login and the password in App Store Connect only, never here.

> fotela is a client for a photo server that people run themselves (free and open source:
> https://github.com/fotela-app/fotela). Without a server the app shows the photos on the phone.
>
> To try it with our demo server: open the app and allow access to photos, tap the avatar at the top
> right of Photos, and enter the server address, login name and password given above. Then choose
> "Only photos taken from now on" to send nothing that is already on the phone. The title menu in
> Photos switches between the phone and the server's library.
>
> Accounts: the app cannot create one. The owner of a server makes accounts for their household, and
> removes them.
>
> NSAllowsArbitraryLoads: the server's address is the person's own, often on their home network or
> on Tailscale (100.64.0.0/10), where there is no certificate. iOS's local-network exception does not
> cover Tailscale. The app itself refuses http:// for any address that is not private, link-local,
> .local or Tailscale's; everything else must be https://.
>
> Background upload: the extension (com.apple.photos.background-upload) sends new photos to that
> same server once the person switches on "Sync in the background". BackgroundUploadURLBase has to be
> fixed when the app is built and cannot name each person's server, so it names our site; each upload
> job's destination is the person's own server.
>
> Face ID is asked before the phone signs a browser in to the person's server or sets a new password.

## Screenshots

6.9-inch, 1320 × 2868, which App Store Connect scales to the smaller iPhones. They are taken in the
iPhone 18 Pro Max simulator from a Debug build with the `FOTELA_DEBUG_*` variables in
[the README](../README.md), against a local server holding free photographs from Unsplash, never anybody's
library, and with nobody who can be recognised: the licence covers the photograph, not the person.
In order: Photos, one photo, Albums, an album, Family & friends.
