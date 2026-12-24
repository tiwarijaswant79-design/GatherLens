# GatherLens Architecture

## High level

```text
+------------------------------ Android (Kotlin / Compose) -------------------------------+
|  AuthScreen -> Home -> EventDetail -> Camera -> Gallery -> Gallery / Admin approvals    |
|                                                                                         |
|  ViewModels -> Repositories / UploadEngine                                              |
|     EventRepository   PhotoRepository   UploadEngine                                    |
|            |                 |                 |                                        |
|         Room DB      LocalVault (AES-GCM)    WorkManager queue                          |
|            |                 |                 |                                        |
|                    AmplifyBackend (OkHttp + kotlinx.serialization)                      |
|                    |-- /auth/*   Better Auth email/password, session cookie, token      |
|                    +-- /rest/*   PostgREST reads + security-definer RPCs                |
+------------------------------------------|----------------------------------------------+
                                           | HTTPS, publishable key + user token
+------------------------------------------v----------------------------------------------+
|  Amplify backend: Better Auth + Postgres/PostgREST-compatible data API (/rest)          |
|  public.events / members / moments / photos / photo_files / audit_log                   |
|  RLS + SECURITY DEFINER RPCs, identity always auth.uid()                                |
+------------------------------------------^----------------------------------------------+
                                           | same /auth + /rest contract from the browser
+------------------------------ Web Admin (React / Vite / TS) ----------------------------+
|  sign in -> events, QR invite, approvals, moderation, policy, audit, delete event        |
+-----------------------------------------------------------------------------------------+
```

The backend contract is defined by `migrations/20261224000000_gatherlens_init.sql` plus the idempotent follow-up `migrations/20261224000001_approvals_followup.sql`.

## Android source map

| File | Responsibility |
|---|---|
| `BlinkApp.kt` | `AppContainer`: Room DB/DAOs, DataStore, `SessionStore`, LocalVault, PhotoProcessor, UploadScheduler, `AmplifyBackend` provider, repositories, UploadEngine. |
| `data/remote/AmplifyBackend.kt` | Auth calls, cookie/token handling, all RPCs, REST reads, `photo_files` download, `normalizeBackendUrl`. |
| `data/remote/Dtos.kt` | Serializable DTOs mirroring SQL rows/RPC payloads, `BackendException(code, message)` with transient classification. |
| `data/local/Models.kt` | Room entities: events, members, photos, upload jobs. `PhotoStatus` includes `AWAITING_APPROVAL`. |
| `data/local/Daos.kt` | Queries; gallery excludes `REMOVED`, `HIDDEN`, `AWAITING_APPROVAL`. Pending-state sets. |
| `data/local/SessionStore.kt` | App-private SharedPreferences: cookie bound to base URL, email, signed-in flow; short-lived API token in memory only. |
| `data/local/LocalVault.kt` | Android Keystore AES-256-GCM encrypted temporary local copies of captured JPEGs. |
| `data/local/SettingsStore.kt` | Backend URL/key defaults from BuildConfig, overrides, display name, generated device UUID, keep-original toggle. |
| `data/EventRepository.kt` | Create/join/sync/update policy/audit/delete local. Pending `JoinOutcome` is not persisted; only active membership saves local event/member. Sync removes local cache if cloud event is gone. |
| `data/PhotoRepository.kt` | Refresh/merge remote photos into Room, mapping `pending` -> `AWAITING_APPROVAL`, `hidden`/`removed`; cloud file cache; moderation; download policy. |
| `data/UploadEngine.kt` | Encrypted enqueue with active-member guard; WorkManager processing; idempotent uploads and `commit_photo`; maps committed `pending` to `AWAITING_APPROVAL`; retries/needs-attention. |
| `data/PhotoProcessor.kt` | EXIF orientation, downscale/compress, 512px thumbnail, SHA-256, 64-bit dHash, Hamming distance. |
| `ui/screens/AuthScreen.kt` | Amplify email/password sign-in/create-account; account card with sign-out and local-table clear. |
| `ui/screens/HomeScreen.kt` | Event list, create/join actions, settings entry. |
| `ui/screens/JoinScreen.kt` | QR scanner/input, display name, pending approval waiting UI with 4 s poll and manual check, failure handling. |
| `ui/screens/EventDetailScreen.kt` | Event info, QR/share, member-aware camera/gallery/admin gates, pending jobs, my shots status, people. |
| `ui/screens/CameraScreen.kt` | CameraX preview/capture; member-active, event-active and connectivity gating; blocks capture/queue unless active. |
| `ui/screens/GalleryScreen.kt` | Approved gallery, filters/sorts, viewer, download policy, remove-own. Polls. |
| `ui/screens/ApprovalsSection.kt` | Host/co-host live approvals: rules toggles, pending members by display name, pending upload thumbnails with approve/reject, removed guests re-approve, creator cloud delete confirmation. Polls every 5 s. |
| `ui/screens/AdminScreen.kt` | Host dashboard policy, moderation, duplicate review, local-only removal, audit. Embeds ApprovalsSection. |
| `ui/AppNav.kt` | Auth gate + Compose navigation routes. |

