-- Run LAST. Only host/co-host can hide or delete photos; nothing is added after the event end time.
create or replace function public.admin_only_removal() returns trigger language plpgsql security definer set search_path=public as $$
begin
  if new.status is distinct from old.status and new.status in ('hidden','removed') and not public.is_host(old.event_id) then
    raise exception 'Only the event admin can delete photos.' using errcode='42501';
  end if;
  return new;
end $$;
create trigger photos_admin_only before update on public.photos for each row execute function public.admin_only_removal();
create or replace function public.block_after_end() returns trigger language plpgsql security definer set search_path=public as $$
begin
  if exists (select 1 from events where id = new.event_id and end_at < now()) then
    raise exception 'This event has ended.' using errcode='42501';
  end if;
  return new;
end $$;
create trigger members_open before insert on public.members for each row execute function public.block_after_end();
create trigger photos_open before insert on public.photos for each row execute function public.block_after_end();
create trigger files_open before insert on public.photo_files for each row execute function public.block_after_end();
create index if not exists photos_event_time on public.photos (event_id, captured_at desc);
create index if not exists files_event on public.photo_files (event_id);
