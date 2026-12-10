# Loot Finder Control

Single-owner dashboard for 2–5 Android devices. Next.js runs on Vercel; a Node/Fastify service on Render Free stores commands, device state, logs, sessions and JPEG photos in TiDB Cloud. The local Android runner remains the authority for gestures and continues offline.

## Local development

Use Node 24. From `control/`, run `npm ci`. Copy `.env.example` to the ignored `.env`, fill a **dedicated** MySQL database and strong owner password. Run:

```powershell
npm run migrate --workspace @loot/server
npm run bootstrap --workspace @loot/server # once only
npm run dev --workspace @loot/server
```

In another shell set `BACKEND_URL=http://localhost:4000`, then `npm run dev --workspace @loot/web`. The production BFF accepts only HTTPS backends. Only the backend receives database credentials; the browser has an HttpOnly session cookie and short-lived one-use WebSocket tickets.

## Deployment

- Render: repository root directory `control`; Node 24; Free compute; Singapore; build `npm ci --include=dev && npm run migrate --workspace @loot/server`; start `npm start --workspace @loot/server`; health `/health`.
- Render variables: scoped `DATABASE_URL`, `DB_TLS=true`, exact production `PUBLIC_WEB_ORIGIN` without a trailing slash. Bootstrap the owner once using the ignored local `.env`; owner passwords do not need to remain in Render environment variables.
- Vercel: root directory `control/web`, Next.js preset, include files outside root, install `cd .. && npm ci`, build `npm run build`, server-side `BACKEND_URL=https://<service>.onrender.com`. No `NEXT_PUBLIC_` secrets.
- Do not deploy `.toolchain/`, `.env`, APK data archives or any privileged bootstrap credential. `render.yaml` is a repeatable service specification.

## Pair and use

Sign in with username **admin** and the existing administrator password. The previous owner account is preserved with the same password and device data; email remains accepted by the backend for older clients/scripts. There is no public registration.

Choose **Tài khoản → Đổi mật khẩu**, enter the current password and the new password twice (any nonempty password up to 256 characters, including short values such as `123`). Password rotation revokes all web sessions and admin WebSockets; sign in again with the new password. Paired APK credentials are separate and remain active. The generated private handoff file contains the initial password only and is not automatically updated when you change it on the website.

1. Sign into the dashboard and choose **Ghép thiết bị** to create a single-use 8-digit code valid for ten minutes.
2. In APK open **Kết nối quản trị**, enter the Render API URL, device name and code. Each device gets a separate encrypted credential; profile exports do not carry this binding to another device.
3. Enable Loot Finder Accessibility, unlock the device and finish all required local calibration. The web lists missing requirements and leaves Start disabled until ready.
4. Start/resume, stop now, stop after battle, or request a photo. Queued is not success: wait for the device's completed acknowledgment. **Phiên mới** resets the session counter; Resume keeps it.
5. Thresholds, target battle count and profile changes apply at the village before the next search. Existing completed battles count toward the updated target. Coordinate/template editing remains in the APK.

Start/resume/photo commands expire after two minutes. Stops and configuration survive an extended disconnect. UUID command journals prevent retries from replaying gestures. A local Stop fences older remote Starts. Stop now blocks new gestures and waits for the current gesture to settle; Resume re-observes the screen. Stop after battle continues to the village, or pauses before entering a new battle if none is underway. Process recovery preserves the two-minute game cooldown and does not replay an uncertain deployment.

Device heartbeat: 30 seconds with WebSocket wakeups; dashboard fallback polling: 15 seconds, coalesced realtime refresh. Render Free can cold-start, so first pairing/login may take about a minute. Background connectivity depends on Android allowing the app/accessibility service to remain active. Device credentials can be revoked independently from the dashboard. Configuration submitted while idle also waits until a running controller confirms the village.

Photos are captured only on errors or explicit requests, compressed to at most 512 KiB, kept at most 50 per device and seven days. The offline outbox uses the same cap. Logs keep seven days / 10,000 entries per device. Live screenshots are ephemeral and sent only while an authenticated viewer is open; they are not stored with diagnostic photos.

## Validation

```powershell
npm run check
npm test
npm run build --workspace @loot/web
npm exec tsx -- --test server/src/store.integration.ts
npm exec tsx -- --test server/src/auth.integration.ts
```

The integration commands require TiDB configured in `.env`; they create disposable QA records and remove only their own records. Auth integration scopes an internal Store to a generated QA account that cannot sign into the production owner API; it tests rotation/concurrent login without modifying the real owner's password. Android `RemotePolicyTest` covers replay, stale revisions, expiry, local stop and configuration bounds. Opt-in debug `RemoteChecks` verifies SQLite restart durability, acknowledgement races, photo retention and Android Keystore on the connected device; it sends no gesture or network request.

See `IMPLEMENTATION.md` for actual deployment and handoff status. An automatic battle is deliberately outside this delivery check; the user will test farming manually.


## Live control and in-app updates (0.5.4)

