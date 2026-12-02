-- Read-only capability and permission checks; returns no personal data.
select jsonb_build_object(
  'anonymousDeletionDenied',not has_function_privilege('anon','public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean)','EXECUTE'),
  'authenticatedDeletionAllowed',has_function_privilege('authenticated','public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean)','EXECUTE'),
  'oldDeletionOverloadAbsent',to_regprocedure('public.kitna_set_group_deleted(uuid,uuid,bigint,boolean)') is null,
  'settingsGuardPrivate',not has_function_privilege('authenticated','kitna_private.guard_deleted_group_settings()','EXECUTE'),
  'writeGuardPrivate',not has_function_privilege('authenticated','kitna_private.guard_deleted_group_write()','EXECUTE'),
  'publicStatusUsesInvokerRights',(select not prosecdef from pg_proc where oid='public.kitna_status()'::regprocedure)
) as permissions;
