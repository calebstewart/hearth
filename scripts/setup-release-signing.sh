#!/usr/bin/env bash
# Generate Hearth's release signing key and wire it up locally and on GitHub.
#
#   scripts/setup-release-signing.sh [KEYSTORE_PATH]
#
# - Creates a PKCS12 (.p12) keystore (default ~/.android/hearth-release.p12) with a random password.
# - Writes the untracked keystore.properties at the repo root for local release builds.
# - Uploads the RELEASE_* secrets and the RELEASE_CERT_SHA256 variable with `gh`.
#
# Back up the keystore AND keystore.properties (the password lives only there). If the key
# is lost, installed copies can't be updated, so you'd have to uninstall and reinstall.
#
# Run inside the dev shell (keytool comes from the JDK); needs `gh` logged in.
set -euo pipefail

repo_root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel)
keystore=${1:-$HOME/.android/hearth-release.p12}
alias=hearth
props="$repo_root/keystore.properties"

for cmd in keytool gh base64; do
  command -v "$cmd" >/dev/null || { echo "error: $cmd not found (run inside nix develop)" >&2; exit 1; }
done
[[ -e "$keystore" ]] && { echo "error: $keystore already exists; refusing to overwrite" >&2; exit 1; }
[[ -e "$props" ]] && { echo "error: $props already exists; refusing to overwrite" >&2; exit 1; }

mkdir -p "$(dirname "$keystore")"
# PKCS12 keystores use one password for both the store and the key.
password=$(head -c 30 /dev/urandom | base64 -w0 | tr '/+' '_-')  # 40 URL-safe chars

keytool -genkeypair -noprompt \
  -storetype PKCS12 -keystore "$keystore" -storepass "$password" \
  -alias "$alias" -keypass "$password" \
  -keyalg RSA -keysize 4096 -validity 36500 \
  -dname "CN=Hearth, O=calebstew.art"
chmod 600 "$keystore"

umask 077
cat > "$props" <<EOF
storeFile=$keystore
storePassword=$password
keyAlias=$alias
keyPassword=$password
EOF

cert_sha256=$(keytool -list -v -keystore "$keystore" -storepass "$password" -alias "$alias" \
  | sed -n "s/^\s*SHA256: //p" | tr -d ":" | tr "[:upper:]" "[:lower:]")

base64 -w0 "$keystore" | gh secret set RELEASE_KEYSTORE_BASE64
gh secret set RELEASE_KEYSTORE_PASSWORD --body "$password"
gh secret set RELEASE_KEY_ALIAS --body "$alias"
gh secret set RELEASE_KEY_PASSWORD --body "$password"
gh variable set RELEASE_CERT_SHA256 --body "$cert_sha256"

echo
echo "Keystore:            $keystore"
echo "Local config:        $props"
echo "Certificate SHA-256: $cert_sha256"
echo "GitHub secrets RELEASE_* and variable RELEASE_CERT_SHA256 are set."
echo "Back up the keystore and keystore.properties somewhere safe."