- Dashboard feedback disappears after four seconds. Category cards filter devices; command/session histories scroll independently.
- **Xem màn hình** requests adaptive JPEGs: 1 fps viewing; up to 2 fps while actively controlling, 1 fps after 15 idle seconds and 0.5 fps after 60. Hidden viewers and explicit screen-off stop captures. Frames are memory-only on Render, bounded to 512 KiB, and expire for input after five seconds.
- **Điều khiển tay** acquires an exclusive 15-second renewable lease, pauses the APK, wakes a nonsecure screen, then acknowledges readiness. Only then can you tap/swipe a fresh device image or use Home/Back/Recents/Screen off. There is one in-flight input and no replay after reconnect. Input remains bound to the current screen dimensions, fresh frame and exclusive lease, including outside the game.
- **Kết thúc điều khiển tay** restarts Clash of Clans and resumes the saved session/count. Interrupted battles retain the two-minute recovery rule. Closing the viewer, hiding the tab, disconnecting or lease expiry keeps farming paused. STOP always invalidates older manual/update resume tasks.
- In APK **Kết nối quản trị**, enable **Duy trì kết nối khi đóng ứng dụng** and allow notifications. The special-use foreground service keeps the connection after swiping away recent tasks when Android permits. It does not bypass Force stop, manufacturer battery restrictions, a password/PIN/pattern/SIM lock or the first unlock after reboot.
- APK **Cập nhật ứng dụng** checks `/api/releases/latest`, downloads an official GitHub release, verifies bounded size, SHA-256, package, version, ABI/SDK and the currently installed signer. It uses Android PackageInstaller in place and preserves profiles, images, SQLite and pairing keys. Android may require install-source authorization and an Update confirmation.
- When farming, installation waits for village after the current battle; when only searching it returns to village before installation. After replacement the APK waits for command synchronization, and resumes only if the session was running and no newer Stop/control fence exists. A canceled/failed installation stays paused on the existing app. A disconnected, unpaired device can start locally after updating.
- Install the first updater APK in place once; older APKs do not have the Update button. Never uninstall to upgrade. Both the initial package replacement and later updates must use the same signing certificate.

See `../IMPLEMENTATION-REMOTE-UPGRADE.md` for current evidence and real-device verification status.

## Adaptive live view · 0.6.3 / code 18

Frames use `LFR1` + big-endian 32-bit metadata length + UTF-8 JSON + JPEG. Metadata includes request/frame UUIDs, original/display dimensions, transmitted dimensions, game flag and power/thermal limit. Binary is explicitly requested by the upgraded server; old JSON/Base64 paths remain. The relay accepts only the current authenticated device socket and outstanding request (10-second limit), max 512 KiB JPEG / 2 KiB header. One capture per device, no frame queue; early requests get a bounded retry delay rather than timing out. Manual owner can request every 500 ms; viewers every 1,000 ms. Screenshot source for OCR remains unchanged, with the existing shared 400 ms Android capture floor.

Live JPEG: 960 px long edge / quality 60; congestion or power/thermal limits use 800 / 50. Three >800 ms samples reduce cadence/quality; ten <500 ms samples recover. Power saver or moderate thermal state caps cadence at 1 fps. The web owns and revokes Blob URLs, decodes before committing, discards outdated decode results, and isolates image state from the dashboard. Entering/exiting fullscreen preserves the socket/lease; object-fit contain coordinates ignore letterbox bars. Escape exits, unsupported browsers expand within the page. The compact viewer retains only manual control, Home, Back, Recents, wake/reconnect, screen off and fullscreen; profile/data tools have a separate tab.

Delete device is a soft revocation with confirmation, from cards or details. It closes device/viewer sockets, invalidates queued commands/workspace jobs and rejects old credentials, preserving archived server history and local APK profiles/farming. Test devices only were revoked; no real device was deleted.

### Verification on SM-X526B (9 December 2026)

- `npm run check`, Next production build, 42 Web/API unit tests (6 shared + 36 server), 42 Kotlin unit tests, `lintRelease` passed. TiDB workspace integration and temporary-device revocation/re-pair checks passed.
- 0.6.2 baseline: 15 frames / 30 s, 0.50 fps, first Home result after 1,937 ms. Baseline allowed the default 15-second display timeout; this is a reference run, not a controlled image-quality/byte comparison.
- Final APK active-screen run: 56 binary frames / 30 s, 1.90 fps, mean request-to-frame 404 ms, first Home result 528 ms, 1,994,440 bytes (~66.5 kB/s), no capture errors. Home was repeated every 8 seconds to keep the same screen awake. Metrics exclude JPEG browser decode and browser paint latency; target 2 fps is best effort.
- Four PSS samples: 113,423 → 91,263 → 104,591 → 77,515 KiB; RSS 217,340 → 182,160 KiB. Android aggregate `dumpsys cpuinfo` reported ~10% for the app over its sampled window (not a precise per-frame CPU comparison). No monotonic growth observed in this short run; no hours-long leak/battery claim.
- Forced deep Doze + display off: wake API/FCM path acknowledged AWAKE in 4,145 ms; manual control then obtained a frame in 929 ms and Home ACK in 1,093 ms total. Battery simulation and forced idle were restored. This is not proof of unattended hours on battery.
- Wi-Fi disabled 5 seconds then restored: wake acknowledged in 2,778 ms; subsequent frame in 1,000 ms / Home ACK in 1,157 ms. Original Wi-Fi state preserved.
- Edge desktop: binary image, direct tap into Settings, Home/Recents, swipe to the app drawer, explicit Screen off/wake/reconnect, fullscreen and Escape exercised against the tablet. Coordinate unit tests cover portrait/landscape, resize and letterboxing. Physical phone-browser testing and longer unplugged endurance remain separate checks.
- Found and fixed during QA: Android may return a black screenshot while display is off; capture now reports sleep so the viewer wakes it (except explicit Screen off). Network jitter could cause a silently rate-limited request to wait 10 seconds; relay now supplies retry delay. A bounded 6-second screenshot callback and 8-second live-capture watchdog prevent a missing Android callback from holding the capture slot indefinitely; late callbacks are discarded. Live image processing runs at background thread priority.

