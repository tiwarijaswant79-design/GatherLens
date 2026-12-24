# GatherLens Architecture

GatherLens is a single-module Android app (`:app`) plus a React/Vite website (`web-admin/`), both talking to an **AWS Amplify-native backend contract** defined in this repository:

- **Auth:** Better Auth under `/auth` (email/password sign-up, sign-in, sign-out and token endpoint).
- **Data/RPC API:** PostgREST-compatible endpoints under `/rest` backed by Postgres tables, RLS and `SECURITY DEFINER` RPCs.
- **Migrations:** `migrations/20261224000000_gatherlens_init.sql` plus idempotent follow-ups `migrations/20261224000001_approvals_followup.sql` and `migrations/20261224000002_account_roles.sql`.
- **Account roles:** anyone can self-register on the website as `host` (admin) or `guest` (customer); Android sign-ups are always `guest`. Global role lives in `public.profiles` and gates event creation in SQL.
- **Hosting config:** root `amplify.jsonc` builds `web-admin/` and serves `web-admin/dist`.

The previous Supabase client, schema, Edge Function and related tests were removed. Only the public backend URL and publishable key ship in clients.

## High level

```
+----------------------------- Android (Kotlin / Compose) -----------------------------+
|  AuthScreen -> Home -> EventDetail -> Camera -> Gallery / Admin approvals            |
|                                                                                      |
|  ViewModels -> Repositories / UploadEngine                                           |
|     EventRepository   PhotoRepository   UploadEngine                                 |
|            |                 |                 |                                     |
|         Room DB      LocalVault (AES-GCM)    WorkManager queue                       |
|            |                 |                 |                                     |
|                  AmplifyBackend (OkHttp + kotlinx.serialization)                     |
|                  |-- /auth/*   Better Auth email/password, session cookie, token     |
|                  +-- /rest/*   PostgREST reads + security-definer RPCs               |
+-----------------------------------------|--------------------------------------------+
                                          | HTTPS, publishable key + user token
+-----------------------------------------v--------------------------------------------+
|  Amplify backend: Better Auth + Postgres/PostgREST-compatible data API (/rest)       |
|  public.events / members / moments / photos / photo_files / audit_log / profiles      |
|  RLS + SECURITY DEFINER RPCs, identity from auth.uid()                               |
+-----------------------------------------^--------------------------------------------+
                                          | same /auth + /rest contract from browser
+------------------------------ Website (React / Vite / TS) ----------------------------+
|  register as Host/Admin or Guest/Customer -> role-aware console / guest gallery       |
|  Host: events, QR, approvals, moderation, policy, audit, delete                       |
|  Guest: join by invite code, pending card, read-only gallery                           |
+---------------------------------------------------------------------------------------+
```

## Android source map

| File | Responsibility |
|---|---|
| `BlinkApp.kt` | `AppContainer`: Room DB/DAOs, DataStore, `SessionStore`, LocalVault, PhotoProcessor, UploadScheduler, `AmplifyBackend` provider, repositories, UploadEngine. |
| `data/remote/AmplifyBackend.kt` | Auth calls (`signUp`, `signIn`, `signOut`, `/auth/token`), cookie/token handling, profile role lookup/registration, bearer refresh on 401, RPC wrappers, REST reads, `photo_files` upload/download, `normalizeBackendUrl`. |
| `data/remote/Dtos.kt` | Serializable DTOs mirroring SQL rows/RPC payloads; `BackendException(code, message)` with transient classification. |
| `data/local/Models.kt` | Room entities: events, members, photos, upload jobs. `PhotoStatus` includes `AWAITING_APPROVAL`. |
| `data/local/Daos.kt` | Queries. Gallery queries exclude `REMOVED`, `HIDDEN`, `AWAITING_APPROVAL`; pending status sets. |
| `data/local/SessionStore.kt` | App-private SharedPreferences: session cookie bound to base URL, email, signed-in flow and `account_type` (`host`/`guest`, missing legacy value defaults host); short-lived API token in memory only. |
| `data/local/LocalVault.kt` | Android Keystore AES-256-GCM encrypted temporary local copies of captured JPEGs/thumbnails. |
| `data/local/SettingsStore.kt` | Backend URL/key defaults from BuildConfig, runtime overrides, display name, generated device UUID, keep-original toggle. |
| `data/EventRepository.kt` | Create/join/sync/update policy/audit/local delete. `joinEvent` returns `JoinOutcome`; pending joins are not persisted as local events, only `active` membership saves the event. `syncEvent` clears cached local rows when the cloud event is gone. |
| `data/PhotoRepository.kt` | Refresh/merge remote photos into Room (`pending` -> `AWAITING_APPROVAL`), cloud file cache/download, moderation. |
| `data/UploadEngine.kt` | Encrypted enqueue with active-member guard; WorkManager processing; membership/event re-check; idempotent upload and `commit_photo`; maps committed `pending` to `AWAITING_APPROVAL`; retries/needs-attention. |
| `data/PhotoProcessor.kt` | EXIF orientation, downscale/compress, 512px thumbnail, SHA-256, 64-bit dHash, Hamming distance. |
| `ui/screens/AuthScreen.kt` | Basics-only first screen: name (sign-up), email, password. No backend URL/key fields. New sign-ups are guest accounts; hosts register on the website. |
| `ui/screens/HomeScreen.kt` | Event list and settings entry. Hosts see Create + Join; guests see Join as the prominent and only event action. |
| `ui/screens/SettingsScreen.kt` | Profile/storage/upload settings. Developer backend URL/key editor appears only in builds missing either baked-in value. |
| `ui/screens/JoinScreen.kt` | QR scanner/input, display name, pending waiting UI with 4 s poll or manual check, removed/declined error returns to form. |
| `ui/screens/EventDetailScreen.kt` | Event info, QR/share, member-aware camera/gallery/admin gates, pending jobs, my shots status, people, "Event unavailable" state when deleted remotely. |
| `ui/screens/CameraScreen.kt` | CameraX preview/capture; active-member and active-event and connectivity gating; blocks capture/queue unless active. |
| `ui/screens/GalleryScreen.kt` | Approved gallery, filters/sorts, viewer, downloads, remove-own. Polls every 4 s. |
| `ui/screens/ApprovalsSection.kt` | Host/co-host approval queue: rule toggles, pending members by display name, pending upload thumbnails with Approve/Reject, removed guests Re-approve, creator-only cloud delete confirmation. Polls every 5 s. |
| `ui/screens/AdminScreen.kt` | Host dashboard policy, moderation, duplicate review, local-only removal, audit; embeds `ApprovalsSection`. |
| `ui/AppNav.kt` | Auth gate and Compose navigation routes. |

