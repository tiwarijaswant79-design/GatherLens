-- Run on a disposable test database only, after all migrations.
begin;
do $$ declare h text; begin
  h := crypt(encode(digest('example-long-password','sha256'),'hex'), gen_salt('bf',12));
  if crypt(encode(digest('example-long-password','sha256'),'hex'),h) <> h then raise exception 'bcrypt mismatch'; end if;
  if crypt(encode(digest('wrong','sha256'),'hex'),h) = h then raise exception 'bad password matched'; end if;
end $$;
insert into events(id,name,host_user_id,join_token,end_at) values ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','test','host','test-outbox',now()+interval '1 hour');
insert into photo_files(path,event_id,user_id,data) values
('test-thumbnail','aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','host','oci:example'),
('test-r2-original','aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','host','r2:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/events/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/originals/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb.jpg'),
('test-inline','aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','host','YWJj');
delete from events where id='aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';
do $$ begin
  if not exists(select 1 from gl_storage_jobs where object_key='example') then raise exception 'legacy outbox missing'; end if;
  if not exists(select 1 from gl_storage_jobs where object_key='r2:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/events/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/originals/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb.jpg') then raise exception 'R2 outbox missing'; end if;
  if exists(select 1 from gl_storage_jobs where object_key='YWJj') then raise exception 'inline bytes enqueued'; end if;
end $$;
rollback;
