-- GatherLens schema for the AWS Amplify backend. Identity is always auth.uid().

create table public.events (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  host_name text,
  host_user_id text not null default auth.uid(),
  join_token text not null unique,
  start_at timestamptz not null default now(),
  end_at timestamptz,
  retention_days int not null default 90 check (retention_days in (30, 90, 365)),
  download_policy text not null default 'originals' check (download_policy in ('originals','thumbnails','none')),
  ai_opt_in boolean not null default false,
  require_member_approval boolean not null default true,
  require_upload_approval boolean not null default true,
  status text not null default 'active' check (status in ('active','closed')),
  created_at timestamptz not null default now()
);

create table public.members (
  id uuid primary key default gen_random_uuid(),
  event_id uuid not null references public.events(id) on delete cascade,
  user_id text not null,
  display_name text not null default 'Guest',
  role text not null default 'guest' check (role in ('host','co-host','guest','viewer')),
  device_id text not null default '',
  status text not null default 'active' check (status in ('active','pending','removed')),
  pending_count int not null default 0,
  joined_at timestamptz not null default now(),
  unique (event_id, user_id)
);
create index members_user_idx on public.members (user_id);

create table public.moments (
  id uuid primary key default gen_random_uuid(),
  event_id uuid not null references public.events(id) on delete cascade,
  name text not null,
  starts_at timestamptz,
  ends_at timestamptz,
  sort_order int not null default 0
);

create table public.photos (
  id uuid primary key,
  event_id uuid not null references public.events(id) on delete cascade,
  member_id uuid not null references public.members(id) on delete cascade,
  storage_path text not null,
  thumb_path text not null,
  bytes bigint not null default 0,
  width int not null default 0,
  height int not null default 0,
  sha256 text not null default '',
  phash text,
  captured_at timestamptz not null default now(),
  uploaded_at timestamptz default now(),
  status text not null default 'confirmed' check (status in ('pending','confirmed','hidden','removed')),
  moment_id uuid references public.moments(id) on delete set null,
  tags text[] not null default '{}'
);
create index photos_event_idx on public.photos (event_id, captured_at desc);

-- Photo bytes (base64). Simple, no extra AWS setup; move to S3 before large events.
create table public.photo_files (
  path text primary key,
  event_id uuid not null references public.events(id) on delete cascade,
  user_id text not null,
  data text not null check (length(data) <= 8000000),
  created_at timestamptz not null default now()
);
create index photo_files_event_idx on public.photo_files (event_id);

create table public.audit_log (
  id bigint generated always as identity primary key,
  event_id uuid not null references public.events(id) on delete cascade,
  actor_id uuid,
  action text not null,
  target_id text,
  at timestamptz not null default now()
);
create index audit_event_idx on public.audit_log (event_id, at desc);

-- Helpers (security definer so RLS policies do not recurse).
create function public.my_member(p_event uuid) returns public.members
language sql stable security definer set search_path = public as $$
  select * from members where event_id = p_event and user_id = auth.uid()
