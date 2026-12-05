# Loot Finder remote control

Implementation of the accepted plan: one admin, 2–5 devices, Next.js on Vercel, Node backend on Render Free, TiDB MySQL-compatible Starter. APK continues offline. Changes to thresholds/battle limit/profile apply at the village before the next search. Stop now and stop after battle are distinct. Photos: newest 50/device, at most 7 days. No real farming test; install and hand off for the user to test.

## Progress

- [x] Inspect existing Android code and preserve uncommitted work.
- [x] Install official UI/UX Pro Max under ignored `.toolchain/skills`; run design-system search.
- [x] Back up connected tablet data before installing an update: `.toolchain/remote-2026-12-05/tablet-before.tar`, validated 292 entries / 999,913,860 payload bytes.
- [x] Backend code: migrations, authentication, pairing, durable commands, telemetry/session history, logs/photos and realtime tickets. Real TiDB integration test passes, including concurrent duplicate commands and concurrent photo uploads capped at 50.
- [x] Responsive web/BFF implemented and production build passes. UI fixture checked at desktop, 390px and 1024px; no horizontal overflow, modal pairing and queued command state verified. Real APK/backend end-to-end remains below.
- [ ] Kotlin network client, persistent stop/resume, pending configuration, logging/photos.
- [ ] Automated protocol/controller tests and build checks; no real battle.
- [ ] Deploy Vercel, Render Free, TiDB using user's accounts.
- [ ] Build/update APK, copy named APK to Download, verify data/checksum and hand off.

The canonical Pages plan and technical child are readable again. Confirmed design decisions are preserved here; this is a progress record, not a replacement objective.

## Current state / next work

- `control/shared/src/protocol.ts` defines the versioned JSON contract. Backend paths are in `control/server/src/app.ts`. Binary photo upload requires client-generated query `id` for retry deduplication, plus capturedAt/sessionId/phase/reason.
- `RemotePolicy.kt`, `RemoteTransport.kt`, `RemoteSecrets.kt`, `RemoteStore.kt` and `RemoteConnection.kt` compile; 20 Android unit tests pass (8 remote policy, 12 existing). SQLite journal/outbox and the HTTPS/WSS IO coordinator exist. **These are not wired to ScriptRunner or an APK settings screen yet.** Implement the main-thread RemoteHub/driver, service lifecycle, runner pause/drain/config hooks, snapshot/event/photo production and settings UI before building a handoff APK.
- Real TiDB Starter created: instance `10086786816072008366`, org `1372813089209400759`, Singapore, $0 spending cap. Private scoped application DB credential and generated admin login reside only in ignored `control/.env`; privileged bootstrap material is under ignored `.toolchain/remote-2026-12-05/`. Do not print secrets. Admin login identifier: `admin@lootfinder.local`.
- Schema migrated and owner initialized. Do not blindly rerun bootstrap (the owner already exists). `npm exec tsx -- --test server/src/store.integration.ts` tests live DB using disposable, scoped QA devices and removes them on completion.
- Real TiDB uses pessimistic REPEATABLE-READ. Current locking reads are required for idempotency lookups and photo pruning (normal snapshot reads previously produced duplicate command errors and 52 stored photos). Live test now passes duplicate concurrent command submissions, socket reconnect persistence, isolation, idempotent photo retry, concurrent 50-photo physical cap, seven-day expiry and revocation. There are 9 versioned schema statements, including photo write fence and run_sessions history.
- Web build and all workspace type checks pass. 11 Node unit/injection/socket tests pass. The device sync notification no longer wakes its sender into an infinite echo loop. Web reuses command IDs when retrying an uncertain request. Test fixture servers have been stopped; no temporary service processes remain.
- User explicitly delegated choosing all credentials and asked for a final summary. Admin and DB credentials were generated and saved locally; no more credential input is required. Use only scoped application DATABASE_URL from `control/.env` for Render. Keep privileged bootstrap material out of deploys.
- Render workspace Clash's workspace and Vercel hungtd2600s-projects are logged in, but no Loot Finder backend/web service has been deployed. TiDB UI connection dialog remains open; password is saved locally. No server or UI fixture processes are running.
- Keep existing Android uncommitted changes. No real farming run has been started. Installation/handoff and production verification remain required; the goal is not complete.

## Gates

Deployment credentials/account sessions have not yet been verified. Keep setup/auth checks ahead of production provisioning; never commit secrets. USB debugging needs authorization on the connected device. Do not claim deployment or APK completion until verified against live services/device.
