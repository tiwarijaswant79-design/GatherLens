# Privacy & honesty notes

This file is the contract between what Blink claims and what it actually does. If a feature is mocked, simulated, or not yet safe, it is listed here and labelled in the app UI.

## One-line positioning

> **Blink is an event camera that never fills your gallery by default.** Shoot in-app; a thumbnail goes to the cloud first, the original follows, and the phone's temp copies are removed once the cloud confirms. Built for the INNOVART 2027 prototype sprint.

## Claims we make vs. what is real

| Claim | Status | What is actually true |
|---|---|---|
| "Zero-gallery storage" | **Real (default)** | The original capture is never auto-inserted into the phone gallery. A setting ("Keep a copy in my gallery", off by default) opts in to also save to `Pictures/Blink`. Pending encrypted copies live in app-private storage until cloud confirmation, then are deleted. |
| "Zero RAM / zero memory use" | **NOT claimed** | The camera pipeline, JPEG decoding and thumbnails use memory transiently. Never say "zero memory" or "zero RAM". |
| "Offline shots upload later" | **Real** | Queued shots live in Room + encrypted vault; WorkManager retries with backoff when the network returns. Not instant; 8 failed attempts → `NEEDS_ATTENTION` with manual retry. |
| "Short-lived signed URLs, direct to cloud" | **Real** | Uploads/downloads go to Supabase Storage via signed URLs (1-hour default for downloads; signed upload targets for uploads). No app server proxies bytes. |
| "No duplicate uploads on retry" | **Real** | Device-generated photo UUID + `x-upsert: false` (a repeat PUT's 409 Duplicate is treated as already uploaded) + idempotent `commit_photo` (`ON CONFLICT (id) DO NOTHING`). |
| "Live gallery" | **Real, best-effort** | Realtime websocket for `photos` INSERTs with a 4-second polling fallback. A new photo appears after thumb + original upload + commit, usually within seconds on decent networks — not guaranteed instant on any network. |
| "Retention 30 / 90 / 365 days" | **Policy stored; purge simulated** | The choice is stored on the event, shown in the UI, and validated. The prototype does **not** automatically delete photos or storage objects after the retention window. An optional `expire_events()` SQL helper only marks events closed past `end_at`. |
| "Event expiry / countdown" | **Simulated** | The admin UI shows expiry state derived from the stored policy; no scheduled server job runs in this prototype. |
| "Download policy (originals / thumbnails / none)" | **Real for guests through the UI; server-side tier enforcement is not implemented** | The guest's Gallery honours the policy; host/co-hosts always can access originals. However, because the prototype gives the anon key permissive read access to the bucket, a technical user could fetch other tiers. Production needs Auth + per-tier RLS or backend-issued URLs. |
| "Opt-in AI grouping" | **Opt-in flag real; grouping is metadata-only** | With AI opt-in on, the dashboard groups photos by capture day and by moment. No ML model analyzes pixels. |
| "Outfit / face grouping" | **Mock / planned only** | Shown explicitly as a labelled "Planned · not implemented" preview. No face recognition, no biometric templates, no automatic face grouping. |
| "Natural-language search" | **Mock / planned only** | Not implemented; mentioned only as roadmap in a labelled card. |
| "Human-reviewed duplicate removal" | **Real, assistive** | Candidate clusters come from exact SHA-256 and 64-bit dHash near-duplicate matching (Hamming distance ≤ 8). A human chooses Keep / Hide / Remove. It is not perfect and never auto-deletes. |
| "End-to-end encryption" | **NOT claimed** | Transport is HTTPS/WSS. On-device queued copies are AES-256-GCM encrypted with an Android Keystore key. **Cloud copies are stored as ordinary objects** in a private bucket and are viewable by anyone who obtains a signed URL through the app/anon key. There is no E2E encryption, and server-side AI would break E2E by nature. |
| "Unlimited free storage" | **NOT claimed** | Supabase free-tier quotas apply to database, storage and bandwidth; uploads can fail with quota errors and surface as `NEEDS_ATTENTION`. |
| "Uses no account?" | **Real** | No email, phone, password or OAuth. A guest types a display name; the app generates a random device UUID stored locally. |
| "Delete removes my data from the cloud" | **Partial** | A guest can remove their own photo from the live gallery (`status = removed`), and the host can hide/remove any photo; this is moderation visibility, not object deletion. Hard-delete from `storage.objects`/bucket and retention purge jobs are roadmap. |

## Data we handle

| Data | Where it lives | Notes |
|---|---|---|
| Display name, host name | Device DataStore + Supabase `members` / `events.host_name` | User-chosen; shown on photos/gallery and in admin |
| Random device UUID | Device DataStore + `members.device_id` | Generated on first use; not a hardware/advertising ID. Used only to avoid duplicate member rows when the same phone re-joins |
| Event details (name, timings, moments, policy, AI flag) | Device Room + Supabase `events`/`moments` | No location or contacts |
| Photos + thumbnails | Supabase Storage bucket `event-photos`; pending copies in app-private encrypted vault; short-lived thumbnail cache | EXIF is read for orientation; other EXIF tags are not copied into the processed original (re-encoded only when rotation is needed; otherwise original bytes are kept — see note below) |
| Metadata (size, dimensions, SHA-256, pHash, timestamps, status, moment, tags) | Device Room + Supabase `photos` | Used for duplicate review, admin, expiry policy |
| Upload attempts and errors | Device Room `upload_jobs` | Local only; only pending counts are sent to the server |
| Audit trail | Supabase `audit_log` | Actions + actor id + target id + time |

**EXIF note:** when the source JPEG needs no rotation, `PhotoProcessor` may keep the original JPEG bytes (including any embedded EXIF the camera wrote, such as GPS if the device camera adds it). Blink itself never requests location permission. For a production privacy claim, strip EXIF metadata explicitly. This is a known hardening item.

**Permissions used:**
- `CAMERA` — preview, capture, QR scanning.
- `INTERNET`, `ACCESS_NETWORK_STATE` — backend, realtime, offline indicator.
- `WRITE_EXTERNAL_STORAGE` only up to Android 9 (API 28) for the opt-in keep-original save; API 29+ uses scoped MediaStore.
- No location, contacts, microphone, advertising ID or biometric permissions. No analytics or crash SDKs. No third-party trackers. Only Google Maven/Maven Central dependencies at build time; runtime traffic goes to your Supabase project only.

## Security posture of this prototype

1. **No user accounts / no Supabase Auth.** The app uses the anon/publishable key. All writes go through `SECURITY DEFINER` RPCs that look up the acting member id supplied by the client and validate role membership. This prevents casual misuse through the app UI, but is not a strong identity system: an attacker with the anon key could call RPCs impersonating a member UUID they read from the permissively readable `members` table.
2. **Permissive SELECT RLS.** Events, members, moments, photos and audit rows are readable by anyone holding the anon key, and the bucket allows signed URLs through `storage.objects` read policy scoped to `event-photos`. That is what lets two account-less phones see the same gallery in a 5-day prototype. It means project data is not confidential against a technically sophisticated attacker. Don't use this project for sensitive events.
3. **Join token is the only gate for joining.** 24 hex chars generated server-side; share QR/code privately. Anyone with the token can join while the event is active.
4. **Local protection.** Pending full images and thumbnails are encrypted at rest in the app vault (AES-256-GCM, Android Keystore). Plain thumbnails/full-size preview caches exist in app-private cache dirs for display and are cleared by the OS as normal. Once confirmed, the encrypted local copies are deleted.
5. **No secrets in the app.** Only the anon/publishable key is used. Service-role keys must never be added to the app, repo, or docs.
6. **Transport.** HTTPS and WSS to your Supabase project; Android manifest disables cleartext traffic.

## Production hardening checklist (before real-world use)

- [ ] Enable Supabase **Anonymous Sign-Ins** (or real auth) and issue per-user JWTs; tie `members.auth_uid` to `auth.uid()`.
- [ ] Replace permissive SELECT policies with membership checks (`is_event_member(event_id)`) using `auth.uid()`; hide `join_token` and `device_id` from non-hosts; restrict `audit_log` to hosts/co-hosts.
- [ ] Derive the actor from `auth.uid()` inside RPCs instead of accepting `p_actor_id`/`p_member_id` from the client.
- [ ] Enforce download tiers server-side (separate buckets or Storage RLS keyed on role/policy) and shorter signed URL lifetimes; consider rate limiting.
- [ ] Store photo objects with server-side encryption and document provider access; remove any E2E ambiguity from marketing.
- [ ] Strip EXIF/GPS from uploaded originals (or re-encode always); document what metadata is retained.
- [ ] Implement real retention purge (scheduled job deleting objects + rows) and verify object cleanup when photos/events are deleted.
- [ ] Add abuse controls: max upload rate, max event size, content moderation/reporting workflow.
- [ ] Add app-side integrity checks, tamper detection, and a privacy policy + terms for your jurisdiction (India DPDP Act, GDPR, etc.).
- [ ] Review third-party SDK data flows (currently only ML Kit bundled barcode scanning; no network model downloads for QR).
- [ ] Threat-model the join token (expiry/rotation, revoke guest) and add host ability to remove members.

## Language cheat-sheet for the pitch

**Say:**
- "Zero-gallery by default: the phone's gallery stays clean; temp copies are deleted after cloud confirmation."
- "Pending shots are encrypted on-device and upload automatically when connectivity returns."
- "Every photo has a visible state — queued, uploading, uploaded, confirmed, or needs attention."
- "AI grouping is strictly opt-in and currently metadata-only; face/outfit grouping and natural-language search are clearly labelled as planned."
- "Duplicate detection is an assistant for the host; a human decides what to keep, hide or remove."

**Don't say:**
- "Zero RAM / zero memory / unlimited free storage."
- "End-to-end encrypted."
- "Automatic face recognition" or "AI groups people by face/outfit."
- "Instant upload on any network."
- "Photos are deleted from the cloud after 90 days" (policy is stored and simulated; purge is roadmap).
- "Production-secure" — this is a prototype with documented permissive RLS.
