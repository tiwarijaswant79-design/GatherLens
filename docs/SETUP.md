# Setup guide

GatherLens has three parts:

1. An **AWS Amplify-native backend contract** (Better Auth under `/auth`, PostgREST-compatible data/RPC API under `/rest`, Postgres migrations in `migrations/`).
2. The **Android app** in `app/` (Kotlin, Jetpack Compose, CameraX, Room, WorkManager).
3. The **web admin** in `web-admin/` (React + Vite + TypeScript), deployed on Vercel and buildable with `amplify.jsonc`.

Only the backend URL and publishable key belong in the clients. Never put database passwords, service keys or AWS credentials in the APK, web bundle, `local.properties`, QR codes or git.

---

## 1. Backend and database

### 1.1 Deploy the Amplify backend and hosting

The root `amplify.jsonc` is a hosting-only configuration: it builds `web-admin` and serves `web-admin/dist` with SPA fallback `/index.html`. It does not create a backend by itself (see [`../AMPLIFY_SETUP.md`](../AMPLIFY_SETUP.md)).

From the repository root, with the Amplify deployment tooling configured on your machine:

```powershell
aws amplifygen3 deploy --env production
aws amplifygen3 deployment get --env production --output json
```

The deployment output supplies the public client values:

- `AMPLIFY_BACKEND_URL` (for example `https://<backend-id>.amplifyapp.com` or your backend origin)
- `AMPLIFY_BACKEND_PUBLISHABLE_KEY`

> **Verification note:** the production deployment previously reported as `o23bu8h5z3` failed. This workspace has no AWS session, Amplify CLI credentials or deployment logs, so the failure cause and a later successful deployment were not verified. Open the Amplify console (or use authenticated CLI commands) to read the build logs.

### 1.2 Apply the database migrations

The schema, RLS policies and RPCs live in `migrations/`:

- `migrations/20261224000000_gatherlens_init.sql` - full initial schema, RLS, grants, RPCs and audit logging.
- `migrations/20261224000001_approvals_followup.sql` - idempotent follow-up that replaces the approval/RPC function definitions, defaults and grants. Apply it if the initial migration was already applied before the approval follow-up work (or simply apply both in order).

Apply with your normal Amplify/Postgres migration mechanism or `psql` against the database URL. Do not paste secrets into the repository.

After applying, verify:

- tables `public.events`, `public.members`, `public.moments`, `public.photos`, `public.photo_files`, `public.audit_log` exist;
- RLS is enabled on all six tables;
- RPCs `create_event`, `join_event`, `put_photo_file`, `commit_photo`, `moderate_photo`, `set_member_status`, `set_approval_rules`, `update_event_policy`, `sync_pending` and `delete_event` exist;
- the backend provides `auth.uid()` resolving to the authenticated Better Auth user id. Every RPC and RLS policy depends on this.

**Not verified here:** the SQL was not executed against the live database; there were no DB credentials in this workspace.

---

## 2. Android build

### 2.1 Requirements

