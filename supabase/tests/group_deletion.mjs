import { PGlite } from '@electric-sql/pglite';
import { pgcrypto } from '@electric-sql/pglite/contrib/pgcrypto';
import { readFile } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
import { test, after } from 'node:test';

const db = new PGlite({ extensions: { pgcrypto } });
await db.exec(`create role anon nologin; create role authenticated nologin;
create schema auth;
create table auth.users(id uuid primary key,email text,email_confirmed_at timestamptz,raw_user_meta_data jsonb default '{}');
create table auth.identities(id uuid primary key default gen_random_uuid(),user_id uuid references auth.users(id),provider text,identity_data jsonb);
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
grant usage on schema auth to anon,authenticated; grant execute on function auth.uid() to anon,authenticated;
create schema storage;
create table storage.buckets(id text primary key,name text,public boolean,file_size_limit bigint,allowed_mime_types text[]);
create table storage.objects(id uuid primary key default gen_random_uuid(),bucket_id text references storage.buckets(id),name text not null,metadata jsonb default '{}',unique(bucket_id,name));
alter table storage.objects enable row level security; grant usage on schema public,storage to anon,authenticated; grant select,insert,update,delete on storage.objects to authenticated;`);

for (const name of ['202611240001_shared_groups.sql','202611240002_invitation_codes.sql','202611250001_simplified_collaboration.sql']) await db.exec(await readFile(new URL('../migrations/'+name,import.meta.url),'utf8'));
const migration=await readFile(new URL('../migrations/20261202183301_group_deletion.sql',import.meta.url),'utf8');
await db.exec(migration);
await db.exec(await readFile(new URL("../migrations/20261203010101_activity_record_links.sql",import.meta.url),"utf8"));
const owner=randomUUID(),peer=randomUUID(),outsider=randomUUID();
for(const id of [owner,peer,outsider])await db.query('insert into auth.users(id,email,email_confirmed_at) values($1,$2,now())',[id,id+'@example.test']);
const types={kitna_share_group:['uuid','jsonb','jsonb','jsonb'],kitna_status:[],kitna_set_group_deleted:['uuid','uuid','bigint','bigint','boolean'],kitna_invite:['uuid','uuid'],kitna_accept_invite:['text'],kitna_sync:['jsonb'],kitna_apply:['uuid','uuid','text','uuid','bigint','jsonb']};
async function as(id,role='authenticated'){await db.exec('reset role');await db.query("select set_config('request.jwt.claim.sub',$1,false)",[id??'']);await db.exec('set role '+role);}
async function rpc(name,args=[]){const t=types[name];return (await db.query(`select public.${name}(${args.map((_,i)=>'$'+(i+1)+'::'+t[i]).join(',')}) data`,args.map((v,i)=>t[i]==='jsonb'?JSON.stringify(v):v))).rows[0].data;}
async function denied(action,code='42501'){await assert.rejects(action,e=>e.code===code);}
async function share(){await as(owner);const id=randomUUID(),self=randomUUID(),other=randomUUID();const bill={id:randomUUID(),groupId:id,description:'History retained',amount:200,payers:{[self]:200},shares:{[self]:100,[other]:100},category:'General',date:'2026-12-02',splitMode:'Equal',receipts:[],notes:'',deleted:false};
const snapshot=await rpc('kitna_share_group',[randomUUID(),{id,name:'Deletion test',kind:'Trip'},[{id:self,name:'Owner',isSelf:true},{id:other,name:'Peer'}],[{kind:'expense',id:bill.id,payload:bill}]]);await db.exec('reset role');await db.query('update public.kitna_participants set user_id=$1 where id=$2',[peer,other]);await as(owner);return {id,self,other,bill,snapshot:await rpc('kitna_sync',[{}]).then(r=>r.groups.find(g=>g.group.id===id))};}
after(()=>db.close());
const deletionArgs = (snapshot, deleted, command = randomUUID()) =>
  [command, snapshot.group.id, snapshot.group.version, snapshot.revision, deleted];

test('standalone capability preserves protocol3 and denies anonymous nonowner and outsider deletion', async () => {
  await as(null, 'anon');
  const status = await rpc('kitna_status');
  assert.equal(status.schemaVersion, 3);
  assert.equal(status.groupDeletionReady, true);
  await denied(() => rpc('kitna_set_group_deleted', [randomUUID(), randomUUID(), 1, 1, true]));
  const g = await share();
  await as(peer);
  await denied(() => rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, true)));
  await as(outsider);
  await denied(() => rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, true)));
});

test('owner deletion retains exact financial records and membership and syncs tombstone to another member', async () => {
  const g = await share();
  const command = randomUUID();
  const deleted = await rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, true, command));
  assert.equal(deleted.group.deleted, true);
  assert.equal(deleted.group.version, g.snapshot.group.version + 1);
  assert.equal(deleted.revision, g.snapshot.revision + 1);
  assert.deepEqual(deleted.records, g.snapshot.records);
  assert.deepEqual(deleted.participants, g.snapshot.participants);
  assert.ok(deleted.activity.some(a => a.message === 'Deleted the group'));
  const retry = await rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, true, command));
  assert.equal(retry.group.version, deleted.group.version);
  assert.equal(retry.revision, deleted.revision);
  await denied(() => rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, false, command)), '22023');
  // A command cannot be reused with a different reviewed financial revision.
  await denied(() => rpc('kitna_set_group_deleted', deletionArgs({...g.snapshot, revision: g.snapshot.revision + 1}, true, command)), '22023');
  await as(peer);
  const sync = await rpc('kitna_sync', [{}]);
  assert.ok(sync.memberGroupIds.includes(g.id));
  assert.equal(sync.groups.find(s => s.group.id === g.id).group.deleted, true);
  assert.deepEqual(sync.groups.find(s => s.group.id === g.id).records, g.snapshot.records);
});

