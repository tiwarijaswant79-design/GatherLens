# GatherLens Architecture

```text
Android app
  CameraX -> PhotoProcessor -> encrypted Room vault -> WorkManager -> UploadEngine
                                      |                           |
                                      v                           v
                                  Room queue                 Supabase Storage
                                                                     |
                                                                     v
                                         PostgREST / RPC / RLS <-> PostgreSQL
                                                                     |
                                                                     v
                                            Supabase Realtime -> gallery
```

## Components

- Compose UI and navigation
- Room local entities and upload jobs
- WorkManager durable background synchronization
- Supabase REST/RPC/Storage/Realtime client
- Android Keystore-backed AES-GCM local vault
- SQL migrations and RLS

## Join flow

1. Host creates an event and invitation.
2. Android renders `gatherlens://join?invite=<token>`.
3. Participant scans or opens the link.
4. Trusted backend validates and hashes the invitation.
5. Supabase Auth identifies the participant.
6. Membership is created or updated.
7. RLS governs event and media access.