- JDK 17 (Android Studio's bundled JBR or a standalone JDK 17)
- Android SDK with Platform **API 35**, Build-Tools 35.x and Platform-Tools
- A device or emulator running **Android 8.0 (API 26)** or newer with a camera for the full flow
- Network access to Google Maven, Maven Central and the Gradle distribution

The wrapper uses Gradle 8.9, Android Gradle Plugin 8.7.3 and Kotlin 2.0.21.

### 2.2 Configure the SDK

Set `ANDROID_HOME`/`ANDROID_SDK_ROOT` or create an untracked `local.properties`:

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
```

### 2.3 Configure backend defaults (optional at build time)

Add the two public values to untracked `local.properties` (or set the environment variables of the same names):

```properties
AMPLIFY_BACKEND_URL=https://your-backend-url
AMPLIFY_BACKEND_PUBLISHABLE_KEY=your-publishable-key
```

`app/build.gradle.kts` exposes these through `BuildConfig`. If omitted, users can enter both values in the app's **Settings** screen; settings are stored on-device and can be changed at runtime. The host's invite QR also embeds the backend URL and publishable key so guests do not need to type them.

### 2.4 Build and test

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"  # or your JDK 17
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. A copy for sharing is checked in at `releases/GatherLens-debug.apk` (debug-signed; not Play Store ready). Install with:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### 2.5 GitHub Actions APK workflow

`.github/workflows/build-apk.yml` runs unit tests and `assembleDebug` on push, uploading `GatherLens-debug-apk` as an artifact. Add repository **Variables**:

- `AMPLIFY_BACKEND_URL`
- `AMPLIFY_BACKEND_PUBLISHABLE_KEY`

A Git push alone does not create an Amplify backend; deploy it separately as in section 1.1.

---

## 3. Web admin

### 3.1 Local development / production build

```powershell
cd web-admin
npm ci
npm run build
```

`npm run build` runs `tsc -b && vite build` and writes `web-admin/dist`. For local dev use `npm run dev`; the UI can also accept the backend URL and publishable key manually or through `AMPLIFY_BACKEND_URL` / `AMPLIFY_BACKEND_PUBLISHABLE_KEY` at build time (Vite `define` in `web-admin/vite.config.ts`).

### 3.2 Hosting

- **Vercel:** the existing `web-admin` project is live there; the SPA output is `web-admin/dist` and `vercel.json` was removed in the Amplify-native cleanup. If needed configure SPA rewrites to `/index.html` in the Vercel dashboard.
- **AWS Amplify Hosting:** root `amplify.jsonc` runs `cd web-admin && npm ci` then `cd web-admin && npm run build` and serves `web-admin/dist` with `/index.html` fallback.

The web admin signs in with the same Amplify email/password account system as Android, using cookie-based requests with `credentials: 'include'` and a bearer token for `/rest` calls.

---

## 4. First run on phones

1. Deploy the Amplify backend, apply the migrations, build/install the APK on two phones (host A, guest B), and open the web admin.
2. **Host A:** create an account (email/password) and sign in. Create an event. Both approval gates default on: `require_member_approval` and `require_upload_approval`.
3. **Host A:** open the event; it shows the invite QR/deep link `gatherlens://join?invite=<token>&url=<backend>&anon=<publishableKey>`.
4. **Guest B:** create an account, sign in, scan the host's QR (or paste the invite code) and enter a display name. `join_event` returns `pending`; the guest sees a "Waiting for approval" screen that checks status every 4 seconds or via **Check approval status**.
5. **Host A:** open the host dashboard -> Approvals (Android) or web admin approval queue. Approve the guest by display name. Guest B's screen advances once the member row becomes `active`; the camera and gallery unlock.
6. **Guest B:** take a photo. The app compresses/creates a thumbnail, encrypts the pending copy in the local vault, uploads via `put_photo_file` and commits via `commit_photo`. Because upload approval is on, the upload is stored as `pending`; the guest sees "Waiting for host" in their recent shots and the photo is hidden from the live gallery.
7. **Host A:** approve the upload (Android Approvals or web Admin PhotoGrid). It becomes `confirmed` and appears in the gallery on the next refresh (Android polls the gallery every 4 seconds).
8. **Host A (web or Android):** try Hide/Restore/Remove moderation, the approval rule toggles, and the creator-only **Delete cloud event** action. Cloud deletion cascades photos, photo bytes, members, moments and audit rows; other Android clients clear stale local copies on their next sync.

### Approval rules

- With `require_member_approval = true`, new joins are `pending` until a host/co-host approves. Turning the rule off auto-releases existing pending members to `active`.
- Host or co-host can approve, reject or remove members. Declined/removed guests are rejected by `join_event` and do not re-enter the queue; a host can explicitly **Re-approve** them (web admin members table or Android approval panel).
- With `require_upload_approval = true`, non-host/non-co-host uploads are stored `pending`. Turning the rule off auto-releases existing pending uploads to `confirmed`.
- Only the event creator (`events.host_user_id = auth.uid()`) can permanently delete the cloud event. Co-hosts can moderate and review approvals, not delete the event.

---

## 5. Troubleshooting

| Symptom | Likely cause / fix |
|---|---|
| Amplify deployment fails | Read build logs in the Amplify console (no log access was available here). Confirm `amplify.jsonc` is valid for your Amplify tooling and `cd web-admin && npm ci && npm run build` succeeds locally. |
| Auth calls fail (`/auth/*`) | Confirm the backend origin is correct and Better Auth email/password is enabled for that app; check Amplify access/runtime logs. If email verification is required, verify the account before signing in. |
| `permission denied` / RLS or "not authenticated" on RPCs | The bearer token is missing/expired or `auth.uid()` is not mapped to the Better Auth user id in the database. Check the migration was applied and `/auth/token` returns a valid token. |
| "relation ... does not exist" or function not found | Migrations were not applied (or `/rest` is not exposing `public`). Apply both SQL files in order and verify the `/rest` proxy routes to PostgREST. |
| Guest stuck at "Waiting for approval" | Host has not approved yet. Ask the host to check Approvals on Android or the web admin. Ensure the guest is signed in and polling has network access. |
| Guest sees "The host removed you from this event" | The host declined/removed this account. The host must explicitly Re-approve the member before the guest can join again. Clear the message by returning; re-joining without re-approval is intentionally blocked. |
| Guest's photo never appears in the gallery | Upload approval is on; check the host's Approvals panel/web pending filter and approve it. Also check pending jobs/errors on the event and connectivity. |
| Upload needs attention after removal | The upload engine re-checks active membership; a queued shot cannot upload while pending/removed. The server rejects `put_photo_file`/`commit_photo` for non-active members. |
| Gallery updates every few seconds | Expected: there is no realtime socket; Android polls every 4 seconds. |
| App says backend not configured / Settings test fails | Enter the https backend URL and publishable key in Settings or provide them at build time. Confirm the URL is the backend origin, not a dashboard/HTML page. |
| Android build fails with unsupported class file version | Gradle is not using JDK 17. Point `JAVA_HOME` at JDK 17 and put its `bin` first on `Path`. |
| SDK location not found | Set `ANDROID_HOME`/`ANDROID_SDK_ROOT` or add `sdk.dir` to `local.properties`. |
| Old Supabase project/data | Supabase client, schema and Edge Function were removed in the Amplify migration. Existing Supabase events/photos are not migrated automatically. |

---

## 6. Resetting demo data

- **App side:** clear GatherLens app storage (Android Settings -> Apps -> GatherLens -> Storage -> Clear) to wipe local Room data, settings/device id and the encrypted vault. Signing out in the app also clears local account data.
- **Cloud side:** sign in as the event creator and use **Delete cloud event** (Android Approvals or web admin modal). This permanently removes the event and cascades members, moments, photos, `photo_files` bytes and audit rows. To wipe everything, delete each event as its creator (or truncate tables with your DB admin access).

---

## 7. Local verification status

Locally verified on 2026-12-24:

- `web-admin`: `npm run build` passed.
- Android: `:app:testDebugUnitTest` passed 11/11 tests and `:app:assembleDebug` built successfully.

Not verified here: live AWS deployment/logs, applying the migrations to the live DB, live auth/data/RLS calls, and any device/emulator run. See [`../STATUS.md`](../STATUS.md) and [`../TESTING.md`](../TESTING.md).
