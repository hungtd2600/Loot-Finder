# Android release

Current distribution: **0.6.2**, versionCode **17**, ARM64 (prerelease for owner validation). Screen capture requires Android 11 or newer (the package minSdk remains 28).

Asset: `Loot-Finder-0.6.2-Live-Wake.apk`, 24,460,523 bytes. SHA-256: `1b54409de20ee3680086e1145b5f6b26ad912c2769ec8c2c87e652ec39b3bcf0`. This build renews a stale live socket on FCM, bypasses reconnect backoff for the wake hint, and clears socket readiness if the realtime-ticket request fails. It preserves an active manual lease. Firebase Android configuration is included; service-account credentials are never bundled. See [remote expansion verification and Firebase setup](../control/REMOTE-EXPANSION.md) for completed checks and remaining device requirements.

Build with Java 17+, Android SDK/NDK and the Rust Android target configured as in the project setup. Supply signing credentials through environment variables, never source control:

```powershell
$env:LOOT_RELEASE_STORE_FILE = '<absolute path to private PKCS12>'
$env:LOOT_RELEASE_STORE_PASSWORD = '<private password>'
$env:LOOT_RELEASE_KEY_ALIAS = 'lootfinder'
# LOOT_RELEASE_KEY_PASSWORD defaults to the store password.
.\android\gradlew.bat -p android assembleRelease testDebugUnitTest lintRelease --offline
```

Output: `android/app/build/outputs/apk/release/app-release.apk`. Release builds are not debuggable. Minification is disabled to retain the tested JNI/ML Kit behavior. Debug-only diagnostic entry points use the existing release implementations.

The distribution key preserves the certificate used for existing sideloaded installations, imported into a dedicated password-protected PKCS12. Its certificate subject remains `CN=Android Debug`; this is a compatibility decision for current installations, not a new signing identity or Play Store release. SHA-256 certificate fingerprint:

`b24c727a3c1616f146016cb0a71310aa368ec8a8e511a64e1ea2be88fec14972`

Keep the keystore and password backed up privately. The local copy is under ignored `.toolchain/signing/`; neither the key nor its JSON credentials may be uploaded. Losing or replacing this key prevents in-place updates of existing installations.

Before publishing: verify the APK with `apksigner verify --verbose --print-certs`, check versionCode/ABI and a non-debuggable manifest, run unit tests/lint, calculate SHA-256, and upload the APK plus checksum to GitHub Releases. Update `control/web/lib/release.ts` with the exact filename, version, size, digest and immutable release URL. Publish the release before deploying the website link. Do not overwrite an existing version's asset; use a new version for changed binaries.

Downloads: <https://loot-finder-control-hungtd2600.vercel.app/download>


0.5.4/code 13 remains a superseded prerelease used during tablet validation; 0.5.5/code 14 fixes the live refresh/input race. Do not replace either immutable GitHub asset.

The in-app updater validates GitHub HTTPS redirects, bounded size, SHA-256, exact package/version and the installed signing certificate. Android install-source authorization and Update confirmation may still be required. On a running session it waits for village, replaces in place and synchronizes durable commands before auto-resume; newer Stop fences win. Install the first updater manually in place without uninstalling.

QA baseline APKs are kept only under ignored `.toolchain/upgrade-tablet/`; the 0.5.5-qa baseline uses code 13 deliberately so the real Update path can install the official code 14 release. Never upload a QA baseline as an official release.
