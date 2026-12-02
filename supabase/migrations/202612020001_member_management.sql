-- Kitna protocol v4. Additive update after protocol v3; no resets.
-- Prepared locally because the Supabase CLI is not installed in this workspace.
-- Apply only after explicit production authorization.
begin;

-- Member status is visible within the group. Private invitation email remains
-- owner-only; the signed-in participant may read only their own verified email.
create or replace function public.kitna_member_details(p_group_id uuid,p_participant_id uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_user uuid:=kitna_private.require_user(); v_owner uuid; v_person public.kitna_participants;
  v_invite kitna_private.email_invites; v_email text; v_source text; v_archived boolean;
begin
  perform kitna_private.require_member(p_group_id);
  select owner_id,coalesce((settings->>'archived')::boolean,false) into v_owner,v_archived from public.kitna_groups where id=p_group_id;
  select * into v_person from public.kitna_participants where group_id=p_group_id and id=p_participant_id;
  if not found then raise exception using errcode='22023',message='This member is no longer available.'; end if;
  select * into v_invite from kitna_private.email_invites where group_id=p_group_id and participant_id=p_participant_id;
  if v_user=v_person.user_id then
    v_email:=kitna_private.verified_google_email();
    if v_email is not null then v_source:='account'; end if;
  elsif v_user=v_owner and v_invite.participant_id is not null then
    v_email:=v_invite.email; v_source:='invitation';
  end if;
  return jsonb_build_object('participantId',v_person.id,'email',v_email,'emailSource',v_source,
    'canEditEmail',v_user=v_owner and v_person.active and v_person.user_id is null and not v_archived,
    'status',case when not v_person.active then 'left' when v_person.user_id is not null then 'joined'
      when v_invite.participant_id is not null and not v_invite.revoked and v_invite.expires_at>now() and v_invite.accepted_by is null then 'invited' else 'local' end,
    'expiresAt',case when v_user=v_owner or v_user=v_person.user_id then v_invite.expires_at else null end);
end $$;

-- Preserve all existing financial validation. Inactive people may retain an
-- existing role or be removed from it, but cannot be assigned a new role.
create or replace function kitna_private.validate_record(p_group_id uuid,p_kind text,p_id uuid,p_value jsonb,p_import boolean default false) returns void
language plpgsql security definer set search_path = '' as $$
declare v_person uuid; v_old jsonb; v_role text; v_member text;
begin
  if p_value is null or jsonb_typeof(p_value)<>'object' or octet_length(p_value::text)>262144 or p_value->>'id' is distinct from p_id::text then raise exception using errcode='22023', message='Invalid record identifier or record size.'; end if;
  if p_kind='expense' then perform kitna_private.validate_expense(p_group_id,p_value);
  elsif p_kind='settlement' then
    if p_value->>'groupId' is distinct from p_group_id::text or p_value->>'from'=p_value->>'to' then raise exception using errcode='22023', message='Choose two different group participants.'; end if;
    if not exists(select 1 from public.kitna_participants where group_id=p_group_id and id=(p_value->>'from')::uuid) or not exists(select 1 from public.kitna_participants where group_id=p_group_id and id=(p_value->>'to')::uuid) then raise exception using errcode='22023', message='Repayment participants must belong to the group.'; end if;
    perform kitna_private.number(p_value->'amount',1,100000000000);
    perform kitna_private.checked_text(p_value->'method',100);
    perform kitna_private.checked_text(coalesce(p_value->'reference','""'::jsonb),1000,true);
    perform kitna_private.checked_date(p_value->'date');
    if jsonb_typeof(coalesce(p_value->'deleted','false'::jsonb))<>'boolean' then raise exception using errcode='22023', message='Invalid deleted flag.'; end if;
  elsif p_kind='comment' then
    perform kitna_private.checked_text(p_value->'text',2000);
    perform kitna_private.number(p_value->'time',0,253402300799999);
    if not exists(select 1 from public.kitna_records where group_id=p_group_id and kind='expense' and id=(p_value->>'expenseId')::uuid and (p_import or not coalesce((payload->>'deleted')::boolean,false))) then raise exception using errcode='22023', message='Comment expense is unavailable.'; end if;
    if not exists(select 1 from public.kitna_participants where group_id=p_group_id and id=(p_value->>'authorId')::uuid) then raise exception using errcode='22023', message='Comment author must be a group participant.'; end if;
  else raise exception using errcode='22023', message='Unsupported record type.';
  end if;
  if not p_import and p_kind='expense' then
    select payload into v_old from public.kitna_records where group_id=p_group_id and kind='expense' and id=p_id;
    foreach v_role in array array['payers','shares'] loop
      for v_member in select jsonb_object_keys(p_value->v_role) loop
        if exists(select 1 from public.kitna_participants where group_id=p_group_id and id=v_member::uuid and not active)
          and not coalesce(v_old->v_role ? v_member,false) then
          raise exception using errcode='22023',message='A removed member cannot be added to a new expense or a new payer or split role. Existing history and repayments are kept.';
        end if;
      end loop;
    end loop;
  end if;
end $$;

revoke all on function kitna_private.validate_record(uuid,text,uuid,jsonb,boolean) from public,anon,authenticated;

create or replace function public.kitna_share_group(p_command_id uuid,p_group jsonb,p_participants jsonb,p_records jsonb default '[]'::jsonb) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_user uuid := kitna_private.require_user(); v_id uuid := (p_group->>'id')::uuid; v_fingerprint text; v_seen uuid; v_item jsonb; v_payload jsonb; v_kind text; v_entity uuid; v_settings jsonb;
begin
  v_fingerprint := encode(extensions.digest(jsonb_build_array('share',p_group,p_participants,p_records)::text,'sha256'),'hex');
  v_seen := kitna_private.command_seen(p_command_id,v_fingerprint);
  if v_seen is not null then return kitna_private.snapshot(v_seen); end if;
  v_settings := kitna_private.clean_group(p_group);
  if v_id is null or jsonb_typeof(p_participants) is distinct from 'array' or jsonb_array_length(p_participants) not between 1 and 100 or jsonb_typeof(p_records) is distinct from 'array' or jsonb_array_length(p_records)>10000 or octet_length(p_records::text)>20971520 then raise exception using errcode='22023', message='Invalid group import or group size.'; end if;
  if (select count(*) from jsonb_array_elements(p_participants) x where x->'isSelf'='true'::jsonb)<>1 then raise exception using errcode='22023', message='Map exactly one participant to your account.'; end if;
  if v_settings->>'kind'='Direct' and jsonb_array_length(p_participants)<>2 then raise exception using errcode='22023', message='Direct groups require two participants.'; end if;
  insert into public.kitna_groups(id,owner_id,settings) values(v_id,v_user,v_settings);
  for v_item in select value from jsonb_array_elements(p_participants) loop
    if jsonb_typeof(coalesce(v_item->'inactive','false'::jsonb)) is distinct from 'boolean' then raise exception using errcode='22023',message='Invalid participant status.'; end if;
    if v_item->'isSelf'='true'::jsonb and v_item->'inactive'='true'::jsonb then raise exception using errcode='22023',message='The sharing owner must remain active.'; end if;
    insert into public.kitna_participants(id,group_id,name,user_id) values((v_item->>'id')::uuid,v_id,btrim(kitna_private.checked_text(v_item->'name',100)),case when v_item->'isSelf'='true'::jsonb then v_user else null end);
  end loop;
  for v_item in select value from jsonb_array_elements(p_participants) loop
    if v_item->'isSelf' is distinct from 'true'::jsonb and v_item->'inactive' is distinct from 'true'::jsonb and nullif(btrim(v_item->>'email'),'') is not null then
      perform public.kitna_invite_email(v_id,(v_item->>'id')::uuid,v_item->>'name',v_item->>'email');
    end if;
  end loop;
  perform public.kitna_group_code(v_id);
  -- Expenses first, so imported comments and revisions can safely reference them.
  for v_item in select value from jsonb_array_elements(p_records) order by case value->>'kind' when 'expense' then 0 when 'settlement' then 1 when 'comment' then 2 when 'revision' then 3 else 4 end loop
    v_kind := v_item->>'kind'; v_payload := v_item->'payload'; v_entity := (v_item->>'id')::uuid;
    if v_kind in ('expense','settlement','comment') then
      perform kitna_private.validate_record(v_id,v_kind,v_entity,v_payload,true);
      insert into public.kitna_records(group_id,kind,id,payload,actor_id,imported) values(v_id,v_kind,v_entity,v_payload,v_user,true);
    elsif v_kind='revision' then
      perform kitna_private.validate_record(v_id,'expense',(v_payload->'expense'->>'id')::uuid,v_payload->'expense',true);
      if not exists(select 1 from public.kitna_records where group_id=v_id and kind='expense' and id=(v_payload->'expense'->>'id')::uuid) then raise exception using errcode='22023', message='History references an unknown expense.'; end if;
      insert into public.kitna_revisions(id,group_id,expense,reason,time,actor_id,imported) values(v_entity,v_id,v_payload->'expense',kitna_private.checked_text(v_payload->'reason',500),kitna_private.number(v_payload->'time',0,253402300799999),v_user,true);
    elsif v_kind='activity' then
      insert into public.kitna_activity(id,group_id,message,time,actor_id,imported) values(v_entity,v_id,kitna_private.checked_text(v_payload->'message',2000),kitna_private.number(v_payload->'time',0,253402300799999),v_user,true);
    else raise exception using errcode='22023', message='Unsupported import record.';
    end if;
  end loop;
  perform kitna_private.validate_totals(v_id);
  -- Historical allocations validate against every stable participant before
  -- removal status is applied. No inactive slot gets an invitation or account.
  update public.kitna_participants set active=false where group_id=v_id and id in (
    select (value->>'id')::uuid from jsonb_array_elements(p_participants) where value->'inactive'='true'::jsonb
  );
  insert into kitna_private.commands(actor_id,id,group_id,fingerprint) values(v_user,p_command_id,v_id,v_fingerprint);
  insert into public.kitna_activity(group_id,message,time,actor_id) values(v_id,'Shared this group',floor(extract(epoch from clock_timestamp())*1000)::bigint,v_user);
  return kitna_private.snapshot(v_id);
end $$;

create or replace function public.kitna_status() returns jsonb
language sql immutable set search_path = '' as $$ select jsonb_build_object('schemaVersion',4,'ready',true,'receiptBucket','kitna-receipts','invitationsReady',true,'friendInvitationsReady',true,'memberDetailsReady',true,'inactiveParticipantsReady',true) $$;

revoke all on function public.kitna_member_details(uuid,uuid) from public,anon;
grant execute on function public.kitna_member_details(uuid,uuid) to authenticated;

commit;

