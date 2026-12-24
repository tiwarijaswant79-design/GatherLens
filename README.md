# GatherLens

GatherLens is a private event camera: guests shoot photos on Android, uploads are reviewed by the host, and approved photos appear in a shared gallery. A React website lets both **hosts/admins** and **guests/customers** register themselves: hosts create and manage events (live approval queues, moderation, audit history, permanent cloud event deletion), while customers join with an invite code and open the read-only shared gallery.

The project now uses an **Amplify-native backend contract**: Better Auth under `/auth`, a PostgREST-compatible data/RPC API under `/rest`, Postgres migrations in `migrations/`, and only the publishable backend key on clients. The old Supabase client, schema and Edge Function were removed.

## Implemented in source

- **Android app** (`app/`): Kotlin, Jetpack Compose, CameraX, Room, WorkManager, Android Keystore AES-GCM local upload vault.
- **Amplify authentication**: email/password sign-up and sign-in, session cookie stored in app-private storage, short-lived bearer token for data calls. The Android first screen asks only for name (on sign-up), email and password. The backend URL and publishable key are compiled in from `AMPLIFY_BACKEND_URL` / `AMPLIFY_BACKEND_PUBLISHABLE_KEY`, never typed by guests.
- **Self-service account roles**: new Android sign-ups are guest/customer accounts and go straight to joining an event, shooting and viewing galleries; the "Create an event" action is hidden for them. On the website people register themselves as either **Host / Admin** (can create/manage events) or **Guest / Customer** (can join by invite code and view galleries). The role lives in `public.profiles` via the `register_account` RPC; `create_event` rejects guest accounts in SQL. Accounts created before roles existed have no profile row and remain host-capable.
- **Member approval**: `join_event` creates a `pending` member when the event requires member approval (default `true`). Pending guests see a waiting screen and do not get a local event, camera or gallery until the host approves them. Declined/removed guests cannot re-enter the pending queue automatically; the host can explicitly re-approve them.
- **Upload approval**: shots are compressed, encrypted locally and uploaded with the publishable key. `commit_photo` stores guest uploads as `pending` when upload approval is required (default `true`). Pending uploads are excluded from the live gallery and shown in host approvals on Android and web.
- **Approval controls**: host/co-host can approve or reject pending members and pending uploads, and toggle the two approval rules. Turning a rule off releases items waiting behind that rule. Web admin has the same controls.
- **Moderation**: host/co-host can confirm, hide, restore or remove photos; a guest can remove only their own photo. Actions are written to `audit_log`.
- **Cloud event delete**: event creator only (`host_user_id = auth.uid()`). The `delete_event` RPC deletes the event row; foreign-key cascades remove members, moments, photos, every stored `photo_files` row and audit rows. The Android host removes its local copy after cloud success; other clients clear cached copies when they sync and discover the event is gone. Web admin requires an explicit confirmation modal.
- **Website** (`web-admin/`): Vite + React + TypeScript + Tailwind. Register or sign in on the site itself. Host/Admin accounts see the management console: create events, view QR, review pending members and uploads, moderate photos, change policy, inspect audit log, and delete the cloud event. Guest/Customer accounts get a read-only experience: join an event with an invite code from the sidebar, wait for host approval if required, then browse approved photos. It polls every few seconds for the live queue and membership approval.
- **Hosting build config** (`amplify.jsonc`): builds the static web admin from `web-admin/` and serves `web-admin/dist` with SPA fallback.

## Approvals workflow

1. Host creates an event. Host is inserted as an active `host` member. Both approval flags default to `true`.
2. Guest creates/signs in to an account, scans the host QR and enters a display name. `join_event` returns `member.status = pending`.
3. Guest waits on "Waiting for approval"; the screen polls every 4 seconds. Host sees the display name in Approvals (Android host dashboard and web admin) and chooses Approve or Reject.
4. Once approved, the guest's next poll returns `active`, persists the local event and opens it. Camera and gallery buttons unlock. A removed/declined guest gets a final error and stops polling.
5. An active guest captures a shot. It is queued offline-safely, then uploaded with `put_photo_file` and committed with `commit_photo`. For a guest when upload approval is on, the photo is `pending` and stays hidden from the gallery; the shooter sees "Waiting for host" in their recent shots.
6. Host approves (`confirm`/`approve`) or rejects (`remove`/`reject`) pending uploads. Approved photos become `confirmed` and appear in the gallery after the next 4-second refresh. Rejected photos become `removed`.
7. Host can modify approval rules at any time. Root/co-host permissions are checked in SQL, not just in the UI.

## Configure and run

Backend values are public client configuration, not secrets:

```powershell
$env:AMPLIFY_BACKEND_URL = "https://your-backend-url"
$env:AMPLIFY_BACKEND_PUBLISHABLE_KEY = "your-publishable-key"
```

- **Database**: apply `migrations/20261224000000_gatherlens_init.sql`, then `migrations/20261224000001_approvals_followup.sql` and `migrations/20261224000002_account_roles.sql` (both follow-ups are idempotent and safe on an already-initialised database). The last migration adds `public.profiles`, `register_account(p_account_type)` and the guest check in `create_event`; registration needs it deployed.
- **Android**: put the two values in local.properties or environment variables, then build with JDK 17 and Android SDK 35:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain
```

APK output: `app/build/outputs/apk/debug/app-debug.apk` and a copy at `releases/GatherLens-debug.apk`.

- **Web admin**:

```powershell
cd web-admin
npm ci
npm run build
```

For local dev: `npm run dev`. For Amplify hosting, the root `amplify.jsonc` installs/builds inside `web-admin/` and serves `web-admin/dist`.

See [AMPLIFY_SETUP.md](AMPLIFY_SETUP.md), [docs/SETUP.md](docs/SETUP.md), [ARCHITECTURE.md](ARCHITECTURE.md), [TESTING.md](TESTING.md) and [STATUS.md](STATUS.md).

## Honest verification status

Locally verified in this workspace on 2026-12-24:

- `web-admin`: `npm run build` (`tsc -b && vite build`) passes.
- Android: `:app:testDebugUnitTest` passes 11/11 tests; `:app:assembleDebug` builds successfully.

Not verified here (no credentials or devices):

- Live AWS Amplify production deployment `o23bu8h5z3` and its build/runtime logs. The previous production deployment failed; inspect the Amplify console or provide AWS auth to read the logs.
- Executing the SQL migrations (including `20261224000002_account_roles.sql`) against the live database.
- Real two-device sign-in/join/approval/upload flow or live web/Android registration against the backend.

See [STATUS.md](STATUS.md) for the full honest status and limits.
