# Group member details, removal and email invitations

The Android member sheet opens one person at a time. Local people require only a name. Removing a person keeps their stable identity and historical allocations, repayments, revisions and receipts; the person is excluded from new expense defaults. Repayments can still settle a former member's balance.

Shared removal reuses the deployed owner-authorized `kitna_remove_member(group_id, participant_id)`. It marks the participant inactive and revokes their invitations. It does not delete the participant or change financial allocations. The owner cannot remove themself; the existing Leave group flow handles ownership. Members and outsiders cannot remove people. A removed registered account cannot use a general link/code to bypass authorization. The client waits for queued changes to be synchronized or explicitly discarded before removal.

Editing an active unclaimed member's email is an explicit **Save & invite** action. It reuses `kitna_invite_email`, which is already deployed in protocol 3. That RPC locks the group, requires its owner, normalizes the address, preserves the same participant ID, prevents duplicate email bindings and refuses to reassign a participant connected to another account. Replacing an unaccepted address revokes earlier pending links for that slot. No email/SMS is sent automatically and no account is claimed until the recipient explicitly accepts with the verified addressed identity. A shared member's invitation email is never copied into an unrelated global friend record merely because a sheet was opened.

## Prepared protocol 4 update — not deployed

New additive migration: `supabase/migrations/202612020001_member_management.sql`. The three earlier migrations are unchanged. This migration has **not** been applied to the hosted production project; it needs separate explicit deployment authorization.

It adds `kitna_member_details(p_group_id uuid, p_participant_id uuid)`. The caller must be an active authorized group member. The result is:

```json
{"participantId":"...","email":null,"emailSource":null,"canEditEmail":false,"status":"joined","expiresAt":null}
```

`status` is `joined`, `invited`, `local` or `left`. The owner may read the private invitation address already attached to that group slot; a member may read their own verified account email. Other members receive no email or expiry. Joined-account identity is never editable. `canEditEmail` requires an owner, an active unclaimed participant and an unarchived group. Expired/revoked invitations no longer produce `invited` status. There is no account directory lookup or public table grant.

The update also accepts optional boolean `inactive` on an initial shared import participant. It validates all historical records against their original stable identities, then marks former people inactive within the same transaction. It never creates email invitations for inactive slots, and the sharing owner must remain active. Retrying the same durable command preserves the same IDs and state.

Finally, the existing expense validator is replaced in place, retaining its prior financial validation and adding a role guard. New expenses cannot include inactive payers or split participants. An edit can preserve, alter amounts for or remove an inactive person's role only if that person already holds that exact payer/share role in the saved expense. It cannot add a new role for a former member. Historical imports and repayments remain supported. This is enforced by the server, not only filtered in the editor.

`kitna_status` reports `schemaVersion: 4`, `memberDetailsReady: true` and `inactiveParticipantsReady: true`. On older deployments the client keeps removal and explicit owner email invitations available, but returns no other person's contact email from local guesses. The signed-in member can still read their own account email. Sharing a local ledger containing former members, or sending an already queued import with inactive participant flags, is blocked until the server advertises support. The local book and durable queued operation are retained, avoiding silent reactivation by a legacy server.

## Verification and deployment

`cd supabase/tests; npm test` runs actual local PostgreSQL through the existing PGlite harness. All **60 tests passed**, including seven new member-management tests for authorization/privacy, pending-email replacement, immutable joined identity, removal and rejoining, expense role guards, inactive imports with receipt/history preservation, transaction rollback and migration reapplication. Auth and Storage catalogs are local stand-ins; this is not a hosted or two-account device test. Three Android coordinator integration tests cover the v3 fallback, v4 read API and durable legacy-server gate; the central Gradle run reports their actual results separately.

The Supabase CLI is absent in this workspace, so the additive migration was prepared and exercised locally without a remote schema operation or new dependency. An authorized operator should review the exact migration, apply it transactionally after protocol 3, then check the v4 flags, authenticated/anonymous function grants and the member-sheet flows with two real accounts. Recheck pre/post group, participant, record, revision and receipt counts. Do not reset the database or alter deployed migration files. There is no deployment or real-account verification claim for protocol 4 yet.