$$;
create function public.is_member(p_event uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists(select 1 from members where event_id = p_event and user_id = auth.uid() and status = 'active')
$$;
create function public.is_host(p_event uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists(select 1 from members where event_id = p_event and user_id = auth.uid()
                and status = 'active' and role in ('host','co-host'))
$$;

create function public.create_event(
  p_name text, p_host_name text, p_device_id text, p_start_at timestamptz,
  p_end_at timestamptz default null, p_retention_days int default 90,
  p_download_policy text default 'originals', p_ai_opt_in boolean default false,
  p_moments text[] default '{}'
) returns jsonb language plpgsql security definer set search_path = public as $$
declare v_event events; v_member members; v_host text; v_moment text; v_sort int := 0; v_moments jsonb;
begin
  if auth.uid() is null then raise exception 'Sign in first.' using errcode = '42501'; end if;
  if btrim(coalesce(p_name,'')) = '' then raise exception 'Event name is required.' using errcode = '22023'; end if;
  if p_end_at is not null and p_end_at <= coalesce(p_start_at, now()) then
    raise exception 'Event end must be after start.' using errcode = '22023'; end if;
  v_host := left(coalesce(nullif(btrim(p_host_name),''),'Host'), 60);
  insert into events (name, host_name, host_user_id, join_token, start_at, end_at, retention_days, download_policy, ai_opt_in)
  values (left(btrim(p_name),80), v_host, auth.uid(),
          left(replace(gen_random_uuid()::text,'-',''), 24),
          coalesce(p_start_at, now()), p_end_at, p_retention_days, p_download_policy, coalesce(p_ai_opt_in,false))
  returning * into v_event;
  insert into members (event_id, user_id, display_name, role, device_id)
  values (v_event.id, auth.uid(), v_host, 'host', coalesce(p_device_id,'')) returning * into v_member;
  foreach v_moment in array coalesce(p_moments,'{}') loop
    continue when btrim(v_moment) = '';
    v_sort := v_sort + 1;
    insert into moments (event_id, name, sort_order) values (v_event.id, left(btrim(v_moment),60), v_sort);
  end loop;
  select coalesce(jsonb_agg(to_jsonb(m) order by m.sort_order), '[]') into v_moments from moments m where m.event_id = v_event.id;
  insert into audit_log (event_id, actor_id, action, target_id) values (v_event.id, v_member.id, 'create_event', v_event.id::text);
  return jsonb_build_object('event', to_jsonb(v_event), 'join_token', v_event.join_token,
                            'member', to_jsonb(v_member), 'moments', v_moments);
end $$;

create function public.join_event(p_token text, p_display_name text, p_device_id text)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_event events; v_member members; v_name text; v_moments jsonb;
begin
  if auth.uid() is null then raise exception 'Sign in first.' using errcode = '42501'; end if;
  select * into v_event from events where join_token = lower(btrim(p_token));
  if not found then raise exception 'No event matches that invite code.' using errcode = 'P0002'; end if;
  if v_event.status <> 'active' then raise exception 'This event is closed.' using errcode = '22023'; end if;
  v_name := left(coalesce(nullif(btrim(p_display_name),''),'Guest'), 60);
  select * into v_member from members where event_id = v_event.id and user_id = auth.uid();
  if found then
    if v_member.status = 'removed' then
      -- A host decision to remove or decline a guest is final until the host
      -- explicitly re-approves that member from the dashboard.
      raise exception 'The host removed you from this event.' using errcode = '42501';
    end if;
    update members set display_name = v_name where id = v_member.id returning * into v_member;
  else
    insert into members (event_id, user_id, display_name, device_id, status)
    values (v_event.id, auth.uid(), v_name, coalesce(p_device_id,''),
            case when v_event.require_member_approval then 'pending' else 'active' end)
    returning * into v_member;
    insert into audit_log (event_id, actor_id, action, target_id) values (v_event.id, v_member.id, 'join_event', v_member.id::text);
  end if;
  select coalesce(jsonb_agg(to_jsonb(m) order by m.sort_order), '[]') into v_moments from moments m where m.event_id = v_event.id;
  return jsonb_build_object('event', to_jsonb(v_event), 'member', to_jsonb(v_member),
                            'moments', v_moments, 'host_name', v_event.host_name);
end $$;

create function public.put_photo_file(p_event_id uuid, p_path text, p_data text)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_me members;
begin
  select * into v_me from my_member(p_event_id);
  if v_me.status = 'pending' then raise exception 'Waiting for host approval.' using errcode = '55000'; end if;
  if v_me.status is distinct from 'active' then raise exception 'You are not a member of this event.' using errcode = '42501'; end if;
  if not exists (select 1 from events where id = p_event_id and status = 'active') then
    raise exception 'This event is closed.' using errcode = '22023'; end if;
  if p_path !~ ('^events/' || p_event_id || '/(originals|thumbs)/[0-9a-f-]{36}\.jpg$') then
    raise exception 'Invalid file path.' using errcode = '22023'; end if;
  insert into photo_files (path, event_id, user_id, data) values (p_path, p_event_id, auth.uid(), p_data)
  on conflict (path) do nothing;
  return jsonb_build_object('path', p_path);
end $$;

create function public.commit_photo(
  p_photo_id uuid, p_event_id uuid, p_bytes bigint, p_width int, p_height int,
  p_sha256 text, p_phash text, p_captured_at timestamptz, p_moment_id uuid default null
) returns jsonb language plpgsql security definer set search_path = public as $$
declare v_event events; v_me members; v_photo photos; v_full text; v_thumb text;
begin
  select * into v_event from events where id = p_event_id;
  select * into v_me from my_member(p_event_id);
  if v_me.status is distinct from 'active' then raise exception 'You are not an active member of this event.' using errcode = '42501'; end if;
  select * into v_photo from photos where id = p_photo_id;
  if found then
    if v_photo.member_id <> v_me.id then raise exception 'Photo id collision.' using errcode = '22023'; end if;
    return to_jsonb(v_photo);
  end if;
  if v_event.status <> 'active' then raise exception 'This event is closed.' using errcode = '22023'; end if;
  v_full := 'events/' || p_event_id || '/originals/' || p_photo_id || '.jpg';
  v_thumb := 'events/' || p_event_id || '/thumbs/' || p_photo_id || '.jpg';
  if (select count(*) from photo_files where path in (v_full, v_thumb) and user_id = auth.uid()) <> 2 then
    raise exception 'Photo files are missing.' using errcode = '22023'; end if;
  insert into photos (id, event_id, member_id, storage_path, thumb_path, bytes, width, height, sha256, phash, captured_at, status, moment_id)
  values (p_photo_id, p_event_id, v_me.id, v_full, v_thumb, p_bytes, p_width, p_height, p_sha256, nullif(p_phash,''),
          coalesce(p_captured_at, now()),
          case when v_event.require_upload_approval and v_me.role not in ('host','co-host') then 'pending' else 'confirmed' end,
          (select id from moments where id = p_moment_id and event_id = p_event_id))
  returning * into v_photo;
  insert into audit_log (event_id, actor_id, action, target_id) values (p_event_id, v_me.id, 'commit_photo', p_photo_id::text);
  return to_jsonb(v_photo);
end $$;

create function public.moderate_photo(p_photo_id uuid, p_action text)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_photo photos; v_me members; v_status text; v_old text; v_audit text := 'moderate_photo';
begin
  select * into v_photo from photos where id = p_photo_id;
  if not found then raise exception 'Photo not found.' using errcode = 'P0002'; end if;
  select * into v_me from my_member(v_photo.event_id);
  if v_me.status is distinct from 'active' or
     (v_me.role not in ('host','co-host') and not (v_me.id = v_photo.member_id and p_action in ('remove','reject'))) then
    raise exception 'Only the host or a co-host can moderate photos.' using errcode = '42501'; end if;
  v_status := case p_action
    when 'approve' then 'confirmed' when 'confirm' then 'confirmed' when 'keep' then 'confirmed' when 'restore' then 'confirmed'
    when 'hide' then 'hidden'
    when 'reject' then 'removed' when 'remove' then 'removed'
    else null end;
  if v_status is null then raise exception 'Unknown moderation action.' using errcode = '22023'; end if;
  v_old := v_photo.status;
  update photos set status = v_status where id = p_photo_id returning * into v_photo;
  if v_old = 'pending' and v_status = 'confirmed' then v_audit := 'approve_photo';
  elsif v_old = 'pending' and v_status = 'removed' then v_audit := 'reject_photo';
  end if;
  insert into audit_log (event_id, actor_id, action, target_id) values (v_photo.event_id, v_me.id, v_audit, p_photo_id::text);
  return to_jsonb(v_photo);
end $$;

create function public.set_member_status(p_member_id uuid, p_action text)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_target members; v_me members; v_status text; v_audit text;
begin
  select * into v_target from members where id = p_member_id;
  if not found then raise exception 'Member not found.' using errcode = 'P0002'; end if;
  if not is_host(v_target.event_id) or v_target.role in ('host','co-host') then
    raise exception 'Not allowed.' using errcode = '42501'; end if;
  select * into v_me from my_member(v_target.event_id);
  v_status := case p_action when 'approve' then 'active' when 'remove' then 'removed' when 'reject' then 'removed' else null end;
  if v_status is null then raise exception 'Unknown action.' using errcode = '22023'; end if;
  update members set status = v_status,
    pending_count = case when v_status = 'active' then pending_count else 0 end
  where id = p_member_id returning * into v_target;
  v_audit := case p_action when 'approve' then 'approve_member' when 'reject' then 'reject_member' else 'remove_member' end;
  insert into audit_log (event_id, actor_id, action, target_id) values (v_target.event_id, v_me.id, v_audit, p_member_id::text);
  return to_jsonb(v_target);
end $$;

create function public.set_approval_rules(p_event_id uuid, p_members boolean, p_uploads boolean)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_event events; v_me members;
begin
  if not is_host(p_event_id) then raise exception 'Only the host can change this.' using errcode = '42501'; end if;
  select * into v_me from my_member(p_event_id);
  update events set require_member_approval = coalesce(p_members,false), require_upload_approval = coalesce(p_uploads,false)
  where id = p_event_id returning * into v_event;
  -- Turning a gate off releases anything that was waiting behind it.
  if not coalesce(p_members,false) then
    update members set status = 'active' where event_id = p_event_id and status = 'pending';
  end if;
  if not coalesce(p_uploads,false) then
    update photos set status = 'confirmed' where event_id = p_event_id and status = 'pending';
  end if;
  insert into audit_log (event_id, actor_id, action, target_id) values (p_event_id, v_me.id, 'set_approval_rules', p_event_id::text);
  return to_jsonb(v_event);
end $$;

create function public.update_event_policy(p_event_id uuid, p_retention_days int, p_download_policy text, p_ai_opt_in boolean)
returns jsonb language plpgsql security definer set search_path = public as $$
declare v_event events; v_me members;
begin
  if not is_host(p_event_id) then raise exception 'Only the host can change event policy.' using errcode = '42501'; end if;
  select * into v_me from my_member(p_event_id);
  update events set retention_days = p_retention_days, download_policy = p_download_policy, ai_opt_in = coalesce(p_ai_opt_in,false)
  where id = p_event_id returning * into v_event;
  insert into audit_log (event_id, actor_id, action, target_id) values (p_event_id, v_me.id, 'update_event_policy', p_event_id::text);
  return to_jsonb(v_event);
end $$;

create function public.sync_pending(p_event_id uuid, p_pending int)
returns void language sql security definer set search_path = public as $$
  update members set pending_count = greatest(0, p_pending) where event_id = p_event_id and user_id = auth.uid()
$$;

-- Deletes the cloud event and everything in it (cascade). Only the creator.
create function public.delete_event(p_event_id uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  delete from events where id = p_event_id and host_user_id = auth.uid();
  if not found then raise exception 'Only the event creator can delete it.' using errcode = '42501'; end if;
end $$;

alter table public.events enable row level security;
alter table public.members enable row level security;
alter table public.moments enable row level security;
alter table public.photos enable row level security;
alter table public.photo_files enable row level security;
alter table public.audit_log enable row level security;

create policy events_read on public.events for select to authenticated
  using ((select (public.my_member(id)).status) in ('active','pending'));
create policy members_read on public.members for select to authenticated
  using (user_id = (select auth.uid()) or public.is_member(event_id));
create policy moments_read on public.moments for select to authenticated using (public.is_member(event_id));
create policy photos_read on public.photos for select to authenticated using (
  public.is_host(event_id) or (public.is_member(event_id) and
    (status = 'confirmed' or member_id = (public.my_member(event_id)).id)));
create policy files_read on public.photo_files for select to authenticated using (
  public.is_host(event_id) or (public.is_member(event_id) and (user_id = (select auth.uid()) or exists (
    select 1 from public.photos p where p.event_id = photo_files.event_id and p.status = 'confirmed'
      and photo_files.path in (p.storage_path, p.thumb_path)))));
create policy audit_read on public.audit_log for select to authenticated using (public.is_host(event_id));

grant usage on schema public to anon, authenticated;
revoke all on public.events, public.members, public.moments, public.photos, public.photo_files, public.audit_log from anon, authenticated;
grant select on public.events, public.members, public.moments, public.photos, public.photo_files, public.audit_log to authenticated;
revoke execute on all functions in schema public from public, anon;
grant execute on all functions in schema public to authenticated;
