-- Self-service account roles for the website and Android app.
--
-- host  = event host / admin (website registration). Can create and manage events.
-- guest = customer / attendee. Can join events, shoot photos and view shared galleries,
--         but cannot create events.
--
-- Accounts created before this migration have no profile row and keep host
-- capabilities, so existing hosts are not locked out. Idempotent.

create table if not exists public.profiles (
  user_id text primary key,
  account_type text not null default 'guest' check (account_type in ('host','guest')),
  created_at timestamptz not null default now()
);

alter table public.profiles enable row level security;

revoke all on public.profiles from anon, authenticated;
grant select on public.profiles to authenticated;

drop policy if exists profiles_read_own on public.profiles;
create policy profiles_read_own on public.profiles for select to authenticated
  using (user_id = (select auth.uid()));

-- Called right after Better Auth sign-up. Upsert lets a user correct their
-- choice by registering again; hosting is self-service either way.
create or replace function public.register_account(p_account_type text)
returns jsonb language plpgsql security definer set search_path = public as $$
declare
  v_uid text := auth.uid();
  v_type text := lower(btrim(coalesce(p_account_type, '')));
begin
  if v_uid is null then raise exception 'Sign in first.' using errcode = '42501'; end if;
  if v_type not in ('host','guest') then
    raise exception 'Account type must be host or guest.' using errcode = '22023';
  end if;
  insert into profiles (user_id, account_type) values (v_uid, v_type)
  on conflict (user_id) do update set account_type = excluded.account_type;
  return jsonb_build_object('user_id', v_uid, 'account_type', v_type);
end $$;

-- Same host-side event creation as before, but guest accounts are rejected.
create or replace function public.create_event(
  p_name text, p_host_name text, p_device_id text, p_start_at timestamptz,
  p_end_at timestamptz default null, p_retention_days int default 90,
  p_download_policy text default 'originals', p_ai_opt_in boolean default false,
  p_moments text[] default '{}'
) returns jsonb language plpgsql security definer set search_path = public as $$
declare v_event events; v_member members; v_host text; v_moment text; v_sort int := 0; v_moments jsonb;
begin
  if auth.uid() is null then raise exception 'Sign in first.' using errcode = '42501'; end if;
  if exists (select 1 from profiles where user_id = auth.uid() and account_type = 'guest') then
    raise exception 'A host account is required to create events. Register as a host on the GatherLens website.' using errcode = '42501';
  end if;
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

revoke all on function public.register_account(text) from public, anon;
grant execute on function public.register_account(text) to authenticated;
revoke all on function public.create_event(text, text, text, timestamptz, timestamptz, int, text, boolean, text[]) from public, anon;
grant execute on function public.create_event(text, text, text, timestamptz, timestamptz, int, text, boolean, text[]) to authenticated;
