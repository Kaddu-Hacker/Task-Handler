# Task-Handler

Lightweight native Android companion for `app.revanced.android.photos`, with signed updates from this private repository. Android 9 or later. No third-party runtime libraries.

## Back up the device in bulk

Open **Back up existing files**. Save the email shown in the ReVanced Photos upload screen, allow media access, and enable **Task Handler photo automation** in Android Accessibility settings. **Start backup** inventories photos and videos on mounted shared-storage volumes regardless of when Task Handler was installed. The queue starts with the oldest files. **Deep scan folders** lets you grant an archive parent on internal storage or an SD card once. Every scan walks its readable descendants, including hidden albums exposed by the document provider. It continues past an unreadable sibling, recognizes old camera extensions and checks headers of ambiguously typed files within that grant. The queue shows folder coverage, extra files found and the oldest file date. It also checks other accessible Android media-index rows tagged as photos or videos. Android-protected app directories and ungranted folders outside the media index remain outside this scope. **Included folders** can add local folders outside the media index. On Android 14 and later, selected-photo access limits the scan to the accessible selection.

Task Handler sends read-only URI grants directly to the upload activity in `app.revanced.android.photos`, version `7.84.0.948508402` (52052032), signed by the certificate from the supplied APK. The original Google Photos package is never a destination. The selected email and the localized **file count** must match the saved destination and submitted batch before automation presses **Upload**. The receiver chooses how to render its avatar. Task Handler waits while Photos loads the selected media and enables Upload. When Android declines the accessibility click, it can tap within the verified button’s on-screen bounds. A manual tap on that same verified button is also recognized. The sender does not force-close a slow upload screen.

The first batch can contain 32 files of the same media type. Successful batches can grow to 256 within the serialized Android intent budget. If Photos rejects a batch, the queue backs off and tries smaller groups. An isolated file with three explicit failures is held for review. These are sender limits. Photos does not publish a fixed item maximum in this share screen.

A completion requires the package-scoped **Upload complete** message for the active share, the return of its activity, and a recorded read grant opened by Photos for every file. In the inspected build, the upload task iterates the accepted URI list, collects the uploaded media keys internally, and signals success on finishing that loop. When Photos returns early, the companion keeps the batch’s read grants valid for up to two minutes to receive the package-attributed result. It revokes the grants when the batch settles. The companion sees the batch response. It cannot retrieve those internal media keys or query the cloud library. Missing messages, unread members, interruptions and conflicting outcomes leave local copies in place.

With **Move confirmed local files to Trash automatically** enabled, **Cleanup permission** opens Android's media-management settings for Task Handler. On Android 12 and later, this access supports moving confirmed batches to the system Trash without approval per file. Before requesting Trash, the app checks the item's identity, size, modification metadata and, for MediaStore items, generation. The sender requests original media bytes. When Android supplies a redacted copy, the local original stays in review. Android completes the trash request. Trash is recoverable until the device expires or empties it. Unavailable or changed sources and documents without a corresponding Android media URI are held. The separate **Photos cleanup permission** applies to the optional **Daily Photos cleanup** action.

A persisted Android job revisits the media index about every six hours. **Scan again** includes new items immediately. When pending work exists, the accessibility service can resume from an unlocked Home screen. ReVanced Photos controls transfers already in progress. Starting another share or cleanup requires an unlocked interactive screen. **Photos background backup** opens the selected app's own backup settings for device folders. Android may defer scheduled work.

[Editable Android design](https://www.figma.com/design/FmKw5vnLQEDb3OyVWuJ6T2?node-id=8-22) · [Android media-management access](https://developer.android.com/training/data-storage/shared/media#media-management-permission)

## Configure signed releases once

From a private checkout on the owner's computer, with GitHub CLI signed in and Java, OpenSSL and Python 3 available, run:

```sh
bash scripts/configure-signing.sh
```

This creates a stable PKCS12 identity outside the repository, saves it as the repository Actions secret `ANDROID_SIGNING_BUNDLE`, and starts the first release build. Back up the generated keystore and password separately from the repository. Existing signing secrets are preserved. Someone with access to change workflows on the release branch can change how its signing credentials are used.

Pushes to `main` publish `task-handler.apk` under [Releases](https://github.com/Kaddu-Hacker/Task-Handler/releases). Before release signing is configured, the APK appears as a **Pre-release** tagged `v1.<workflow run number>-preview`. Each preview uses a temporary signing key and a separate app ID from production. After signing is configured, builds use the stable signing identity and are published as regular releases tagged `v1.<workflow run number>`. The in-app updater uses regular releases.

## Enable updates on the phone

1. Install the first signed APK from this private repository's **Releases** page.
2. In Task Handler, open **Updates → Connect repository**. Enter a fine-grained GitHub token for **Kaddu-Hacker/Task-Handler** with **Contents: Read-only**. The app stores the credential using Android Keystore. Never commit a token.
3. Allow notifications. Task Handler schedules network-constrained checks about every 15 minutes and checks after opening if due. Android may defer checks during Doze, after a force stop, or under vendor battery restrictions.
4. Tap **Download** to approve a version. The app verifies the release asset's size and SHA-256, package name, increasing version code, and signing certificate. Android may request permission to install apps from this source and will display its installer. A completed background download posts a notification to finish installation.

## Local build

With JDK 21, Android SDK platform 35, Build Tools 35.0.0 and zip installed:

```sh
bash scripts/build.sh preview 1
```

For a release build, set `SIGNING_KEYSTORE` and `STORE_PASSWORD` in your environment, then run `bash scripts/build.sh release <version-code>`. Output is under `build/<mode>/task-handler.apk`. The build uses the Android SDK compilers directly. It requires no Gradle daemon or dependency resolution.
