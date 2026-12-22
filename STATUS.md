# GatherLens Status

## Complete

- Android Studio project builds a debug APK.
- Jetpack Compose, CameraX, Room, WorkManager, Supabase Storage, Realtime and offline queue baseline.
- GatherLens package and app branding.
- Custom `gatherlens://join` deep-link handling.
- Supabase SQL baseline and GatherLens MVP migration draft.
- Required configuration and architecture/security/testing documentation.
- Debug APK assembled successfully.
- 25/25 unit tests pass.

## Partial

- Supabase Auth: no live account or session integration is configured.
- Invitation validation: server Edge Function implementation is included, but deployment credentials are required.
- RLS and storage: SQL migration is included, but live policy tests require a Supabase project.
- QR rendering/scanning: baseline camera/ZXing/ML Kit flow remains; final invite payload migration is pending live verification.
- AI organizer and people grouping: intentionally not implemented in MVP.

## Blocked

- Live two-device join/upload test.
- Live SQL migration execution and RLS test suite.
- Release-signed APK.
- Production tenant configuration and paid-service approval.

## Mocked or not implemented

- People/face clustering.
- Natural-language assistant.
- Similar-shot AI.
- AI destructive actions.
- Live invitation approval UI.

No feature marked complete is represented as production-certified.
