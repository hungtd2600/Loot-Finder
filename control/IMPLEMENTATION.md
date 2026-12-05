# Loot Finder remote control — delivered 2026-12-05

Implementation of the accepted plan: one admin, 2–5 devices, Next.js on Vercel, Node backend on Render Free, TiDB Starter. APK continues offline; configuration applies at the village before the next search. Stop now and stop after battle are separate. Photos: 50/device, seven days, 512 KiB maximum. No real farming run in this delivery.

## Completed

- [x] Preserve existing Android work and back up tablet data (292 archive entries, 999,913,860 payload bytes).
- [x] Install and use official UI/UX Pro Max, persist design system, implement responsive dashboard/BFF.
- [x] Implement and migrate TiDB schema, initialize owner, pairing/authentication, durable commands, telemetry/session history, logs/photos, realtime tickets.
- [x] Implement Kotlin HTTPS/WSS connection, encrypted binding, SQLite command journal/outbox, local stop fence, pause/resume/drain/config hooks and pairing UI.
- [x] Run protocol/API/socket tests, real TiDB integration, Android unit/lint/build, Rust tests and isolated Android storage/Keystore checks.
- [x] Deploy Vercel Hobby, Render Free/Singapore, TiDB Starter/Singapore with $0 TiDB spending cap.
- [x] Pair real SM-X526B, verify profile/state, stop acknowledgments, log and photo through production. Verify HTTPS/WSS, origin/auth isolation, retry/deduplication and persisted data after backend/APK updates.
- [x] Install versionCode 9 (0.5.0-control), copy named APK to Download; verify build/installed/Download SHA-256 match and original dataset hash unchanged.
- [x] Prepare HANDOFF.md with URLs, full task inventory, checks, limits, recovery and manual test steps; keep credentials in ignored local files.

## Evidence and decisions

- Production web: https://loot-finder-control-hungtd2600.vercel.app
- Production API: https://loot-finder-api.onrender.com
- Canonical plan: https://chatgpt.com/space/page_c21d3acf35dc81919d119c2e84b57298
- Technical plan: https://chatgpt.com/space/page_bdf0766b98d081919a35f7eae6772209
- APK and checksum, exact device state and testing limits: HANDOFF.md.
- Owner identifier admin@lootfinder.local; credentials were generated at the user's request and saved in ignored control/.env and .toolchain/remote-2026-12-05/THONG-TIN-DANG-NHAP.txt. Privileged DB bootstrap material stays under ignored .toolchain. Do not print or commit these files.
- 11 Node unit/API/socket tests, one real DB integration suite, 22 Android unit tests and four Rust tests passed. Lint has zero blocking errors, with 40 warnings. Android isolated storage/Keystore check passed on the tablet.
- Actual TiDB uses pessimistic REPEATABLE-READ; current locking reads and conflict retries protect duplicate commands and the concurrent physical 50-photo cap. Capture age also expires offline photos.
- Idle CONFIG remains staged until a controller confirms the village. A completed count is recorded before a return-to-village pause to avoid counting the same result twice on Resume. A new binding clears the old server command revision/outbox without touching portable game/config data.
- Tablet is paired with Event, 400000/400000/4000, target 0 and ready=true. Session remains PAUSED; old completed count 22 is retained. Use New Session for a fresh one-battle manual test.
- Fixture records were removed. No real Start/Resume command was issued to the tablet. No actual battle was run; multi-device live farming remains for the user's test.

The delivery point is reached. Stop agent testing and leave the user to test farming manually.
