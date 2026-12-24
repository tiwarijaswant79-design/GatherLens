# Publishing GatherLens to GitHub

The repository lives at `https://github.com/tiwarijaswant79-design/GatherLens` on branch `main`.

## What is in the repo

- Android project: `app/`, `gradle/`, `gradlew`, `gradlew.bat`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`
- Amplify-native backend contract: `migrations/20261224000000_gatherlens_init.sql`, `migrations/20261224000001_approvals_followup.sql`
- Hosting config: `amplify.jsonc` (builds `web-admin/` -> `web-admin/dist`, SPA fallback `/index.html`)
- Web admin: `web-admin/` (React + Vite + TypeScript + Tailwind)
- Android automation: `.github/workflows/build-apk.yml`
- Docs: `README.md`, `AMPLIFY_SETUP.md`, `STATUS.md`, `ARCHITECTURE.md`, `SECURITY.md`, `DECISIONS.md`, `TESTING.md`, `docs/`
- Demo APK copy: `releases/GatherLens-debug.apk` (debug-signed, not for Play Store)

The old Supabase client, schema, Edge Function and Supabase-specific tests were removed; `DELETE_THESE.txt` lists the legacy paths that should not exist in the migrated tree. Supabase data is not migrated automatically.

## Excluded by `.gitignore`

- `local.properties` (SDK path and optional public backend build defaults; never commit secrets)
- `app/build/`, `build/`, `.gradle/`, `.kotlin/`, `.idea/`, `*.iml`, `captures/`
- `web-admin/node_modules/`, `web-admin/dist/`, `web-admin/.vercel/`
- keystores (`*.jks`, `*.keystore`)
- `*.local`

**Never commit:** database passwords, AWS access keys/secret keys, auth signing secrets, service-role keys or execution-role credentials. Only `AMPLIFY_BACKEND_URL` and `AMPLIFY_BACKEND_PUBLISHABLE_KEY` (public client configuration) are embedded in builds or stored as GitHub Actions variables.

## Push a change

```powershell
cd C:\Users\JaswantTiwari\GatherLens_Dev
git status --short
git add -A
git commit -m "feat: Amplify-native backend, host approvals, moderation and cloud event delete"
git push origin main
```

Verify before pushing that `git status` does not include `local.properties`, build output folders, secrets or keystores.

## GitHub Actions: APK build

`.github/workflows/build-apk.yml` runs on push and manual dispatch:

1. Checkout, JDK 17 setup, Android SDK setup.
2. `./gradlew testDebugUnitTest assembleDebug`.
3. Uploads `app/build/outputs/apk/debug/app-debug.apk` as artifact `GatherLens-debug-apk`.

Add repository **Settings -> Secrets and variables -> Actions -> Variables**:

| Variable | Where to get it |
|---|---|
| `AMPLIFY_BACKEND_URL` | Amplify deployment output (`aws amplifygen3 deployment get --env production --output json`) or backend console |
| `AMPLIFY_BACKEND_PUBLISHABLE_KEY` | Same deployment output |

A Git push alone does not create an Amplify backend or add one to the app; deploy separately as described in [`../AMPLIFY_SETUP.md`](../AMPLIFY_SETUP.md).

## Amplify Hosting

The root `amplify.jsonc` configures static hosting for the web admin:

- install: `cd web-admin && npm ci`
- build: `cd web-admin && npm run build`
- output: `web-admin/dist`
- fallback: `/index.html`

Confirm the Amplify app name in `amplify.jsonc` (`"name": "gatherlens"`) matches your Amplify app. The previously reported production deployment `o23bu8h5z3` failed; build logs were not accessible from this workspace, so check the Amplify console for the exact failure and redeploy.

## Sharing the APK separately

Attach `app/build/outputs/apk/debug/app-debug.apk` (or `releases/GatherLens-debug.apk`) to a GitHub Release or share directly. Testers must allow "Install unknown apps" for their file manager. Release builds need your own signing keystore configured locally and never committed.

## Suggested repository metadata

- **Description:** `GatherLens: private event camera with host approval queues, moderation, encrypted offline uploads and permanent cloud event delete. Kotlin/Compose + React admin + AWS Amplify-native backend.`
- **Topics:** `android`, `kotlin`, `jetpack-compose`, `camerax`, `amplify`, `postgres`, `rls`, `event-photography`, `offline-first`
- Add a `LICENSE` if you plan to open-source.