## Web admin source map

- `web-admin/src/lib/amplify.ts`: `AmplifyAdminClient` - sign in/out with credentials, token refresh, REST/RPC wrappers, typed DTOs, invite URI builder.
- `web-admin/src/App.tsx`: auth/config screen, event list, QR, approval queue metrics, members table with approve/reject/remove/re-approve, approval rule switches, policy controls, audit, cloud delete confirmation modal, polling.
- `web-admin/src/components/PhotoGrid.tsx`: pending and moderation actions, thumbnails via base64 data URLs from `/rest/photo_files`.
- `web-admin/src/components/QrCard.tsx` / `CreateEventModal.tsx`: QR and event creation.

## Backend data model and RPCs

Tables: `events`, `members`, `moments`, `photos`, `photo_files`, `audit_log` (all `event_id` FKs cascade from `events`; `photo_files.path` stores original/thumb paths; `photos.member_id` cascades from member).

Status values:
- members: `active`, `pending`, `removed`
- photos: `pending`, `confirmed`, `hidden`, `removed`
- events: `active`, `closed`

RPCs (all security definer, `search_path = public`, execute granted to `authenticated`):

| RPC | Behavior |
|---|---|
| `create_event` | Creates event and active host member, moments, audit row. Token is 24 random hex chars. |
| `join_event` | Validates invite token and active event. Existing removed member is rejected. Existing active/pending member's display name updates and status is returned unchanged. New member is `pending` when `require_member_approval`, else `active`. |
| `put_photo_file` | Active member only, active event, strict path regex. Inserts base64 data on conflict do nothing. |
| `commit_photo` | Active member only, active event. Idempotent by photo id. Requires both files owned by caller. Guest upload becomes `pending` when `require_upload_approval` and caller is not host/co-host; otherwise `confirmed`. |
| `moderate_photo` | Host/co-host any action; member only `remove`/`reject` on own photo. Maps actions to confirmed/hidden/removed and audits. |
| `set_member_status` | Active host/co-host (via `is_host`), cannot target host/co-host. `approve` -> active, `remove`/`reject` -> removed. Audits. |
| `set_approval_rules` | Active host/co-host. Updates both flags. Turning member approval off sets pending members active; turning upload approval off sets pending photos confirmed. Audits. |
| `update_event_policy` | Active host/co-host. Updates retention/download/AI flags. Audits. |
| `sync_pending` | Updates caller's member pending upstream shot count. |
| `delete_event` | Deletes event only where `host_user_id = auth.uid()`, else raises. Cascades all event rows including photo bytes. |

RLS highlights:
- `events`: readable by active/pending members.
- `members`: own row or active members; `is_member`/`is_host` check active status.
- `moments`: active members.
- `photos`: host/co-host see all event photos; active non-host members see confirmed photos plus their own rows (so pending/rejected own shots remain visible in "my recent shots").
- `photo_files`: host/co-host, own uploaded files, or paths linked to a confirmed photo for active members.
- `audit_log`: host/co-host.
- Table writes revoked from `anon`/`authenticated`; mutations go through RPCs.

## Photo lifecycle

```text
Shutter (active member, active event)
  -> CameraX capture file
  -> UploadEngine.enqueueCaptured: re-check active member/event
  -> PhotoProcessor (JPEG + 512 thumb, SHA-256, pHash)
  -> LocalVault encrypted full + thumb in app-private storage
  -> Room photo QUEUED + upload job QUEUED
  -> WorkManager -> UploadEngine.processOne
       -> put_photo_file thumb, original
       -> commit_photo
       -> member/guest upload? status pending => local AWAITING_APPROVAL (hidden from gallery)
                         otherwise confirmed => CONFIRMED
       -> delete vault copies/job
       -> host approval (confirm) => confirmed on next refresh; (remove) => removed
```

The gallery DAO excludes `AWAITING_APPROVAL`, so pending uploads do not leak into the live gallery before host approval. `observeMineRecent` is not filtered, so the shooter sees their own pending upload status. Host Android approvals fetch pending photos directly with host RLS access; web admin filters `status === 'pending'`.

## Auth and network

- Android sign-in stores the `Set-Cookie` name/value pairs bound to the backend base URL; no password is stored. `GET /auth/token` supplies the bearer token kept in memory; on 401 the token is refreshed once.
- Web admin uses `fetch` with `credentials: 'include'`; token stays in memory. User id from sign-in response is stored with the saved backend config so host/member matching survives reload.
- All requests send `apikey: publishable key`; data calls also send `Authorization: Bearer <token>`.
- Photos are returned from `/rest/photo_files?select=data&path=eq.<path>` as base64.

## Verification boundaries

This architecture describes what is implemented in the repository. Live behavior depends on the Amplify backend exposing the `/auth` and `/rest` contract defined by these migrations and on `auth.uid()` mapping to the Better Auth user id. It has not been verified against the live AWS deployment in this workspace; see `STATUS.md`.
