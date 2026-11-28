![Task Handler · Android photo and video backup · Made By Kaddu@Anshu](design/repository-header.svg)

[**Download the latest APK**](https://github.com/Kaddu-Hacker/Task-Handler/releases/latest/download/task-handler.apk) · [Release history](https://github.com/Kaddu-Hacker/Task-Handler/releases) · [Builds and tests](https://github.com/Kaddu-Hacker/Task-Handler/actions/workflows/android.yml)

## About

Task Handler is a lightweight Android companion that sends photos and videos from your phone or SD card to the account you select in ReVanced Photos. It can work through years of existing media, including shared folders missing from the gallery. The app uses Android's native APIs and ships with no third-party runtime libraries.

## Start a backup

1. Install the signed **task-handler.apk** from Releases. Open **Backup → Open backup queue** and enter the email shown in the supported ReVanced Photos app.
2. Grant access to your photos and videos and enable **Task Handler photo automation** in Android Accessibility. For folders outside the media library, open **Device coverage** and grant **All files access**. Choose **Priority folders** to put specific locations first.
3. Open **Batch size** to choose Automatic or enter **1–256**. Automatic picks a new target between **35 and 125** for each reservation. Photos capacity, Android's share limit, retries and the number of remaining files can make a batch smaller.
4. Choose **After a confirmed upload**, then **Start backup**. The dashboard shows scanned entries, folders visited and the latest upload result.

| Cleanup setting | What happens to a confirmed local original |
| --- | --- |
| Keep on device | The local file stays where it is. |
| Move to Android Trash | Android moves eligible files to its recoverable Trash. This is the default. |
| Permanently delete | After a one-time opt-in, Android deletes eligible originals confirmed under this setting. They skip Trash. Earlier confirmations retain their Trash treatment. |

## How Task Handler checks a batch

The destination is the signed **app.revanced.android.photos** build **7.84.0.948508402** (52052032). Task Handler checks the saved account, the accepted file count and the Upload control before tapping. Android 14 and later also offer an optional on-device reader for a visually rendered Upload button.

Task Handler watches for **Upload complete**, **Upload successful**, the receiver's localized completion text and explicit errors. It reads Android toast events, announcements and visible messages in the upload window, including short-lived pop-ups. The receiver must open every shared file and return from the upload screen. The app rechecks each local original before requesting cleanup. This is a batch report from Photos. The companion has no access to individual cloud receipts.

Missing, conflicting or unattributed messages keep the originals on the phone and let the remaining queue continue. After an unresolved transfer, **Review unresolved upload tracking** explains how to resume standalone toast attribution once earlier transfers finish. **Retry held items** requeues eligible items. Changed originals, redacted reads and files without an Android media cleanup destination stay on the device.

## Device support

| Feature | Availability |
| --- | --- |
| Bulk backup | Android 9 or later with the supported Photos build. New shares and cleanup need an unlocked interactive screen. Photos manages transfers already in progress. |
| Device-wide shared folder discovery | Optional on Android 11 and later. Includes mounted shared storage, hidden media folders and recognizable extensionless media. Android restricts access to private app storage. |
| Automatic local cleanup | Android 12 and later with media-management access. Android handles the cleanup request and may show a system prompt. |
| Background scanning | Android schedules rescans about every six hours. The queue can resume from the unlocked Home screen. |
| Completion pop-ups | On Android 13 and later, **Photos completion messages** opens the notification settings for the correct Photos package. |

## App updates

Production builds check public GitHub Releases without an account or access token. Allow update notifications, approve a version in **Updates**, and follow Android's installer. The app checks the asset size, SHA-256 digest, package name, version and signing certificate before installation. Android schedules background checks about every 15 minutes and may defer them. A private repository requires a signed-in browser to download its releases.

## Build and verify

The build uses JDK 21, Android SDK Platform 35, Build Tools 35.0.0 and zip. It calls the Android SDK tools directly.

```sh
bash scripts/build.sh preview 1
```

The preview APK is written to `build/preview/task-handler.apk`. It uses a separate package from production. Pull requests build a preview and run the backup workflow on an Android 15 emulator with synthetic media.

Pushes to `main` publish a production APK to Releases. The workflow loads the permanent signer from the encrypted `ANDROID_SIGNING_BUNDLE` secret and checks it against [signing-cert.sha256](signing-cert.sha256). To build locally with the same signer, set `SIGNING_KEYSTORE` and `STORE_PASSWORD`, then run `bash scripts/build.sh release <version-code>`.

[Android interface design](https://www.figma.com/design/FmKw5vnLQEDb3OyVWuJ6T2?node-id=8-22) · [Android media-management access](https://developer.android.com/training/data-storage/shared/media#media-management-permission)