## Website source map

- `web-admin/src/lib/amplify.ts`: `AmplifyAdminClient` - sign in/out, self-service sign-up with chosen role, `register_account`/`join_event`, `profiles` role resolution, JWT `sub` UI fallback for user id, token refresh, REST/RPC wrappers, typed DTOs, invite URI/code helpers.
- `web-admin/src/components/AuthScreen.tsx`: sign-in/create-account modes with Host/Admin vs Guest/Customer cards; backend URL/key inputs only when build-time config is missing.
- `web-admin/src/components/JoinEventPanel.tsx`: invite code/link and display name form for joining from the site.
- `web-admin/src/App.tsx`: role-aware shell. Host accounts see event list, QR, approval queue, members table, rule switches, policy, audit and delete controls for events they manage; guest accounts get join panel, read-only gallery, waiting-for-approval polling and removed-access state. Saved config keeps user id, account type and display name across reloads; sign-out calls backend and clears config.
- `web-admin/src/components/PhotoGrid.tsx`: pending badge, moderation controls only when `canModerate`, thumbnails via `/rest/photo_files`.
- `web-admin/src/components/QrCard.tsx`, `CreateEventModal.tsx`: host-only invite QR and event creation.
- `web-admin/vite.config.ts`: defines `__BACKEND_URL__` / `__BACKEND_KEY__` from `AMPLIFY_BACKEND_URL` / `AMPLIFY_BACKEND_PUBLISHABLE_KEY`, falling back to `VITE_AMPLIFY_BACKEND_URL` / `VITE_AMPLIFY_PUBLISHABLE_KEY` for local dev.

## Data model and RPCs

Tables: `events`, `members`, `moments`, `photos`, `photo_files`, `audit_log`, `profiles`. All event-owned rows cascade from `events` on delete; `photos.member_id` cascades from members. `profiles(user_id text primary key, account_type text check in ('host','guest'))` stores the global self-service account role; `members.role` stays the per-event role.

Status values:

- `members.status`: `active`, `pending`, `removed`
- `photos.status`: `pending`, `confirmed`, `hidden`, `removed`
- `events.status`: `active`, `closed`
- Event flags: `require_member_approval` (default true), `require_upload_approval` (default true).

