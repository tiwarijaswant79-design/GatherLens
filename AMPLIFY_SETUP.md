# Amplify setup

1. Copy this project over your repository, then delete the old files listed in `DELETE_THESE.txt` (legacy Supabase client/schema/Edge Function files; they are already absent from this tree).
2. Apply the SQL migrations in `migrations/` to the backend Postgres database (`20261224000000_gatherlens_init.sql`, and `20261224000001_approvals_followup.sql` if the initial migration was already applied before the approval follow-up).
3. From the repository root, deploy the backend/hosting with the Gen 3 Amplify tooling available on your machine:

   ```powershell
   aws amplifygen3 deploy --env production
   aws amplifygen3 deployment get --env production --output json
   ```

   (A Git push alone does not create a backend or add one to an app.) The deployment output shows `AMPLIFY_BACKEND_URL` and `AMPLIFY_BACKEND_PUBLISHABLE_KEY` — these are public client values, not secrets.
4. GitHub repo -> Settings -> Secrets and variables -> Actions -> Variables: add `AMPLIFY_BACKEND_URL` and `AMPLIFY_BACKEND_PUBLISHABLE_KEY` with those values.
5. Push. The "Build APK" action produces `GatherLens-debug-apk` under Artifacts. For local builds, put the same two values in untracked `local.properties` (or enter them in the app's Settings screen).

Root `amplify.jsonc` is hosting-only: it installs/builds inside `web-admin/` and serves `web-admin/dist` with SPA fallback `/index.html`.

Logs: Amplify console -> Monitoring (access, database and runtime logs). Per-event actions are also recorded in the `audit_log` table.

## Test on phones

Create an account on phone A -> create an event -> phone B signs up with another account and scans the QR -> guest waits for approval -> host approves member -> guest takes a photo -> host approves the pending upload -> photo appears in the gallery -> host hides/restores and changes rules -> event creator deletes the cloud event and confirms on both phones.

## Limits and honest status

- **Live deployment, logs, auth, RLS and device behavior are NOT verified from this workspace.** The previous production deployment `o23bu8h5z3` was reported failed; no AWS credentials/log access were available to read the failure or confirm a later deployment. Check the Amplify console before claiming the cloud is live.
- Locally verified on 2026-12-24: Android `:app:testDebugUnitTest` (11/11 tests) and `:app:assembleDebug` passed; web admin `npm run build` passed.
- Photos are stored base64 in Postgres `public.photo_files` (simple, but uses database storage and bandwidth). Use an S3/object-storage integration before large events.
- Gallery/approval updates are polling-based (4-6 seconds); no realtime socket is implemented.
- Retention is stored policy only; there is no scheduled purge yet. Removing/hiding a photo changes its status; its bytes remain until the event is cloud-deleted.
- Join tokens are stored in clear and do not expire/rotate yet.
- Old Supabase events and photos are not migrated.
