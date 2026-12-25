# GatherLens Security

## Secret boundaries

- The Android APK, web bundle and repo may contain only the Amplify **backend URL** and **publishable key**. These are public client identifiers.
- Never put database passwords, service keys, AWS access keys, execution-role credentials or auth signing secrets in the app, `local.properties`, Vite defines, QR data or git.
- GitHub Actions reads `AMPLIFY_BACKEND_URL` and `AMPLIFY_BACKEND_PUBLISHABLE_KEY` from repository variables. AWS credentials for deployment stay in the deployment environment, not in the repo.

## Authentication and session handling

- Identity comes from Amplify Better Auth under `/auth`. The Android app stores only the session cookie in app-private SharedPreferences (`SessionStore`); the data API bearer token is memory-only. Web admin uses the browser cookie with `credentials: 'include'` and keeps its token in memory.
- Passwords are sent only to `/auth/sign-up/email` and `/auth/sign-in/email`; they are not stored by GatherLens.
- Android sign-out clears local Room tables before clearing the backend session so queued shots from one account are not retained for another.

## Authorization implemented in SQL

- All mutations are `SECURITY DEFINER` functions owned by the backend, with `search_path = public` fixed. Execute is revoked from public/anon and granted to authenticated.
- `auth.uid()` is required for every privileged operation. RLS and RPC checks require `status = 'active'` for member access and host/co-host powers.
- `set_member_status` cannot change a host/co-host target. `delete_event` deletes only `where host_user_id = auth.uid()` and raises otherwise.
- Pending members cannot call `put_photo_file`, `commit_photo`, `set_member_status`, `set_approval_rules`, or moderation (unless a member removes/rejects their own photo), and RLS does not show them gallery content.
- Removed/declined members cannot re-enter by calling `join_event`; only a host/co-host can explicitly re-approve them through `set_member_status`.
- Direct INSERT/UPDATE/DELETE on app tables is revoked from `anon` and `authenticated`. Only SELECT is granted, filtered by RLS:
  - events: active or pending members only
  - members: own row or active event members
  - moments: active members
  - photos: host/co-host all; other active members see confirmed photos and their own photos
  - photo_files: host/co-host, own uploaded files, or paths of confirmed photos for active members
  - audit_log: host/co-host
- Audit rows record joins, creates, commits, moderation/review actions, approval-rule changes and policy changes (`audit_log`).

## Invitation tokens and QR payload

Current MVP behavior (verify before claiming stronger properties):

- `events.join_token` is a random 24-character hex token stored in clear on the event row. It is not hashed, does not expire, has no usage limit and has no rotation UI.
- The invite QR/deep link is `gatherlens://join?invite=<token>&url=<backendUrl>&anon=<publishableKey>`. It intentionally embeds the public backend URL and publishable key so guests do not configure them manually.
- Possession of the invite token allows a signed-in account to request membership. With the default rule on, that only creates a pending row that the host must approve by display name. With member approval turned off, token possession is enough to join as active guest. Treat the QR as an invitation secret and avoid posting it publicly when approval is off.
- Only event creator can delete the event; a host/co-host can moderate and approve members/uploads.

## Data protection and privacy

- Photos/thumbnails are stored base64-encoded in Postgres `public.photo_files`; they are not client-side encrypted in the cloud. Server/database encryption and access controls are the protection there.
- Local pending copies are AES-GCM encrypted in app-private storage with a non-exportable Android Keystore key; temporary capture files and cache thumbnails live in app-private cache storage. Once a photo is confirmed, the local vault full copy is deleted. "Keep original" optionally exports a copy to the device gallery.
- In-app downloads follow the event download policy; host/co-host can always save originals. Direct API access is still bounded by RLS.
- Email address is handled by Amplify Auth; display name and device id are stored on member rows. No location, contacts, microphone, advertising id, analytics or crash SDK is requested by the app.

## Threat assumptions and known gaps

- The security model assumes the Amplify backend genuinely exposes `/auth` and `/rest`, verifies the publishable key/bearer token, and provides an `auth.uid()` SQL function tied to the authenticated user. This workspace could not verify live backend configuration or logs.
- RLS grants pending members SELECT on their own member row/event; removed guests can read their own member row so the app can show the removed state. They cannot read photos/moments or write.
- Photo rows have no per-photo delete endpoint; moderation sets status. `photo_files` rows are deleted only when the whole event is deleted via cascade. Bytes for hidden/removed photos remain in the database until event deletion.
- Photo bytes in the database and base64 requests increase bandwidth/storage cost; row size check is 8,000,000 characters per file.
- No rate limiting, malware scanning, abuse reporting, or brute-force protection beyond whatever the backend auth provides is implemented in this repo.
- Join-token expiry/rotation and old Supabase data migration are not implemented.
- Native Android runtime and live backend/RLS tests have not been run here.