| RPC | Behavior |
|---|---|
| `register_account` | Upserts caller's `profiles.account_type` (`host` or `guest`). Called after Better Auth sign-up: chosen role on website, always `guest` on Android. Requires `auth.uid()` and validates the value. |
| `create_event` | Rejects callers with an explicit `guest` profile (`42501`, host account required). Otherwise creates event + active host member + moments + audit row. Join token is 24 random hex characters. |
| `join_event` | Validates invite token and active event. If caller already has a member row: `removed` raises `The host removed you from this event.`; active/pending updates display name and returns the existing status unchanged. New member is inserted `pending` when member approval is required, else `active`. |
| `put_photo_file` | Active member only, active event, strict path regex. Inserts base64 bytes into `public.photo_files`; conflict does nothing. |
| `commit_photo` | Active member only, active event. Idempotent by photo id. Requires both files to be owned by the caller. Non-host/co-host upload becomes `pending` when upload approval is on, otherwise `confirmed`. Host/co-host uploads are `confirmed`. |
| `moderate_photo` | Host/co-host can use any action; ordinary member only `remove`/`reject` on own photo. Maps approve/confirm/keep/restore -> `confirmed`; hide -> `hidden`; reject/remove -> `removed`; writes audit. |
| `set_member_status` | Active host/co-host via `is_host`, cannot target host/co-host. `approve` -> `active`; `remove`/`reject` -> `removed`; logs `approve_member`/`reject_member`/`remove_member`. |
| `set_approval_rules` | Active host/co-host. Updates both flags. Turning member approval off releases pending members to active; turning upload approval off releases pending photos to confirmed. Logs `set_approval_rules`. |
| `update_event_policy` | Active host/co-host; retention/download/AI flags and audit. |
| `sync_pending` | Updates caller's member pending-shot count. |
| `delete_event` | Creator only (`host_user_id = auth.uid()`), else raises. Deletes the event row; FK cascades remove members, moments, photos, `photo_files` and audit rows. |

RLS highlights:

- `profiles`: authenticated users can select only their own row; writes happen only through `register_account`. Grants/RLS are revoked from anon.
- `events`: readable by active or pending members.
- `members`: own row, or active members of the same event.
- `moments`: active members.
- `photos`: host/co-host see all event rows; active non-host members see confirmed photos plus their own rows (so pending/rejected own uploads appear in "my shots" but not the gallery).
- `photo_files`: host/co-host, own uploaded files, or files for a confirmed photo for active members.
- `audit_log`: host/co-host.
- Direct table writes are revoked from `anon`/`authenticated`; mutations only through RPCs.

## Photo lifecycle

```
Shutter (active member + active event)
  -> CameraX capture file
  -> UploadEngine.enqueueCaptured: active member/event re-check
  -> PhotoProcessor (JPEG + 512 thumb, SHA-256, pHash)
  -> LocalVault encrypted full + thumb in app-private storage
  -> Room photo QUEUED + upload job QUEUED
  -> WorkManager -> UploadEngine.processOne
       -> re-check event/member active
       -> put_photo_file thumbnail, original
       -> commit_photo
       -> non-host and upload approval on => local AWAITING_APPROVAL (hidden from gallery)
       -> otherwise => CONFIRMED
       -> delete vault copies/job
       -> host Approve/confirm => confirmed on next refresh; Reject/remove => removed
```

`AWAITING_APPROVAL` is excluded by the gallery DAO; the shooter's recent shots list still shows their own pending status. Host approvals fetch pending photos directly (host RLS) on Android; web admin filters `status === 'pending'`.

## Auth and networking

- Android sign-in stores `Set-Cookie` name/value pairs bound to the backend base URL; no password is stored. `GET /auth/token` supplies the bearer token kept in memory; on 401 the client refreshes once. Sign-out calls `/auth/sign-out`, clears local tables and session state.
- Android sign-up activates the session only after `register_account('guest')` succeeds. Sign-in resolves role from `profiles`; a missing row or missing profiles relation preserves legacy host capabilities, while network/server failures abort sign-in and malformed profile rows resolve to guest.
- Website sign-up calls Better Auth then `register_account(chosenRole)` and only activates the console on success. Sign-in refreshes the token and resolves role from `profiles`; saved config holds user id, account type and name so role-aware UI survives reload. If the auth response omits user id, the UI reads the JWT `sub` claim for member matching; server authorization still comes only from the verified bearer token.
- Website uses `fetch` with `credentials: 'include'`; token stays in memory. Guest UI cannot create/manage; pending guests see a waiting card and removed guests see an access-removed card instead of the gallery.
- All requests send `apikey: <publishable key>`; data calls also send `Authorization: Bearer <token>`.
- Photos are uploaded/read from `/rest/photo_files` as base64-encoded rows in Postgres (`data` column). There is no object storage bucket or signed URL flow in this architecture.
- Gallery/approval freshness is poll-based (Android gallery 4 s, event sync every 16 s via 4x4 s loop, Android approvals 5 s, web detail 6 s). No realtime websocket is implemented.

## Verification boundaries

This describes the implementation in the repository against the Amplify-native contract. On 2026-12-24 no Cloudflare Worker, Wrangler config, D1/R2 binding or replacement `/auth` + `/rest` backend was found in this repo, `origin/main` or other local checkouts, so no Cloudflare integration is claimed. Live behavior depends on the deployed Amplify backend actually exposing the `/auth` and `/rest` contract and mapping `auth.uid()` to the Better Auth user id. It was not verified against a live deployment in this workspace; see [`../STATUS.md`](../STATUS.md).
