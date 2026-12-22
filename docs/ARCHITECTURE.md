# Architecture

Blink is a single-module Android app (`:app`) with a hand-rolled MVVM layering and a thin Supabase REST/WebSocket client. No backend server of our own, no SDK bloat: PostgREST + Storage + Realtime are called with OkHttp + kotlinx.serialization.

```
┌────────────────────────────── Android app (Kotlin, Compose) ──────────────────────────────┐
│  ui/screens/*  (Home, Create, Join, EventDetail, Camera, Gallery, Admin, Settings)          │
│      │  collectAsStateWithLifecycle on Room-backed Flows + VM Compose state                │
│      ▼                                                                                      │
│  ViewModels (per destination, built with AppContainer)                                      │
│      ▼                                                                                      │
│  Repositories / engines                                                                     │
│   EventRepository   PhotoRepository   UploadEngine                                          │
│      │                    │                │                                               │
│      ▼                    ▼                ▼                                               │
│  Room (events, members, photos, upload_jobs)  ◄── single source of truth for the UI         │
│  LocalVault (AES-256-GCM, Android Keystore)   SettingsStore (DataStore)                     │
│      │                                                                                      │
│      ▼                                                                                      │
│  SupabaseBackend (PostgREST RPC + REST reads, signed Storage URLs)   RealtimeClient (WS)    │
└──────────────────────────────────────────────┬─────────────────────────────────────────────┘
                                               ▼ HTTPS / WSS
                      Supabase: Postgres (RLS + security-definer RPCs) · Storage · Realtime
```

## Source map

| Package / file | Responsibility |
|---|---|
| `BlinkApp.kt` | `AppContainer` manual DI: Json, OkHttp, Room DB/DAOs, DataStore, vault, processor, scheduler, realtime, repositories, `UploadEngine`; `backendProvider` builds a `SupabaseBackend` from saved settings |
| `MainActivity.kt` | Edge-to-edge Compose host; calls `uploads.recoverPending()` on start |
| `data/local/Models.kt` | Room entities + `PhotoStatus` constants (`QUEUED`, `UPLOADING`, `UPLOADED`, `CONFIRMED`, `NEEDS_ATTENTION`, `HIDDEN`, `REMOVED`) and `PENDING` set |
| `data/local/Daos.kt` | Room DAOs: gallery queries exclude hidden/removed, moderated query returns them, pending job queries, status updates |
| `data/local/BlinkDatabase.kt` | Room DB `blink.db`, version 1 |
| `data/local/LocalVault.kt` | AES-256-GCM with a non-exportable Android Keystore key (`blink_vault_key`); files `filesDir/vault/<id>.full.enc` and `.thumb.enc`, format `[12-byte IV][ciphertext]` |
| `data/local/SettingsStore.kt` | DataStore preferences: Supabase URL/key, display name, generated device UUID, keep-original toggle |
| `data/remote/Dtos.kt` | `@Serializable` DTOs matching PostgREST JSON, `BackendException(code, message)` with `isTransient` |
| `data/remote/SupabaseBackend.kt` | All network calls: 6 RPCs, filtered REST reads, signed upload/download URLs, upload PUT, byte download, connection test. Sends `apikey` + `Authorization: Bearer <anon>` on every request |
| `data/remote/RealtimeClient.kt` | OkHttp WebSocket to `/realtime/v1/websocket`; `RealtimeProtocol` (pure, unit-tested) builds the `phx_join` for topic `realtime:event-<id>` with supabase-js-style config (`broadcast`/`presence` off, `postgres_changes` INSERT filter `event_id=eq.<id>`) and `access_token` = anon/publishable key. `RealtimeSession` reports CONNECTED only after a `phx_join` ok reply, drops to Connecting on `postgres_changes` system errors, enforces a 10 s join timeout, heartbeats every 25 s and reconnects (3 s) after a missed heartbeat ack, `phx_error`/`phx_close`, join rejection or subscription-id mismatch |
| `data/EventRepository.kt` | `createEvent`, `joinEvent`, `syncEvent` (event/members/moments merge preserving local role/member id/token), `updatePolicy`, `fetchAudit` |
| `data/PhotoRepository.kt` | `refresh` (pull remote photos, merge into Room; cleans local pending copies if server already confirmed), signed display URLs, `resolveDisplayModel`, `moderate`, report pending count, download policy + MediaStore save |
| `data/UploadEngine.kt` | Enqueue captured shot, recover pending jobs, process queue (`processAllPending`/`processOne`), retries, background scheduler hooks |
| `data/UploadWorker.kt` / `UploadScheduler.kt` | CoroutineWorker + WorkManager unique work `blink-upload-queue`, network-connected constraint, exponential backoff (10s base) |
| `data/PhotoProcessor.kt` | EXIF orientation/mirror → downsample to ≤3000px, JPEG 92 full, 512px JPEG 82 thumbnail, SHA-256 hex, 64-bit dHash pHash (16 hex), Hamming helper |
| `data/MediaExporter.kt` | Save requested JPEG to `Pictures/Blink` via MediaStore (API 29+) or legacy path + media scanner |
| `util/Time.kt` | ISO ↔ millis, date/time/relative formatters, byte formatter, `joinTokenFromQr` |
| `ui/AppNav.kt` | Navigation Compose graph and route constants |
| `ui/components/Common.kt` | Design-system composables: cards, pills, status badges, avatars, fields, buttons, QR renderer (ZXing), date picker field |
| `ui/QrScanner.kt` | CameraX PreviewView + ImageAnalysis + ML Kit barcode scanner (QR only), permission handling |
| `ui/ThumbCache.kt` | Caches signed thumbnail URLs (45 min) / local thumbnail files for Coil |
| `ui/theme/Theme.kt` | Dark-first palette (ink surfaces, amber shutter accent, teal/live green) |
| `ui/screens/*` | Screens + their ViewModels |

