# Publishing to GitHub

The repository is already clean of build artifacts, IDE files and local secrets (see `.gitignore`). A ready-to-upload archive `Blink_GitHub_Repository.zip` is generated next to the project folder on the Desktop and also contains a `.gitignore` excluding `local.properties`, `build/`, `.gradle/` and IDE folders.

## Option A — Push with Git (recommended)

Requires [Git for Windows](https://git-scm.com/download/win) (or Git on macOS/Linux) and the [GitHub CLI](https://cli.github.com/) (`gh`) authenticated once with `gh auth login`.

```powershell
# 1. Unzip Blink_GitHub_Repository.zip to a working folder, e.g. Desktop\BlinkCamera-git
cd C:\Users\<you>\Desktop\BlinkCamera-git

# 2. Initialize the repository (only if the folder has no .git yet)
git init
git branch -M main
git add .
git status                      # confirm no build/, .gradle/, local.properties or secrets
git commit -m "Blink: live event camera prototype (INNOVART 2027)"

# 3. Create the GitHub repo and push (pick public or private)
gh repo create blink-event-camera --public --source=. --remote=origin --push
```

If you prefer the GitHub website instead of `gh`:
1. Create an empty repository at https://github.com/new (no README, no .gitignore, no license).
2. Then:
   ```powershell
   git remote add origin https://github.com/<your-username>/blink-event-camera.git
   git push -u origin main
   ```

## Option B — Upload through the GitHub website

1. Unzip `Blink_GitHub_Repository.zip`.
2. Create an empty repo at https://github.com/new.
3. On the empty repo page click **uploading an existing file**.
4. Drag the **contents** of the unzipped folder (not the folder itself). GitHub's web uploader handles the whole tree including `app/`, `gradle/`, `docs/`, `supabase/`.
   - Upload limit is 100 files per drag-and-drop and 25 MB per file on the web UI. The repository has ~70 files and no file above 25 MB (the built APK under `app/build` is excluded; `gradle-wrapper.jar` is ~44 KB).
   - If the drag-and-drop drops nested folders, use **GitHub Desktop** instead: File → Add local repository → select the unzipped folder → Publish repository.
5. Commit message: `Blink: live event camera prototype (INNOVART 2027)`.

## Repository contents checklist

Included:
- Android project (`app/`, `gradle/`, `gradlew`, `gradlew.bat`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`)
- `app/src/main/...` Kotlin sources, resources, `AndroidManifest.xml`
- `supabase/schema.sql`
- `docs/` (SETUP, ARCHITECTURE, PRIVACY_AND_HONESTY, DEMO_SCRIPT, GITHUB_UPLOAD)
- `README.md`, `.gitignore`, `app/proguard-rules.pro`

Excluded automatically by `.gitignore`:
- `local.properties` (contains your SDK path; add it after cloning, or let Android Studio create it)
- `app/build/`, `build/`, `.gradle/`, `.idea/`, `*.iml`, `.kotlin/`, `captures/`
- keystores (`*.jks`, `*.keystore`)
- Any `SUPABASE_ANON_KEY` you placed in `local.properties` / env. **Never commit the Supabase `service_role` / secret key.**

Before pushing, verify with:
```powershell
git status --short
git grep -n -i "service_role\|secret"   # should only appear in docs as warnings
```

## Suggested repository settings

- **Description:** `Live event camera — guests shoot, thumbnail-first direct-to-cloud upload, live gallery with realtime + polling fallback, encrypted offline queue. Kotlin + Compose + CameraX + Supabase.`
- **Topics:** `android`, `kotlin`, `jetpack-compose`, `camerax`, `supabase`, `realtime`, `event-photography`, `offline-first`, `hackathon`, `innovart2027`
- **About → Website:** optional demo video link.
- Add a `LICENSE` file if you plan to open-source it (e.g. MIT or Apache-2.0) — not included by default so you can choose.
- Add screenshots or a short GIF to `docs/screenshots/` after recording the demo (optional). Referencing them from `README.md` makes the repo much more compelling.
- Recommended first release: tag `v0.1.0` and attach `app-debug.apk` to the GitHub Release (not committed to git). Debug APKs are signed with the debug key — fine for demo sharing, not Play Store.

## Sharing the APK separately

The debug build used for demos is produced at `app/build/outputs/apk/debug/app-debug.apk`. Attach it to a GitHub Release or share the file directly; testers must enable "Install unknown apps" for their file manager. Release builds need your own signing keystore (`keystore.properties`, never committed).
