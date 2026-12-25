# GatherLens Cloudflare pilot — 2026-12-25
- Removed mandatory email verification and made Resend optional/deferred. Oracle remains optional until initialized. Secure database password hashing via pgcrypto bcrypt cost 12 (instead of native PBKDF2, due to Workers runtime iteration/CPU constraints).
- Free-compatible configuration removes custom CPU setting; actual Free runtime is not verified.
- Server pagination and thumbnail batch API; optional Redis cache, isolated circuit breakers; Android WebP thumbnails, batch fetch; desktop gallery skeletons, optimistic moderation with rollback, reduced-motion support, search debounce.
- Durable storage delete outbox with cron retry; request correlation, backup script, CI, synthetic health monitoring and staging smoke script.
- Existing clients' /auth and /rest contracts preserved; new thumbnail endpoint requires updated backend before installing the updated APK.
- Before deployment, apply ONLY migrations/20261225000001_reliability.sql to the already initialized Neon database.
- Verified: npm dependency installations, 8 Worker unit/route tests, TypeScript/Vite build, Wrangler dry-run bundling. Not verified: Android rebuild (SDK missing), PostgreSQL integration test execution locally, live service credentials, browser-device end-to-end testing, actual production CPU or large-scale load. CI jobs included to run the missing build/SQL checks.
- Original ZIP's APK was removed as stale. No credentials, dependency folders, local configs or build output included.
