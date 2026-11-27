# Task-Handler

Lightweight native Android companion for `app.revanced.android.photos`, with signed updates from this private repository. Android 9 or later. No third-party runtime libraries.

## Backup and cleanup

Tap **Set up backup** in Task Handler. In ReVanced Photos, confirm the backup account, enable backup, and select **Back up all device folders**. The selected Photos app owns the upload and decides which files it supports. Android power settings, connectivity, quotas and the Photos app can delay or stop backups.

The supplied APK manifest identifies `app.revanced.android.photos` version `7.84.0.948508402` (version code `52052032`). It declares the browsable paths `/link/backup` and `/link/freeupspace` on `photos.google.com`. Task Handler sends each link specifically to that package. If a version cannot open the link, Task Handler shows the menu path.

For a single file, open its **Details** in ReVanced Photos and look for **Backed up**. The app-wide progress bar does not identify individual completed uploads. No documented third-party per-file receipt was found for this build.

To let Photos clean up eligible local copies in batches:

1. Tap **Automatic cleanup → Enable** in Task Handler. In Android Accessibility settings, enable **Task Handler batch cleanup**. If Android does not allow the service on your device, the manual **Free up space** button remains available.
2. Once a day when the device is unlocked and on the home screen, the service can open the selected Photos app's cleanup page. **Run now** starts a check from Task Handler. **Turn off** cancels future attempts.
3. Task Handler checks the supplied Photos signing certificate and version code, the foreground cleanup activity, the visible localized backup assurance, and the exact enabled cleanup button in the same window. Photos chooses the files and performs the cleanup. A changed layout, an unrecognized message, or a missing control leaves media alone. The service does not take screenshots, act on system prompts, or directly read or delete user media.
4. The app distinguishes a submitted cleanup request from a completion reported by Photos. Photos may retain recent items. If Android requires a storage permission or system confirmation, complete that prompt on the phone.

Photos owns background uploads. Task Handler waits for an unlocked screen for UI-based cleanup. Android and the device manufacturer can defer work, including release checks. Cleanup has been checked against the published UI resources in the supplied APK. End-to-end testing with your signed-in phone is still required.

[Editable Android design](https://www.figma.com/design/FmKw5vnLQEDb3OyVWuJ6T2) · [Photos backup settings](https://support.google.com/photos/answer/6193313) · [Free up space](https://support.google.com/photos/answer/6128843)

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
