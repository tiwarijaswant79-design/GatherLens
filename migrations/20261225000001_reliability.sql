-- Apply ONLY this new migration to an already initialized GatherLens database.
begin;
create extension if not exists pgcrypto;
-- Durable outbox: event deletion and enqueue are committed atomically.
create table if not exists public.gl_storage_jobs (
  object_key text primary key,
  attempts integer not null default 0,
  available_at timestamptz not null default now(),
  created_at timestamptz not null default now()
);
revoke all on public.gl_storage_jobs from public, anon, authenticated;
create index if not exists gl_storage_jobs_ready on public.gl_storage_jobs(available_at);
create or replace function public.gl_enqueue_storage_delete()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if old.data like 'oci:%' then
    insert into public.gl_storage_jobs(object_key) values (substring(old.data from 5))
    on conflict do nothing;
  end if;
  return old;
end $$;
revoke all on function public.gl_enqueue_storage_delete() from public, anon, authenticated;
drop trigger if exists gl_storage_delete on public.photo_files;
create trigger gl_storage_delete after delete on public.photo_files
for each row execute function public.gl_enqueue_storage_delete();
create index if not exists gl_photos_paging on public.photos(event_id,captured_at desc,id desc);
create index if not exists gl_members_paging on public.members(event_id,joined_at,id);
create index if not exists gl_sessions_expiry on public.app_sessions(expires_at);
commit;
