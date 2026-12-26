# GatherLens Cloudflare pilot — 2026-12-25
- Removed mandatory email verification and made Resend optional/deferred. Oracle remains optional until initialized. Secure database password hashing via pgcrypto bcrypt cost 12 (instead of native PBKDF2, due to Workers runtime iteration/CPU constraints).
- Free-compatible configuration removes custom CPU setting; actual Free runtime is not verified.
- Server pagination and thumbnail batch API; optional Redis cache, isolated circuit breakers; Android WebP thumbnails, batch fetch; desktop gallery skeletons, optimistic moderation with rollback, reduced-motion support, search debounce.
- Durable storage delete outbox with cron retry; request correlation, backup script, CI, synthetic health monitoring and staging smoke script.
- Existing clients' /auth and /rest contracts preserved; new thumbnail endpoint requires updated backend before installing the updated APK.
- Before deployment, apply ONLY migrations/20261225000001_reliability.sql to the already initialized Neon database.
- Verified: npm dependency installations, 8 Worker unit/route tests, TypeScript/Vite build, Wrangler dry-run bundling. Not verified: Android rebuild (SDK missing), PostgreSQL integration test execution locally, live service credentials, browser-device end-to-end testing, actual production CPU or large-scale load. CI jobs included to run the missing build/SQL checks.
- Original ZIP's APK was removed as stale. No credentials, dependency folders, local configs or build output included.

## 0.2.1 — Cloudflare-only clients

- Android and web now use the existing Worker HTTPS origin and its cookie/token API, without a public API key.
- Legacy device settings and browser session metadata are discarded. Sign in once after upgrading; accounts remain in Neon. Android encrypts its replacement cookie and bearer token using Keystore AES-GCM.
- Invite QR codes contain only the event code. Previously issued QR codes are accepted for the code, not their embedded endpoint or key.
- No new Worker, database, storage provider or migration is introduced. Email verification remains disabled.
- Build APK, backend/web CI, and manual live-auth smoke workflows use the existing public Worker origin. The live smoke creates one synthetic guest account and leaves it in Neon; no email is sent. Run it manually only when needed.
- Local verification: Worker tests and web client regression tests passed, production web build and Wrangler dry-run passed, and the live Worker accepted registration, sign-in, cookie/token refresh and authenticated reads with no API key. Android compilation and unit tests are run by GitHub Actions. Storage remains pending; real uploads and device UI flows require separate testing.

## 2026-12-26 — Cloudflare R2 storage

- Native private Worker binding `PHOTO_BUCKET` uses the existing bucket `gtaherlens`. No Oracle credentials or S3 signer dependency.
- Existing Android and web upload, thumbnail and original-download API shapes are unchanged. New database pointers use `r2:`; legacy inline bytes stay readable. Oracle pointers and untagged legacy delete jobs remain separate.
- Apply **`migrations/20261226000000_r2_storage.sql`** before deployment. It updates the existing transactional deletion outbox without deleting data. Check for old Oracle-backed rows before switching.
- Disable the bucket's public development URL and leave it private. Storage is accessed only after the existing Worker authorization and database RLS checks.
- Retrying pending uploads on the existing v0.2.1 APK is sufficient; no reinstall required. Live upload testing requires the deployed R2 binding and Neon migration.
