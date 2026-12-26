# GatherLens — Cloudflare Workers + Neon + private R2

## 1. Existing Neon project (already configured)

**Do not rerun previously applied migrations.** For the existing Cloudflare/Neon deployment from v0.2.1, back up production first, open the Neon SQL Editor on the existing database, and check that the reliability migration was applied:

```sql
select to_regclass('public.gl_storage_jobs');
select count(*) as legacy_oracle_files from public.photo_files where data like 'oci:%';
```

The first result must be `gl_storage_jobs`. If it is null, apply `migrations/20261225000001_reliability.sql` first. If the second result is nonzero, **stop before switching** and arrange an explicit copy of those objects and verified reference conversion; the R2 migration does not silently relabel or delete them. Existing inline base64 photo rows remain readable.

Then apply only the new R2 cleanup migration:

```powershell
Get-Content -Raw ".\migrations\20261226000000_r2_storage.sql" | Set-Clipboard
```

Paste the clipboard into Neon SQL Editor and Run. It updates the deletion trigger to queue R2 references separately from legacy cleanup jobs. All existing accounts, events and photo records are retained. For a brand-new database, run all migrations in filename order.

New authentication uses Neon pgcrypto bcrypt cost 12 over a SHA-256 prehash (bcrypt generates its own random salt). This avoids Workers' CPU-intensive JS Argon2id and its native PBKDF2 iteration/runtime constraints; it does not lower the password work factor to meet the free CPU cap. Passwords are never saved in plaintext. New users have verified=false; email sends and verification requirements are deliberately disabled. **This is for development/pilot use**, not proof of email ownership. No password reset flow is provided. Old Argon2id hashes remain intact; if there are existing accounts, use a Paid Worker with ALLOW_LEGACY_ARGON2=true temporarily; successful legacy login upgrades its hash. Disable the flag after migration. Do not set it on Free.

## 2. Cloudflare (no custom domain necessary)

Open PowerShell in the extracted source folder:
```powershell
npm ci
npx wrangler login
npx wrangler secret list
```
You already added DATABASE_URL and AUTH_SECRET. Ensure the previously exposed Neon password was reset and the **new** URL uploaded. If missing, individually set:
```powershell
npx wrangler secret put DATABASE_URL
npx wrangler secret put AUTH_SECRET
```
Generate AUTH_SECRET once with `node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"`. Never commit or share secrets.

**No Oracle credentials or R2 API tokens are needed.** No Resend configuration is needed for this pilot. Ensure the R2 bucket is private (see next section) before deploying. The Worker ships same-origin website assets and has no custom paid CPU limit; deploy on Free first and validate real logins under its resource limits.

```powershell
$env:CLOUDFLARE_BACKEND_URL="https://gatherlens.ather-ens--ev.workers.dev"
npm ci --prefix web-admin
npm run check
npm run deploy
```

Use the workers.dev address printed by Wrangler. The website must be built for the same HTTPS origin as the Worker. Set CLOUDFLARE_BACKEND_URL in the build environment (including Cloudflare Workers Builds, if enabled). Missing or invalid configuration fails the build; mismatched website origin disables authentication. Do not put DATABASE_URL, AUTH_SECRET, or other server secrets in any client build.

Visit /healthz: expect `{"status":"configured","storage":"configured","storage_provider":"r2"}`. This checks required secrets and the native bucket binding, not an actual photo upload. Sign up a new host, sign out, sign back in, create an event with an end time, and verify invite/approval flows. Missing bucket binding produces a retryable 503 on upload.

## 3. Cloudflare R2 storage (existing bucket)

The repository binds the existing APAC Standard bucket **`gtaherlens`** (spelling intentional) as `PHOTO_BUCKET` in Wrangler. The Worker receives a private binding directly, so no S3 endpoint, access/secret key, R2 API token, CORS rule, public URL or custom domain is required.

1. In the Cloudflare dashboard, navigate to **R2 Object Storage → gtaherlens → Settings → Public Development URL**. Click **Disable** if enabled; leave custom domains unset. This prevents unauthenticated access bypassing GatherLens permissions.
2. Confirm `gtaherlens` belongs to the same Cloudflare account as the Worker. Apply the new SQL migration above, then run the deployment commands in section 2. Wrangler configures the binding on the existing Worker; do not create another Worker or bucket.
3. Open `/healthz` and confirm `storage_provider: "r2"` and `storage: "configured"`. In Worker Settings → Bindings, confirm `PHOTO_BUCKET → gtaherlens`.
4. On the existing Android v0.2.1 app, open the active event and use **Retry pending uploads** (or Settings → Retry pending uploads). Keep the app installed and its data intact. A queued photo may be in the encrypted local vault; an ended event cannot receive new uploads.
5. Verify the R2 bucket's Objects tab shows original JPEG and WebP/JPEG thumbnail objects under `<user-id>/events/<event-id>/`. Verify the host sees the photo, approvals still work, and an unauthorized member cannot fetch it. Test event deletion on a disposable event; the five-minute cron drains the R2 deletion outbox with backoff.

No API contract change or APK reinstall is required for the storage switch. Logical .jpg paths stay the same, and the object HTTP metadata identifies JPEG vs WebP. The Worker checks authorization in Neon before accessing the private bucket. New rows store an internal `r2:` reference; existing inline image data remains supported. Old Oracle references and pending cleanup jobs (if any) are preserved, not treated as R2 files. Never simply change their prefix without copying and checking the actual bytes.

Optional: after confirming the R2 deployment, delete unused Oracle secrets if present. Do not remove DATABASE_URL or AUTH_SECRET. Set R2 usage alerts and budget limits where available. Avoid deleting objects directly from the bucket or applying expiration rules without coordinating Neon metadata. Event deletions enqueue physical removal; photo moderation hides/removes gallery visibility and does not necessarily delete objects. The queue does not clean up every possible failed-upload orphan; periodically reconcile storage against photo_files.

## 4. Optional Redis (later)

Use a private HTTPS Redis REST endpoint supporting Upstash-style JSON command arrays. Set REDIS_REST_URL and REDIS_REST_TOKEN as Wrangler secrets. With no secrets it is disabled. Only thumbnail bytes (not permission decisions) are cached for 120 seconds; each access first passes database RLS. Cache timeouts and errors fall back to R2, with an isolate-local cooldown. This sends thumbnail content to an additional processor: enable only after reviewing privacy/retention/region terms. No Redis required for MVP.

## 5. Android APK

GitHub repository Settings > Secrets and variables > Actions > Variables:
- CLOUDFLARE_BACKEND_URL = https://gatherlens.ather-ens--ev.workers.dev (the existing production origin; the workflow uses this public address when the variable is absent).

Run the Build APK workflow. Download the APK artifact. No old binary is included. Upgrading the APK discards the previous backend override and legacy session. Sign in once again; new cookie/token storage uses Android Keystore AES-GCM. QR codes carry only invite tokens; older QR tokens still work, but embedded server information is ignored. For local builds, add CLOUDFLARE_BACKEND_URL to local.properties (plus Android SDK location) and run gradlew.bat testDebugUnitTest assembleDebug.

## 6. Verification

See RELEASE_NOTES.md, OPERATIONS.md and tests/. The Worker smoke tests and web build were run locally. Android build, SQL integration tests, R2/Redis, full live flow and Free-plan performance still need real CI/staging checks. Do not expose this unverified-email pilot publicly without abuse controls, ownership verification and security testing.
