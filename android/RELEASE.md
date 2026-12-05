# Android release

Current distribution: **0.5.2**, versionCode **11**, ARM64. Screen capture requires Android 11 or newer (the package minSdk remains 28).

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
