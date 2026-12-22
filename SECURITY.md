# GatherLens Security

## Secret boundaries

The APK and repository may contain only the public Supabase URL and publishable/anon key. Service-role keys, database passwords and JWT signing secrets belong only in Supabase/Vault/deployment environment variables.

## Authorization

RLS must verify `auth.uid()` and active `event_members` membership. Storage object paths must start with the event ID and storage policies must require active event membership.

## Invitation tokens

Invitation tokens are cryptographically random, expire, have use limits, are revocable and are stored hashed in `event_invitations`. Raw tokens exist only in the generated QR/deep link and must not be stored in ordinary database fields.

## Revocation

Removing an active member must revoke future direct access. Host/moderator moderation actions require confirmation and audit logging.

## Threat assumptions

- Public API keys are not administrator credentials.
- An authorized host or moderator can read permitted original media.
- Offline media is protected locally where practical but is not end-to-end encrypted.
- Live Supabase, OAuth provider and tenant-specific setup must be confirmed before launch.
