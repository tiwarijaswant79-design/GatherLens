-- Follow-up for databases where the first GatherLens migration was already applied.
-- Idempotent: only defaults and function bodies are updated.

alter table public.events add column if not exists require_member_approval boolean not null default true;
alter table public.events add column if not exists require_upload_approval boolean not null default true;
alter table public.events alter column require_member_approval set default true;
alter table public.events alter column require_upload_approval set default true;

create or replace function public.join_event(p_token text, p_display_name text, p_device_id text)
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
    -- A host decision to remove or decline a guest is final until the host
    -- explicitly re-approves that member from the dashboard.
    if v_member.status = 'removed' then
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

create or replace function public.moderate_photo(p_photo_id uuid, p_action text)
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

create or replace function public.set_member_status(p_member_id uuid, p_action text)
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

create or replace function public.set_approval_rules(p_event_id uuid, p_members boolean, p_uploads boolean)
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

create or replace function public.delete_event(p_event_id uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  delete from events where id = p_event_id and host_user_id = auth.uid();
  if not found then raise exception 'Only the event creator can delete it.' using errcode = '42501'; end if;
end $$;

grant execute on function public.join_event(text, text, text) to authenticated;
grant execute on function public.moderate_photo(uuid, text) to authenticated;
grant execute on function public.set_member_status(uuid, text) to authenticated;
grant execute on function public.set_approval_rules(uuid, boolean, boolean) to authenticated;
grant execute on function public.delete_event(uuid) to authenticated;
