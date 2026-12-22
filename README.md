# GatherLens

GatherLens is a private Android event camera and shared photo album for authorized groups.

This workspace contains the GatherLens MVP implementation, based on the inspected Blink prototype and upgraded to GatherLens branding and package identity.

## Features

- Jetpack Compose Kotlin Android app
- CameraX photo capture and preview
- Room and WorkManager offline upload queue
- AES-GCM encrypted local upload vault
- Supabase Storage upload and Realtime gallery
- QR and custom-deep-link invite joining
- Quality screening, upload retry, thumbnails and gallery
- Supabase SQL migrations and RLS design

## Requirements

- Windows + Android Studio
- JDK 17
- Android SDK 35
- Android device or emulator, API 26+
- Supabase project

## Configure

1. Create a Supabase project.
2. Run `supabase/schema.sql`, then `supabase/migrations/20261222_gatherlens_mvp.sql` in the SQL editor.
3. Copy `.env.example` to `local.properties` values or set build environment variables.
4. Build:

```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat assembleDebug --console=plain
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Security configuration

Only configure `SUPABASE_URL` and `SUPABASE_ANON_KEY` in the app. Never put a service-role key, database password or JWT secret in local.properties, BuildConfig, source, APK or QR data.

The QR/deep link carries only `gatherlens://join?invite=<token>`. Invitation validation must be performed server-side.

## Status

See [STATUS.md](STATUS.md). The baseline demo backend is prototype-style and is not production-ready until live Supabase Auth, member-scoped RLS, storage policies and invitation validation are fully exercised.

## Web Admin (Vercel)

- Source: `web-admin/` (Vite + React + TypeScript)
- Live URL: https://gatherlens-admin.vercel.app
- Only the admin enters `SUPABASE_URL` and `SUPABASE_ANON_KEY`. Generated QR codes encode `gatherlens://join?invite=<token>&url=<supabaseUrl>&anon=<supabaseAnonKey>` so guests only scan the QR.

Updates on 22nd DEC
