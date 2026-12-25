# Demo script (two phones + web admin, ~6 minutes)

This demo shows: guests create accounts and wait for host approval; approved guests shoot; guest uploads wait for host approval before entering the live gallery; the host moderates content and rules; the event creator permanently deletes the cloud event.

> **Before demoing live:** complete the manual acceptance checks in [`../TESTING.md`](../TESTING.md). The local workspace verified compilation and unit tests only; a live AWS deployment, applied migrations, auth and device flow still need real-environment verification. Do not present unchecked items as working.

## Pre-demo checklist (15 minutes before)

- [ ] Amplify backend and hosting are deployed and reachable; the production build logs have been checked (the earlier `o23bu8h5z3` deployment had failed).
- [ ] Both SQL migrations have been applied; `/auth` and `/rest` respond on the backend; `auth.uid()` is mapped to the Better Auth user id.
- [ ] GatherLens debug APK is installed on **two physical phones** (A = host, B = guest) with internet and camera permission granted.
- [ ] Web admin is open in a browser at the deployed URL and signed in as the **same host account** used on Phone A.
- [ ] Test accounts are ready (two different emails/passwords) or sign-up works. If email verification is enabled, accounts are already verified.
- [ ] Battery saver off, volume up, comfortable brightness. No sensitive/private photos; use a throwaway test event if you want to rehearse.
- [ ] Optional: rehearse once with a throwaway event and delete it from the cloud afterwards.

## Roles

- **Phone A** - host ("Asha"): creates the event, reviews approvals, shows moderation and cloud delete.
- **Phone B** - guest ("Ravi"): creates an account, scans the QR, waits for approval, shoots, sees pending status after approval.
- **Browser** - web admin signed in as Asha's account: shows the same approval queue and moderation controls.

## Timeline

### 0:00 - 0:35 - Hook and sign-in

"Every event has that one person who takes 400 photos and never shares them. GatherLens is an in-app event camera: guests shoot, the host decides what goes live, and approved photos appear in a shared gallery."

Phones A and B: show the GatherLens sign-in screen. Create/sign in with the two Amplify accounts. Mention: email/password is handled by Amplify Auth; only the backend URL and publishable key are embedded in the build/QR.

### 0:35 - 1:05 - Host creates the event

Phone A: **Create event**.
- Name: e.g. "Priya & Arjun Sangeet"
- Set moments (`Arrivals, Main Event, Candid` or your own)
- Policy: retention 90 days, guest downloads Originals, AI opt-in off
- Tap **Create event**

The event screen appears with the invite QR/deep link and buttons (Open camera / Live gallery / Host dashboard). Both approval gates (`require_member_approval`, `require_upload_approval`) default to **on** for new events.

Talk track: "The QR carries only the invite token plus the public backend URL and publishable key. It is `gatherlens://join?invite=...&url=...&anon=...`."

### 1:05 - 1:40 - Guest joins and waits for approval

Phone B: **Join** -> scan Asha's QR (or paste the invite code) -> display name "Ravi" -> submit.

Phone B shows **"Waiting for approval"** and does not land on the event. It checks status every 4 seconds, with a **Check approval status** button and cancel/back.

Phone A: open **Host dashboard -> Approvals** (or look at the web admin queue). Ravi appears under pending members by display name.

Talk track: "The join RPC inserted Ravi as `pending`. The app doesn't persist the event or unlock the camera until the host approves."

### 1:40 - 2:05 - Host approves member

Phone A: tap **Approve** for Ravi.

Phone B advances automatically within about 4 seconds (or tap **Check approval status**). The event detail opens; **Open camera** and **Live gallery** appear.

Optional demo of rejection: if using a third test account, tap **Reject/Decline** for it. That guest sees "The host removed you from this event", stops polling and does not re-enter the pending queue. Host can explicitly **Re-approve** the member later from the removed/declined list.

### 2:05 - 2:50 - Guest shoots; upload waits for approval

Phone B: tap **Open camera** -> allow camera permission -> take 2-3 photos (try a moment chip if shown).

On Phone B: recent shots show the photo with **Waiting for host** status (`AWAITING_APPROVAL`). The live gallery stays hidden/empty until approved.

Talk track: "Each shot is compressed on-device into a JPEG + 512px thumbnail. The pending copy is encrypted locally with Android Keystore AES-GCM, then uploaded as base64 through the publishable key and committed with an idempotent photo id. Because upload approval is on and Ravi isn't host/co-host, the server stored it as `pending`."

### 2:50 - 3:25 - Host approves uploads; live gallery

Phone A: on the event screen, tap **Check approval status** / let polling refresh. The pending count updates. Open **Host dashboard -> Approvals** (Android) or the web admin pending photo filter. Pending uploads show thumbnails with **Approve** / **Reject**.

