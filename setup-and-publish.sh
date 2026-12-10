#!/usr/bin/env bash
set -euo pipefail

REPO="ZachDreamZ/xianstream-extensions"
KEY_ALIAS="xianstream"
TMP_JKS="$(mktemp -u /tmp/xianstream-release-XXXXXX.jks)"

echo "=== XianStream Extensions One-Click Setup & Publish ==="

# 1. Generate strong random password
STORE_PASS="$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 24)"

# 2. Generate private RSA-2048 keystore outside the repo
echo "[1/4] Generating private RSA-2048 release keystore..."
keytool -genkeypair -v \
  -keystore "$TMP_JKS" \
  -storepass "$STORE_PASS" \
  -keypass "$STORE_PASS" \
  -alias "$KEY_ALIAS" \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=XianStream Extensions, OU=Video, O=XianStream, C=PH" >/dev/null 2>&1

KEYSTORE_B64="$(base64 < "$TMP_JKS" | tr -d '\n')"

# 3. Upload encrypted GitHub Actions Secrets via gh CLI
echo "[2/4] Uploading encrypted signing secrets to $REPO..."
command -v gh >/dev/null 2>&1 || { echo "Install GitHub CLI (https://cli.github.com/) and run 'gh auth login' first."; exit 1; }
printf '%s' "$KEYSTORE_B64" | gh secret set XIANSTREAM_KEYSTORE_B64 --repo "$REPO"
printf '%s' "$STORE_PASS"   | gh secret set XIANSTREAM_KEYSTORE_PASSWORD --repo "$REPO"
printf '%s' "$KEY_ALIAS"    | gh secret set XIANSTREAM_KEY_ALIAS --repo "$REPO"
printf '%s' "$STORE_PASS"   | gh secret set XIANSTREAM_KEY_PASSWORD --repo "$REPO"

# Save private backup outside repo
BACKUP_DIR="$HOME/XianStream-Keystore-Backup"
mkdir -p "$BACKUP_DIR"
mv "$TMP_JKS" "$BACKUP_DIR/xianstream-release.jks"
chmod 600 "$BACKUP_DIR/xianstream-release.jks"
echo "    Saved private keystore backup to: $BACKUP_DIR/xianstream-release.jks"

# 4. Push to GitHub main
echo "[3/4] Pushing Huawei-hardened extensions & Jade & Ink repo to GitHub..."
if [ ! -d ".git" ]; then
  git init -b main
  git remote add origin "https://github.com/$REPO.git"
fi
git add -A
git diff --cached --quiet || git commit -m "Publish Huawei-hardened XianStream v2.0 extensions & Jade & Ink repo"
git push -u origin main --force-with-lease

echo "[4/4] Done! Watch live APK build & apksigner verification:"
echo "      https://github.com/$REPO/actions"
echo "      Index URL: https://raw.githubusercontent.com/$REPO/main/index.min.json"
