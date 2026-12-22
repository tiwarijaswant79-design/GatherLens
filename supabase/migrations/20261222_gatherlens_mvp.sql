-- GatherLens MVP authorization migration
-- Run after supabase/schema.sql.
-- This migration is designed for Supabase Auth and auth.uid().

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text,
  account_status text not null default 'active' check (account_status in ('active','disabled')),
  created_at timestamptz not null default now()
);

alter table public.events add column if not exists timezone text not null default 'UTC';
alter table public.events add column if not exists face_grouping_enabled boolean not null default false;
alter table public.events add column if not exists settings_json jsonb not null default '{}'::jsonb;

alter table public.members add column if not exists user_id uuid references auth.users(id) on delete set null;
alter table public.members add column if not exists permissions jsonb not null default '{}'::jsonb;

create table if not exists public.event_invitations (
  id uuid primary key default gen_random_uuid(),
  event_id uuid not null references public.events(id) on delete cascade,
  token_hash text not null unique,
  created_by uuid not null references auth.users(id),
  intended_role text not null default 'guest' check (intended_role in ('guest','moderator','host')),
  expires_at timestamptz not null,
  max_uses int check (max_uses is null or max_uses > 0),
  use_count int not null default 0,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.albums (
  id uuid primary key default gen_random_uuid(),
  event_id uuid not null references public.events(id) on delete cascade,
  title text not null,
  album_type text not null,
  date_range_or_day_label text,
  created_by uuid references auth.users(id),
  visibility text not null default 'members',
  created_at timestamptz not null default now()
);

create table if not exists public.album_media (
  album_id uuid not null references public.albums(id) on delete cascade,
  media_id uuid not null references public.photos(id) on delete cascade,
  sort_order int not null default 0,
  association_source text not null default 'manual',
  primary key (album_id, media_id)
);

alter table public.photos add column if not exists quality_status text not null default 'good';
alter table public.photos add column if not exists quality_reasons jsonb not null default '[]'::jsonb;
alter table public.photos add column if not exists processing_status text not null default 'confirmed';
alter table public.photos add column if not exists moderation_status text not null default 'visible';

alter table public.audit_log add column if not exists safe_metadata jsonb not null default '{}'::jsonb;

create index if not exists event_invitations_event_idx on public.event_invitations(event_id);
create index if not exists members_event_user_idx on public.members(event_id, user_id);
create index if not exists albums_event_idx on public.albums(event_id);

alter table public.events enable row level security;
alter table public.members enable row level security;
alter table public.moments enable row level security;
alter table public.photos enable row level security;
alter table public.albums enable row level security;
alter table public.album_media enable row level security;
alter table public.audit_log enable row level security;
alter table public.profiles enable row level security;
alter table public.event_invitations enable row level security;

create or replace function public.is_event_member(p_event_id uuid)
returns boolean language sql stable security definer set search_path = public
as $$ select exists (
  select 1 from public.members
  where event_id = p_event_id
    and (user_id = auth.uid() or id::text = coalesce(current_setting('request.headers', true)::json->>'x-device-id',''))
    and status = 'active'
) $$;

create or replace function public.is_event_host(p_event_id uuid)
returns boolean language sql stable security definer set search_path = public
as $$ select exists (
  select 1 from public.members
  where event_id = p_event_id
    and user_id = auth.uid()
    and role = 'host'
    and status = 'active'
) $$;

drop policy if exists "events member read" on public.events;
create policy "events member read" on public.events for select
using (public.is_event_member(id));

drop policy if exists "events host insert" on public.events;
create policy "events host insert" on public.events for insert
with check (auth.uid() is not null);

drop policy if exists "members member read" on public.members;
create policy "members member read" on public.members for select
using (public.is_event_member(event_id));

drop policy if exists "moments member read" on public.moments;
create policy "moments member read" on public.moments for select
using (public.is_event_member(event_id));

drop policy if exists "photos member read" on public.photos;
create policy "photos member read" on public.photos for select
using (
  public.is_event_member(event_id)
  and status in ('confirmed','hidden') 
  and not (status = 'hidden' and not public.is_event_host(event_id))
);

drop policy if exists "photos member insert" on public.photos;
create policy "photos member insert" on public.photos for insert
with check (
  public.is_event_member(event_id)
  and exists (
    select 1 from public.events
    where id = event_id and status = 'active'
  )
);

drop policy if exists "albums member read" on public.albums;
create policy "albums member read" on public.albums for select
using (public.is_event_member(event_id));

drop policy if exists "album media member read" on public.album_media;
create policy "album media member read" on public.album_media for select
using (
  exists (
    select 1 from public.albums a
    where a.id = album_id and public.is_event_member(a.event_id)
  )
);

drop policy if exists "audit host read" on public.audit_log;
create policy "audit host read" on public.audit_log for select
using (public.is_event_host(event_id));

drop policy if exists "profiles self read" on public.profiles;
create policy "profiles self read" on public.profiles for select
using (id = auth.uid());

drop policy if exists "profiles self write" on public.profiles;
create policy "profiles self write" on public.profiles for insert
with check (id = auth.uid());

drop policy if exists "profiles self update" on public.profiles;
create policy "profiles self update" on public.profiles for update
using (id = auth.uid()) with check (id = auth.uid());

drop policy if exists "invitations host read" on public.event_invitations;
create policy "invitations host read" on public.event_invitations for select
using (public.is_event_host(event_id));

insert into storage.buckets (id, name, public)
values ('gatherlens-event-media', 'gatherlens-event-media', false)
on conflict (id) do update set public = false;

drop policy if exists "gatherlens media read" on storage.objects;
create policy "gatherlens media read" on storage.objects for select
using (
  bucket_id = 'gatherlens-event-media'
  and public.is_event_member((storage.foldername(name))[1]::uuid)
);

drop policy if exists "gatherlens media upload" on storage.objects;
create policy "gatherlens media upload" on storage.objects for insert
with check (
  bucket_id = 'gatherlens-event-media'
  and public.is_event_member((storage.foldername(name))[1]::uuid)
);

create or replace function public.join_event_by_invitation(
  p_token_hash text,
  p_display_name text default null
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  v_invitation public.event_invitations%rowtype;
  v_event public.events%rowtype;
  v_member public.members%rowtype;
  v_name text := btrim(coalesce(p_display_name, ''));
begin
  if auth.uid() is null then
    raise exception 'Authentication required' using errcode = '42501';
  end if;

  select * into v_invitation
  from public.event_invitations
  where token_hash = p_token_hash
  for update;

  if not found then
    raise exception 'Invitation is invalid' using errcode = 'P0002';
  end if;
  if v_invitation.revoked_at is not null then
    raise exception 'Invitation was revoked';
  end if;
  if v_invitation.expires_at <= now() then
    raise exception 'Invitation has expired';
  end if;
  if v_invitation.max_uses is not null
     and v_invitation.use_count >= v_invitation.max_uses then
    raise exception 'Invitation has reached its use limit';
  end if;

  select * into v_event
  from public.events
  where id = v_invitation.event_id;
  if not found or v_event.status <> 'active' then
    raise exception 'Event is closed';
  end if;

  select * into v_member
  from public.members
  where event_id = v_invitation.event_id
    and user_id = auth.uid()
  limit 1;

  if v_member.id is null then
    if v_name = '' then
      select coalesce(display_name, 'Guest')
      into v_name
      from public.profiles
      where id = auth.uid();
    end if;

    insert into public.members(event_id, user_id, display_name, role, status)
    values (
      v_invitation.event_id,
      auth.uid(),
      left(v_name, 60),
      v_invitation.intended_role,
      'active'
    )
    returning * into v_member;
  else
    update public.members
    set display_name = case when v_name = '' then display_name else left(v_name, 60) end,
        status = 'active',
        last_seen_at = now()
    where id = v_member.id
    returning * into v_member;
  end if;

  update public.event_invitations
  set use_count = use_count + 1
  where id = v_invitation.id;

  insert into public.audit_log(event_id, actor_id, action, target_id)
  values (v_invitation.event_id, auth.uid(), 'join_event', v_member.id::text);

  return jsonb_build_object(
    'event', to_jsonb(v_event),
    'member', to_jsonb(v_member)
  );
end;
$$;

revoke all on function public.join_event_by_invitation(text, text) from public;
grant execute on function public.join_event_by_invitation(text, text) to authenticated;
