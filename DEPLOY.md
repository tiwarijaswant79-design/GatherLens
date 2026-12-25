# GatherLens — Cloudflare + Neon + optional Oracle/Redis

## 1. Existing Neon project (already configured)

**Do not rerun the original five migrations.** Open Neon SQL Editor, select the existing production branch and neondb database, and execute only:

```powershell
Get-Content -Raw ".\migrations\20261225000001_reliability.sql" | Set-Clipboard
```

Paste into SQL Editor and Run. This installs pgcrypto, indexes, and the durable storage-delete outbox. For a new database only, run all six migrations in filename order. Back up production first; verify the new migration by running:

```sql
select extname from pg_extension where extname='pgcrypto';
select to_regclass('public.gl_storage_jobs');
```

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

**Do not set fake Oracle or email values.** No Resend configuration is needed for this pilot. Oracle can remain pending. The Worker ships same-origin website assets and has no custom paid CPU limit; deploy on Free first and validate real logins under its resource limits.

```powershell
$env:CLOUDFLARE_BACKEND_URL="https://gatherlens.ather-ens--ev.workers.dev"
npm ci --prefix web-admin
npm run check
npm run deploy
```

Use the workers.dev address printed by Wrangler. The website must be built for the same HTTPS origin as the Worker. Set CLOUDFLARE_BACKEND_URL in the build environment (including Cloudflare Workers Builds, if enabled). Missing or invalid configuration fails the build; mismatched website origin disables authentication. Do not put DATABASE_URL, AUTH_SECRET, or other server secrets in any client build.

Visit /healthz: status configured means required secret names are present, not proof of database connectivity. Storage pending is expected. Sign up a new host, sign out, sign back in, create an event with an end time, and verify invite/approval flows. Uploads fail clearly with 503 until Oracle is configured.

## 3. Oracle storage (later)

Create a **private** bucket and customer secret keys. Restrict the storage user's access using OCI IAM. Set each using `npx wrangler secret put NAME`: OCI_ACCESS_KEY, OCI_SECRET_KEY, OCI_REGION, OCI_NAMESPACE, OCI_BUCKET. Check /healthz and upload JPEG originals / WebP thumbs using a rebuilt APK. Existing JPEG thumbs remain compatible. Logical .jpg thumbnail paths are retained for SQL and old client compatibility. The export code detects WebP so users get correct file extensions and MIME types.
The durable database outbox is processed by a five-minute Worker cron, with retry backoff and idempotent delete. No separate queue account or binding needed. The queue does not clean up every possible failed upload orphan; periodically reconcile storage against photo_files. Configure OCI lifecycle, backups and storage budget separately.

## 4. Optional Redis (later)

Use a private HTTPS Redis REST endpoint supporting Upstash-style JSON command arrays. Set REDIS_REST_URL and REDIS_REST_TOKEN as Wrangler secrets. With no secrets it is disabled. Only thumbnail bytes (not permission decisions) are cached for 120 seconds; each access first passes database RLS. Cache timeouts and errors fall back to Oracle, with an isolate-local cooldown. This sends thumbnail content to an additional processor: enable only after reviewing privacy/retention/region terms. No Redis required for MVP.

## 5. Android APK

GitHub repository Settings > Secrets and variables > Actions > Variables:
- CLOUDFLARE_BACKEND_URL = https://gatherlens.ather-ens--ev.workers.dev (the existing production origin; the workflow uses this public address when the variable is absent).

Run the Build APK workflow. Download the APK artifact. No old binary is included. Upgrading the APK discards the previous backend override and legacy session. Sign in once again; new cookie/token storage uses Android Keystore AES-GCM. QR codes carry only invite tokens; older QR tokens still work, but embedded server information is ignored. For local builds, add CLOUDFLARE_BACKEND_URL to local.properties (plus Android SDK location) and run gradlew.bat testDebugUnitTest assembleDebug.

## 6. Verification

See RELEASE_NOTES.md, OPERATIONS.md and tests/. The Worker smoke tests and web build were run locally. Android build, SQL integration tests, OCI/Redis, full live flow and Free-plan performance still need real CI/staging checks. Do not expose this unverified-email pilot publicly without abuse controls, ownership verification and security testing.
