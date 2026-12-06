# Loot Finder remote upgrade · 2026-12-06

Accepted plan: <https://chatgpt.com/space/page_86a44a853f5081918fab96afc2f98ab1>.

## Implemented

Web feedback expires after 4 seconds, status cards filter devices with text search, command/session histories have bounded accessible scrolling. UI follows the existing verified UI/UX Pro Max dashboard design.

Authenticated ephemeral live JPEG relay and viewer; exclusive renewable pause-acknowledged manual leases; fresh original geometry, ordering and one input in flight; game-only tap/swipe/Back plus Home/open/close game. Viewer alone never pauses farming. Explicit manual release restarts/farms with preserved count and interrupted-battle cooldown. Disconnect, hidden tab, timeout and STOP cancel control without resuming. Local and server Stops fence queued resume callbacks.

APK user-enabled foreground keepalive with persistent notification and boot/unlock/package-replacement restoration. Nonsecure screen waking/dismissal; password/PIN/pattern/SIM locks require manual unlock. Manufacturer restrictions and Android Force stop remain outside the service guarantee.

In-app update screen; public version metadata; bounded official HTTPS APK download; size/hash/package/version/SDK/ABI/signer checks; user-confirmed PackageInstaller replacement. Wait for battle/village, preserve all data and pairing, synchronize commands before conditional auto-resume. Stop, cancel and interrupted install keep the old app paused. First updater APK requires one in-place installation.

## Verification

- Node: 6 shared + 20 API/relay/auth/socket tests pass. Includes authenticated actual WebSocket transport, pause/input ACK, ordering, stale frames, competing windows, timeout/reconnection and STOP cancellation. Optional telemetry remains backward compatible.
- Android: 40 unit tests pass, debug/release compilation and lint pass (0 errors, 64 warnings). Official release is nondebuggable ARM64, same installed signing certificate. Android 11+ required for screenshots.
- Next.js production build and all workspace type checks pass.
- Rendered desktop fixture checked through native Edge: category filtering, details, independent history scroll areas, live/offline controls. Fixed tablet-width heading shrink. Additional browser testing was stopped by user Escape; no simulated image was represented as a real tablet capture.
- Tablet reconnected after initial unavailability. Backup, in-place update, wake/keepalive/manual control and farming/update validation are now in progress; record actual outcomes below. S21+ not connected.

## Release process

Build signed 0.5.4/code 13, deploy compatible API, publish immutable APK/checksum, update web metadata and push main for Vercel. Verify live version/bytes and commit/push all source. Private backup, credentials and signing material remain ignored under `.toolchain/`.

Final tablet and deployment outcomes: pending.
