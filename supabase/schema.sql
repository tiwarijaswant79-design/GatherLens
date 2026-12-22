-- =====================================================================
-- Blink — Live Event Camera · Supabase schema (prototype / INNOVART 2027)
-- =====================================================================
-- Run this entire file once in Supabase Dashboard → SQL Editor → New query.
-- It is idempotent: re-running replaces functions/policies and keeps data.
--
-- What it creates:
--   tables      events, members, moments, photos, audit_log
--   RPCs        create_event, join_event, commit_photo, moderate_photo,
--               update_event_policy, sync_pending, expire_events
--   storage     private bucket "event-photos" + upload/read policies
--   realtime    publishes public.photos on supabase_realtime
--
-- SECURITY POSTURE (prototype):
--   * All writes go through SECURITY DEFINER RPCs that validate the actor's
--     membership/role. No direct INSERT/UPDATE/DELETE grants on tables.
--   * Reads are intentionally permissive for the anon/publishable key so two
--     phones with no accounts can see the same live gallery (as designed in
--     the blueprint). Do NOT put sensitive data in this project.
--   * Before any real-world deployment: enable Supabase Auth / anonymous
--     sign-ins, replace the permissive SELECT policies with membership-based
--     ones, and rate-limit uploads. See docs/PRIVACY_AND_HONESTY.md.
-- =====================================================================

-- ------------------------------------------------------------------ tables

create table if not exists public.events (
  id              uuid primary key default gen_random_uuid(),
  name            text        not null,
  host_name       text,
  host_id         uuid,
  join_token      text        not null unique,
  start_at        timestamptz,
  end_at          timestamptz,
  retention_days  int         not null default 90 check (retention_days in (30, 90, 365)),
  download_policy text        not null default 'originals' check (download_policy in ('originals', 'thumbnails', 'none')),
  ai_opt_in       boolean     not null default false,
  status          text        not null default 'active' check (status in ('active', 'closed')),
  created_at      timestamptz not null default now()
);

create table if not exists public.members (
  id            uuid primary key default gen_random_uuid(),
  event_id      uuid        not null references public.events (id) on delete cascade,
  display_name  text        not null default 'Guest',
  role          text        not null default 'guest' check (role in ('host', 'co-host', 'guest', 'viewer')),
  device_id     text        not null default '',
  status        text        not null default 'active' check (status in ('active', 'removed')),
  pending_count int         not null default 0,
  last_seen_at  timestamptz not null default now(),
  joined_at     timestamptz not null default now()
);
create index if not exists members_event_idx on public.members (event_id);
create index if not exists members_event_device_idx on public.members (event_id, device_id);

create table if not exists public.moments (
  id         uuid primary key default gen_random_uuid(),
  event_id   uuid        not null references public.events (id) on delete cascade,
  name       text        not null,
  starts_at  timestamptz,
  ends_at    timestamptz,
  sort_order int         not null default 0,
  created_at timestamptz not null default now()
);
create index if not exists moments_event_idx on public.moments (event_id);

create table if not exists public.photos (
  id           uuid primary key,                 -- generated on the device -> idempotent commit
  event_id     uuid        not null references public.events (id) on delete cascade,
  member_id    uuid        not null references public.members (id) on delete cascade,
  storage_path text        not null,
  thumb_path   text        not null,
  bytes        bigint      not null default 0,
  width        int         not null default 0,
  height       int         not null default 0,
  sha256       text        not null default '',
  phash        text,
  captured_at  timestamptz not null default now(),
  uploaded_at  timestamptz,
  status       text        not null default 'confirmed' check (status in ('confirmed', 'hidden', 'removed')),
  moment_id    uuid references public.moments (id) on delete set null,
  tags         text[]      not null default '{}'::text[]
);
create index if not exists photos_event_captured_idx on public.photos (event_id, captured_at desc);
create index if not exists photos_event_status_idx on public.photos (event_id, status);
create index if not exists photos_event_sha_idx on public.photos (event_id, sha256);

create table if not exists public.audit_log (
  id        bigserial primary key,
  event_id  uuid        not null references public.events (id) on delete cascade,
  actor_id  uuid,
  action    text        not null,
  target_id text,
  at        timestamptz not null default now()
);
create index if not exists audit_log_event_at_idx on public.audit_log (event_id, at desc);

