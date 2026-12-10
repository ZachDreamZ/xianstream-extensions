#Requires -Version 5.1
<#
.SYNOPSIS
  One-click setup & publisher for ZachDreamZ/xianstream-extensions (Windows PowerShell).
  Generates a private RSA-2048 release keystore, sets GitHub Actions Secrets via gh CLI,
  and pushes all 4 Huawei-hardened XianStream v2.0 extensions + Jade & Ink assets to main.
#>
$ErrorActionPreference = "Stop"

$Repo = "ZachDreamZ/xianstream-extensions"
$KeyAlias = "xianstream"
$KeystorePath = Join-Path $env:TEMP "xianstream-release.jks"

Write-Host "`n=== XianStream Extensions One-Click Setup & Publish ===" -ForegroundColor Cyan

# 1. Generate a strong random keystore password
$Bytes = New-Object byte[] 24
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($Bytes)
$StorePass = [Convert]::ToBase64String($Bytes) -replace '[^a-zA-Z0-9]', ''

# 2. Generate private RSA-2048 keystore (never inside the git repo)
if (Test-Path $KeystorePath) { Remove-Item $KeystorePath -Force }
Write-Host "[1/4] Generating private RSA-2048 release keystore..." -ForegroundColor Green
& keytool -genkeypair -v `
  -keystore $KeystorePath `
  -storepass $StorePass `
  -keypass $StorePass `
  -alias $KeyAlias `
  -keyalg RSA -keysize 2048 -validity 10000 `
  -dname "CN=XianStream Extensions, OU=Video, O=XianStream, C=PH" | Out-Null

$KeystoreB64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($KeystorePath))

# 3. Upload encrypted GitHub Actions Secrets via GitHub CLI
Write-Host "[2/4] Uploading encrypted signing secrets to $Repo..." -ForegroundColor Green
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    throw "GitHub CLI (gh) not found. Install from https://cli.github.com/ and run 'gh auth login' first."
}
$KeystoreB64 | gh secret set XIANSTREAM_KEYSTORE_B64 --repo $Repo
$StorePass   | gh secret set XIANSTREAM_KEYSTORE_PASSWORD --repo $Repo
$KeyAlias    | gh secret set XIANSTREAM_KEY_ALIAS --repo $Repo
$StorePass   | gh secret set XIANSTREAM_KEY_PASSWORD --repo $Repo

# Save a local backup copy outside the repo
$BackupDir = Join-Path $HOME "XianStream-Keystore-Backup"
New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null
Copy-Item $KeystorePath (Join-Path $BackupDir "xianstream-release.jks") -Force
Remove-Item $KeystorePath -Force
Write-Host "    Saved private keystore backup to: $BackupDir\xianstream-release.jks" -ForegroundColor Yellow

# 4. Initialize/sync git and push to main
Write-Host "[3/4] Pushing Huawei-hardened extensions & Jade & Ink repo to GitHub..." -ForegroundColor Green
if (-not (Test-Path ".git")) {
    git init -b main
    git remote add origin "https://github.com/$Repo.git"
}
git add -A
git diff --cached --quiet; if ($LASTEXITCODE -ne 0) {
    git commit -m "Publish Huawei-hardened XianStream v2.0 extensions & Jade & Ink repo"
}
git push -u origin main --force-with-lease

Write-Host "[4/4] Done! GitHub Actions is now building, signing (v2+v3), and verifying all 4 APKs." -ForegroundColor Cyan
Write-Host "Watch live build: https://github.com/$Repo/actions" -ForegroundColor White
Write-Host "Repo Index URL:   https://raw.githubusercontent.com/$Repo/main/index.min.json" -ForegroundColor Green
