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

Photos are captured only on errors or explicit requests, compressed to at most 512 KiB, kept at most 50 per device and seven days. The offline outbox uses the same cap. Logs keep seven days / 10,000 entries per device. No continuous screenshot stream.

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