test('stale deletion is rejected and owner restore brings back exact records and blocks old-client resurrection', async () => {
  const g = await share();
  await denied(() => rpc('kitna_set_group_deleted', [randomUUID(), g.id, 999, g.snapshot.revision, true]), '40001');
  await denied(() => rpc('kitna_set_group_deleted', [randomUUID(), g.id, g.snapshot.group.version, null, true]), '40001');
  const deleted = await rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, true));
  await denied(() => rpc('kitna_apply', [randomUUID(), g.id, 'group', g.id, deleted.group.version, {id: g.id, name: 'Old client', kind: 'Trip', deleted: false}]), '22023');
  await denied(() => rpc('kitna_apply', [randomUUID(), g.id, 'expense', g.bill.id, 1, {...g.bill, description: 'Must not write'}]), '22023');
  const restored = await rpc('kitna_set_group_deleted', deletionArgs(deleted, false));
  assert.equal(restored.group.deleted, false);
  assert.deepEqual(restored.records, g.snapshot.records);
  assert.deepEqual(restored.participants, g.snapshot.participants);
  await rpc('kitna_apply', [randomUUID(), g.id, 'expense', g.bill.id, 1, {...g.bill, description: 'Restored editable'}]);
});

test('peer financial writes invalidate a settled snapshot even when the settings version is unchanged', async () => {
  const g = await share();
  const payment = {id: randomUUID(), groupId: g.id, from: g.other, to: g.self, amount: 100, method: 'Cash', date: '2026-12-02', deleted: false, reference: ''};
  const settled = await rpc('kitna_apply', [randomUUID(), g.id, 'settlement', payment.id, 0, payment]);
  await as(peer);
  const newBill = {...g.bill, id: randomUUID(), description: 'Added on another phone', payers: {[g.other]: 200}};
  const changed = await rpc('kitna_apply', [randomUUID(), g.id, 'expense', newBill.id, 0, newBill]);
  assert.equal(changed.group.version, settled.group.version);
  assert.ok(changed.revision > settled.revision);
  await as(owner);
  await denied(() => rpc('kitna_set_group_deleted', deletionArgs(settled, true)), '40001');
  const refreshed = (await rpc('kitna_sync', [{}])).groups.find(s => s.group.id === g.id);
  assert.notEqual(refreshed.group.deleted, true);
  assert.ok(refreshed.records.some(r => r.id === newBill.id));
  const deleted = await rpc('kitna_set_group_deleted', deletionArgs(refreshed, true));
  assert.equal(deleted.group.deleted, true);
  assert.deepEqual(deleted.records, refreshed.records);
});

test('deletion revokes pending invitations and cannot be bypassed by adding or rejoining members', async () => {
  const g = await share();
  const generic = (await rpc('kitna_invite', [g.id, null])).token;
  await rpc('kitna_set_group_deleted', deletionArgs(g.snapshot, true));
  await denied(() => rpc('kitna_invite', [g.id, null]), '22023');
  await as(outsider);
  await denied(() => rpc('kitna_accept_invite', [generic]), '22023');
});

test('migration safely reapplies without changing records and removes the unsafe old overload', async () => {
  await db.exec('reset role');
  const before = (await db.query('select count(*)::int n from public.kitna_records')).rows[0].n;
  // Model upgrading a deployment that previously exposed settings-only deletion.
  await db.exec(`create function public.kitna_set_group_deleted(uuid,uuid,bigint,boolean)
    returns jsonb language sql security definer as $$ select '{}'::jsonb $$;
    grant execute on function public.kitna_set_group_deleted(uuid,uuid,bigint,boolean) to authenticated;`);
  await db.exec(migration);
  assert.equal((await db.query('select count(*)::int n from public.kitna_records')).rows[0].n, before);
  const signatures = (await db.query(`select
    to_regprocedure('public.kitna_set_group_deleted(uuid,uuid,bigint,boolean)')::text old,
    has_function_privilege('anon','public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean)','EXECUTE') anon_allowed,
    has_function_privilege('authenticated','public.kitna_set_group_deleted(uuid,uuid,bigint,bigint,boolean)','EXECUTE') member_allowed`)).rows[0];
  assert.equal(signatures.old, null);
  assert.equal(signatures.anon_allowed, false);
  assert.equal(signatures.member_allowed, true);
  await as(null, 'anon');
  const s = await rpc('kitna_status');
  assert.equal(s.schemaVersion, 3);
  assert.equal(s.groupDeletionReady, true);
});

test('shared activity links to exact records even when descriptions match', async () => {
  const g = await share();
  const bill = {...g.bill, id: randomUUID()};
  const added = await rpc('kitna_apply', [randomUUID(), g.id, 'expense', bill.id, 0, bill]);
  assert.ok(added.activity.some(entry => entry.expenseId === bill.id));
  const payment = {id:randomUUID(), groupId:g.id, from:g.other, to:g.self, amount:50, method:'Cash', date:'2026-12-02', deleted:false, reference:''};
  await rpc('kitna_apply', [randomUUID(), g.id, 'settlement', payment.id, 0, payment]);
  await as(peer);
  const shared = (await rpc('kitna_sync', [{}])).groups.find(group => group.group.id === g.id);
  assert.ok(shared.activity.some(entry => entry.settlementId === payment.id && !entry.expenseId));
});
