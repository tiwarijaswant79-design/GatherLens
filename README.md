# GatherLens

Private event camera for Android and a web dashboard for hosts and guests. Create events, share invite codes, approve members and photos, browse galleries and delete events.

## Current stack
- Cloudflare Workers + same-origin React/Vite website
- Neon PostgreSQL with row-level security and database bcrypt password hashing
- Cloudflare R2 private Object Storage (native Worker binding)
- Optional Redis REST thumbnail cache
- Kotlin/Compose Android app; CameraX, Room, WorkManager, encrypted local upload vault

**Start here:** [DEPLOY.md](DEPLOY.md). Existing Neon setup needs the new R2 cleanup migration (and the reliability migration if it was not already applied). No email verification or custom domain required for this pilot. Both clients use only CLOUDFLARE_BACKEND_URL. No publishable key or runtime backend configuration is required.

- [RELEASE_NOTES.md](RELEASE_NOTES.md): changes and verification status.
- [OPERATIONS.md](OPERATIONS.md): backup, queue, monitoring, integration tests and rollback.
- [tests/](tests/): automated Worker and SQL checks.

Run npm ci, npm ci --prefix web-admin, npm run check to verify source. Run npm run deploy to publish. Rebuild Android from source using the existing GitHub Actions workflow; don't reuse the original stale APK.

Historical Amplify documentation resides in docs/legacy and does not describe the current deployment.

Production website: https://gatherlens.ather-ens--ev.workers.dev/
