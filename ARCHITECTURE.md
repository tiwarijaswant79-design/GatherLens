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
|  public.events / members / moments / photos / photo_files / audit_log / profiles        |
|  RLS + SECURITY DEFINER RPCs, identity always auth.uid()                                |
+------------------------------------------^----------------------------------------------+
                                           | same /auth + /rest contract from the browser
+------------------------------ Website (React / Vite / TS) ------------------------------+
|  register as Host/Admin or Guest/Customer -> role-aware console / guest gallery          |
|  Host: events, QR, approvals, moderation, policy, audit, delete                         |
|  Guest: join by invite code, pending card, read-only gallery                            |
+-----------------------------------------------------------------------------------------+
```

The backend contract is defined by `migrations/20261224000000_gatherlens_init.sql` plus the idempotent follow-ups `migrations/20261224000001_approvals_followup.sql` and `migrations/20261224000002_account_roles.sql`.

## Android source map

| File | Responsibility |
|---|---|
| `BlinkApp.kt` | `AppContainer`: Room DB/DAOs, DataStore, `SessionStore`, LocalVault, PhotoProcessor, UploadScheduler, `AmplifyBackend` provider, repositories, UploadEngine. |
| `data/remote/AmplifyBackend.kt` | Auth calls, cookie/token handling, role lookup/registration, all RPCs, REST reads, `photo_files` download, `normalizeBackendUrl`. |
| `data/remote/Dtos.kt` | Serializable DTOs mirroring SQL rows/RPC payloads, `BackendException(code, message)` with transient classification. |
| `data/local/Models.kt` | Room entities: events, members, photos, upload jobs. `PhotoStatus` includes `AWAITING_APPROVAL`. |
| `data/local/Daos.kt` | Queries; gallery excludes `REMOVED`, `HIDDEN`, `AWAITING_APPROVAL`. Pending-state sets. |
| `data/local/SessionStore.kt` | App-private SharedPreferences: cookie bound to base URL, email, signed-in flow and `account_type` (`host`/`guest`; missing saved value defaults legacy-host); short-lived API token in memory only. |
| `data/local/LocalVault.kt` | Android Keystore AES-256-GCM encrypted temporary local copies of captured JPEGs. |
| `data/local/SettingsStore.kt` | Backend URL/key defaults from BuildConfig, overrides, display name, generated device UUID, keep-original toggle. |
| `data/EventRepository.kt` | Create/join/sync/update policy/audit/delete local. Pending `JoinOutcome` is not persisted; only active membership saves local event/member. Sync removes local cache if cloud event is gone. |
| `data/PhotoRepository.kt` | Refresh/merge remote photos into Room, mapping `pending` -> `AWAITING_APPROVAL`, `hidden`/`removed`; cloud file cache; moderation; download policy. |
| `data/UploadEngine.kt` | Encrypted enqueue with active-member guard; WorkManager processing; idempotent uploads and `commit_photo`; maps committed `pending` to `AWAITING_APPROVAL`; retries/needs-attention. |
| `data/PhotoProcessor.kt` | EXIF orientation, downscale/compress, 512px thumbnail, SHA-256, 64-bit dHash, Hamming distance. |
| `ui/screens/AuthScreen.kt` | Basics-only first screen: name (sign-up), email, password. No backend URL/key fields. New sign-ups are guest accounts; hosts register on the website. |
| `ui/screens/HomeScreen.kt` | Event list, settings entry. Hosts see Create + Join; guests see Join as the primary/only event action. |
| `ui/screens/SettingsScreen.kt` | Profile/storage/upload settings. Developer backend URL/key editor appears only in builds missing either baked-in value. |
| `ui/screens/JoinScreen.kt` | QR scanner/input, display name, pending approval waiting UI with 4 s poll and manual check, failure handling. |
| `ui/screens/EventDetailScreen.kt` | Event info, QR/share, member-aware camera/gallery/admin gates, pending jobs, my shots status, people. |
| `ui/screens/CameraScreen.kt` | CameraX preview/capture; member-active, event-active and connectivity gating; blocks capture/queue unless active. |
| `ui/screens/GalleryScreen.kt` | Approved gallery, filters/sorts, viewer, download policy, remove-own. Polls. |
| `ui/screens/ApprovalsSection.kt` | Host/co-host live approvals: rules toggles, pending members by display name, pending upload thumbnails with approve/reject, removed guests re-approve, creator cloud delete confirmation. Polls every 5 s. |
| `ui/screens/AdminScreen.kt` | Host dashboard policy, moderation, duplicate review, local-only removal, audit. Embeds ApprovalsSection. |
| `ui/AppNav.kt` | Auth gate + Compose navigation routes. |

## Website source map

- `web-admin/src/lib/amplify.ts`: `AmplifyAdminClient` - sign in/out, self-service sign-up with role, `register_account` / `join_event` RPCs, profile-based role resolution, JWT `sub` userId fallback, token refresh, REST/RPC wrappers, typed DTOs, invite URI/code helpers.
- `web-admin/src/components/AuthScreen.tsx`: site sign-in / create-account UI with Host/Admin vs Guest/Customer cards; backend URL/key panel only when build-time config is missing.
- `web-admin/src/components/JoinEventPanel.tsx`: invite code/link + display name form for joining an event from the website.
- `web-admin/src/App.tsx`: role-aware shell. Host accounts can see management tabs, create/QR, approvals, moderation, policy, audit and delete; guest accounts get read-only gallery, waiting-for-approval and removed-access cards, polling.
- `web-admin/src/components/PhotoGrid.tsx`: thumbnails via base64 data URLs from `/rest/photo_files`; moderation actions only when `canModerate` is true.
- `web-admin/src/components/QrCard.tsx` / `CreateEventModal.tsx`: QR and event creation (host controls only).

## Backend data model and RPCs

Tables: `events`, `members`, `moments`, `photos`, `photo_files`, `audit_log` (all `event_id` FKs cascade from `events`; `photo_files.path` stores original/thumb paths; `photos.member_id` cascades from member) and global account roles in `profiles` (`user_id` = `auth.uid()`, `account_type` in `host`/`guest`; own-row SELECT only). `profiles.account_type` is the global self-service role; `members.role` remains the per-event role.

Status values:
- members: `active`, `pending`, `removed`
- photos: `pending`, `confirmed`, `hidden`, `removed`
- events: `active`, `closed`

RPCs (all security definer, `search_path = public`, execute granted to `authenticated`):

| RPC | Behavior |
|---|---|
| `register_account` | Upserts caller's `profiles.account_type` (`host` or `guest`). Called right after Better Auth sign-up from website (chosen role) or Android (always `guest`). No arbitrary user id parameter. |
| `create_event` | Rejects explicit `guest` profiles with `42501`; otherwise creates event and active host member, moments, audit row. Token is 24 random hex chars. |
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
- `profiles`: authenticated users can select only their own row (`user_id = auth.uid()`); writes happen only in `register_account`.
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

- Android sign-in stores the `Set-Cookie` name/value pairs bound to the backend base URL; no password is stored. `GET /auth/token` supplies the bearer token kept in memory; on 401 the token is refreshed once. Sign-in then reads `profiles` for the account role; a missing row or missing profiles relation keeps legacy host capabilities, while transient errors abort sign-in instead of saving a host role.
- Android sign-up only saves the local session after `register_account('guest')` succeeds. SessionStore persists `account_type`; official/configured builds bake backend URL/key and hide the developer backend editor.
- Website sign-up calls Better Auth then `register_account(chosen role)`, only activating the app shell on success. Sign-in refreshes token, resolves role from `profiles`, and persists role/name/user id in saved config. JWT `sub` is a fallback user id for UI member matching; token stays in memory and browser cookie handles refresh.
- Website guests are read-only in UI: no tabs/QR/policy/audit/delete, gallery cannot moderate. Pending members see the waiting card until polling observes `active`; removed members see an access-removed card instead of gallery.
- All requests send `apikey: publishable key`; data calls also send `Authorization: Bearer <token>`.
- Photos are returned from `/rest/photo_files?select=data&path=eq.<path>` as base64.

## Verification boundaries

This architecture describes what is implemented in the repository against the Amplify-native contract. No Cloudflare Worker/Wrangler/D1/R2 implementation exists in this repo or on `origin/main` (checked 2026-12-24), and no Cloudflare backend integration is claimed. Live behavior also depends on the Amplify backend exposing the `/auth` and `/rest` contract defined by these migrations and on `auth.uid()` mapping to the Better Auth user id. It has not been verified against a live deployment in this workspace; see `STATUS.md`.
