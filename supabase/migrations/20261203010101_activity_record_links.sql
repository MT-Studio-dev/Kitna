-- Record the destination with new activity. Older events retain their group context.
begin;
alter table public.kitna_activity add column if not exists expense_id uuid,
                                  add column if not exists settlement_id uuid;

create or replace function kitna_private.snapshot(p_group_id uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_person uuid := kitna_private.require_member(p_group_id); v_result jsonb;
begin
  select jsonb_build_object(
    'group',g.settings || jsonb_build_object('id',g.id,'ownerId',g.owner_id,'version',g.version,'members',(select coalesce(jsonb_agg(p.id order by p.id),'[]'::jsonb) from public.kitna_participants p where p.group_id=g.id)),
    'revision',g.revision,'myParticipantId',v_person,
    'participants',(select coalesce(jsonb_agg(jsonb_build_object('id',p.id,'name',p.name,'userId',p.user_id,'active',p.active) order by p.id),'[]'::jsonb) from public.kitna_participants p where p.group_id=g.id),
    'records',(select coalesce(jsonb_agg(jsonb_build_object('kind',r.kind,'id',r.id,'payload',r.payload,'version',r.version,'actorId',r.actor_id,'imported',r.imported) order by r.kind,r.id),'[]'::jsonb) from public.kitna_records r where r.group_id=g.id),
    'revisions',(select coalesce(jsonb_agg(jsonb_build_object('id',r.id,'expense',r.expense,'reason',r.reason,'time',r.time,'actorId',r.actor_id,'imported',r.imported) order by r.time,r.id),'[]'::jsonb) from public.kitna_revisions r where r.group_id=g.id),
    'activity',(select coalesce(jsonb_agg(jsonb_build_object('id',a.id,'message',a.message,'expenseId',a.expense_id,'settlementId',a.settlement_id,'time',a.time,'actorId',case when a.imported then null else a.actor_id end,'imported',a.imported) order by a.time,a.id),'[]'::jsonb) from public.kitna_activity a where a.group_id=g.id)
  ) into v_result from public.kitna_groups g where g.id=p_group_id;
  return v_result;
end $$;

create or replace function public.kitna_apply(p_command_id uuid,p_group_id uuid,p_kind text,p_entity_id uuid,p_expected_version bigint,p_payload jsonb) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_user uuid := kitna_private.require_user(); v_person uuid; v_group public.kitna_groups; v_old public.kitna_records; v_payload jsonb := p_payload; v_fingerprint text; v_seen uuid; v_time bigint := floor(extract(epoch from clock_timestamp())*1000)::bigint; v_message text;
begin
  v_fingerprint := encode(extensions.digest(jsonb_build_array('apply',p_group_id,p_kind,p_entity_id,p_expected_version,p_payload)::text,'sha256'),'hex');
  v_seen := kitna_private.command_seen(p_command_id,v_fingerprint);
  if v_seen is not null then return kitna_private.snapshot(v_seen); end if;
  select * into v_group from public.kitna_groups where id=p_group_id for update;
  v_person := kitna_private.require_member(p_group_id);
  if p_kind='group' then
    perform kitna_private.require_owner(p_group_id);
    if p_entity_id is null or p_expected_version is null or p_entity_id<>p_group_id or p_expected_version<>v_group.version then raise exception using errcode='40001', message='Group settings changed on another phone. Refresh and review your edit.'; end if;
    if p_payload ? 'members' then
      if jsonb_typeof(p_payload->'members')<>'array' or
         (select coalesce(jsonb_agg(value order by value),'[]'::jsonb) from jsonb_array_elements_text(p_payload->'members')) is distinct from
         (select coalesce(jsonb_agg(id::text order by id::text),'[]'::jsonb) from public.kitna_participants where group_id=p_group_id)
      then raise exception using errcode='22023', message='Use group invitations or member removal to change shared participants.'; end if;
    end if;
    v_payload := kitna_private.clean_group(p_payload);
    if v_payload->>'kind'='Direct' and (select count(*) from public.kitna_participants where group_id=p_group_id)<>2 then raise exception using errcode='22023', message='Direct groups require two participants.'; end if;
    update public.kitna_groups set settings=v_payload,version=version+1 where id=p_group_id;
    v_message := 'Updated group settings';
  else
    if coalesce((v_group.settings->>'archived')::boolean,false) then raise exception using errcode='22023', message='Restore this archived group before changing expenses.'; end if;
    if p_kind not in ('expense','settlement','comment') or p_entity_id is null then raise exception using errcode='22023', message='Unsupported shared record.'; end if;
    select * into v_old from public.kitna_records where group_id=p_group_id and kind=p_kind and id=p_entity_id;
    if (v_old.id is null and p_expected_version<>0) or (v_old.id is not null and p_expected_version<>v_old.version) or p_expected_version is null then raise exception using errcode='40001', message='This record changed on another phone. Refresh and review both versions.'; end if;
    if p_kind='comment' then
      if v_old.id is null then v_payload := p_payload || jsonb_build_object('authorId',v_person,'time',v_time);
      else
        if v_old.payload->>'authorId'<>v_person::text and v_group.owner_id<>v_user then raise exception using errcode='42501', message='Only the author or group owner can edit this comment.'; end if;
        v_payload := p_payload || jsonb_build_object('authorId',v_old.payload->'authorId','time',v_old.payload->'time');
      end if;
    end if;
    perform kitna_private.validate_record(p_group_id,p_kind,p_entity_id,v_payload);
    if v_old.id is not null and p_kind='expense' then
      insert into public.kitna_revisions(group_id,expense,reason,time,actor_id) values(p_group_id,v_old.payload,case when coalesce((v_payload->>'deleted')::boolean,false) then 'Before deletion' when coalesce((v_old.payload->>'deleted')::boolean,false) then 'Before restore' else 'Before edit' end,v_time,v_user);
    end if;
    insert into public.kitna_records(group_id,kind,id,payload,version,actor_id) values(p_group_id,p_kind,p_entity_id,v_payload,1,v_user)
      on conflict (group_id,kind,id) do update set payload=excluded.payload,version=public.kitna_records.version+1,actor_id=v_user,imported=false,updated_at=clock_timestamp();
    perform kitna_private.validate_totals(p_group_id);
    v_message := case when v_old.id is null then 'Added ' else 'Updated ' end || case p_kind when 'expense' then coalesce(v_payload->>'description','expense') when 'settlement' then 'repayment' else 'comment' end;
  end if;
  update public.kitna_groups set revision=revision+1 where id=p_group_id;
  insert into public.kitna_activity(group_id,message,time,actor_id,expense_id,settlement_id)
    values(p_group_id,v_message,v_time,v_user,
      case p_kind when 'expense' then p_entity_id when 'comment' then (v_payload->>'expenseId')::uuid end,
      case when p_kind='settlement' then p_entity_id end);
  insert into kitna_private.commands(actor_id,id,group_id,fingerprint) values(v_user,p_command_id,p_group_id,v_fingerprint);
  return kitna_private.snapshot(p_group_id);
end $$;

notify pgrst, 'reload schema';
commit;
