# Demo script (two phones, ~5 minutes)

The demo proves four things live: (1) shoot → appears in a shared gallery within seconds, (2) offline shots queue encrypted and sync automatically once without duplicates, (3) the host can review duplicates/policy, and (4) AI is opt-in and honestly labelled.

## Pre-demo checklist (do 15 minutes before)

- [ ] Supabase project awake (open the dashboard once; free projects may pause after inactivity).
- [ ] `supabase/schema.sql` has been run; bucket `event-photos` exists (private).
- [ ] Blink APK installed on **two physical phones** (A = host, B = guest), both with internet (same Wi-Fi or B on A's hotspot).
- [ ] On **both** phones: Settings → Supabase URL + anon key → **Save & test** → green "Connection OK"; set display names (e.g. "Asha" and "Ravi").
- [ ] Camera permission granted, media volume up, screens at comfortable brightness, battery saver **off**, both apps kept foregrounded.
- [ ] Optional: pre-create a throwaway test event and verify one photo flows end-to-end, then clear it or just create a fresh event on stage.
- [ ] Optional for duplicate cluster: you can take two near-identical shots or take the same shot twice in a row — same scene within a second or two usually gives a close pHash. If no cluster forms naturally, mention that pHash threshold is ≤ 8 and show the Duplicate Review explanation card instead. Do not fake a cluster.
- [ ] Reset demo state if needed: clear Blink app data on both phones (and optionally truncate tables + clean bucket in Supabase).

## Roles
- **Phone A** — host ("Asha"): creates the event, opens Live gallery and Host dashboard.
- **Phone B** — guest ("Ravi"): scans QR, shoots photos, tests airplane mode.

## Timeline

### 0:00 – 0:20 · Hook
"Every event has that one person who takes 400 photos and never shares them. Blink is an in-app event camera: guests shoot, photos appear live in a shared gallery, and the phone gallery stays clean."

Show Phone A on **Home** (brand, event list, honesty note).

### 0:20 – 0:50 · Host creates the event
Phone A: **Create event**
- Name: e.g. "Priya & Arjun Sangeet" (or demo event name)
- Date/end date defaults are fine
- Moments: keep `Arrival, Ceremony, Reception`
- Retention chip: 90 days
- Guest downloads: **Originals** for the first pass (we will change it later)
- AI opt-in: **off** for now
- Tap **Create event**

Event screen appears with the **QR invite**, join code, and buttons: Open camera / Live gallery / Host dashboard. Point out the QR payload is `blink://join?token=…` and the token can be copied if scanning fails.

### 0:50 – 1:15 · Guest joins by QR
Phone B: **Join with QR** → **Scan invite QR** (point at Phone A's QR). Display name "Ravi" → **Join**.
Phone B lands on the same event screen (role shows Guest). Tap **Open camera**; allow camera permission if asked.
Talk track: "No signup, no app store account, no email — just a display name."

### 1:15 – 2:00 · Live gallery
Phone B: take 2–3 photos (use flash or flip camera to show controls; pick a moment chip like "Ceremony" before one shot).
- Point out the **pending pill** at the bottom of the camera ("1 queued" → clears as confirmed) and the event rule.
- Phone B's photo appears on **Phone A**: open **Live gallery** (if not already open).
- Point out on Phone A:
  - Live pill: **Live · Realtime** (if it shows *Connecting/Offline · polling 4s*, photos still appear within ~4 s — say the polling fallback is intentional).
  - Grid thumbnails with contributor name, relative time, moment filter chips, contributor filter chips.
  - Tap a photo: full-size viewer, contributor, size/dimensions, moment, Save button per download policy, "Remove my photo" for own shots.

Talk track: "Thumbnail goes first so the gallery fills fast; the original follows; both go directly to cloud storage with short-lived signed URLs — no app server in the middle."

### 2:00 – 2:45 · Offline queue (airplane mode)
Phone B: turn on **Airplane mode** (keep Wi-Fi off or just cut data; the camera shows an **Offline** banner).
- Take 2 photos.
- Point out: pending pill (amber/danger if an upload needs attention), event detail shows **Pending uploads** with status `QUEUED` and attempts, host dashboard's guest list shows pending counts once reported.
- Phone A's gallery does **not** show these yet — honesty: "They are not fake-uploaded. They sit encrypted on the device."
- Turn **Airplane mode off** on Phone B. Wait for reconnect: the pending pill clears and the two photos appear on Phone A **once** (no duplicates).
- Talk track: "Each shot is a UUID generated on the phone. WorkManager retries with backoff. The metadata commit is idempotent, so a retry after a dropped response can't duplicate a photo."

If a shot lands in **Needs attention** (e.g. you left airplane mode on for the commit, or token expired): show the error message on the event/detail or camera pending indicator and tap **Retry** (Event detail pending card / Settings → Retry pending uploads). Explain the 8-attempt cap is deliberate, not infinite silent retry.

### 2:45 – 3:40 · Host dashboard: duplicates, moderation, policy
Phone A: Back to the event → **Host dashboard**. Walk down the dashboard:

1. **Stats row** — gallery count, members, pending jobs/attention, hidden/removed, cloud copy size.
2. **Event policy** — change guest downloads to **Thumbnails only** (or None), retention 30/90/365, AI switch off for now. Tap **Apply policy**.
   - Phone B: reopen/tap Save on a photo → observe it saves a thumbnail (labelled) or is blocked for "none". Host A can still save originals.
3. **Pending uploads** (if any jobs exist) — attempts, state badges, error text, Retry all.
4. **Duplicate review** — "Safe duplicates, human decision". If a cluster exists: point out "Largest" tag and the Keep / Hide / Remove actions. Tap **Hide** on one duplicate → it disappears from Phone A's Live gallery and appears under **Hidden & removed** with Restore / Remove. Tap **Restore** or Remove to show reversal.
   - If no cluster formed: read the explanation note aloud — exact SHA-256 duplicates and dHash near-duplicates (Hamming ≤ 8) are grouped for human review only; nothing auto-deletes.
5. **Guests & pending queues** — member list with role and pending count ("Caught up" when zero).
6. **AI grouping (opt-in)** — currently off: card explains it's off. Turn AI opt-in on in policy → apply. Now the card shows grouping by day and by moment, and the always-visible **"Planned · not implemented"** block for outfit/face grouping and natural-language search. Say clearly: "Today it's metadata grouping only; those two capabilities are roadmap."
7. **Audit log** — recent actions with actor names and relative times (create event, joins, commits, moderation, policy updates).

### 3:40 – 4:15 · Privacy & honesty close
Return to Home / Settings. Hit the honest limits briefly:
- Zero-gallery default is real; **zero RAM is not claimed**, and it is not unlimited storage.
- Pending copies are AES-256-GCM encrypted on-device; cloud copies are not end-to-end encrypted.
- Retention/expiry is stored policy + simulated in this prototype; no scheduled cloud purge yet.
- Prototype uses permissive read RLS with no accounts; production checklist is documented in `docs/PRIVACY_AND_HONESTY.md`.
- Uploads are best-effort per network; visible per-photo states and a 4-second polling fallback make that honest.

### 4:15 – 4:45 · Buffer
Extra shots, switch event policy back to Originals, show downloading a confirmed photo (Save → `Pictures/Blink`), or show the audit log growing. Stop talking and let the live gallery do the work.

## Q&A cheat sheet

**Q: What happens if the app is killed while a photo is queued?**
Jobs and photo states are in Room, files in the encrypted vault. On next start (or via WorkManager) the queue resumes and uploads once.

**Q: What if I take the same photo twice or retries happen?**
Device photo UUID + `x-upsert: false` + `ON CONFLICT (id) DO NOTHING` guarantee one gallery entry per shot. Near-duplicate *content* is a separate, human-reviewed admin feature.

**Q: Is this "zero storage"?**
No. The phone's *gallery* stays clean by default and temp copies are deleted after confirmation. Pending shots use encrypted app-private storage; the cloud uses your Supabase project's storage quota.

**Q: Where's the AI?**
Opt-in flag and metadata grouping (day/moments) are real today. Face/outfit grouping and natural-language search are planned mocks, clearly labelled. ML Kit in the app is only used to read QR codes.

**Q: Is my photo private?**
It's private in the sense of no public gallery and private Storage bucket with signed URLs, plus encrypted local pending copies. But cloud copies are not E2E encrypted, and the prototype's RLS is permissive; do not use it for sensitive content before the production hardening in the privacy doc.

**Q: What if the network is slow?**
Thumbnail uploads first (512 px) then original; the gallery can show progress state; WorkManager retries transient failures. It is not instant on weak networks and we don't claim it.

**Q: Why Supabase and not Firebase?**
The blueprint left it open. Supabase gave us Postgres RPCs (server-validated role checks and idempotent commit), signed Storage URLs, and Realtime `postgres_changes` with a WebSocket we can speak from a ~150-line OkHttp client — no heavy SDK, and the whole backend is one reviewable SQL file.

**Q: 5-day scope — what would you do next with a week?**
Anonymous auth + strict RLS, server-enforced download tiers, real retention purge, EXIF stripping, on-device opt-in AI grouping, resumable uploads, iOS client.
