# GatherLens Decisions

## Backend: Amplify-native instead of Supabase

The working tree replaces the earlier Supabase prototype with an Amplify-native backend contract: Better Auth `/auth`, PostgREST-compatible `/rest`, Postgres migrations owned by this repo, and only the publishable key in clients. Supabase schema/client/Edge Function and related tests were deleted. This avoids maintaining two auth/data stacks in one app.

## Identity and authorization

- Every RPC and RLS policy is anchored to `auth.uid()` from the bearer token; clients do not pass an arbitrary actor id to privileged RPCs.
- Mutations happen only through security-definer RPCs; direct table grants are select-only for authenticated users and revoked from anon.
- Host/co-host checks require active membership; event deletion is stricter: only the original creator (`events.host_user_id = auth.uid()`) can execute a successful delete.

## Approval defaults and state

- New events default `require_member_approval = true` and `require_upload_approval = true` so the approval story is the out-of-box behavior.
- Pending members are not persisted as local events on Android. The join screen polls the idempotent `join_event` RPC; only an `active` response saves the event and opens it.
- A host's reject/remove decision is final against automatic re-requests: `join_event` raises for a removed member. A host who made a mistake can explicitly Re-approve from web admin or the Android approval panel. This avoids a rejected guest re-entering the pending queue on the next poll.
- Pending guest uploads become `AWAITING_APPROVAL` locally and are excluded by the gallery DAO. The shooter's recent shots still show the status.
- Turning an approval rule off auto-releases items currently waiting behind that rule (pending members -> active, pending photos -> confirmed), so disabling approval does not strand queued items forever.
- Hidden/removed photos remain moderated states and are not auto-restored when a rule changes.

## Cloud delete semantics

- `delete_event` deletes only the event row; database foreign keys cascade to members, moments, photos, photo_files (photo bytes), and audit rows. No storage bucket cleanup is needed because photo bytes live in `photo_files`.
- Android host clears local Room rows only after the RPC succeeds. Web admin requires a confirm modal naming the event.
- Other Android clients call `syncEvent`; when the event is no longer returned and no member row remains, local rows are removed. Removed guests are handled separately: they keep a blocked local state with status removed.

## Media storage

Photo bytes (original and thumbnail JPEG) are stored base64-encoded in Postgres `public.photo_files` instead of an external object store. This trades storage efficiency for minimal setup and transactional cascade deletion. It is acceptable for a demo/small events; move to object storage before large events. The 8 MB encoded row check bounds per-file size.

## Polling instead of realtime

The Amplify-native rewrite uses short polling (Android gallery 4 s, approvals 5 s, web admin detail 6 s) rather than a realtime websocket. This reduces integration surface and keeps refresh behavior deterministic; latency is up to a few seconds.

## Web admin auth

The admin console signs in with the same Amplify email/password account flow, keeps the user id in saved config, and resolves the acting member by `user_id`. Destructive cloud delete visibility is strictly gated by creator identity; server SQL remains the authority. Sign-out calls `/auth/sign-out` and clears saved config even if the network call fails.

## Deferred / not implemented

- Automatic retention purge and scheduled event closure.
- Join-token expiry, rotation or hashed storage. Tokens are random 24-hex values on the event row.
- S3/object storage, resumable uploads, realtime subscriptions.
- SQL/RLS integration tests and live device E2E tests in this workspace.
