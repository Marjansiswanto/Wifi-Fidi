# FIDI-SCIE WiFi Radar Map — v5.2.0 (Android API 36)

## Baseline and release identity
- Baseline source: v5.0.1 verified source archive; original application code and manifest permissions retained.
- Application ID: `id.fidi.wifiscanner` (unchanged; update-compatible identity).
- `versionCode`: 8; `versionName`: 5.2.0.
- `minSdk`: 26; `compileSdk`: 36; `targetSdk`: 36.
- Java: 17; Android Gradle Plugin: 8.9.1; Gradle: 8.11.1.

## Permission audit notes
The baseline uses `WifiManager.startScan()` and `WifiManager.getScanResults()`, location permission checks, and a foreground user-initiated scan flow. The manifest retains `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_FINE_LOCATION`, and `ACCESS_COARSE_LOCATION` because the current source requests scans and supports fine/approximate phone location. It does not declare background location or a background scan service. `NEARBY_WIFI_DEVICES` was not added because the implemented scan-results path continues to require location permission and the code does not use nearby-device connection APIs. Reassess against actual behavior and Play policy before submission.

## Build
GitHub Actions workflow: `.github/workflows/release-play.yml`.
- Always builds and verifies a debug APK.
- Builds a signed release AAB only when all four signing secrets exist.
- Uses Android SDK Platform 36 / Build Tools 36.0.0.
- Checks package ID and version in APK; checks AAB ZIP integrity and JAR signature.

## Required GitHub Actions secrets for signed AAB
Create repository Actions secrets (do not commit these):
- `KEYSTORE_BASE64`: base64 text of the corrected JKS file.
- `KEYSTORE_PASSWORD`: keystore password.
- `KEY_ALIAS`: `fidi-wifiscanner`.
- `KEY_PASSWORD`: private-key password (same as store password if Enter was used at the key password prompt).

Create base64 on Termux without printing it into chat or a public log:
```bash
cd ~/fidi-signing
base64 -w 0 fidi-wifiscanner-release-corrected.jks > fidi-wifiscanner-release.b64
```
Copy the contents securely into GitHub secret `KEYSTORE_BASE64`; do not upload the `.jks` or `.b64` file to the repository. Remove the temporary `.b64` file after securely storing the secret, and retain encrypted offline backups of the JKS and credentials.

## Important status
This archive contains the upgraded source and CI workflow. It is not itself a compiled APK or AAB. A successful GitHub Actions run is still required; install-test the APK on a physical device and validate the AAB before Play Console upload. Google Play App Signing setup is separate from the upload keystore used by this workflow.
