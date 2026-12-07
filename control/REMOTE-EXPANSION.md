# Remote expansion 0.6.0

Web/API and APK support leased manual control across launcher, Settings and game; double tap, hold, drag, pinch, recent apps, notifications, quick settings and lock screen. Text replacement/insertion/Enter uses supported editable fields and a focus token; custom game editors without accessible text remain unsupported. Viewing alone does not pause farming. Manual release resumes only if configuration is ready and no newer Stop fence exists.

Workspace jobs are durable in TiDB and acknowledged by APK. Read, create, clone, rename, delete and save profile configuration. Deletion protects the active/resumable profile. Saves compare a full configuration revision and stage changes until village when running. Web forms cover roster order, quantities, POINT/LINE, drag timing, hero skill timing, spell points, camera and run limits. Advanced JSON preserves existing opaque configuration fields. Lossless capture/image lookup supports zoom, point selection, rectangle selection, native button model creation and second-image validation before confirmation.

Artifact upload uses 512 KiB binary parts, idempotent part writes, SHA-256 and READY finalization. READY files expire after 24h server time; unfinished uploads expire after 1h. Download uses a scoped one-use ticket and streams directly from Render, not through Vercel. A bounded download may finish before expired chunks are physically removed one hour later. Initial limits: 32 MiB diagnostic ZIP, 512 MiB dataset, 1 GiB temporary reservation quota. Existing APK export still contains the complete dataset, not a portable single-profile subset. Error ZIPs contain the selected failure metadata/effective config, frame and copied session log; local history is bounded to 40 failures.

## Firebase configuration still required

1. Register Android app io.github.lootfinder in your Firebase project.
2. Copy android/app/src/main/assets/fcm-config.example.json to fcm-config.json and fill public Android client configuration. This file is ignored by Git. Rebuild APK after providing it.
3. Set FCM_SERVICE_ACCOUNT_JSON on Render only. Grant Messaging send permission and enable the API. Do not put a service account/private key in the APK or web bundle.
4. Allow notifications on the device. FCM reconnect messages post a visible notification and request authenticated queue synchronization, never execute gestures directly.
5. Test actual Doze delivery on each device. Force stop of Loot Finder requires manually opening the APK.

## Verification completed

TypeScript check; Next production build; Node tests including stale frames and long drag; Android signed release build, 42 JVM tests, release lint. Real TiDB integration exercises cross-role rejection, durable jobs, conflict replay, part checksum, 24h expiry and one-use download ticket, with temporary test rows cleaned up.

## Verification/feature gaps to finish

Real FCM delivery requires the project configuration above. Natural battery/Doze performance and multi-battle manual takeover regression need a device available for interactive tests. Dedicated web editing/training of resource digits and global device calibration is not yet equivalent to the APK; use the existing APK screens through manual control for these fields. Source image import from a desktop file and crop-corner handles are not yet implemented. Dataset export is complete-device rather than selected-profile only. Detailed performance baselines and p50/p95 across both devices are pending actual runs. Do not interpret build/test success as completion of those cases.
