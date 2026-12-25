-- Run FIRST. Gives Neon the auth.uid() and roles the existing schema expects.
do $$ begin
  if not exists (select 1 from pg_roles where rolname='anon') then create role anon nologin; end if;
  if not exists (select 1 from pg_roles where rolname='authenticated') then create role authenticated nologin; end if;
end $$;
grant authenticated to current_user;
create schema if not exists auth;
create or replace function auth.uid() returns text language sql stable as $$ select nullif(current_setting('app.user_id', true), '') $$;
grant usage on schema auth to anon, authenticated;
create table if not exists app_users (
  id text primary key default gen_random_uuid()::text, email text unique not null, name text not null default '',
  salt text not null, hash text not null, verified boolean not null default false, verify_hash text);
create table if not exists app_sessions (
  token_hash text primary key, user_id text not null references app_users on delete cascade,
  expires_at timestamptz not null default now() + interval '30 days');
