# Operations checklist

## Release gates
- GitHub Backend and web CI tests Worker unauthenticated/configuration paths, bundles Worker and web source, and runs all migrations plus bcrypt/outbox checks on a disposable PostgreSQL service.
- Existing Build APK workflow executes Android unit tests and APK build. Set the public CLOUDFLARE_BACKEND_URL variable first.
- On an isolated staging Neon + Worker, register a host and guest, join and approve, test denial of non-member access, upload/delete after R2 is configured. Run `npm run smoke` with SMOKE_BASE_URL, SMOKE_EMAIL, SMOKE_PASSWORD for an existing **test host** (creates/deletes a test event). No live credentials are part of the ZIP.
- Watch Cloudflare logs for resource-limit errors: a dry run is not a live CPU benchmark. Base64 processing, Bcrypt DB compute, Neon quota, R2 quotas and traffic are still capacity constraints. Do not claim million-user readiness.

## Observability and alerting
- Worker logs route, status, durationMs and requestId (no passwords, connection strings, bodies, email addresses or API key values). X-Request-ID correlates API errors with logs.
- Enable Workers Observability dashboard and filter 5xx, 429, CPU limit errors, storage_job_retry. Set a dashboard p95 request duration alert if supported on your selected account plan.
- GitHub Synthetic health monitor runs hourly (when repository variable SMOKE_BASE_URL is set); configure P95_MAX_MS, default 1000. Fails workflow for unhealthy responses or excessive synthetic health latency; configure GitHub Actions failure notifications. This measures health endpoint only, not actual user API p95. Production p95 requires real traffic telemetry or an external monitor.
- Inspect queue backlog privately in Neon: `select count(*), max(attempts), min(created_at) from gl_storage_jobs;`. Scheduled job retries, capped exponential delay 1 hour; review repeated failures and retained jobs. R2 queue entries start with r2:; untagged legacy jobs are intentionally not executed by the R2 Worker.
- Circuit breaker is per Worker isolate and best-effort, not globally coordinated; Redis and R2 each have cooldown. No permanent job dropping.

## Backup & recovery
- Use Neon restore points/branching subject to your plan, and regular pg_dump into a protected directory. Script scripts/backup.ps1 requires PostgreSQL client and secure DATABASE_URL (direct/non-pooled URI). Encrypt offline backups and test restoration into a separate project; include R2 objects separately with encrypted backups/versioning as appropriate, reconcile deletion obligations. Never upload DB dumps to GitHub.
- The database outbox is transactional with the photo-file row deletion; R2 deletion is asynchronous. Do not restore DB without corresponding object storage state.
- Rollback: record currently deployed Worker version before deployment (`npx wrangler deployments list`); use Cloudflare dashboard previous deployment / `npx wrangler rollback <version-id>`. Do not roll back to the original Argon2-only Worker once new bcrypt users exist: it cannot log them in. Keep a compatible known-good R2 revision once R2 references are written. The previous Oracle Worker cannot read R2-backed photos. DB schema additions are forward-compatible, but avoid destructive rollback or restoring data over production; use staged restore and reconciliation.

## Scale
- Web photos use 24-item server pages, stable ordering, 12-item thumbnail batches and RLS-filtered gallery counts. Search filters loaded event names after debounce. Android batches thumbnail requests in groups of 12, retains existing lazy grid, and still synchronizes at most 300 metadata rows per request.
- Browser lazy image decoding plus page-bounded thumbnail loading, Android WebP thumbnail encoding and optional Redis cache reduce bandwidth; original photos remain JPEG.
- Event/member lists and Android metadata are still capped; cursor pagination, large-file streaming/direct upload, per-account/global DB rate limits, privacy-safe cache eviction and full distributed monitoring are future scale tasks. Cloudflare handles transport compression.
- Download policy is a client UX rule; existing RLS determines data access. A user allowed to view photo bytes can save them; don't advertise DRM. Email ownership is unverified; enable verification before public use.
