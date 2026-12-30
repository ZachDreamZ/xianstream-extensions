#Requires -Version 5.1
<#
.SYNOPSIS
  Initial signing setup for ZachDreamZ/xianstream-extensions (Windows PowerShell).
  Generates a private RSA-2048 release keystore only when no trusted fingerprint
  or keystore secret exists. Never overwrites an existing key and never pushes to main.
#>
$ErrorActionPreference = "Stop"

$Repo = "ZachDreamZ/xianstream-extensions"
$KeyAlias = "xianstream"
$BackupDir = Join-Path $HOME "XianStream-Keystore-Backup"
$BackupJks = Join-Path $BackupDir "xianstream-release.jks"
$KeystorePath = Join-Path $env:TEMP "xianstream-release.jks"

Write-Host "`n=== XianStream Extensions signing setup ===" -ForegroundColor Cyan
Write-Host "This script never generates a replacement key when a trusted fingerprint already exists,"
Write-Host "and it never pushes to main. Pushes to main publish extensions."

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    throw "GitHub CLI (gh) not found. Install from https://cli.github.com/ and run 'gh auth login' first."
}
if (-not (Get-Command keytool -ErrorAction SilentlyContinue)) {
    throw "keytool is required (install a JDK)."
}

$existingSecrets = gh secret list --repo $Repo --json name --jq ".[].name" 2>$null
if ($existingSecrets -contains "XIANSTREAM_KEYSTORE_B64") {
    throw "XIANSTREAM_KEYSTORE_B64 is already configured on $Repo. Refusing to generate a new keystore or overwrite the existing signing secrets."
}

if (Test-Path "repo.json") {
    $existingFp = python -c "import json; print(json.load(open('repo.json', encoding='utf-8')).get('meta', {}).get('signingKeyFingerprint', '').strip().lower())"
    if ($existingFp) {
        throw "repo.json already records trusted fingerprint $existingFp. Refusing to generate a new signing key. Restore the existing keystore into GitHub Secrets instead."
    }
}

$Bytes = New-Object byte[] 24
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($Bytes)
$StorePass = [Convert]::ToBase64String($Bytes) -replace '[^a-zA-Z0-9]', ''

if (Test-Path $KeystorePath) { Remove-Item $KeystorePath -Force }
Write-Host "[1/3] Generating private RSA-2048 release keystore..." -ForegroundColor Green
& keytool -genkeypair -v `
  -keystore $KeystorePath `
  -storepass $StorePass `
  -keypass $StorePass `
  -alias $KeyAlias `
  -keyalg RSA -keysize 2048 -validity 10000 `
  -dname "CN=XianStream Extensions, OU=Video, O=XianStream, C=PH" | Out-Null

$KeystoreB64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($KeystorePath))

Write-Host "[2/3] Uploading encrypted signing secrets to $Repo..." -ForegroundColor Green
$KeystoreB64 | gh secret set XIANSTREAM_KEYSTORE_B64 --repo $Repo
$StorePass   | gh secret set XIANSTREAM_KEYSTORE_PASSWORD --repo $Repo
$KeyAlias    | gh secret set XIANSTREAM_KEY_ALIAS --repo $Repo
$StorePass   | gh secret set XIANSTREAM_KEY_PASSWORD --repo $Repo

New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null
Copy-Item $KeystorePath $BackupJks -Force
Remove-Item $KeystorePath -Force
Write-Host "    Saved private keystore backup to: $BackupJks" -ForegroundColor Yellow

Write-Host "[3/3] Secrets stored. Open a pull request for source changes; merging to main publishes signed APKs." -ForegroundColor Cyan
Write-Host "Watch live build: https://github.com/$Repo/actions" -ForegroundColor White
Write-Host "Repo Index URL:   https://raw.githubusercontent.com/$Repo/main/index.min.json" -ForegroundColor Green
