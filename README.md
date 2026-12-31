# GatherLens

Private event camera for Android and a web dashboard for hosts and guests. Create events, share invite codes, approve members and photos, browse galleries and delete events.

## Try the prototype

1. Open the [host dashboard](https://gatherlens.ather-ens--ev.workers.dev/) and create a disposable test event.
2. Build or download an Android APK from the [Build APK workflow](https://github.com/tiwarijaswant79-design/GatherLens/actions/workflows/build-apk.yml). Use a build from the current source when testing recent fixes (GitHub may require sign-in to download workflow artifacts).
3. Join the event with a guest account using its invite QR code, then take a staged test photo.
4. In the dashboard, approve the guest and photo as needed, then check that the photo is visible in the gallery. Repeat with a second viewpoint to demonstrate the collaborative album.
5. Check offline recovery by capturing a test photo without connectivity, reconnecting and retrying pending uploads.

Use test accounts and non-sensitive photos. This pilot does not verify email ownership. A successful build or health check is not a substitute for completing the camera-to-gallery workflow.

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
