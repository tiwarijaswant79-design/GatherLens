-- Apply after all previous migrations. Add R2-aware deletion without rewriting existing photo rows.
-- Tagged R2 jobs cannot be mistaken for legacy, untagged Oracle cleanup jobs.
begin;
create or replace function public.gl_enqueue_storage_delete()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if old.data like 'r2:%' then
    insert into public.gl_storage_jobs(object_key) values (old.data)
    on conflict do nothing;
  elsif old.data like 'oci:%' then
    -- Retain legacy deletion requests separately; the R2 Worker never processes them.
    insert into public.gl_storage_jobs(object_key) values (substring(old.data from 5))
    on conflict do nothing;
  end if;
  return old;
end $$;
revoke all on function public.gl_enqueue_storage_delete() from public, anon, authenticated;
create index if not exists gl_storage_jobs_r2_ready on public.gl_storage_jobs(available_at)
where object_key like 'r2:%';
commit;
