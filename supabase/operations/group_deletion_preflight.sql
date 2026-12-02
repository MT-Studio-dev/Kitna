-- Read-only deployment evidence. No names, balances, receipts or addresses returned.
select jsonb_build_object(
  'groups',(select count(*) from public.kitna_groups),
  'participants',(select count(*) from public.kitna_participants),
  'records',(select count(*) from public.kitna_records),
  'revisions',(select count(*) from public.kitna_revisions),
  'receipts',(select count(*) from public.kitna_receipt_metadata),
  'activity',(select count(*) from public.kitna_activity),
  'financialFingerprint',(select md5(coalesce(string_agg(md5(row_to_json(r)::text),'' order by r.group_id,r.kind,r.id),'')) from public.kitna_records r),
  'rpcExists',to_regprocedure('public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean)') is not null
) as deployment;
