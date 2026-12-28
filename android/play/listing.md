# The Google Play page

What Play Console asks for, ready to paste. It must match what the app does: a change here follows
a change in the app, not the other way round.

| Field | Value |
|---|---|
| App name (30) | fotela |
| Package name | `app.fotela.android` |
| Category | Photography |
| Price | Free |
| Ads | No ads |
| In-app purchases | None |
| Privacy policy | https://fotela.app/privacy |
| Website | https://fotela.app |
| Support | https://github.com/fotela-app/fotela-apps/issues |
| Contact e-mail (Play shows it publicly) | set in Play Console |
| Devices | Android 9 and newer |

## Short description (80)

Back up your phone's photos to a server you run, and look through them there.

## Full description (4000)

fotela keeps your family's photos on a computer you own. This app copies the photos and videos on your phone to your fotela server, and shows you what is there.

You need a fotela server of your own. It is free, and runs on a Mac, a Linux computer or a home server: see fotela.app. Without a server the app shows the photos on this phone and nothing more.

SYNC
• New photos and videos go to your server by themselves, also while the app is closed and after the phone restarts
• Choose everything on the phone, or only what you take from now on
• Send over Wi-Fi only, or over mobile data too
• Originals are sent as they are
• A notification shows while many are sent, and you can pause from it
• See when photos were last sent, how many are waiting and what failed

YOUR LIBRARY
• Browse by day and month
• Albums, favourites and tags
• Search by describing what is in a photo, when your server has search set up
• People found in your photos, when your server has faces switched on

FAMILY
• An account for each person, by invitation
• Share a library or an album with the people you choose
• Let guests add photos to an album with a link, and look at them before they go in if you choose

PRIVATE
• The app talks to your own server only
• No account with us, no ads, no analytics
• The source code is public, under the AGPL

Deleting in the app puts a photo in your library's trash on the server. The app never deletes photos from your phone.

## What's new in 0.2.0 (500)

• Log in by scanning a code shown on fotela's page. The code needs fotela server 0.2.0.
• When your server asks for it, the app asks for your own password before you make or invite an administrator, or make a reset link.
• Photos show in the library by themselves once sync has sent them.

## Graphics

The files lie in this folder. No picture shows anybody who can be recognised: a photograph's licence covers the
photograph, not the person.

| What | Size | File |
|---|---|---|
| App icon | 512 x 512, PNG | `icon.png`, a full square: Google rounds the corners |
| Feature graphic | 1024 x 500 | `feature.png` |
| Phone screenshots | 1080 x 1920, 4 or more | `phone-1-library.jpg` to `phone-4-sync.jpg` (JPEG: Play refuses a PNG with transparency) |

The screenshots are from the Android 16 emulator (`adb shell wm size 1080x1920`, since Play takes no picture more than
twice as high as wide), with a debug build and a local server that held only photographs of this kind; those that can be seen are below.

All photographs are CC0, from StockSnap:

- `feature.png`: Michal Kulesza, https://stocksnap.io/photo/goldenretreiver-dog-YAG9NYBYZW
- screenshots: Bonnie Moreland, https://stocksnap.io/photo/mountains-lake-WL4Q1JLUDJ
- screenshots: Bonnie Moreland, https://stocksnap.io/photo/beach-waves-1P0NVWLC2K
- screenshots: Sergei Gussev, https://stocksnap.io/photo/beach-waves-BH56QZ8ZDF
- screenshots: Verne Ho, https://stocksnap.io/photo/cityscape-skyline-KDOIQSH4ZW
- screenshots: Negative Space, https://stocksnap.io/photo/road-street-WYR8HIVM8J
- screenshots: Paul Filitchkin, https://stocksnap.io/photo/speedbike-bicycle-6B6C7FF9C1
- screenshots: Krista Mangulsone, https://stocksnap.io/photo/dog-cat-YNI4E0XAAS
- screenshots: Snapwire, https://stocksnap.io/photo/gray-cat-OU5O7ZUVH7
- screenshots: Skitter Photo, https://stocksnap.io/photo/bulldog-dog-C43FA3A921
- screenshots: Jess Watters, https://stocksnap.io/photo/coffee-table-HYR95R5IVZ
- screenshots: Flo Dahm, https://stocksnap.io/photo/autumn-leaves-VWCAICDB8W
- screenshots: Mary, https://stocksnap.io/photo/autumn-leaves-0A80BXDFCN
