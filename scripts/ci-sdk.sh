#!/usr/bin/env bash
# Use the preinstalled SDK when available. Otherwise fetch the two pinned Google SDK packages.
set -euo pipefail
sdk=${ANDROID_HOME:-/usr/local/lib/android/sdk}
if [[ -f "$sdk/platforms/android-35/android.jar" && -x "$sdk/build-tools/35.0.0/aapt2" ]]; then
    echo "ANDROID_HOME=$sdk" >> "$GITHUB_ENV"
    exit 0
fi
dest=$(mktemp -d "$RUNNER_TEMP/task-handler-sdk.XXXXXX")
cd "$dest"
base=https://dl.google.com/android/repository
curl --fail --location --retry 3 --silent --show-error "$base/platform-35_r02.zip" -o platform.zip
curl --fail --location --retry 3 --silent --show-error "$base/build-tools_r35_linux.zip" -o tools.zip
sha256sum --check <<'SUMS'
0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0  platform.zip
bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88  tools.zip
SUMS
unzip -q platform.zip
unzip -q tools.zip
echo "ANDROID_PLATFORM_JAR=$dest/android-35/android.jar" >> "$GITHUB_ENV"
echo "ANDROID_BUILD_TOOLS=$dest/android-15" >> "$GITHUB_ENV"
