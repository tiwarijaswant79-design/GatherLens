# Privacy & honesty notes

This file is the contract between what GatherLens claims and what the code actually does. If something is unverified, policy-only, or not yet safe, it is listed here.

## What we claim vs. what is real

| Claim | Status | What is actually true |
|---|---|---|
| "Private event camera with host approval" | **Implemented in source / server SQL; live unverified** | Host creates an event; both `require_member_approval` and `require_upload_approval` default to true. Guests joining are `pending` until a host/co-host approves them. Guest uploads are stored `pending` and excluded from the gallery until approved. Works in the Android app and web admin against the Amplify-native `/rest` RPCs. Live backend/RLS behavior was not verified in this workspace. |
| "Zero-gallery storage" | **Real (default)** | Captures are not auto-inserted into the phone gallery. The app uses app-private storage, and an optional "Keep a copy in my gallery" setting (off by default) exports a copy. Pending encrypted local copies are deleted after cloud confirmation. |
| "Zero RAM / zero memory use" | **NOT claimed** | CameraX, JPEG decoding, thumbnails and compression use memory transiently. Never say "zero memory" or "zero RAM". |
| "Offline shots upload later" | **Real at code level** | Queued shots live in Room + AES-256-GCM encrypted app-private vault; WorkManager retries transient failures with backoff. After repeated failures the shot is `NEEDS_ATTENTION` with manual retry. The upload engine re-checks active membership before uploading; non-active members' shots are blocked. |
| "No duplicate uploads on retry" | **Real by design** | Device-generated photo UUID + conflict-safe `put_photo_file` + idempotent `commit_photo` by photo id. |
| "Live gallery" | **Real, best-effort, poll-based** | There is no realtime socket. Android polls photos every 4 seconds and event state every 16 seconds; approvals poll every 5 seconds; web admin polls detail every 6 seconds. Updates can take a few seconds. |
| "Host approval before members participate" | **Real in SQL + UI** | Pending members are not persisted as local events on Android; they see a waiting screen and poll status. Camera shutter, upload enqueue and upload processing require an active member. Host/co-hosts can approve/reject/remove members and explicitly re-approve removed guests. Declined/removed members are rejected by `join_event`. |
| "Host approval before uploads appear" | **Real in SQL + UI** | Non-host/co-host uploads become `pending` when upload approval is on; local state `AWAITING_APPROVAL` is excluded by gallery queries; host approvals show pending thumbnails with Approve/Reject. Host/co-host uploads are confirmed directly. Turning the rule off auto-releases pending uploads to `confirmed`. |
| "Approval controls" | **Real** | Host/co-host can toggle both approval rules; turning a gate off auto-releases items waiting behind it. Only event creator can delete the cloud event. SQL enforces these checks with `auth.uid()`. |
| "Permanent cloud event delete" | **Real at code level; live unverified** | Creator-only `delete_event(p_event_id)` deletes only where `events.host_user_id = auth.uid()`. Foreign-key cascades remove members, moments, photos, `photo_files` (photo bytes) and audit rows. Web admin has a confirmation modal; Android creator has a confirmation dialog. Other Android clients clear cached local data when sync finds the event gone. |
| "Retention 30 / 90 / 365 days" | **Policy stored; purge not implemented** | The retention choice is stored and shown, but no scheduled job deletes photos after the window. |
| "Event expiry / countdown" | **Not implemented as a server job** | Event status can be `active`/`closed`; no scheduled closure job is included. |
| "Download policy (originals / thumbnails / none)" | **Enforced in-app for guests; not a cryptographic guarantee** | Guests' in-app sharing/downloads follow the event policy; host/co-host can always save originals. A technical user with direct API access is still bounded by RLS: `photo_files` rows are readable by hosts/co-hosts, owners, or active members for confirmed photos. |
| "Opt-in AI grouping / face / outfit / natural-language search" | **Not implemented** | Metadata fields/moments exist; no AI model, face recognition, biometric templates or natural-language search is implemented. Do not present these as working. |
| "Human-reviewed duplicate detection" | **Implemented, assistive** | Local `PhotoProcessor` computes exact SHA-256 and 64-bit dHash; host dashboard groups candidates for human review. No automatic deletion. |
| "End-to-end encryption" | **NOT claimed** | Transport is HTTPS (cleartext traffic disabled in the Android manifest). Pending local copies are AES-256-GCM encrypted with an Android Keystore key. **Cloud photos are stored base64-encoded in Postgres `public.photo_files`** and are readable by the host/co-host/authorized members through the API. There is no E2E encryption. |
| "Photos are automatically deleted after retention" | **NOT claimed** | No purge job exists. Moderating a photo sets its status (`hidden`/`removed`); its bytes remain in `photo_files` until the whole event is permanently deleted. |
| "Delete my own photo removes it from the cloud" | **Partial** | "Remove my photo" only changes status for visibility (`moderate_photo`); bytes remain until event deletion. Only event creator cloud-delete hard-deletes rows. |
| "Unlimited free storage" | **NOT claimed** | Photo bytes are base64 text in Postgres, with an 8,000,000-character check per file. Base64 inflates size ~33% and uses database storage/bandwidth. Not suitable for large events without object storage (e.g. S3). |
| "No account needed" | **Changed** | Android and web admin now use Amplify Better Auth email/password accounts. Email is held by the auth system; GatherLens stores a display name and generated device id on member rows. |

## Data we handle

