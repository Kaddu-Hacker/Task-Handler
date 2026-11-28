#!/usr/bin/env bash
# Run locally as the repository owner with an authenticated gh CLI.
set -euo pipefail
umask 077
repo=Kaddu-Hacker/Task-Handler
dest=${1:-"${XDG_DATA_HOME:-$HOME/.local/share}/task-handler-signing"}
mkdir -p "$dest"
key="$dest/release.p12"
pass="$dest/password"
existing=$(gh secret list -R "$repo" --json name --jq '.[].name')
if grep -qx ANDROID_SIGNING_BUNDLE <<< "$existing"; then
    echo 'A signing secret already exists. Leaving the existing signing identity in place.'
    exit 0
fi
if [[ -e "$key" && ! -s "$pass" ]] || [[ ! -e "$key" && -e "$pass" ]]; then
    echo 'Incomplete local signing identity. Restore the matching keystore and password first.' >&2
    exit 1
fi
if [[ ! -s "$key" || ! -s "$pass" ]]; then
    echo 'Restore the original release.p12 and password. A replacement key cannot update existing installations.' >&2
    exit 1
fi
expected=$(cat "$(dirname "$0")/../signing-cert.sha256")
actual=$(keytool -exportcert -alias taskhandler -storepass:file "$pass" -keystore "$key" | sha256sum | cut -d' ' -f1)
[[ "$actual" == "$expected" ]] || { echo 'Signing certificate does not match production.' >&2; exit 1; }
keytool -list -alias taskhandler -storepass:file "$pass" -keystore "$key" >/dev/null
python3 - "$key" "$pass" <<'PY' | gh secret set ANDROID_SIGNING_BUNDLE -R "$repo"
import base64, json, pathlib, sys
print(json.dumps({"pkcs12": base64.b64encode(pathlib.Path(sys.argv[1]).read_bytes()).decode(), "password": pathlib.Path(sys.argv[2]).read_text().strip()}))
PY
echo "Signing configured. Back up $dest securely."
gh workflow run android.yml --ref main -R "$repo"
