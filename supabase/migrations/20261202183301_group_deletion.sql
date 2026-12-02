-- Recoverable group deletion. Independent of the optional protocol-4 member migration.
-- No expense, receipt, participant, repayment, or historical row is deleted.
begin;

create or replace function kitna_private.guard_deleted_group_settings() returns trigger
language plpgsql security definer set search_path = '' as $$
declare v_authorized boolean := coalesce(current_setting('kitna.deletion_group',true),'')=new.id::text;
begin
  if jsonb_typeof(coalesce(new.settings->'deleted','false'::jsonb)) <> 'boolean' then
    raise exception using errcode='22023',message='Invalid group deletion status.';
  end if;
  if tg_op='INSERT' then
    if coalesce((new.settings->>'deleted')::boolean,false) then
      raise exception using errcode='22023',message='New groups cannot start deleted.';
    end if;
  elsif not v_authorized and (coalesce((old.settings->>'deleted')::boolean,false) or
      coalesce((new.settings->>'deleted')::boolean,false)<>coalesce((old.settings->>'deleted')::boolean,false)) then
    raise exception using errcode='22023',message='Restore this deleted group before changing it. Use the group delete or restore control.';
  end if;
  return new;
end $$;

create or replace function kitna_private.guard_deleted_group_write() returns trigger
language plpgsql security definer set search_path = '' as $$
declare v_group uuid; v_deleted boolean;
begin
  if tg_op='DELETE' then v_group:=old.group_id; else v_group:=new.group_id; end if;
  if tg_op='UPDATE' and new.group_id is distinct from old.group_id then
    raise exception using errcode='22023',message='A shared record cannot be moved between groups.';
  end if;
  -- Lock in the same order as group RPCs. This also closes races with deletion.
  select coalesce((settings->>'deleted')::boolean,false) into v_deleted
    from public.kitna_groups where id=v_group for update;
  if v_deleted and coalesce(current_setting('kitna.deletion_group',true),'')<>v_group::text then
    raise exception using errcode='22023',message='This group is deleted. Ask its owner to restore it before making changes.';
  end if;
  if tg_op='DELETE' then return old; else return new; end if;
end $$;

drop trigger if exists kitna_deleted_settings on public.kitna_groups;
create trigger kitna_deleted_settings before insert or update on public.kitna_groups
for each row execute function kitna_private.guard_deleted_group_settings();

do $$ declare v_table text; begin
  foreach v_table in array array['public.kitna_records','public.kitna_participants',
    'public.kitna_revisions','public.kitna_activity','public.kitna_receipt_metadata',
    'kitna_private.invites','kitna_private.group_codes','kitna_private.email_invites'] loop
    execute format('drop trigger if exists kitna_deleted_write on %s',v_table);
    execute format('create trigger kitna_deleted_write before insert or update or delete on %s for each row execute function kitna_private.guard_deleted_group_write()',v_table);
  end loop;
end $$;

-- Remove the earlier settings-version-only entry point on reapplication. Keeping
-- that overload would let an old client bypass the financial revision check.
drop function if exists public.kitna_set_group_deleted(uuid,uuid,bigint,boolean);

create or replace function public.kitna_set_group_deleted(
  p_command_id uuid,p_group_id uuid,p_expected_version bigint,p_expected_revision bigint,p_deleted boolean
) returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_user uuid:=kitna_private.require_user(); v_group public.kitna_groups;
  v_fingerprint text; v_seen uuid; v_prior text:=coalesce(current_setting('kitna.deletion_group',true),'');
begin
  if p_deleted is null then raise exception using errcode='22023',message='Choose delete or restore.'; end if;
  v_fingerprint:=encode(extensions.digest(jsonb_build_array('group-deletion',p_group_id,p_expected_version,p_expected_revision,p_deleted)::text,'sha256'),'hex');
  v_seen:=kitna_private.command_seen(p_command_id,v_fingerprint);
  if v_seen is not null then
    perform kitna_private.require_owner(v_seen);
    return kitna_private.snapshot(v_seen);
  end if;
  select * into v_group from public.kitna_groups where id=p_group_id for update;
  perform kitna_private.require_owner(p_group_id);
  if p_expected_version is null or v_group.version<>p_expected_version or
      p_expected_revision is null or v_group.revision<>p_expected_revision then
    raise exception using errcode='40001',message='This group changed on another phone. Sync and review it before deleting or restoring.';
  end if;
  if v_group.settings->>'kind' in ('Direct','Non-group') then
    raise exception using errcode='22023',message='Use friendship controls for non-group expenses.';
  end if;
  perform set_config('kitna.deletion_group',p_group_id::text,true);
  if coalesce((v_group.settings->>'deleted')::boolean,false)<>p_deleted then
    update public.kitna_groups set settings=jsonb_set(settings,'{deleted}',to_jsonb(p_deleted)),
      version=version+1,revision=revision+1 where id=p_group_id;
    if p_deleted then
      -- Old invitations must never add members to a deleted group during sync.
      update kitna_private.invites set revoked=true where group_id=p_group_id and not revoked;
      update kitna_private.group_codes set revoked=true where group_id=p_group_id and not revoked;
      update kitna_private.email_invites set revoked=true where group_id=p_group_id and not revoked;
    end if;
    insert into public.kitna_activity(group_id,message,time,actor_id)
      values(p_group_id,case when p_deleted then 'Deleted the group' else 'Restored the group' end,
        floor(extract(epoch from clock_timestamp())*1000)::bigint,v_user);
  end if;
  insert into kitna_private.commands(actor_id,id,group_id,fingerprint)
    values(v_user,p_command_id,p_group_id,v_fingerprint);
  perform set_config('kitna.deletion_group',v_prior,true);
  return kitna_private.snapshot(p_group_id);
end $$;

-- Preserve the deployed protocol/capabilities rather than claiming protocol 4.
do $$ declare v_status jsonb; begin
  -- Existing status is a static public capability document (protocol 3 or 4).
  -- Recapture on reapplication so a later optional migration is not downgraded.
  select public.kitna_status()-'groupDeletionReady' into v_status;
  v_status:=v_status || jsonb_build_object('groupDeletionReady',true);
  execute format('create or replace function public.kitna_status() returns jsonb language sql immutable security invoker set search_path = '''' as %L', 'select ' || quote_literal(v_status::text) || '::jsonb');
end $$;
drop function if exists kitna_private.status_before_group_deletion();

revoke all on function kitna_private.guard_deleted_group_settings(),kitna_private.guard_deleted_group_write() from public,anon,authenticated;
revoke all on function public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean) from public,anon;
grant execute on function public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean) to authenticated;
grant execute on function public.kitna_status() to anon,authenticated;
notify pgrst,'reload schema';
commit;
