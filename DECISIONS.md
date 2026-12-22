# GatherLens Decisions

## Baseline

The existing Blink prototype was retained because it already contained robust camera, Room, WorkManager, upload, thumbnail and Supabase baseline implementations. It was rebranded and repackaged as GatherLens rather than replaced.

## Android stack

Kotlin, Jetpack Compose, CameraX, Room, WorkManager and the existing dependency-light Supabase REST client are retained.

## Security

The app uses only publishable backend configuration. Privileged operations must run in Edge Functions or trusted servers.

## Invitation model

The QR/deep link carries only an opaque invitation token. Raw tokens are never committed to ordinary event records.

## MVP scope

People grouping, advanced AI and third-party AI calls are deferred to avoid weakening security and consent controls.
