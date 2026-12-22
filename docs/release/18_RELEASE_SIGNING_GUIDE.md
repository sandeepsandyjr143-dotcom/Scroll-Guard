# 18 — Release signing (Play App Signing)

The RC artifacts are **unsigned** (no keystore on this machine; none must be in Git).

1. Create an upload key (owner, once):
   `keytool -genkeypair -v -keystore minutemine-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000`
   Store the .jks and passwords in a password manager plus an offline backup. Never commit.
2. Create `keystore.properties` in the repo root (gitignored) from `keystore.properties.sample`, or set the CI environment variables listed in `app/build.gradle`.
3. Build: `gradlew.bat bundlePersonalRelease` (or `bundleCombinedRelease`).
4. Play Console > Create app > Release > Setup > App signing: accept **Play App Signing** (Google holds the app signing key; you upload with the upload key).
5. Upload the first AAB to Internal testing. Copy the **app signing key SHA-1/SHA-256** to Firebase (combined build) for Google sign-in.
6. Lost upload key: request an upload key reset in Play Console (possible with Play App Signing).

Do not generate production keys without the owner; do not reuse the debug key.
