#!/usr/bin/env bash
set -euo pipefail

REPO="ZachDreamZ/xianstream-extensions"
KEY_ALIAS="xianstream"
BACKUP_DIR="$HOME/XianStream-Keystore-Backup"
BACKUP_JKS="$BACKUP_DIR/xianstream-release.jks"

echo "=== XianStream Extensions signing setup ==="
echo "This script never generates a replacement key when a trusted fingerprint already exists,"
echo "and it never pushes to main. Pushes to main publish extensions."

command -v gh >/dev/null 2>&1 || { echo "Install GitHub CLI (https://cli.github.com/) and run 'gh auth login' first."; exit 1; }
command -v keytool >/dev/null 2>&1 || { echo "keytool is required (install a JDK)."; exit 1; }

existing_secrets="$(gh secret list --repo "$REPO" --json name --jq '.[].name' 2>/dev/null || true)"
if printf '%s\n' "$existing_secrets" | grep -qx 'XIANSTREAM_KEYSTORE_B64'; then
  echo "XIANSTREAM_KEYSTORE_B64 is already configured on $REPO."
  echo "Refusing to generate a new keystore or overwrite the existing signing secrets."
  exit 1
fi

if [ -f repo.json ]; then
  EXISTING_FP="$(python3 - << 'PY'
import json
from pathlib import Path
print(json.loads(Path("repo.json").read_text(encoding="utf-8")).get("meta", {}).get("signingKeyFingerprint", "").strip().lower())
PY
)"
  if [ -n "$EXISTING_FP" ]; then
    echo "repo.json already records trusted fingerprint $EXISTING_FP."
    echo "Refusing to generate a new signing key. Restore the existing keystore into GitHub Secrets instead."
    exit 1
  fi
fi

STORE_PASS="$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 24)"
TMP_JKS="$(mktemp /tmp/xianstream-release-XXXXXX.jks)"

echo "[1/3] Generating private RSA-2048 release keystore..."
keytool -genkeypair -v \
  -keystore "$TMP_JKS" \
  -storepass "$STORE_PASS" \
  -keypass "$STORE_PASS" \
  -alias "$KEY_ALIAS" \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=XianStream Extensions, OU=Video, O=XianStream, C=PH" >/dev/null 2>&1

KEYSTORE_B64="$(base64 < "$TMP_JKS" | tr -d '\n')"

echo "[2/3] Uploading encrypted signing secrets to $REPO..."
printf '%s' "$KEYSTORE_B64" | gh secret set XIANSTREAM_KEYSTORE_B64 --repo "$REPO"
printf '%s' "$STORE_PASS"   | gh secret set XIANSTREAM_KEYSTORE_PASSWORD --repo "$REPO"
printf '%s' "$KEY_ALIAS"    | gh secret set XIANSTREAM_KEY_ALIAS --repo "$REPO"
printf '%s' "$STORE_PASS"   | gh secret set XIANSTREAM_KEY_PASSWORD --repo "$REPO"

mkdir -p "$BACKUP_DIR"
mv "$TMP_JKS" "$BACKUP_JKS"
chmod 600 "$BACKUP_JKS"
echo "    Saved private keystore backup to: $BACKUP_JKS"

echo "[3/3] Secrets stored. Open a pull request for source changes; merging to main publishes signed APKs."
echo "      https://github.com/$REPO/actions"
echo "      Index URL: https://raw.githubusercontent.com/$REPO/main/index.min.json"
