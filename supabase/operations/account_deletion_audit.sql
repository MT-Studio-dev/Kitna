-- PRIVILEGED OPERATOR, READ ONLY. Not an RPC, migration, or deletion command.
-- Run in a read-only transaction after independent support identity verification:
-- SET LOCAL kitna.deletion_user_id = 'exact-auth-user-uuid';
-- SET LOCAL kitna.deletion_email = 'verified-account-email';
-- Keep the report private. Never commit reports from a real account to Git.
with target as (
  select id,email,email_confirmed_at from auth.users
  where id=nullif(current_setting('kitna.deletion_user_id',true),'')::uuid
    and lower(btrim(email))=lower(btrim(current_setting('kitna.deletion_email',true)))
), memberships as (
  select p.id,p.group_id,p.active,g.owner_id
  from public.kitna_participants p join public.kitna_groups g on g.id=p.group_id
  where p.user_id=(select id from target)
), owned as (
  select g.id,
    (select count(*) from public.kitna_participants p where p.group_id=g.id and p.active and p.user_id is not null and p.user_id<>g.owner_id) as other_registered_members
  from public.kitna_groups g where g.owner_id=(select id from target)
), related_groups as (
  select group_id as id from memberships union select id from owned
), references_to_auth as (
  select n.nspname as schema_name,c.relname as table_name,
    array_agg(a.attname order by a.attname) as columns
  from pg_constraint k join pg_class c on c.oid=k.conrelid
  join pg_namespace n on n.oid=c.relnamespace
  join pg_attribute a on a.attrelid=c.oid and a.attnum=any(k.conkey)
  where k.contype='f' and k.confrelid='auth.users'::regclass
  group by n.nspname,c.relname,k.oid
)
select jsonb_build_object(
  'readOnly',true,
  'automaticDeletionReady',false,
  'targetMatched',(select count(*)=1 from target),
  'verifiedGoogleIdentity',exists(select 1 from auth.identities i join target t on t.id=i.user_id where i.provider='google' and lower(btrim(i.identity_data->>'email'))=lower(btrim(t.email)) and i.identity_data->>'email_verified'='true' and t.email_confirmed_at is not null),
  'authIdentities',(select count(*) from auth.identities where user_id=(select id from target)),
  'sessions',(select count(*) from auth.sessions where user_id=(select id from target)),
  'refreshTokens',(select count(*) from auth.refresh_tokens where user_id::text=(select id::text from target)),
  'activeMemberships',(select count(*) from memberships where active),
  'inactiveMemberships',(select count(*) from memberships where not active),
  'ownedGroups',coalesce((select jsonb_agg(jsonb_build_object('id',id,'otherRegisteredMembers',other_registered_members,'requiresSoleOwnerDecision',other_registered_members=0) order by id) from owned),'[]'::jsonb),
  'authoredRecords',(select count(*) from public.kitna_records where actor_id=(select id from target)),
  'authoredRevisions',(select count(*) from public.kitna_revisions where actor_id=(select id from target)),
  'authoredActivity',(select count(*) from public.kitna_activity where actor_id=(select id from target)),
  'pendingCommands',(select count(*) from kitna_private.commands where actor_id=(select id from target)),
  'legacyInvitations',(select count(*) from kitna_private.invites where created_by=(select id from target) or accepted_by=(select id from target)),
  'addressedGroupInvitations',(select count(*) from kitna_private.email_invites where created_by=(select id from target) or accepted_by=(select id from target) or lower(email)=(select lower(email) from target)),
  'friendInvitations',(select count(*) from kitna_private.friend_invites where sender_id=(select id from target) or accepted_by=(select id from target) or lower(email)=(select lower(email) from target)),
  'friendships',(select count(*) from kitna_private.friendships where first_user=(select id from target) or second_user=(select id from target)),
  'rateLimitEntries',(select count(*) from kitna_private.join_attempts where user_id=(select id from target)),
  'relatedReceiptMetadata',(select count(*) from public.kitna_receipt_metadata where group_id in (select id from related_groups)),
  'ownedStorageObjects',(select count(*) from storage.objects o where (to_jsonb(o)->>'owner_id')=(select id::text from target) or (to_jsonb(o)->>'owner')=(select id::text from target)),
  'authForeignKeys',coalesce((select jsonb_agg(jsonb_build_object('schema',schema_name,'table',table_name,'columns',columns) order by schema_name,table_name) from references_to_auth),'[]'::jsonb),
  'requiresContentReview',true,
  'warning','Counts are an inventory, not proof that free-text history, receipts, cached copies, provider logs or backups are erased. Follow ACCOUNT_DELETION_RUNBOOK.md.'
) as account_deletion_audit;