## Local data model (Room)

| Table | Key columns |
|---|---|
| `events` | `id`, `name`, `joinToken`, `startAt`, `endAt?`, `retentionDays`, `downloadPolicy`, `aiOptIn`, `status`, `myRole`, `myMemberId`, `hostName`, `momentsJson`, `createdAt`, `syncedAt` |
| `members` | `id`, `eventId`, `displayName`, `role`, `deviceId`, `status`, `pendingCount`, `joinedAt` |
| `photos` | `id`, `eventId`, `memberId`, `contributorName`, `storagePath`, `thumbPath`, `bytes`, `width`, `height`, `sha256`, `pHash`, `capturedAt`, `uploadedAt?`, `status`, `momentId?`, `tags`, `isMine`, `localFullPath?`, `localThumbPath?`, `lastError?` |
| `upload_jobs` | `photoId`, `eventId`, `memberId`, `attempts`, `lastError?`, `createdAt`, `state` |

Indexes exist on `eventId` for members/photos and the job table. `observeGallery(eventId)` filters `status NOT IN ('hidden','removed')` and orders by `capturedAt DESC`.

## Photo lifecycle

### Capture → confirmed

```
Shutter
  → CameraX ImageCapture writes cacheDir/captures/cap_<uuid>.jpg (min latency, JPEG 92)
  → UploadEngine.enqueueCaptured(eventId, memberId, tempFile, momentId)
        rejects if event is closed
        PhotoProcessor.process(tempFile)
        photoId = random UUID
        LocalVault.writeEncrypted(vault/<photoId>.full.enc, fullJpeg)
        LocalVault.writeEncrypted(vault/<photoId>.thumb.enc, thumbJpeg)
        cacheDir/thumbs/<photoId>.jpg = plain thumb (for local preview only)
        PhotoEntity(status=QUEUED, isMine=true) + UploadJobEntity(state=QUEUED)
        delete temp capture; optional MediaExporter save if keep-original is on
        UploadScheduler.schedule() (unique work, network constraint)
        report pending count to backend
  → status flow: QUEUED → UPLOADING → UPLOADED → CONFIRMED
                              ↘ NEEDS_ATTENTION (permanent error or 8 attempts)
```

### Upload of one job (`UploadEngine.processOne`)

1. Re-read photo; skip if already `CONFIRMED`; move to `NEEDS_ATTENTION` if attempts exhausted, event closed, or previous terminal error.
2. Increment attempts; set photo status `UPLOADING` (written to Room → UI updates immediately).
3. Read thumbnail bytes from cache (fallback: decrypt vault thumb) and decrypt full JPEG from vault.
4. Request signed upload URL for `events/<eventId>/thumbs/<photoId>.jpg` → PUT thumbnail.
5. Request signed upload URL for `events/<eventId>/originals/<photoId>.jpg` → PUT original.
6. Mark `UPLOADED`; call RPC `commit_photo` with metadata (dimensions, bytes, SHA-256, pHash, capturedAt, optional momentId).
7. On success: `markConfirmed` (status `CONFIRMED`, `uploadedAt`, clear `lastError`, clear `localFullPath`), delete both vault files, delete job, report pending count. Plain thumb stays in `cacheDir/thumbs` only.
8. On failure:
   - **Transient** (`BackendException.isTransient`: 408, 429, 5xx, code 0 network/IO) → back to `QUEUED`, job stays; `processAllPending` returns `true` so WorkManager retries with backoff; after 8 attempts → `NEEDS_ATTENTION`.
   - **Permanent** (4xx other, invalid data, closed event) → `NEEDS_ATTENTION` with message; shown in Event Detail/Admin and Camera pending pill; user can Retry (resets attempts and schedules immediately).

