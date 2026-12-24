# GatherLens Testing

## Automated checks run locally

Environment: Windows, JDK 17 (`%LOCALAPPDATA%\Temp\opencode\toolchain\jdk-17.0.21.1+2`), Android SDK in the same toolchain folder, Node/npm installed.

```powershell
# Android unit tests + debug build
$env:JAVA_HOME = "<jdk17>"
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
| `:app:testDebugUnitTest` | Pass - 11 tests, 0 failures, 0 errors (`UtilTest`) |
| `:app:assembleDebug` | Pass - debug APK built; copied to `releases/GatherLens-debug.apk` |
| `npm run build` in `web-admin` | Pass - `tsc -b && vite build`, dist written to `web-admin/dist` |

Unit tests cover invite token extraction, QR invite roundtrip with encoded backend key, legacy URL params, HTTPS backend URL normalization, byte formatting, ISO time parsing, pHash Hamming distance, and pending-state semantics.

## Not run here

- Live SQL execution against the Amplify Postgres database.
- Live RLS/RPC tests (need authenticated test users and backend access).
- Live Better Auth sign-up/sign-in calls.
- Browser E2E test against deployed web admin/backend.
- Two-phone/emulator UI flow. No device or emulator is attached.
- AWS Amplify production deploy/build log inspection (no AWS credentials/log access).

## Manual acceptance checklist (once backend is live)

1. **Migration**: apply `20261224000000_gatherlens_init.sql`; if the initial version was already applied, also apply `20261224000001_approvals_followup.sql`. Confirm all six tables, RLS enabled, and RPCs exist.
2. **Auth**: create an account on Android, sign in on web admin with the same email/password. Sign in works; sign out invalidates the session.
3. **Create event**: host creates event; event shows header `Active` with both approval gates on by default; QR encodes `gatherlens://join?invite=...&url=...&anon=...`.
4. **Pending join**: second account scans QR, enters display name. It sees "Waiting for approval", does not land on Event Detail. Host sees that display name under Approvals (Android host dashboard and web admin Members/queue). Camera cannot be opened on guest.
5. **Approve member**: host taps Approve. Guest's waiting screen auto-advances (within ~4 s) to the event; Open camera appears.
6. **Reject member**: with another/test account (or remove active test guest), host taps Decline/Reject or Remove. Guest stops polling and shows the removed error; it cannot rejoin via the same QR. Host sees the guest under removed/declined and can explicitly Re-approve.
7. **Upload pending**: guest with active membership takes a photo. Guest recent shots shows waiting-for-host; web admin Gallery can filter pending; Android approvals shows thumbnail; the live gallery does not show it to guests before approval.
8. **Approve upload**: host approves; photo becomes confirmed and appears in live gallery on next refresh. Rejected pending upload disappears from pending list and is not in gallery.
9. **Approval rules**: toggle upload approval off; next guest shot publishes directly. Toggle it back on. Toggle either rule off while items are pending and verify waiting items are released. Only host/co-host can toggle.
10. **Moderation**: host hides a confirmed photo (disappears from gallery), restores it (returns). Guest can remove only their own photo. Audit tab/log shows actions.
11. **Cloud delete**: as event creator, use "Delete cloud event for everyone" (Android approvals) and Danger zone Delete event (web) and confirm. Row disappears from web list; Android host returns Home without event. On a second Android device, refresh/sync; event cache is cleared. If signed in as co-host on web, delete control is disabled and direct RPC is rejected server-side.
12. **Offline queue**: active guest captures in airplane mode; shots remain queued encrypted. Reconnect; uploads complete once with no duplicates. If removed while jobs queued, retry shows needs-attention/blocked rather than publishing.
13. **Secrets**: confirm no secret key, DB password or AWS credential is present in repo/APK/QR. Only backend URL + publishable key and invite token appear in QR.

## Notes

- No live tests are claimed as passed. Any production deployment or live AWS log verification must be done with real Amplify access.
- If live SQL is applied, verify `auth.uid()` exists and maps to the Better Auth user id; otherwise every RPC/RLS check will fail.
