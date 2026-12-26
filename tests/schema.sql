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
-- Exercise the actual authenticated SQL contract used after R2 writes.
insert into events(id,name,host_user_id,join_token,end_at,require_upload_approval)
values ('22222222-2222-2222-2222-222222222222','upload regression','test-host','test-upload',now()+interval '1 hour',true);
insert into members(event_id,user_id,role,status)
values ('22222222-2222-2222-2222-222222222222','11111111-1111-1111-1111-111111111111','guest','active'),
       ('22222222-2222-2222-2222-222222222222','test-host','host','active');
select set_config('app.user_id','11111111-1111-1111-1111-111111111111',true);
set local role authenticated;
select public.put_photo_file(
  p_event_id => '22222222-2222-2222-2222-222222222222',
  p_path => 'events/22222222-2222-2222-2222-222222222222/thumbs/33333333-3333-3333-3333-333333333333.jpg',
  p_data => 'r2:11111111-1111-1111-1111-111111111111/events/22222222-2222-2222-2222-222222222222/thumbs/33333333-3333-3333-3333-333333333333.jpg');
select public.put_photo_file(
  p_event_id => '22222222-2222-2222-2222-222222222222',
  p_path => 'events/22222222-2222-2222-2222-222222222222/originals/33333333-3333-3333-3333-333333333333.jpg',
  p_data => 'r2:11111111-1111-1111-1111-111111111111/events/22222222-2222-2222-2222-222222222222/originals/33333333-3333-3333-3333-333333333333.jpg');
do $$ declare photo jsonb; begin
  for i in 1..2 loop
    photo := public.commit_photo(p_photo_id => '33333333-3333-3333-3333-333333333333',
      p_event_id => '22222222-2222-2222-2222-222222222222', p_bytes => 4,
      p_width => 1, p_height => 1, p_sha256 => repeat('a',64), p_phash => repeat('0',16),
      p_captured_at => now());
    if photo->>'status' is distinct from 'pending' or photo->>'sha256' is distinct from repeat('a',64)
      then raise exception 'Photo metadata commit mismatch'; end if;
  end loop;
end $$;
select set_config('app.user_id','test-host',true);
do $$ begin
  if (select count(*) from public.photos where id='33333333-3333-3333-3333-333333333333' and status='pending') <> 1 then
    raise exception 'Pending photo not visible exactly once to host';
  end if;
end $$;
reset role;
rollback;