-- Keep events.host_id consistent when the host member is removed.
alter table public.events drop constraint if exists events_host_id_fkey;
alter table public.events
  add constraint events_host_id_fkey foreign key (host_id) references public.members (id) on delete set null;

-- ------------------------------------------------------------------ RPCs

-- create_event: host creates the event, becomes the host member, adds moments.
create or replace function public.create_event(
  p_name            text,
  p_host_name       text,
  p_device_id       text,
  p_start_at        timestamptz,
  p_end_at          timestamptz default null,
  p_retention_days  int         default 90,
  p_download_policy text        default 'originals',
  p_ai_opt_in       boolean     default false,
  p_moments         text[]      default '{}'
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_event       events%rowtype;
  v_member      members%rowtype;
  v_moment      moments%rowtype;
  v_token       text;
  v_name        text := btrim(coalesce(p_name, ''));
  v_host        text := btrim(coalesce(p_host_name, ''));
  v_moments     jsonb := '[]'::jsonb;
  v_moment_name text;
  v_sort        int := 0;
begin
  if length(v_name) < 1 then
    raise exception 'Event name is required.' using errcode = '22023';
  end if;
  v_name := left(v_name, 80);
  if length(v_host) < 1 then
    v_host := 'Host';
  end if;
  v_host := left(v_host, 60);
  if p_retention_days is null or p_retention_days not in (30, 90, 365) then
    raise exception 'Retention must be 30, 90 or 365 days.' using errcode = '22023';
  end if;
  if p_download_policy is null or p_download_policy not in ('originals', 'thumbnails', 'none') then
    raise exception 'Invalid download policy.' using errcode = '22023';
  end if;
  if p_start_at is null then
    p_start_at := now();
  end if;
  if p_end_at is not null and p_end_at <= p_start_at then
    raise exception 'Event end must be after start.' using errcode = '22023';
  end if;

  -- 24-char lowercase hex invite token (unguessable enough for a prototype).
  v_token := lower(left(
    replace(gen_random_uuid()::text, '-', '') || replace(gen_random_uuid()::text, '-', ''),
    24));

  insert into events (name, host_name, join_token, start_at, end_at, retention_days, download_policy, ai_opt_in, status)
  values (v_name, v_host, v_token, p_start_at, p_end_at, p_retention_days, p_download_policy, coalesce(p_ai_opt_in, false), 'active')
  returning * into v_event;

  insert into members (event_id, display_name, role, device_id, status)
  values (v_event.id, v_host, 'host', coalesce(p_device_id, ''), 'active')
  returning * into v_member;

  update events set host_id = v_member.id where id = v_event.id;
  v_event.host_id := v_member.id;

  if p_moments is not null then
    foreach v_moment_name in array p_moments loop
      v_moment_name := left(btrim(coalesce(v_moment_name, '')), 60);
      continue when v_moment_name = '';
      v_sort := v_sort + 1;
      insert into moments (event_id, name, sort_order)
      values (v_event.id, v_moment_name, v_sort)
      returning * into v_moment;
      v_moments := v_moments || to_jsonb(v_moment);
    end loop;
  end if;

  insert into audit_log (event_id, actor_id, action, target_id)
  values (v_event.id, v_member.id, 'create_event', v_event.id::text);

  return jsonb_build_object(
    'event', to_jsonb(v_event),
    'join_token', v_token,
    'member', to_jsonb(v_member),
    'moments', v_moments
  );
end;
$$;

-- join_event: guest joins with only the invite token and a display name.
-- Re-joining from the same device reuses the member row (no duplicates).
create or replace function public.join_event(
  p_token        text,
  p_display_name text,
  p_device_id    text
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_event   events%rowtype;
  v_member  members%rowtype;
  v_name    text := btrim(coalesce(p_display_name, ''));
  v_device  text := coalesce(p_device_id, '');
  v_moments jsonb;
  v_host    text;
begin
  if p_token is null or length(btrim(p_token)) < 6 then
    raise exception 'Invalid invite token.' using errcode = '22023';
  end if;

  select * into v_event from events where join_token = lower(btrim(p_token)) limit 1;
  if not found then
    raise exception 'No event matches that invite token.' using errcode = 'P0002';
  end if;
  if v_event.status <> 'active' then
    raise exception 'This event is closed.' using errcode = '22023';
  end if;

  if length(v_name) < 1 then
    v_name := 'Guest';
  end if;
  v_name := left(v_name, 60);

  if v_device <> '' then
    select * into v_member
    from members
    where event_id = v_event.id and device_id = v_device
    order by joined_at asc
    limit 1;
  end if;

  if v_member.id is null then
    insert into members (event_id, display_name, role, device_id, status)
    values (v_event.id, v_name, 'guest', v_device, 'active')
    returning * into v_member;

    insert into audit_log (event_id, actor_id, action, target_id)
    values (v_event.id, v_member.id, 'join_event', v_member.id::text);
  else
    update members
    set display_name = v_name,
        status = 'active',
        last_seen_at = now()
    where id = v_member.id
    returning * into v_member;
  end if;

  select coalesce(jsonb_agg(to_jsonb(m) order by m.sort_order, m.name), '[]'::jsonb)
  into v_moments
  from moments m
  where m.event_id = v_event.id;

  select display_name into v_host from members where id = v_event.host_id;

  return jsonb_build_object(
    'event', to_jsonb(v_event),
    'member', to_jsonb(v_member),
    'moments', v_moments,
    'host_name', coalesce(v_host, v_event.host_name)
  );
end;
$$;

-- commit_photo: idempotent metadata commit after both objects were uploaded.
-- A retry with the same device-generated photo id returns the existing row and
-- never creates a duplicate gallery entry.
create or replace function public.commit_photo(
  p_photo_id    uuid,
  p_event_id    uuid,
  p_member_id   uuid,
  p_storage_path text,
  p_thumb_path  text,
  p_bytes       bigint,
  p_width       int,
  p_height      int,
  p_sha256      text,
  p_phash       text,
  p_captured_at timestamptz,
  p_moment_id   uuid default null
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_event    events%rowtype;
  v_member   members%rowtype;
  v_photo    photos%rowtype;
  v_existing photos%rowtype;
  v_moment   uuid := p_moment_id;
begin
  if p_photo_id is null then
    raise exception 'Missing photo id.' using errcode = '22023';
  end if;

  select * into v_event from events where id = p_event_id;
  if not found then
    raise exception 'Event not found.' using errcode = 'P0002';
  end if;
  if v_event.status <> 'active' then
    raise exception 'This event is closed. Uploads are paused.' using errcode = '22023';
  end if;

  select * into v_member from members where id = p_member_id and event_id = p_event_id;
  if not found or v_member.status <> 'active' then
    raise exception 'You are not an active member of this event.' using errcode = '42501';
  end if;

  if coalesce(btrim(p_storage_path), '') = '' or coalesce(btrim(p_thumb_path), '') = '' then
    raise exception 'Missing storage paths.' using errcode = '22023';
  end if;
  if coalesce(p_bytes, 0) <= 0 then
    raise exception 'Invalid byte size.' using errcode = '22023';
  end if;
  if length(coalesce(p_sha256, '')) < 16 then
    raise exception 'Missing content hash.' using errcode = '22023';
  end if;

  if v_moment is not null and not exists (
    select 1 from moments where id = v_moment and event_id = p_event_id
  ) then
    v_moment := null;
  end if;

  insert into photos (
    id, event_id, member_id, storage_path, thumb_path, bytes, width, height,
    sha256, phash, captured_at, uploaded_at, status, moment_id, tags
  ) values (
    p_photo_id, p_event_id, p_member_id, p_storage_path, p_thumb_path,
    p_bytes, greatest(coalesce(p_width, 0), 0), greatest(coalesce(p_height, 0), 0),
    p_sha256, nullif(p_phash, ''), coalesce(p_captured_at, now()), now(),
    'confirmed', v_moment, '{}'::text[]
  )
  on conflict (id) do nothing
  returning * into v_photo;

  if v_photo.id is null then
    select * into v_existing from photos where id = p_photo_id;
    if not found then
      raise exception 'Photo commit failed.' using errcode = 'P0001';
    end if;
    if v_existing.event_id <> p_event_id then
      raise exception 'Photo id collision with another event.' using errcode = '22023';
    end if;
    return to_jsonb(v_existing);
  end if;

  insert into audit_log (event_id, actor_id, action, target_id)
  values (p_event_id, p_member_id, 'commit_photo', p_photo_id::text);

  return to_jsonb(v_photo);
end;
$$;

-- moderate_photo: host/co-host can keep (restore), hide or remove any photo.
-- A guest may remove (report) only their own photo. Review is always human.
create or replace function public.moderate_photo(
  p_actor_id uuid,
  p_photo_id uuid,
  p_action   text
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor  members%rowtype;
  v_photo  photos%rowtype;
  v_action text := lower(btrim(coalesce(p_action, '')));
  v_status text;
begin
  select * into v_photo from photos where id = p_photo_id;
  if not found then
    raise exception 'Photo not found.' using errcode = 'P0002';
  end if;

  select * into v_actor from members where id = p_actor_id and event_id = v_photo.event_id;
  if not found or v_actor.status <> 'active' then
    raise exception 'Not allowed to moderate this photo.' using errcode = '42501';
  end if;

  v_status := case v_action
    when 'hide'    then 'hidden'
    when 'remove'  then 'removed'
    when 'restore' then 'confirmed'
    when 'keep'    then 'confirmed'
    when 'confirm' then 'confirmed'
    else null
  end;
  if v_status is null then
    raise exception 'Unknown moderation action.' using errcode = '22023';
  end if;

  if v_actor.role not in ('host', 'co-host') then
    if not (v_actor.id = v_photo.member_id and v_action = 'remove') then
      raise exception 'Only the host or a co-host can moderate photos.' using errcode = '42501';
    end if;
  end if;

  update photos set status = v_status where id = p_photo_id returning * into v_photo;

  insert into audit_log (event_id, actor_id, action, target_id)
  values (v_photo.event_id, v_actor.id, 'moderate_photo', p_photo_id::text);

  return to_jsonb(v_photo);
end;
$$;

-- update_event_policy: host/co-host changes retention, guest download policy
-- and the opt-in AI grouping flag. Retention is applied by the app's simulated
-- expiry (this prototype does not schedule a server-side purge job).
create or replace function public.update_event_policy(
  p_actor_id        uuid,
  p_event_id        uuid,
  p_retention_days  int,
  p_download_policy text,
  p_ai_opt_in       boolean
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_actor members%rowtype;
  v_event events%rowtype;
begin
  select * into v_event from events where id = p_event_id;
  if not found then
    raise exception 'Event not found.' using errcode = 'P0002';
  end if;

  select * into v_actor from members where id = p_actor_id and event_id = p_event_id;
  if not found or v_actor.status <> 'active' then
    raise exception 'Not allowed to change this event.' using errcode = '42501';
  end if;
  if v_actor.role not in ('host', 'co-host') then
    raise exception 'Only the host or a co-host can change event policy.' using errcode = '42501';
  end if;

  if p_retention_days is null or p_retention_days not in (30, 90, 365) then
    raise exception 'Retention must be 30, 90 or 365 days.' using errcode = '22023';
  end if;
  if p_download_policy is null or p_download_policy not in ('originals', 'thumbnails', 'none') then
    raise exception 'Invalid download policy.' using errcode = '22023';
  end if;

  update events
  set retention_days = p_retention_days,
      download_policy = p_download_policy,
      ai_opt_in = coalesce(p_ai_opt_in, false)
  where id = p_event_id
  returning * into v_event;

  insert into audit_log (event_id, actor_id, action, target_id)
  values (p_event_id, v_actor.id, 'update_event_policy', p_event_id::text);

  return to_jsonb(v_event);
end;
$$;

-- sync_pending: guest app reports how many of its shots are still queued
-- locally so the host dashboard can show "pending uploads" per guest.
create or replace function public.sync_pending(
  p_member_id uuid,
  p_pending   int
) returns void
language sql
security definer
set search_path = public
as $$
  update members
  set pending_count = greatest(0, coalesce(p_pending, 0)),
      last_seen_at = now()
  where id = p_member_id;
$$;

-- expire_events (optional helper, not called by the app):
-- closes active events whose scheduled end_at has passed. You can schedule it
-- with pg_cron if you want server-side expiry; the prototype simulates expiry
-- on-device in the admin dashboard instead.
create or replace function public.expire_events()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
  v_count int;
begin
  update events
  set status = 'closed'
  where status = 'active' and end_at is not null and end_at < now();
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

-- ------------------------------------------------------------------ RLS
-- Tables are read-only for the anon/publishable key. Every mutation goes
-- through the SECURITY DEFINER RPCs above.

alter table public.events    enable row level security;
alter table public.members   enable row level security;
alter table public.moments   enable row level security;
alter table public.photos    enable row level security;
alter table public.audit_log enable row level security;

drop policy if exists "blink prototype read events"    on public.events;
drop policy if exists "blink prototype read members"   on public.members;
drop policy if exists "blink prototype read moments"   on public.moments;
drop policy if exists "blink prototype read photos"    on public.photos;
drop policy if exists "blink prototype read audit_log" on public.audit_log;

create policy "blink prototype read events"
  on public.events for select to anon, authenticated using (true);
create policy "blink prototype read members"
  on public.members for select to anon, authenticated using (true);
create policy "blink prototype read moments"
  on public.moments for select to anon, authenticated using (true);
create policy "blink prototype read photos"
  on public.photos for select to anon, authenticated using (true);
create policy "blink prototype read audit_log"
  on public.audit_log for select to anon, authenticated using (true);

-- ------------------------------------------------------------------ grants

grant usage on schema public to anon, authenticated;
grant select on public.events, public.members, public.moments, public.photos, public.audit_log
  to anon, authenticated;
revoke insert, update, delete on public.events, public.members, public.moments, public.photos, public.audit_log
  from anon, authenticated;

revoke all on function public.create_event(text, text, text, timestamptz, timestamptz, int, text, boolean, text[]) from public;
revoke all on function public.join_event(text, text, text) from public;
revoke all on function public.commit_photo(uuid, uuid, uuid, text, text, bigint, int, int, text, text, timestamptz, uuid) from public;
revoke all on function public.moderate_photo(uuid, uuid, text) from public;
revoke all on function public.update_event_policy(uuid, uuid, int, text, boolean) from public;
revoke all on function public.sync_pending(uuid, int) from public;
revoke all on function public.expire_events() from public;

grant execute on function public.create_event(text, text, text, timestamptz, timestamptz, int, text, boolean, text[]) to anon, authenticated;
grant execute on function public.join_event(text, text, text) to anon, authenticated;
grant execute on function public.commit_photo(uuid, uuid, uuid, text, text, bigint, int, int, text, text, timestamptz, uuid) to anon, authenticated;
grant execute on function public.moderate_photo(uuid, uuid, text) to anon, authenticated;
grant execute on function public.update_event_policy(uuid, uuid, int, text, boolean) to anon, authenticated;
grant execute on function public.sync_pending(uuid, int) to anon, authenticated;
grant execute on function public.expire_events() to anon, authenticated;

-- ------------------------------------------------------------------ storage

insert into storage.buckets (id, name, public)
values ('event-photos', 'event-photos', false)
on conflict (id) do nothing;

drop policy if exists "blink event-photos upload" on storage.objects;
drop policy if exists "blink event-photos read"   on storage.objects;

-- Needed so the app can request a short-lived signed upload URL.
-- The actual PUT uses the signed token, not the anon key alone.
create policy "blink event-photos upload"
  on storage.objects for insert to anon, authenticated
  with check (bucket_id = 'event-photos');

-- Needed so the app can request short-lived signed download URLs.
create policy "blink event-photos read"
  on storage.objects for select to anon, authenticated
  using (bucket_id = 'event-photos');

-- No update/delete policies: objects are never overwritten (x-upsert: false)
-- or deleted from the client.

-- ------------------------------------------------------------------ realtime

alter table public.photos replica identity full;

do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime')
     and not exists (
       select 1 from pg_publication_tables
       where pubname = 'supabase_realtime'
         and schemaname = 'public'
         and tablename = 'photos'
     ) then
    begin
      alter publication supabase_realtime add table public.photos;
    exception when others then
      -- Do not abort the whole script if publication ownership differs.
      -- Enable "public.photos" manually in Database -> Publications instead;
      -- the app still works through its 4-second polling fallback.
      raise notice 'Blink: could not add public.photos to supabase_realtime (%). Enable it in Database -> Publications. Realtime will fall back to 4s polling.', sqlerrm;
    end;
  end if;
end $$;

-- Ask PostgREST to pick up the new tables / RPC signatures immediately.
notify pgrst, 'reload schema';

-- =====================================================================
-- Done. Copy your Project URL and anon/publishable key from
-- Project Settings → API into Blink → Settings → Supabase backend.
-- =====================================================================