| Data | Where it lives | Notes |
|---|---|---|
| Email / password | Amplify Better Auth (`/auth`) | Password is sent only to auth endpoints and is not stored by GatherLens. Android stores the session cookie in app-private SharedPreferences; token in memory only. Web admin sends the browser cookie with `credentials: include`; token in memory. |
| Display name, host name | Device DataStore + Postgres `members` / `events.host_name` | User-chosen; shown in approvals/gallery/admin. |
| Random device UUID | Device DataStore + `members.device_id` | Generated on device; not a hardware/advertising id. |
| Event details (name, timings, moments, policy, AI flag) | Room + `events`/`moments` | No location or contacts. |
| Photos + thumbnails | Postgres `public.photo_files` as base64 (`data`); pending copies in encrypted local vault; temporary thumbnail/full-size caches in app-private storage | EXIF orientation is read. See EXIF note below. |
| Metadata (size, dimensions, SHA-256, pHash, timestamps, status, moment) | Room + `photos` | Used for duplicate review, moderation and display. |
| Upload attempts/errors | Room `upload_jobs` | Local; `sync_pending` sends pending count upstream. |
| Audit trail | `audit_log` | Action, actor id, target id, event id, timestamp; readable by host/co-host. |
| Session/auth data | Better Auth backend; Android app-private `SessionStore` | Session cookie bound to backend base URL; cleared on sign-out. |

**EXIF note:** `PhotoProcessor` reads EXIF orientation and may keep original JPEG bytes when no rotation/re-encode is needed, which can retain camera-written metadata (including GPS if the device camera writes it). GatherLens itself does not request location permission or read GPS, but metadata stripping is a known hardening item.

**Android permissions used:**

- `CAMERA` - preview, capture, QR scanning.
- `INTERNET`, `ACCESS_NETWORK_STATE` - backend calls and offline indicator.
- `WRITE_EXTERNAL_STORAGE` only up to Android 9 (API 28) for the optional keep-original export; API 29+ uses scoped MediaStore.
- No location, contacts, microphone, advertising ID or biometric permissions requested by the app. No analytics/crash SDK. Runtime traffic goes to the configured Amplify backend only.

## Security posture

1. **Identity is from Amplify Better Auth via `auth.uid()`.** All RPCs and RLS policies derive the actor from `auth.uid()`; privileged RPCs are `SECURITY DEFINER` with `search_path = public`, execute revoked from `anon` and granted to `authenticated`. This depends on the live backend correctly verifying bearer tokens and mapping `auth.uid()` to the Better Auth user id; that is unverified here.
2. **RLS is restrictive.** Events readable by active/pending members; members by self or active members; moments by active members; photos by host/co-host or (active members: confirmed + own rows); `photo_files` by host/co-host, owner, or active members for confirmed photo paths; audit by host/co-host. Direct writes on app tables are revoked; mutations go through RPCs.
3. **Pending/removed guests are limited.** Pending members can read the event shell and own member row but have no gallery content and cannot call upload/moderation/admin RPCs. Removed guests can read their own member row (to show removed state) but not photos/moments; `join_event` raises for them until a host explicitly re-approves.
4. **Join token is a bearer invitation.** `events.join_token` is 24 random hex characters stored in clear; it does not expire, has no usage limit and has no rotation UI in this app. Possession lets a signed-in account request to join. With member approval on (default) that only creates a pending row; with approval off it grants active guest access. QR/deep link embeds the token, backend URL and publishable key, so treat it as an invitation secret.
5. **Only public client values ship.** The APK/web bundle contain the backend URL and publishable key. Never add database passwords, service keys, AWS access keys or signing secrets to the repo, builds, QR or docs.
6. **Local protection.** Pending full images and thumbnails are AES-256-GCM encrypted in app-private storage with an Android Keystore key. Temporary plain preview/thumb caches exist in app-private directories for display. Confirmed local encrypted copies are deleted. Debug APKs are debug-signed and not production-hardened.
7. **Transport.** HTTPS only to the configured backend; Android manifest disables cleartext traffic.

## Production hardening checklist

- [ ] Verify live deployment build/runtime logs and that `/auth`, `/rest`, RLS and `auth.uid()` work end to end.
- [ ] Move photos from Postgres base64 to object storage (e.g. S3) with server-side encryption, efficient uploads/downloads and proper lifecycle cleanup.
- [ ] Add scheduled retention purge and real event closure/archival jobs; document what metadata is retained.
- [ ] Strip EXIF/GPS from uploaded originals (re-encode always or explicitly scrub metadata).
- [ ] Add join-token expiry, rotation, usage limits and hashed storage; add rate limiting/abuse controls and content reporting.
- [ ] Consider object deletion or compaction for hidden/removed photo bytes before event deletion.
- [ ] Add SQL/RLS integration tests and two-device E2E tests in CI against a staging backend.
- [ ] Add a privacy policy, terms and data-deletion process for your jurisdiction (e.g. India DPDP Act, GDPR).
- [ ] Release-sign the APK with your own keystore; never commit it.

## Language cheat-sheet for the pitch

**Say:**

- "Guests join with an account, then wait for the host to approve them by display name before they can shoot or see the gallery."
- "Guest uploads wait in a host approval queue and only appear in the live gallery after approval."
- "Pending offline shots are encrypted on-device and upload automatically when connectivity returns; every photo has a visible queue/pending/confirmed state."
- "Only the event creator can permanently delete the cloud event; that cascades photos, bytes, members and audit data."
- "The gallery refreshes by polling every few seconds; cloud photos live in the database as base64 for this MVP."

**Don't say:**

- "Zero RAM / zero memory / unlimited free storage / instant realtime push."
- "End-to-end encrypted."
- "Photos are automatically deleted after the retention window."
- "AI groups people by face or understands natural-language search."
- "It is production-secure" — this is a working prototype; live backend verification and the hardening above are still required.
