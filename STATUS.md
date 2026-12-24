# GatherLens Status

Last local verification: 2026-12-24.

## Implemented in the working tree

- Amplify-native Android client (`data/remote/AmplifyBackend.kt`): Better Auth sign-up/sign-in/sign-out under `/auth`, session cookie in app-private prefs, bearer token refresh, PostgREST reads under `/rest`, security-definer RPC calls, base64 photo file upload/download.
- Android auth screen and sign-out; sign-out clears local event/photo/job tables.
- Self-service account roles (2026-12-24):
  - Android first screen asks ordinary people only for name (sign-up), email and password. Backend URL/publishable key are build-time configuration and the backend editor is hidden in configured builds. New app sign-ups register with `register_account('guest')`; guest Home shows joining, not event creation.
  - Website `AuthScreen` supports sign in and self-service registration as **Host / Admin** or **Guest / Customer**. Host accounts keep the management console; guest accounts get a read-only gallery, invite-code join, pending-approval waiting state and removed-access state.
  - `migrations/20261224000002_account_roles.sql` adds `public.profiles(user_id, account_type)` with own-row RLS, `register_account(p_account_type)` and a guest guard in `create_event`. Accounts with no profile row (created before roles) keep host capabilities. Guests cannot moderate/manage through the UI, and `create_event` rejects them in SQL; creating events remains self-service for anyone who registers as a host.
  - Role lookup distinguishes a missing profiles relation (legacy fallback to host) from network/server failures (surfaced as errors), and malformed profile rows never grant host.
- Host-default approval rules: `require_member_approval` and `require_upload_approval` both default `true`.
- Real member approval in SQL, Android and web admin:
  - `join_event` creates a pending member by default; pending guests are not persisted as local events and stay on a waiting screen that polls status.
  - Host/co-host can approve, reject or remove members via `set_member_status`.
  - Removed/declined guests cannot silently re-enter the queue; host can explicitly re-approve them (web members table and Android approval panel).
  - Camera, upload enqueue and upload processing are blocked for non-active members; pending/removed states are shown clearly.
- Real upload approval:
  - `commit_photo` inserts guest uploads as `pending` while upload approval is on.
  - Pending uploads map to local `AWAITING_APPROVAL`, are hidden from the gallery DAO, and appear in host approvals with "Waiting for host" status for the contributor.
  - Host/co-host approves (`confirm`) or rejects (`remove`) pending uploads in Android and web admin.
  - Turning a gate off releases pending members/uploads waiting behind that gate.
- Moderation actions: approve/confirm/keep/restore -> confirmed; hide -> hidden; reject/remove -> removed. Audit actions `approve_photo`/`reject_photo` for pending uploads and `approve_member`/`reject_member`/`remove_member` for members.
- Cloud event delete: `delete_event(p_event_id)` only deletes rows where `host_user_id = auth.uid()`, with FK cascades through members, moments, photos, `photo_files` and `audit_log`. Android host gets a confirm dialog and clears local rows after success; web admin confirms in a modal. Android sync clears its local cache if the cloud event no longer exists.
- Audit log fetched in Android admin and web admin.
- Website session config preserves the auth user id (auth response or JWT `sub` fallback), role and display name across reloads. It identifies the exact member, strictly gates host controls and the destructive delete UI, renders only read-only gallery controls for guests, and signs out server-side on disconnect.
- Hosting config `amplify.jsonc` (root) builds `web-admin` into `web-admin/dist` with SPA fallback. GitHub workflow builds the debug APK from repository variables.
- Supabase client/schema/function removed. Docs updated to the Amplify-native design.

## Local verification completed

- Android `:app:testDebugUnitTest`: **14/14 tests pass** (`UtilTest`: previous coverage plus role parsing, legacy fallback and malformed-profile handling).
- Android `:app:assembleDebug`: **BUILD SUCCESSFUL**; debug APK at `app/build/outputs/apk/debug/app-debug.apk` (debug-signed, version 0.2.0; local build has no baked-in backend values, so it exposes the developer backend editor).
- Web admin `npm run build` (`tsc -b && vite build`): **passes**; output `web-admin/dist`.

