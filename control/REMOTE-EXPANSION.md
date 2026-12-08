# Remote expansion 0.6.0

Web/API and APK support leased manual control across launcher, Settings and game; double tap, hold, drag, pinch, recent apps, notifications, quick settings and lock screen. Text replacement/insertion/Enter uses supported editable fields and a focus token; custom game editors without accessible text remain unsupported. Viewing alone does not pause farming. Manual release resumes only if configuration is ready and no newer Stop fence exists.

Workspace jobs are durable in TiDB and acknowledged by APK. Read, create, clone, rename, delete and save profile configuration. Deletion protects the active/resumable profile. Saves compare a full configuration revision and stage changes until village when running. Web forms cover roster order, quantities, POINT/LINE, drag timing, hero skill timing, spell points, camera, run limits, resource regions and shared device data. Advanced JSON preserves existing opaque configuration fields. Lossless capture and desktop image import support zoom, point selection, adjustable rectangle corners, native button/resource model creation and second-image validation before confirmation. Model training edits a draft; Save commits a validated dataset generation atomically.

Artifact upload uses 512 KiB binary parts, idempotent part writes, SHA-256 and READY finalization. Missing chunks resume after transient errors without blocking heartbeat/control. READY files expire after 24h server time; unfinished uploads expire after 1h. Download uses a scoped one-use ticket and streams directly from Render, not through Vercel. Downloads are bounded to 15 minutes; expired chunks are physically removed one hour later. Initial limits: 32 MiB diagnostic ZIP, 512 MiB dataset, 1 GiB temporary reservation quota. Export supports the whole device dataset or one profile with its shared library/assets. Error ZIPs contain the selected failure's effective config, pinned frame and 96 KiB log tail captured at failure time; local history is bounded to 40 failures.

## Firebase configuration

Production Firebase setup was completed on 2026-12-08 for APK 0.6.1/code 16. The Android client configuration is bundled in the signed APK; the service-account key is stored only in the Render API environment and an ignored private local backup. Firebase HTTP v1 OAuth and validate-only send checks passed. The tablet registered its token, and an API-triggered reconnect created the APK's FCM notification while the screen was off. A second test forced deep idle (IDLE), received a fresh FCM notification and completed WAKE; battery/idle simulation was restored afterward. These short tests used USB and do not establish natural unplugged sleep or battery performance.

For another Firebase project or a clean build, supply the following configuration:

1. Register Android app io.github.lootfinder in your Firebase project.
2. Copy android/app/src/main/assets/fcm-config.example.json to fcm-config.json and fill public Android client configuration. This file is ignored by Git. Rebuild APK after providing it.
3. Set FCM_SERVICE_ACCOUNT_JSON on Render only. Grant Messaging send permission and enable the API. Do not put a service account/private key in the APK or web bundle.
4. Allow notifications on the device. FCM reconnect messages post a visible notification and request authenticated queue synchronization, never execute gestures directly.
5. Test actual Doze delivery on each device. Force stop of Loot Finder requires manually opening the APK.

## Verification completed

TypeScript check; Next production build; Node tests including stale frames and long drag; Android signed release build, 42 JVM tests, release lint. Real TiDB integration exercises cross-role rejection, durable jobs, conflict replay, part checksum, 24h expiry and one-use download ticket, with temporary test rows cleaned up.

On the connected SM-X526B: in-place release installation; wake from screen-off with no secure lock; actual gesture/text acknowledgements; clone and optimistic revision rejection; lossless full resource/global configuration roundtrip through API and atomic dataset switch. Two complete farming battles returned to village while a 253,087,554-byte backup uploaded in 483 parts. The streamed download matched SHA-256 and all 49 manifest entries. A ZIP stream write defect found during that test was fixed to avoid per-byte writes and screenshot starvation. Original profiles were kept unchanged; test runs used a clone.

Final APK checks also passed after Samsung Close all: the keep-alive service remained active, authenticated READ completed, and a screen-off WAKE completed. Native resource training/readback and desktop image upload → APK import → readback passed without changing saved configuration. Native button checking passed on its source; there was no distinct saved proof image to exercise the complete second-image confirmation regression. The QA profile was deleted and the original default profile selected again. Public APK and checksum are available in [v0.6.0](https://github.com/hungtd2600/Loot-Finder/releases/tag/v0.6.0).

## Remaining verification

Natural unplugged battery/Doze tests, S21+ checks and a multi-battle manual-takeover regression remain unverified. A full new-device sample collection run remains to be checked by the owner. The source gallery currently lists the most recent 100 images. Text input requires a compatible accessible editor or Android input connection. Detailed battery/performance baselines and p50/p95 across both devices are pending actual runs. The FCM notification checks establish receipt on the tablet, including forced deep idle; they do not prove long-duration natural sleep reliability on every device.

## Live screen wake fix 0.6.2

Opening Xem màn hình now prepares the device through an authenticated, short-lived durable WAKE job and FCM, waits for the APK to acknowledge AWAKE, then requests live frames. Viewing does not acquire input or pause farming. Manual takeover remains explicit. Missing frames trigger bounded recovery; the same panel provides Bật màn hình / Kết nối lại and actionable timeout/secure-lock errors. An intentional web Lock action suspends automatic wake until the user requests it again.

The relay allows one screenshot request in flight for up to 10 seconds. The old two-second refresh loop could continually replace its request ID and discard slow frames. Device reattachment announces availability to existing viewers. Workspace acknowledgments notify admins only, preventing a second FCM hint from immediately tearing down the recovered socket.

APK 0.6.2 renews a stale socket when FCM wakes a device without active manual control, bypasses ordinary reconnect backoff, and restores the disconnected state when ticket acquisition throws. No input is replayed and no farm session starts as a side effect of viewing.

Authenticated production Edge UI on SM-X526B was exercised directly: the original empty-screen failure was observed; opening the updated tab from a screen-off device displayed a real 2304×1440 frame; manual Home changed the rendered image to the launcher; a tap on that image opened Loot Finder; web Lock followed by Wake restored both image and controls. A separate run confirmed IDLE/Dozing after 45 seconds of forced deep idle, then opened the same tab, received images and successfully used Home. The farm stayed PAUSED with the original three profiles. Battery/idle simulation was restored via a bounded finally guard.

Validation: 31 server tests plus 6 shared tests, TypeScript, Next production build, real TiDB wake job/authentication/deduplication/expiry integration, 42 Kotlin JVM tests and release lint. These are short connected-tablet tests, not an unplugged multi-hour reliability or battery benchmark.
