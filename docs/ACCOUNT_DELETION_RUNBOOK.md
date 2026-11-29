# Kitna account deletion requests — operator runbook

Public request path: [mt-studio-dev.github.io/delete-account/](https://mt-studio-dev.github.io/delete-account/). Privacy policy: [mt-studio-dev.github.io/privacy/](https://mt-studio-dev.github.io/privacy/). Support receives user-sent mail at **official.mtstudio.dev@gmail.com**. The app only opens the instructions or composes a message for review; it never sends a request automatically.

This is a manual fulfillment procedure and a tested **read-only** inventory, not a generic deletion script or a deployed deletion RPC. No actual user account has been deleted as part of implementing it. No new production SQL is authorized by this document. A separate verified user request and reviewed maintenance plan are required before any destructive operation.

## Intake and verification

Record the request in a private support case, with only the information needed to fulfill it. Verify control of the account's Google email through a reply sent to that address and additional verification if necessary. Independently match the exact Supabase Auth UUID and verified Google identity. Do not trust an arbitrary UUID, display name, forwarded invitation, email in user-editable metadata or another member's assertion. Never ask for passwords, access/refresh tokens, full backups or identity documents in an initial request. For lost email access, resolve ownership separately; do not delete based on an unverified request.

Explain the proposed scope, timing and any necessary retention to the requester. There is no published automatic deadline or invented legal retention requirement. An outstanding group balance is information to reconcile, not a requirement to pay before a person may initiate a deletion request. Deleting Kitna does not delete their Google account.

## Inventory before planning

Use an authorized server/operator connection, never an Android key or public RPC. Keep the output private. Use a read-only transaction and set the independently verified values, then run [account_deletion_audit.sql](../supabase/operations/account_deletion_audit.sql):

```sql
begin transaction read only;
set local kitna.deletion_user_id = 'VERIFIED_AUTH_UUID';
set local kitna.deletion_email = 'VERIFIED_ACCOUNT_EMAIL';
-- Execute account_deletion_audit.sql in this same transaction.
rollback;
```

`targetMatched` and `verifiedGoogleIdentity` must both be true for the normal Google-account path. Otherwise stop and investigate verification. `automaticDeletionReady` is deliberately always false: matching identity does not authorize blindly removing shared records. The report counts active and former memberships, owned groups, record/revision/activity authorship, commands, invitations, friendships, sessions, refresh tokens and Storage ownership. It lists actual foreign keys referencing `auth.users`, so an unexpected schema dependency cannot be overlooked. Local tests run this query against all three exact Kitna migrations, with Auth/Storage stand-ins. They do not test a hosted deletion.

## Review each ledger and personal content

The deployed schema uses non-cascading foreign keys from group owners, participants, record/revision/activity actors, command history, invitations and friendships to `auth.users`. A direct Auth Delete User can fail. Do not add cascading deletes or drop constraints to make it succeed, and do not replace actor IDs with another real person's account: that falsifies authorship.

For each owned ledger with another active registered member, agree the new owner and use the existing owner/leave workflow where appropriate. Confirm ownership and invitation revocation on the server. If the requester is the only registered owner, make an explicit case decision: arrange a new authorized owner where other people still need the ledger, or remove the entire cloud ledger after confirming who is affected. Do not leave an inaccessible orphan or silently destroy other members' financial records. A local-only participant is not a sign-in identity that can take cloud ownership.

Inventory personal content beyond the account columns: participant names, emails in pending and accepted invitations, free-text group settings, expense descriptions/notes, comments, activity messages, current and historical receipt images and metadata, revisions, soft-deleted records and command fingerprints. Records written by *other* people can still contain the requester's personal information. Removing the author's own records alone is insufficient.

Prepare a case-specific, reviewed transaction/maintenance patch. Identify each item to delete or de-identify and the impact on all members' allocations. Preserve integer-paise totals and other members' accounting; do not create fake settlements or silently zero debts. If retaining shared non-identifying accounting requires a new structural actor representation, design and test it separately; the current Auth FK model has no built-in deleted-actor identity. Merely stripping email from an Auth row or banning sign-in is **not** completed account deletion. Do not claim this structural case is solved by the read-only tool.

For personal receipt images, remove the actual objects through the privileged Storage API after updating all current/history references in the reviewed plan. Deleting Storage catalog rows alone leaves object bytes behind. If a receipt must remain for another member, obtain and document the decision and remove personal content as appropriate; no blanket retention basis is implied. Supabase prevents deleting users who still own Storage objects. Resolve and verify object ownership first; do not assume deleting `auth.users` deletes receipt bytes. Keep the `kitna-receipts` bucket private.

## Sessions, writes and execution

Before executing the approved maintenance, prevent the verified account from creating new sessions and stop concurrent writes to affected ledgers using an authorized maintenance window or separately reviewed backend gate. Revoke its refresh sessions using current Supabase administrative controls. **Existing access JWTs can remain valid until expiry even after sign-out or Auth deletion.** Do not declare immediate revocation unless sensitive RPCs actually check live sessions. Current Kitna RPCs check identity/membership, not `auth.sessions`; remove the requester's active memberships, revoke all link/email invitations that could restore access, and keep the maintenance window until outstanding JWT lifetime has elapsed, or deploy a separately reviewed strict revocation gate. Do not publish or solicit a bearer token to perform this step.

Check all actual Auth FK dependencies in the inventory against the reviewed patch. Include `kitna_private.commands`, legacy invites, group codes for affected ownership, addressed invites, friendship rows/invites and join attempts. Make data mutations atomic where possible, with expected versions or explicit ledger locks. Bump appropriate group revisions/record versions so other members refresh; test retry/conflict behavior with old offline drafts. Storage and Auth API operations are not part of a single PostgreSQL transaction: stage them and verify each result, retain a private recovery plan, and do not mark the request complete after a partial failure.

Only after financial/identity references, personal content, invitations, Storage ownership and sessions are resolved should an authorized operator delete the actual Auth account via the current Supabase Auth administrative API. Re-run the read-only inventory and independent reference/content checks. Confirm authentication identity removal, no account relationships or accepted invitation identity remain, requester authorization is denied, unrelated members' totals/IDs/receipts remain correct, and no signed-out pending command can republish removed content. Keep minimal non-sensitive fulfillment evidence; do not save financial snapshots in a public repository.

## Backups and completion

The user can erase the local device book separately in Account → Settings after sign-out, and delete their own exported files. MT Studio cannot remotely erase other members' downloads, disconnected devices or exports. Identify any operator-created recovery copy, give it a case-specific access/expiry plan, and prevent a restore from resurrecting erased account data. Provider backups and technical logs follow the actual configured Supabase/Google/GitHub retention processes; inspect that configuration before stating a deadline. No universal instant backup purge is claimed.

Reply to the verified requester only after checking the result, explaining what was deleted, what remains and why, and copies beyond MT Studio's control. Account freezing, ownership transfer or deletion of the login alone is not completion. This flow provides a real support request channel; Play Console acceptance, all jurisdictional obligations and a successful real-account fulfillment are not claimed by these pages or local tests.

Sources reviewed 29 November 2026: [Supabase managing users](https://supabase.com/docs/guides/auth/managing-user-data#deleting-users), [sessions](https://supabase.com/docs/guides/auth/sessions), [Play account deletion options](https://support.google.com/googleplay/android-developer/answer/13327111), [Play User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311). Recheck current documentation before an actual operation.