## Backend reality check (Cloudflare claim)

On 2026-12-24 the reported "move from AWS to Cloudflare" was examined against:
- This repo `origin/main` at `cc34c33` and the local working tree
- Other local GatherLens checkouts (`GatherLens` at `f6d3f9d`, `GatherLens_Dev` at `cc34c33`)
- The GitHub repository `tiwarijaswant79-design/GatherLens` (6 usual repos, no Cloudflare repo)
- A read-only check of the signed-in Cloudflare account (no deployed Workers/Pages projects)

**Result:** No Cloudflare Worker, Wrangler config beyond `wrangler.toml`, D1 database, or R2 bucket was found in any of these locations. The `/auth` + `/rest` PostgREST-over-Postgres contract is unchanged. The `wrangler.toml` added in commit `7302ed5` is a **Cloudflare Pages deployment configuration only** — it tells Cloudflare to build `web-admin/dist` via `npm run build --prefix web-admin` and set `AMPLIFY_BACKEND_URL` / `AMPLIFY_BACKEND_PUBLISHABLE_KEY` as Pages environment variables. It does NOT replace the Amplify backend with a Cloudflare Workers/D1/R2 implementation.

The account-role changes (migration `20261224000002_account_roles.sql`, role persistence in Android `SessionStore`, website `register_account` / `resolveAccountType`) are implemented and verified against the **Amplify-native contract only**. They are **not** a Cloudflare backend migration. If a Cloudflare Worker backend exists elsewhere, supply its path/branch or API contract before aligning clients and migrations.

## Not verified / external follow-up required

- **AWS Amplify production deployment** (`o23bu8h5z3`): previously reported failed. This environment has no AWS credentials, CLI session or Amplify logs, so the failure cause and any later deployment were not checked. Do not treat the cloud backend or web hosting as live-certified from this workspace.
- **SQL migrations against live database**: none of the three migrations (including `20261224000002_account_roles.sql`) has been executed/verified here. `psql`/DB credentials are unavailable. New role registration and the guest `create_event` guard do not work until the account-role migration is applied.
- **Live auth/data calls**: Better Auth endpoints (`/auth/sign-in/email`, `/auth/sign-up/email`, `/auth/token`, `/auth/sign-out`) and PostgREST `/rest/rpc/*` behavior depend on the deployed backend; not exercised against a live URL. In particular website/Android registration role persistence, guest join/pending-to-gallery polling and guest event-creation rejection were not run against a live backend.
- **Cleanup edge case before migration**: if Better Auth account creation succeeds but `register_account` fails (for example the migration is not yet applied), the auth account remains. Because accounts without a profile row are treated as legacy hosts, such an account would be host-capable after a later sign-in until its `profiles` row is written. Apply the migration before opening registration.
- **Two-device / emulator run**: no emulator or device attached. UI flows are compile-verified only, not manually exercised.
- **Email verification**: if the backend requires email verification, sign-up returns without a session and Android shows a message to verify then sign in; this flow was not tested live.
- **CloudWatch/Amplify console logs**: app requests are logged by the backend/logging facility, and per-event actions are in `audit_log`; console log access was not available for verification.

## Known limits

- Photos are stored as base64 text in Postgres `public.photo_files` (row check allows up to 8 MB encoded data). This is simple but uses database storage; move to object storage before large events.
- Gallery/approval UX uses polling (Android gallery every 4 s, event sync every 16 s; Android approvals 5 s; web detail 6 s). No realtime socket is implemented.
- Join tokens are random 24-hex values stored in clear on `events`; there is no expiry, usage limit or rotation UI yet.
- Retention/download policy is stored and enforced for in-app downloads, but automatic retention purge/expiry jobs are not implemented.
- No automated SQL/RLS integration test suite exists yet; only pure Kotlin unit tests run locally.
- Old Supabase events/photos are not migrated.
