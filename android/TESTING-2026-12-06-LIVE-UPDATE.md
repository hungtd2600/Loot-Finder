# Live control and updater validation · 2026-12-06

Candidate: Loot Finder 0.5.5, versionCode 14, ARM64, release nondebuggable. Public APK is 22,716,372 bytes; SHA-256 `9518f4f3e87bbdde3d11e6a4a5b50d53177a0d03164a659199aa355bdc3186d9`. Certificate SHA-256 remains `b24c727a3c1616f146016cb0a71310aa368ec8a8e511a64e1ea2be88fec14972`.

## Passed

- 42 Kotlin unit tests; debug/release compile, release build, lint (0 errors, 63 warnings).
- 6 shared + 21 backend tests, including authenticated real WebSocket connections and fresh-frame regression. All workspace type checks and Next.js production build.
- API Render and Vercel deployments; public APK download has the same size/hash as the local signed artifact and public updater metadata.
- Native Edge desktop fixture: category filters, independent history scrolling, details and offline/live controls. Tablet-width heading adjustment implemented; further rendered testing stopped by user Escape.
- Samsung SM-X526B in-place QA installation retained 3 profiles, paired device ID, thresholds 400000/400000/5000, completed 12 and battle target 200. Full private backup taken beforehand: 242 files, 1,018,908,965 payload bytes.
- Actual production socket screenshots, pause ACK, Home, Open game, tap and swipe ACK.
- Close all kept RemoteKeepAlive foreground service and web connectivity. Secure screen lock correctly reports MANUAL_UNLOCK_REQUIRED and refuses unattended unlocking.

## Fixed from device evidence

The initial candidate rejected a manual operation when auto-refresh replaced the frame ID during submission. APK and relay now retain at most four recent frame metadata records, accept only records up to 5 seconds old, clear incompatible geometry/game state, and retain one ordered input in flight. Covered by server and Kotlin regression tests. The original 0.5.4 stays a superseded prerelease; its immutable artifact is not overwritten.

## Awaiting user unlock — do not mark passed

Tablet is securely locked after the negative wake test. A manual unlock was requested through chat. It currently has the 0.5.5-qa / code 13 baseline, intentionally lower than official code 14 to exercise a genuine in-app upgrade.

Still required: patched manual Close, explicit manual release/restart, one full battle, Update download and waiting for village, Android installation confirmation, automatic reconnect/resume with preserved counters, and a portable-data comparison after replacement. S21+ is not connected. Nonsecure physical wake remains untested on this secure tablet.

No real farming Start/Resume has been sent during these tests; session remains paused. Keep the computer on until unlock-dependent tests are complete, as requested by the user, then finish handoff/release status and shutdown. Credentials, archives, images and QA baseline binaries stay ignored under `.toolchain/upgrade-tablet/`.
