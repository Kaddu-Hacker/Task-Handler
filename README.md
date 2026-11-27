# Task-Handler

Lightweight native Android companion for `app.revanced.android.photos`, with signed updates from this private repository. Android 9 or later. No third-party runtime libraries.

## Backup and cleanup

Tap **Set up backup** in Task Handler. In ReVanced Photos, confirm the backup account, enable backup, and select **Back up all device folders**. The selected Photos app owns the upload and decides which files it supports. Android power settings, connectivity, quotas and the Photos app can delay or stop backups.

The supplied APK manifest identifies `app.revanced.android.photos` version `7.84.0.948508402` (version code `52052032`). It declares the browsable paths `/link/backup` and `/link/freeupspace` on `photos.google.com`. Task Handler sends each link specifically to that package. If a version cannot open the link, Task Handler shows the menu path.

Tap **Free up space** to open the Photos cleanup flow and confirm removal there. Photos selects eligible backed-up items and may retain recent files. The APK declares backup services, but no documented third-party contract was found that confirms a completed upload for an individual local file and the active account. Task Handler never deletes user media. Unattended cleanup and locked-screen uploads have not been verified on the signed-in device.

[Editable Android design](https://www.figma.com/design/FmKw5vnLQEDb3OyVWuJ6T2) · [Photos backup settings](https://support.google.com/photos/answer/6193313) · [Free up space](https://support.google.com/photos/answer/6128843)

## Configure signed releases once

From a private checkout on the owner's computer, with GitHub CLI signed in and Java, OpenSSL and Python 3 available, run:

```sh
bash scripts/configure-signing.sh
```

This creates a stable PKCS12 identity outside the repository, saves it as the repository Actions secret `ANDROID_SIGNING_BUNDLE`, and starts the first release build. Back up the generated keystore and password separately from the repository. Existing signing secrets are preserved. Someone with access to change workflows on the release branch can change how its signing credentials are used.

Pushes to `main` build `task-handler.apk`. A signed release appears under **Releases** with tag `v1.<workflow run number>`. Before signing is configured, Actions produces an installable preview artifact with a separate app ID. Preview builds cannot update the release installation.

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
