-- Run on a disposable test database only, after all migrations.
begin;
do $$ declare h text; begin
  h := crypt(encode(digest('example-long-password','sha256'),'hex'), gen_salt('bf',12));
  if crypt(encode(digest('example-long-password','sha256'),'hex'),h) <> h then raise exception 'bcrypt mismatch'; end if;
  if crypt(encode(digest('wrong','sha256'),'hex'),h) = h then raise exception 'bad password matched'; end if;
end $$;
insert into events(id,name,host_user_id,join_token,end_at) values ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','test','host','test-outbox',now()+interval '1 hour');
insert into photo_files(path,event_id,user_id,data) values ('test-thumbnail','aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','host','oci:example');
delete from events where id='aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';
do $$ begin
  if not exists(select 1 from gl_storage_jobs where object_key='example') then raise exception 'outbox missing'; end if;
end $$;
rollback;
