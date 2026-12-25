# GatherLens Testing

## Automated checks run locally

Environment: Windows, Android Studio JBR 21 (`C:\Program Files\Android\Android Studio\jbr`), Android SDK 35, Node/npm installed. The wrapper build was run with `JAVA_HOME` pointing at that JBR.

```powershell
# Android unit tests + debug build
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "<android-sdk>"
$env:ANDROID_SDK_ROOT = "<android-sdk>"
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain

# Web admin typecheck + production build
cd web-admin
npm run build
```

Recorded results (2026-12-24):

| Check | Result |
|---|---|
| `:app:testDebugUnitTest` | Pass - 14 tests, 0 failures, 0 errors (`UtilTest`) |
| `:app:assembleDebug` | Pass - debug APK built at `app/build/outputs/apk/debug/app-debug.apk` (local build had no baked backend values) |
| `npm run build` in `web-admin` | Pass - `tsc -b && vite build`, dist written to `web-admin/dist` |

Unit tests cover invite token extraction, QR invite roundtrip with encoded backend key, legacy URL params, HTTPS backend URL normalization, byte formatting, ISO time parsing, pHash Hamming distance, pending-state semantics, and account-role resolution (explicit guest/host, legacy missing row, malformed row -> guest, missing-profiles-relation-only legacy fallback).

## Not run here

- Live SQL execution against the Amplify Postgres database.
- Live RLS/RPC tests (need authenticated test users and backend access).
- Live Better Auth sign-up/sign-in calls.
- Browser E2E test against deployed web admin/backend.
- Two-phone/emulator UI flow. No device or emulator is attached.
- AWS Amplify production deploy/build log inspection (no AWS credentials/log access).
- Any Cloudflare deployment/E2E: no Cloudflare Worker/Wrangler/D1/R2 backend implementation was found in this repo or remote, and the signed-in Cloudflare account showed no deployed Worker/Pages project on 2026-12-24. Only the Amplify contract can be tested against current source.
- Live account-role migration, role persistence, guest UI against a real backend, or direct guest `create_event` rejection.

## Manual acceptance checklist (once backend is live)

1. **Migration**: apply `20261224000000_gatherlens_init.sql`, `20261224000001_approvals_followup.sql` and `20261224000002_account_roles.sql` in order. Confirm all seven tables (including `profiles`), RLS enabled on all, and RPCs including `register_account` exist. Apply before opening registration: without the role row, a newly created auth account would be treated as a legacy host.
2. **Auth and roles**: on Android the first screen shows only name on sign-up, email and password. Create a guest account; confirm `profiles.account_type = 'guest'` for that user, Home has no "Create an event", and a direct `create_event` RPC call is rejected with `42501`. On the website register a **Host / Admin** and a separate **Guest / Customer**; confirm profiles store `host` and `guest`, host sees console controls, guest sees join panel and no host controls. Sign out/in restores the correct role on both clients. Developer-only Settings backend editor is absent in a build compiled with backend values and present in an unconfigured debug build.
3. **Create event**: website host creates event; event shows status `Active` with both approval gates on by default; QR encodes `gatherlens://join?invite=...&url=...&anon=...`. A website guest must not see/tap/trigger create, approval, moderation, policy, audit or delete UI.
4. **Pending join**: Android guest account scans QR, enters display name. It sees "Waiting for approval", does not land on Event Detail. Host sees that display name under Approvals (Android host dashboard and web admin Members/queue). Camera cannot be opened on guest. Separately, website guest enters the invite code in **Join an event**; it sees "Waiting for host approval" and no gallery photos. Both never see the other's private data; server RLS remains the authority.
5. **Approve member**: host taps Approve in Android approvals or web Members. Guest's waiting screen auto-advances (within ~4 s on Android, up to ~6 s on website) to the event; Open camera appears on Android and the read-only website gallery opens. For a removed website guest, verify the "Access removed" card replaces the gallery and host can explicitly Re-approve.
6. **Reject member**: with another/test account (or remove active test guest), host taps Decline/Reject or Remove. Guest stops polling and shows the removed error; it cannot rejoin via the same QR. Host sees the guest under removed/declined and can explicitly Re-approve.
7. **Upload pending**: guest with active membership takes a photo. Guest recent shots shows waiting-for-host; web admin Gallery can filter pending; Android approvals shows thumbnail; the live gallery does not show it to guests before approval.
8. **Approve upload**: host approves; photo becomes confirmed and appears in live gallery on next refresh. Rejected pending upload disappears from pending list and is not in gallery.
9. **Approval rules**: toggle upload approval off; next guest shot publishes directly. Toggle it back on. Toggle either rule off while items are pending and verify waiting items are released. Only host/co-host can toggle.
10. **Moderation**: host hides a confirmed photo (disappears from gallery), restores it (returns). Guest can remove only their own photo. Audit tab/log shows actions.
11. **Cloud delete**: as event creator, use "Delete cloud event for everyone" (Android approvals) and Danger zone Delete event (web) and confirm. Row disappears from web list; Android host returns Home without event. On a second Android device, refresh/sync; event cache is cleared. If signed in as co-host on web, delete control is disabled and direct RPC is rejected server-side.
12. **Offline queue**: active guest captures in airplane mode; shots remain queued encrypted. Reconnect; uploads complete once with no duplicates. If removed while jobs queued, retry shows needs-attention/blocked rather than publishing.
13. **Secrets**: confirm no secret key, DB password or AWS credential is present in repo/APK/QR. Only backend URL + publishable key and invite token appear in QR.

## Notes

- No live tests are claimed as passed. Any production deployment or live log verification must be done with real backend access. The working tree currently targets the Amplify `/auth` + `/rest` contract only; no Cloudflare backend/E2E is implemented or verified.
- If live SQL is applied, verify `auth.uid()` exists and maps to the Better Auth user id; otherwise every RPC/RLS check will fail.
