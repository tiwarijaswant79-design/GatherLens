# GatherLens Decisions

## Backend: Amplify-native instead of Supabase

The working tree replaces the earlier Supabase prototype with an Amplify-native backend contract: Better Auth `/auth`, PostgREST-compatible `/rest`, Postgres migrations owned by this repo, and only the publishable key in clients. Supabase schema/client/Edge Function and related tests were deleted. This avoids maintaining two auth/data stacks in one app.

### Cloudflare check (2026-12-24)

The requested Cloudflare reconciliation found:
- `wrangler.toml` added in commit `7302ed5`: a **Cloudflare Pages deployment config only** — it configures `npm run build --prefix web-admin` and sets `AMPLIFY_BACKEND_URL` / `AMPLIFY_BACKEND_PUBLISHABLE_KEY` as Pages environment variables. It does NOT provide a Cloudflare Workers/D1/R2 backend.
- No Cloudflare Worker, D1 database, R2 bucket, or `/auth` + `/rest` replacement exists in this repo, `origin/main`, other local GatherLens checkouts, or the signed-in Cloudflare account.
- The backend remains the **Amplify-native** `/auth` + `/rest` PostgREST-compatible Postgres contract.

Do not invent or claim a Cloudflare adapter until the actual Worker/API contract is available. The account-role changes are implemented against the Amplify contract.

## Account roles and self-service registration

- Global account role is stored in `public.profiles.account_type` (`host` or `guest`), separate from an event-scoped `members.role`.
- `host` / admin accounts register on the website and can create events. `guest` / customer accounts can register on the website or in Android, join events, shoot in Android and view galleries.
- Android sign-up always calls `register_account('guest')`; hosting registration is website-only. An app sign-up only activates the local session after the role RPC succeeds.
- Host registration is self-service and not admin-approved in this MVP. The role is an experience/product boundary, not a security boundary against a user deliberately calling `register_account('host')`. Server authorization for event management still comes from active event membership (`is_host`), and event deletion from creator identity.
- Accounts with no profile row keep host capabilities so existing hosts survive the migration. Only a missing `profiles` relation or an empty result triggers this legacy fallback; transient/network/server failures are shown as errors. If a role row exists but is malformed, it is treated as guest, never host.
- `create_event` checks the caller's profile and rejects explicit `guest` accounts in SQL. Hiding the button in Android/website is only UX; the RPC is the authority.
- Website guests are read-only: no create, approval, moderation, policy, audit, QR or delete controls. Pending guests see a waiting card; removed guests see an access-removed card. RLS still enforces actual data access.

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

## Website auth and role-aware console

The website registers/signs in with the same Amplify email/password accounts. Sign-up chooses Host/Admin or Guest/Customer and calls `register_account`; sign-in reads the role from `profiles`. Saved config keeps user id (auth response, or JWT `sub` as a UI fallback), role and display name so reloads keep the correct experience. Host/Admin accounts get the management console for events they own/host or co-host. Guest/Customer accounts and host accounts viewing someone else's event get a read-only gallery and can join by invite code. Destructive cloud delete visibility is strictly gated by creator identity; server SQL remains the authority. Sign-out calls `/auth/sign-out` and clears saved config even if the network call fails.

## Deferred / not implemented

- Automatic retention purge and scheduled event closure.
- Join-token expiry, rotation or hashed storage. Tokens are random 24-hex values on the event row.
- S3/object storage, resumable uploads, realtime subscriptions.
- SQL/RLS integration tests and live device E2E tests in this workspace.