APK: `android/Loot-Finder-0.6.3-Adaptive.apk`, installed in place and copied to `/sdcard/Download/Loot-Finder-0.6.3-Adaptive.apk`. No farming battle was started during these tests. Signing certificate is unchanged. Release SHA-256 is published beside the APK and on `/download`.

## Diagnostics and reviewed profile patches · 0.6.4 / code 19

Device deletion fixes both the browser helper and Vercel proxy: requests without a body no longer carry JSON content type. Fastify had rejected the old DELETE request with 400 before revocation. The confirmation dialog retains its own error, revocation uses a transaction, and list refresh responses predating deletion cannot restore the removed card. Logo is a home link with a full reload; logout alignment was checked at desktop and 375px phone width.

In **Hồ sơ & dữ liệu**, choose **Đọc từ thiết bị**, then **Chẩn đoán lỗi nhẹ**. Choose an existing incident to download its ZIP; a separate button retrieves the original PNG. To report a silent failure, choose a recorded battle or **Ảnh hiện tại** and press **Báo lỗi lượt đã chọn**, then refresh with **Đọc từ thiết bị**. Current-image reports are explicitly MANUAL, not proof of a particular farming failure. Full backups remain separate and can still contain the entire image library.

New incidents contain summary.txt, manifest.json, profile.json, trace.jsonl, patch-template.json, a JPEG overview and lossless native/OCR/button/unit crops. They do not embed the original full-screen PNG or the source image library. Diagnostic events identify session, house, phase, queue cursor, unit index, source/target gesture, timing and dispatch result. Relevant checkpoint images are kept at camera/deployment/result milestones. Up to 200 events cover the preceding 120 seconds and following 30 seconds while events continue. Capture age/house/phase, missing/pruned images, reasonCode and quantityVerified=false distinguish evidence from assumptions. Existing JSON/Base64 OCR and troop behavior are unchanged; completed gestures never prove that all units were deployed.

At most 20 battle directories and 40 incidents are kept locally, with a 100 MiB image budget. Original error PNGs are retained locally while available and retrieved only on request. Exports retain the existing 24-hour web expiry and 32 MiB diagnostic cap. Image encoding uses a background executor and at most two retained bitmap copies. Old incidents export with a legacy label; historical evidence cannot be reconstructed retroactively.

An analyst fills changes in patch-template.json, naming JSON-pointer paths with exact before/after values. Format is loot-profile-patch version 1, bound to profileId, width, height and baseRevision. Supported edits include camera/read delays, anchor points, troop source/deployment coordinates/count/delay/drag/skill settings, spell points, resource regions, run settings and shared speed. Models, verification flags, credentials and arbitrary preferences cannot be patched. Models must use the existing capture/train/verify UI. ProfilePatchTest documents valid edits, ordering and rejection rules.

Upload the JSON under **Duyệt bản sửa hồ sơ**. APK produces the preview, the user reviews all values/shared warnings and confirms apply. APK rechecks the revision and before values, saves a backup and delegates to the existing atomic SAVE/pending-village mechanism. **Tạo preview hoàn tác** produces another reviewed patch; it refuses conflicting values. Shared data affects other profiles and is highlighted. Diagnostics/profile patches require diagnostics-v2/profile-patch-v1 capabilities; older APKs retain their previous workflows.

Verification: 44 Web/API tests (6 shared, 38 server), 51 Kotlin tests, production web build and release lint passed. Browser QA deletion succeeded through the real Vercel proxy, reduced device count 5→4 and its old credential was rejected. No real device, including SM-G996U, was deleted. Logo navigation and mobile logout layout were checked. On SM-X526B, a temporary clone passed preview/apply/undo, stale preview rejection and verification-forgery rejection, then was removed without changing the selected farming profile. A MANUAL diagnostic ZIP was 488,582 bytes (~477 KiB), included 20 lossless crops and excluded the full original PNG. The 253 MB full backup is a different scope, not an equivalent compression benchmark. No farming battle was started; future unattended failure collection still needs real farming feedback. APK was installed in place and copied to Download during QA; tablet USB was disconnected when final release verification resumed.
