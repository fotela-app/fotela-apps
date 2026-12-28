# The Google Play forms

Drafts of the answers. Nobody has seen the forms in Play Console yet: see "Not sure" at the end.
The paths are from the root of this repository.

## Photo and video permissions

**Answer:** core function. The app is a gallery of all the phone's photos, and it backs them up
continuously. A photo picker cannot see new photos.

**Why:** the gallery reads all the phone's photos (`android/app/src/main/kotlin/app/fotela/android/data/PhonePhotos.kt`),
and a job wakes when a new one appears (`android/app/src/main/kotlin/app/fotela/android/background/Jobs.kt`).

Text for `READ_MEDIA_IMAGES`:

```text
fotela is a gallery of all the photos on the phone, shown by day and month. It also backs them up to a server the person runs: new photos are sent by themselves, also with the app closed. A photo picker cannot show the whole gallery and cannot see photos taken later, so the app needs access to all photos.
```

Text for `READ_MEDIA_VIDEO`:

```text
fotela is a gallery of all the photos and videos on the phone, shown by day and month. It also backs them up to a server the person runs: new videos are sent by themselves, also with the app closed. A video picker cannot show the whole gallery and cannot see videos taken later, so the app needs access to all videos.
```

## Foreground service

**Answer:** type `dataSync`, used only on Android 13 and older.

**Why:** the permission ends at API 33 in `android/app/src/main/AndroidManifest.xml`. Android 14 and
newer use a user-initiated job instead (`android/app/src/main/kotlin/app/fotela/android/background/Jobs.kt`).

Text for `dataSync`:

```text
When a person chooses to send all the photos on the phone to their own server, the transfer can take long. On Android 13 and older it runs as a dataSync foreground service, so that it goes on after the app is closed. A notification shows how far it is and has a Pause button. On Android 14 and newer the app uses a user-initiated data transfer job instead.
```

If Google asks for a video, on a phone or emulator with Android 13 or older: log in, choose
"Everything, older photos too", press "Start sync", leave the app, and show the notification and its
Pause button.

## Data safety

Google counts what leaves the phone as collected, and makes no exception for a person's own server.

| Question | Answer |
|---|---|
| Photos | Collected, not shared, for the app's function |
| Videos | Collected, not shared, for the app's function |
| Name, or login name | Collected, not shared, for the app's function |
| Used for tracking | No |
| Encrypted in transit | No plain yes. Do not answer "yes" without a qualification |

**Why:** the app sends to the server the person set up
(`android/engine/src/main/kotlin/app/fotela/server/Server.kt`). It allows plain `http` on the home
network and over Tailscale, and only `https` elsewhere (`core/src/address.rs`,
`android/app/src/main/res/xml/network_security.xml`).

## Data deletion

**Answer:** nobody can sign up in the app, so the app makes no accounts. The server's administrator
deletes accounts. Photos are deleted to the trash on the server.

**Why:** the app logs in to an account that exists
(`android/engine/src/main/kotlin/app/fotela/account/Accounts.kt`). An administrator can also invite
and remove people from the app
(`android/app/src/main/kotlin/app/fotela/android/ui/family/InviteScreen.kt`,
`android/app/src/main/res/values/strings_account_of.xml`). The trash is in
`android/app/src/main/kotlin/app/fotela/android/ui/trash/TrashScreen.kt`.

## Sign-in details

**Answer:** in Play Console only, never here: a demo server's address and account.

**Why:** the app shows no library without a server (`android/README.md`), so a reviewer needs one.

Text for the instructions, to go with the address and the account typed into Play Console:

```text
fotela is a client for a photo server that people run themselves. Without a server it shows the photos on the phone. To try our demo server: open the app, allow access to photos, press "Set up sync", and type the server address, login name and password given here. Choose "Only photos taken from now on" so that nothing already on the phone is sent. The app cannot sign anyone up: the owner of a server makes the accounts.
```

## Content rating

**Answer:** no violence, no user-to-user content outside the person's own server, no gambling.

**Why:** the app shows only the phone's photos and those on the person's own server
(`android/README.md`, "Rules the code keeps").

## Target audience

**Answer:** adults (18 and over). Not made for children.

**Why:** the app is for people who have a fotela server to log in to (`android/README.md`).

## Ads

**Answer:** none.

**Why:** no advertising library is among the app's libraries (`android/gradle/libs.versions.toml`).

## Permissions

Every `uses-permission` of `android/app/src/main/AndroidManifest.xml`.

| Permission | Purpose |
|---|---|
| `INTERNET` | Talk to the person's server |
| `ACCESS_NETWORK_STATE` | Know the network, to keep to Wi-Fi only when the person wants that |
| `READ_EXTERNAL_STORAGE` | The phone's photos and videos, up to Android 12 |
| `READ_MEDIA_IMAGES` | The phone's photos, Android 13 and newer |
| `READ_MEDIA_VIDEO` | The phone's videos, Android 13 and newer |
| `READ_MEDIA_VISUAL_USER_SELECTED` | Work with only the photos the person selected, Android 14 and newer |
| `ACCESS_MEDIA_LOCATION` | Send originals with the location saved in them |
| `RECEIVE_BOOT_COMPLETED` | Go on sending after the phone restarts |
| `RUN_USER_INITIATED_JOBS` | Send many photos as a job the person started, Android 14 and newer |
| `POST_NOTIFICATIONS` | Show sending, and say when sync needs the person |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | being decided, see fotela-apps#425 |
| `FOREGROUND_SERVICE` | Send many photos, up to Android 13 |
| `WAKE_LOCK` | Keep the phone awake while the foreground service sends, up to Android 13 |
| `CAMERA` | Scan the code that logs the phone in |

The built app also has `app.fotela.android.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, the app's own,
added by a library. It gives no access to anything of the person's.

## Not sure

Check these in Play Console. Nobody has seen the forms.

- The exact questions of every form, the choices they offer, and the length each box takes.
- Whether Google asks about the foreground service at all, when its permission ends at Android 13.
- "Encrypted in transit": whether the form allows an explanation. If it is only yes or no, the true
  answer is no, because of `http` on the home network.
- Data safety: whether more has to be declared. The app also sends the phone's model as the device's
  name, the location saved inside photo files, and what the person types, such as searches and the
  names of albums, tags and people.
- Data safety: whether sending is "optional". The app shows the phone's photos without a server.
- Whether an administrator inviting a person counts as making an account in the app.
- Whether Play Console asks for other declarations, such as news, government, health or financial
  features.