Phone A: tap **Approve** on the uploads, then open **Live gallery**.

- Phone B: tap **Live gallery** / wait for the 4-second poll; approved photos now appear.
- Phone A: gallery shows confirmed thumbnails with contributor name, relative time, moment/contributor filters. Tap a photo for the viewer and Save/Remove my photo controls.

Web admin: refresh/poll the detail view; shows confirmed photos, pending count and the same moderation controls.

Talk track: "No realtime socket here: both apps poll. The gallery refreshes every 4 seconds, so expect a few seconds of latency, not instant push."

Optional: reject a pending upload in a second round and show it disappears from the pending queue and never enters the gallery.

### 3:25 - 4:05 - Moderation and approval rules

Phone A or web admin:
1. **Hide** a confirmed photo -> it disappears from the gallery. **Restore** -> it returns. **Remove** -> it leaves the gallery.
2. In web admin, open the **approval rules** switches. Toggle upload approval off and have Phone B take a shot -> it publishes directly as confirmed. Toggle it back on.
3. Turn member approval off and submit a new guest join -> it becomes active immediately. Turning a rule off also auto-releases items currently waiting behind that rule.
4. Point out the audit log (Android Host dashboard Audit, and web admin) recording joins, commits, approvals/moderation, rule/policy changes.

Talk track: "Approval is real server-side state, not just a UI filter. Host and co-host permissions are enforced in SQL; ordinary members can only remove their own photo."

### 4:05 - 4:45 - Offline queue (optional if time)

Phone B: enable airplane mode, take a photo. Show it stays queued locally encrypted (and needs-attention handling if connectivity fails mid-commit). Disable airplane mode; WorkManager retries and the photo commits once. Host then approves it as before.

If the guest was removed while jobs were queued, explain the upload engine re-checks active membership and will not upload; the server also rejects non-active members.

### 4:45 - 5:20 - Permanent cloud event delete (creator only)

Browser (signed in as the event creator): scroll to the Danger zone, tap **Delete event**, read the confirmation modal, confirm. Or Android Approvals -> **Delete cloud event for everyone** -> confirm.

Talk track: "Only the original creator can call `delete_event`; co-hosts see the control disabled and the SQL also rejects them. The server deletes the event row and foreign-key cascades remove members, moments, photos, all stored photo bytes in `photo_files` and audit rows."

Show: phone A (host) returns to Home with the event removed. Phone B's next sync discovers the event is gone and clears its cached event/photos; the event detail shows the unavailable message instead of stale content. Web admin list refreshes without the event.

### 5:20 - 5:40 - Limits and close

Be explicit:
- Photos are stored base64 in Postgres (`photo_files`), not S3/object storage; fine for a demo/small event, not large events.
- Gallery/approval updates are polling (4-6 s), no realtime websocket.
- Cloud copies are not end-to-end encrypted.
- Retention/download policy is stored and honoured for in-app downloads, but no scheduled retention purge job exists yet.
- Join tokens are random 24-hex strings stored in clear; no expiry/rotation yet.
- Removed/hidden/moderated photo bytes stay in the DB until the whole event is deleted.
- This workspace verified local builds/tests only, not the live AWS deployment.

## Q&A cheat sheet

**Q: What happens if the app is killed while a photo is queued?**
Room holds the job/state; the encrypted local copy is in app-private storage. WorkManager resumes and commits once with the same photo UUID (idempotent).

**Q: What if retries happen?**
Photo id is generated on-device; `put_photo_file` is conflict-safe and `commit_photo` is idempotent by photo id, so a retry doesn't duplicate the gallery entry.

**Q: Can a declined guest just rejoin?**
No. `join_event` rejects an existing `removed` member until a host/co-host explicitly re-approves them. The Android join screen stops polling on that error.

**Q: Who can delete the event?**
Only the creator (`events.host_user_id = auth.uid()`). Co-hosts can review approvals, moderate photos and change policy, but not delete the event.

**Q: Is this end-to-end encrypted or zero storage?**
No. Pending local copies are AES-GCM encrypted in app-private storage and deleted after confirmation; cloud copies are base64 rows in the database protected by server-side access controls/RLS, not E2E. Photos consume database storage. Don't claim zero RAM or unlimited storage.

**Q: Why Amplify-native instead of Supabase?**
The prototype replaced its Supabase client/schema/Edge Function with one Amplify-native contract: Better Auth for accounts, PostgREST-compatible `/rest` over Postgres with RLS + security-definer RPCs, and a single reviewable set of SQL migrations. One auth/data stack instead of two.

**Q: What's still roadmap?**
Object storage/S3, realtime push, scheduled retention purge, join-token expiry/rotation/hashing, EXIF stripping hardening, rate limiting/abuse controls, SQL/RLS integration tests and live device E2E verification.
