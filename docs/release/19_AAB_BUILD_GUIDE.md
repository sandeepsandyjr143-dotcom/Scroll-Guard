# 19 — Build and verify the AAB

Commands (Windows): `gradlew.bat testCombinedDebugUnitTest testPersonalDebugUnitTest testPersonalReleaseUnitTest lintPersonalRelease lintCombinedRelease bundlePersonalRelease bundleCombinedRelease`

Outputs: `app/build/outputs/bundle/<flavor>Release/app-<flavor>-release.aab`, R8 mapping at `app/build/outputs/mapping/<flavor>Release/mapping.txt` (upload to Play Console > App bundle explorer > Downloads > ReTrace mapping, or Play uploads it with the bundle automatically).

Verification performed (see 17 for results): unit tests, lint, merged manifest inspection, native-library check (16 KB), SHA-256 checksums. Not performed: bundletool `build-apks`/`install-apks` (bundletool not available offline), signing verification (unsigned).

Target/compat: compileSdk 36, targetSdk 36 (meets current Play requirement), minSdk 26. versionCode 1 / versionName 1.0 — increase versionCode for every upload. 16 KB page size: required for updates from 2027-02-01 when native code is present; see 17 for the native library list.
