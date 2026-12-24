# GatherLens Status

Last local verification: 2026-12-24.

## Implemented in the working tree

- Amplify-native Android client (`data/remote/AmplifyBackend.kt`): Better Auth sign-up/sign-in/sign-out under `/auth`, session cookie in app-private prefs, bearer token refresh, PostgREST reads under `/rest`, security-definer RPC calls, base64 photo file upload/download.
- Android auth screen and sign-out; sign-out clears local event/photo/job tables.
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
- Web admin sign-in now preserves the auth user id across reloads, uses it to identify the exact member and strictly gates the destructive delete UI to the event creator, and signs out server-side on disconnect.
- Hosting config `amplify.jsonc` (root) builds `web-admin` into `web-admin/dist` with SPA fallback. GitHub workflow builds the debug APK from repository variables.
- Supabase client/schema/function removed. Docs updated to the Amplify-native design.

## Local verification completed

- Android `:app:testDebugUnitTest`: **11/11 tests pass** (`UtilTest`: invite token parsing, QR invite roundtrip, legacy params, HTTPS URL normalization, byte/time helpers, pHash Hamming, pending-state semantics).
- Android `:app:assembleDebug`: **BUILD SUCCESSFUL**; APK copied to `releases/GatherLens-debug.apk` (debug-signed, version 0.2.0).
- Web admin `npm run build` (`tsc -b && vite build`): **passes**; output `web-admin/dist`.

## Not verified / external follow-up required

- **AWS Amplify production deployment** (`o23bu8h5z3`): previously reported failed. This environment has no AWS credentials, CLI session or Amplify logs, so the failure cause and any later deployment were not checked. Do not treat the cloud backend or web hosting as live-certified from this workspace.
- **SQL migrations against live database**: neither migration has been executed/verified here. `psql`/DB credentials are unavailable.
- **Live auth/data calls**: Better Auth endpoints (`/auth/sign-in/email`, `/auth/sign-up/email`, `/auth/token`, `/auth/sign-out`) and PostgREST `/rest/rpc/*` behavior depend on the deployed backend; not exercised against a live URL.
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