`processAllPending()` is guarded by a `Mutex` so overlapping worker/manual runs do not double-upload. `recoverPending()` runs at app start to report counts and schedule work for anything left queued (e.g. app killed mid-upload).

### Idempotency

- The photo UUID is generated on-device before any network call.
- Storage object paths derive from that UUID; upload sets `x-upsert: false`, so nothing is ever overwritten.
- If a PUT actually succeeded earlier but its response was lost, the retry's PUT is rejected by Storage with `409 Duplicate`. Because the object key is this device-generated photo UUID, the client treats that 409 as "already uploaded" and proceeds to `commit_photo`. Other failures (403, 5xx, network) are still surfaced.
- `commit_photo` inserts `ON CONFLICT (id) DO NOTHING`; if the row exists it returns the existing row. A retry after a lost commit response returns `CONFIRMED` without creating a duplicate gallery entry.
- `PhotoRepository.refresh` also detects "server already confirmed my pending photo" and cleans up local vault/job remnants.

### Display

- Pending own shots: decrypted full-size copy is written on demand to `cacheDir/view/<id>.jpg`; thumbnail is the plain cache thumb.
- Remote shots: short-lived signed download URLs (thumbnails for grid, original for viewer/download).
- `ThumbModelCache` maps photo id → Coil model (local file first, else cached signed URL) and refreshes expired URLs as the list changes.

## Gallery sync

- On opening Gallery (and periodically while visible):
  - `photos.refresh(eventId)` pulls newest 300 photos and merges into Room.
  - `events.syncEvent(eventId)` pulls policy/status/members/moments every ~4th tick.
- **Realtime:** `RealtimeClient` opens a WebSocket and sends `phx_join` for `realtime:event-<eventId>` with a `postgres_changes` INSERT binding filtered to that event and the anon/publishable key as `access_token`. The pill shows Live only after the server's join ack; a `postgres_changes` system error downgrades it to Connecting while the server retries the binding. Received `data.record` INSERT rows (or newer `data.new` / payload-level shapes) are decoded as `PhotoDto`, checked against the subscription ids and trigger a refresh.
- **Fallback:** a 4-second polling loop runs regardless of socket state, so a blocked WebSocket (proxies, networks, publication missing) still shows new photos. Offline, refreshes fail silently and the UI keeps local data.
- Filters (contributor, moment) are computed client-side from the Room gallery list. `NO_MOMENT` is a sentinel for photos without a moment.

## Admin dashboard

- Aggregate stats from Room: gallery count, members, pending jobs, needs-attention count, moderated count, cloud copy bytes.
- **Duplicate clusters:** `findDuplicateClusters(photos)` considers only `CONFIRMED` photos; union-find merges two photos if SHA-256 matches exactly or `PhotoProcessor.hamming(pHashA, pHashB) <= 8` (64-bit dHash). Each cluster lists thumbnails with the largest file tagged; actions are Keep (`restore`), Hide, Remove. This is an assistive, human-reviewed step; nothing is deleted or hidden automatically. False positives/negatives are possible with perceptual hashing.
- **Moderation:** `photos.moderate(myMemberId, photoId, action)` → RPC → local `status` update → audit reload. Hidden/removed photos disappear from the live gallery; they appear in the admin "Hidden & removed" row for Restore/Remove. A guest can remove only their own photo (`removeOwn`).
- **Policy:** retention chip, guest download policy chips, AI opt-in switch → `updatePolicy` RPC → local event update. Host/co-host only (enforced server-side).
- **AI grouping preview:** when `aiOptIn` is on, photos are grouped by capture day and by moment (metadata only) with thumbnails. The card explicitly labels outfit/face grouping and natural-language search as **Planned · not implemented** (mock UI).
- **Audit log:** fetched from `audit_log` (newest 50), actor names resolved from members, actions mapped to human labels.

## Backend contract

See [`../supabase/schema.sql`](../supabase/schema.sql) for the authoritative definitions.

