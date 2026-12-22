# Setup guide

Two parts: (1) a Supabase project with the Blink schema, (2) building and configuring the Android app.

---

## 1. Supabase project

### 1.1 Create the project
1. Sign in at [supabase.com](https://supabase.com) → **New project**.
2. Pick an organisation, a name (e.g. `blink-demo`), a strong database password, and a region near you. Note: the database password is **not** needed by the app.
3. Wait for provisioning (~1–2 minutes).

### 1.2 Run the schema
1. In the Supabase dashboard open **SQL Editor → New query**.
2. Paste the entire contents of [`../supabase/schema.sql`](../supabase/schema.sql).
3. Click **Run** (or Ctrl+Enter). You should see "Success. No rows returned" (or similar).
4. Verify in **Table Editor**: `events`, `members`, `moments`, `photos`, `audit_log` exist.
5. Verify in **Storage**: a private bucket `event-photos` exists.
6. Verify in **Database → Publications**: `supabase_realtime` lists `public.photos` (or Realtime is enabled for the `photos` table under **Database → Replication**). The script adds this itself; if your project restricts publication changes, enable `public.photos` manually and re-run the script.

The script is idempotent — you can re-run it after updating without wiping data. Its last statement asks PostgREST to reload its schema cache. If you want to start fresh, truncate/drop the tables manually (or create a new project).

### 1.3 Copy the API credentials
**Project Settings → API** (or the **Connect** button in newer dashboards):
- **Project URL** — like `https://abcd1234.supabase.co`
- **anon / publishable key** — a long JWT or `sb_publishable_...` key

> Never put the **service_role / secret** key in the app. Blink only uses the anon/publishable key (sent as `apikey` and `Authorization: Bearer` headers; Realtime connects with `?apikey=<key>` and sends it as the join `access_token`).

### 1.4 Optional: scheduled event closing
`expire_events()` closes active events whose `end_at` has passed. It is not called by the app. If you want it server-side, enable the `pg_cron` extension (Database → Extensions) and schedule e.g.:

```sql
select cron.schedule('blink-expire-events', '*/15 * * * *', $$ select public.expire_events(); $$);
```

This only flips `status` to `closed`; it does not delete photos or Storage objects. Photo retention (30/90/365 days) is policy + simulated UI expiry in this prototype.

---

## 2. Android build

### 2.1 Requirements
- Android Studio (Ladybug 2024.2 or newer recommended) **or** command-line JDK 17+ (Android Studio's bundled JBR 21 is ideal)
- Android SDK with:
  - Platform **Android 15 (API 35)**
  - Build-Tools **35.0.0**
  - Platform-Tools
- A device/emulator running **Android 8.0 (API 26)** or newer with a camera
- Network access to Google Maven (`dl.google.com`), Maven Central, and Gradle distribution downloads

The Gradle wrapper is pinned to **Gradle 8.9**; the Android Gradle Plugin is **8.7.3**; Kotlin **2.0.21**.

### 2.2 Point Gradle at the SDK
Either set the `ANDROID_HOME` environment variable or create/edit `local.properties` in the project root:

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
```

`local.properties` is git-ignored — do not commit it.

### 2.3 Build

Android Studio: **File → Open** the `BlinkCamera` folder, let it sync, select a device, press **Run**.

Command line (PowerShell):

```powershell
cd BlinkCamera
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat assembleDebug --console=plain
```

Command line (macOS/Linux):

```bash
cd BlinkCamera
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" # adjust
./gradlew assembleDebug --console=plain
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. Install with `adb install -r app\build\outputs\apk\debug\app-debug.apk` or copy the APK to the phones.

### 2.4 Gradle wrapper download timeout
The wrapper downloads `gradle-8.9-bin.zip` (~130 MB) from `services.gradle.org`, which redirects to GitHub release assets. On slow connections you may see:

```
Downloading https://services.gradle.org/distributions/gradle-8.9-bin.zip failed: timeout (10000ms)
```

Options:
- Increase `networkTimeout` in `gradle/wrapper/gradle-wrapper.properties` (e.g. `networkTimeout=120000`), or
- Download the zip manually with a resumable downloader and place it in the wrapper cache folder for this project:
  `~/.gradle/wrapper/dists/gradle-8.9-bin/<hash>/gradle-8.9-bin.zip`
  (the `<hash>` folder is created by the first failed attempt; its name is derived from the distribution URL — just reuse the folder that already contains `.lck`/`.part` files), then re-run `gradlew`.
  The wrapper verifies the download and unpacks it automatically.

### 2.5 Optional: pre-fill the backend at build time
Instead of typing the URL/key on every phone, add to `local.properties` (not committed):

```properties
SUPABASE_URL=https://your-project.supabase.co
SUPABASE_ANON_KEY=your-anon-key
```

`app/build.gradle.kts` reads these (or the environment variables of the same names) into `BuildConfig` as defaults. In-app **Settings** still overrides them at runtime, stored in DataStore on the device.

---

## 3. First run & configuration on each phone

1. Install the APK on **two phones** (same Wi-Fi or one phone's hotspot is fine).
2. Open **Blink → Settings**:
   - **Project URL**: paste `https://<project>.supabase.co` (no trailing slash is fine either way).
   - **Anon / publishable key**: paste the anon key.
   - Tap **Save & test**. A green "Connection OK — Supabase responded." message confirms the REST endpoint returns JSON from your `events` table with your key (an HTML/dashboard page is rejected).
   - Tap **Save name** after typing a display name.
3. When creating/joining/shooting, grant the **Camera** permission.
4. Optional toggles:
   - **Keep a copy in my gallery** — when on, the shot is also saved to `Pictures/Blink` immediately. This breaks the zero-gallery default, so it is off by default and clearly labelled.
   - **Retry pending uploads** (Settings) or **Retry** on an event — re-queues any shot stuck in `NEEDS_ATTENTION`.

---

## 4. Troubleshooting

| Symptom | Likely cause / fix |
|---|---|
| "Backend not configured" on Create/Join | Settings URL/key not saved. Fill both and tap **Save & test**. |
| "Connection failed: ..." on Save & test | Wrong URL, key, or no internet. Use the Project URL from Project Settings → Data API (`https://<project-ref>.supabase.co`), not the dashboard URL. Confirm the anon/publishable key belongs to the same project. |
| HTTP 405 / "Method Not Allowed" when creating an event | Usually the Settings URL is the dashboard/web URL (for example `https://supabase.com/dashboard/...`) instead of the Project URL, or an `http://` URL was redirected so the POST became a GET. The app now normalizes the URL and rejects dashboard URLs; tap **Save & test** again with the Project URL. If the Project URL and schema are correct, check Supabase for **read-only mode** (database disk/quota), which also returns 405 for writes. |
| `relation "public.photos" does not exist` or RPC not found | `supabase/schema.sql` was not run (or only partially). Re-run the whole script in SQL Editor. |
| Upload stuck at `NEEDS_ATTENTION`, error "Bucket not found" | Uniform bucket creation failed. In Storage create a **private** bucket named `event-photos`, then re-run only the storage policy section of the schema or the whole script. |
| Upload fails with 403 / RLS error | Storage policies missing. Re-run `supabase/schema.sql`. Make sure you used the anon key, not another project's key. |
| `Invalid invite token` / `No event matches that invite token` | Token was mistyped or the QR was generated by a different event. On the event screen use **Copy code** and paste it in Join. |
| Gallery shows "Offline · polling 4s" or "Connecting · polling 4s" | Realtime websocket did not connect, the join was rejected, or the `photos` subscription is failing (check step 1.2.6: is `public.photos` in the `supabase_realtime` publication?). The 4s poll still refreshes; if that also fails, check the phones' internet. |
| Live gallery takes a few seconds to show a new photo | Normal: thumbnail upload + original upload + commit + realtime event (or the 4s poll). Show the pending chip turning into a gallery item during the demo. |
| Notifications not delivered in background | Background work is best-effort per Android battery optimisations. For the demo, keep the app foregrounded on both phones and disable battery saver. |
| Build fails with "Unsupported class file major version" | Gradle is using an old JDK. Point `JAVA_HOME` at JDK 17+ (Android Studio JBR 21). |
| `SDK location not found` | Add `sdk.dir=...` to `local.properties` or set `ANDROID_HOME`. |
| `local.properties` accidentally has `SUPABASE_ANON_KEY` committed | Remove it from git; rotate the key in Supabase if it was private. The anon key is public by design under RLS, but service keys must never be in the repo. |

---

## 5. Resetting demo data

- **App side:** clear Blink's app storage (Android Settings → Apps → Blink → Storage → Clear) to wipe local events, queued shots and the local device id.
- **Server side:** in Supabase SQL Editor, `truncate table public.audit_log, public.photos, public.moments, public.members, public.events cascade;` (keeps schema/RPCs), then optionally delete objects under the `event-photos` bucket in **Storage**.
