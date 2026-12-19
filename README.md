# FIDI-SCIE WiFi Radar Map v5.1.0

Android Wi-Fi observation prototype using the device's `WifiManager.getScanResults()` data.

## Changes in v5.1.0

1. **Radar view:** a local canvas plots one visual point per detected BSSID. Point layout is deliberately non-geographic; it does not encode bearing, range, or transmitter coordinates. Color/intensity represents RSSI only.
2. **GNSS provenance:** the observation record includes location provider, latitude/longitude of the observing device, reported accuracy, fix timestamp, and fix age. A network provider is explicitly labeled as network location, not GNSS.
3. **SQLite history:** each scan request/result is stored as a `scan_batches` row, with AP observations linked through `batch_id`. The UI and WebView can read the latest 50 batches. Existing v5.0.1 observation rows are retained; they are not retroactively converted into scan batches.
4. **WebView bridge:** JavaScript can request a scan, request current data, and request SQLite history through the Android bridge. Android sends scan data, location metadata, and batch status back to JavaScript.
5. CSV now includes observation-device location provenance and location-fix age/time.

## Scientific data rules

- AP records originate from Android Wi-Fi scan results. `EXTRA_RESULTS_UPDATED` is recorded as a batch status, not treated as proof that each radio result is fresh. Per-result `ScanResult.timestamp` age is retained.
- Android may throttle scans or return cached results. The application labels uncertain/cached results and does not manufacture AP records.
- Device GNSS coordinates are the observer position at observation time. They are **not** AP transmitter coordinates.
- Radar point positions are a visual index layout only, not a spatial estimate.
- Wi-Fi RSSI is not converted to physical distance or direction.

## Build

Run the GitHub Actions workflow `Build FIDI-SCIE WiFi Radar Map APK` or build from the repository root with Android SDK 35, JDK 17, and Gradle 8.9:

```bash
gradle --no-daemon clean assembleDebug
```

Expected debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Validation status

This source package has not been built or installed in this environment because an Android SDK/Gradle installation is unavailable here. The GitHub Actions workflow must complete successfully, then the APK must be installed and tested on a physical Android device. A successful ZIP integrity check is not an APK build or installation test.