- RPC parameter names used by `SupabaseBackend` must match the SQL exactly (`p_name`, `p_host_name`, …). Change both together.
- RPC returns:
  - `create_event` → `{ event, join_token, member, moments[] }`
  - `join_event` → `{ event, member, moments[], host_name }`
  - `commit_photo`, `moderate_photo` → photo row JSON
  - `update_event_policy` → event row JSON
  - `sync_pending` → `void`
- REST reads: `GET /rest/v1/events?...`, `members`, `moments`, `photos`, `audit_log` with filters `id=eq.`, `event_id=eq.`, ordering and limits. Server rows may contain extra columns (e.g. `event.host_id`, `members.last_seen_at`); the Json parser ignores unknown keys.
- Storage:
  - Signed upload: `POST /storage/v1/object/upload/sign/event-photos/<path>` with `{}` → `{ url, token }`; the client resolves relative URLs against the project base URL and appends `?token=...`, then PUTs bytes with `x-upsert: false`. A repeat PUT for an existing object answers 409 Duplicate, which the signed-upload call treats as already uploaded (see Idempotency).
  - Signed download: `POST /storage/v1/object/sign/event-photos/<path>` with `{ "expiresIn": 3600 }` → `{ signedURL }`.
  - No object is ever deleted or overwritten by the client.
- Realtime: websocket endpoint `ws(s)://<project>/realtime/v1/websocket?apikey=<anon/publishable>&vsn=1.0.0`; Phoenix join topic `realtime:event-<eventId>`, ref `blink-join`, payload `{ config: { broadcast: { ack:false, self:false }, presence: { key:"", enabled:false }, postgres_changes: [{ event:"INSERT", schema:"public", table:"photos", filter:"event_id=eq.<eventId>" }], private:false }, access_token: <anon/publishable> }`. Heartbeat: `{ topic:"phoenix", event:"heartbeat", payload:{} }` every 25 s. Server frames understood: join `phx_reply` (status ok/error, response.postgres_changes ids), heartbeat replies, `phx_error`, `phx_close`, `system` (`extension: "postgres_changes"` status ok/error) and `postgres_changes` (`payload.data.type`/`eventType`, `payload.data.record`/`new`, `payload.ids`).

### Authorization rules implemented in SQL

| Action | Who |
|---|---|
| Create event / become host | anyone with anon key (new host member + token) |
| Join event | anyone with a valid token for an `active` event; same `device_id` reuses the existing member row |
| Commit photo | active member of that event, active event, validated paths/size/hash |
| Moderate (`hide`/`restore`/`remove`) | active `host` or `co-host` member of the event |
| Moderate (`remove` only) | member on their own photo |
| Update policy | active `host` or `co-host` member of the event |
| Read events/members/moments/photos/audit | permissive `SELECT` for `anon`/`authenticated` (prototype; see privacy doc) |

## Failure handling and threading

- All network and Room access is suspending; `SupabaseBackend` switches to `Dispatchers.IO` for blocking OkHttp calls.
- Uploads are serialised by `UploadEngine`'s mutex; WorkManager gives OS-level persistence and network constraints.
- Camera capture uses a dedicated file and cleans it up on both success (moved into vault) and failure.
- ViewModels expose snackbar messages through `MutableSharedFlow`; screens collect in `LaunchedEffect`.
- Realtime reconnect is automatic; polling is always active as fallback. Realtime session is closed when the Gallery leaves composition (`onCleared`).
- Known limits: device loss/uninstall loses local pending shots and local cache (cloud copies remain); no resumable (TUS) uploads yet; capture pipeline is JPEG-only; no foreground-service upload for very large bursts; Android battery optimisation may delay background retries when the app is not in foreground.

## Dependencies (see `gradle/libs.versions.toml`)

AGP 8.7.3 · Kotlin 2.0.21 · KSP 2.0.21-1.0.27 · Compose BOM 2024.12.01 · Material3 + extended icons · Navigation Compose 2.8.5 · Lifecycle 2.8.7 · Room 2.6.1 · WorkManager 2.9.0 · DataStore 1.1.1 · Coroutines 1.9.0 · CameraX 1.4.1 · ML Kit barcode-scanning 17.3.0 · ZXing core 3.5.3 · Coil 2.7.0 · OkHttp 4.12.0 · kotlinx-serialization-json 1.7.3 · ExifInterface 1.3.7 · JUnit 4.13.2

compileSdk/targetSdk 35, minSdk 26, JVM target 17, `applicationId com.blink.eventcamera`.
