import { PGlite } from '@electric-sql/pglite';
import { pgcrypto } from '@electric-sql/pglite/contrib/pgcrypto';
import { readFile } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
import { test, after } from 'node:test';

// Exact deployed Kitna migration FKs. Supabase's own Auth and Storage catalogs
// are local stand-ins: no real Google session, Storage bytes or hosted account.
const db = new PGlite({ extensions: { pgcrypto } });
await db.exec(`create role anon nologin; create role authenticated nologin;
create schema auth;
create table auth.users(id uuid primary key,email text,email_confirmed_at timestamptz,raw_user_meta_data jsonb default '{}');
create table auth.identities(id uuid primary key default gen_random_uuid(),user_id uuid references auth.users(id),provider text,identity_data jsonb);
create table auth.sessions(id uuid primary key default gen_random_uuid(),user_id uuid references auth.users(id));
create table auth.refresh_tokens(id bigserial primary key,user_id text);
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
grant usage on schema auth to anon,authenticated; grant execute on function auth.uid() to anon,authenticated;
create schema storage;
create table storage.buckets(id text primary key,name text,public boolean,file_size_limit bigint,allowed_mime_types text[]);
create table storage.objects(id uuid primary key default gen_random_uuid(),bucket_id text references storage.buckets(id),name text not null,owner uuid,owner_id text,metadata jsonb default '{}',unique(bucket_id,name));
alter table storage.objects enable row level security; grant usage on schema public,storage to anon,authenticated; grant select,insert,update,delete on storage.objects to authenticated;`);
for (const name of ['202611240001_shared_groups.sql','202611240002_invitation_codes.sql','202611250001_simplified_collaboration.sql']) await db.exec(await readFile(new URL('../migrations/'+name, import.meta.url),'utf8'));
const audit = await readFile(new URL('../operations/account_deletion_audit.sql',import.meta.url),'utf8');
const user=randomUUID(), peer=randomUUID(), other=randomUUID(), solo=randomUUID(), shared=randomUUID();
for (const [id,email] of [[user,'requester@example.test'],[peer,'peer@example.test'],[other,'other@example.test']]) {
  await db.query('insert into auth.users(id,email,email_confirmed_at) values($1,$2,now())',[id,email]);
  await db.query("insert into auth.identities(user_id,provider,identity_data) values($1,'google',$2)",[id,{email,email_verified:true}]);
}
for (const id of [solo,shared]) await db.query("insert into public.kitna_groups(id,owner_id,settings) values($1,$2,'{}')",[id,user]);
for (const [group,account,active] of [[solo,user,true],[shared,user,true],[shared,peer,true],[shared,other,false]]) await db.query('insert into public.kitna_participants(id,group_id,name,user_id,active) values($1,$2,$3,$4,$5)',[randomUUID(),group,'Private name',account,active]);
await db.query('insert into auth.sessions(user_id) values($1)',[user]);
await db.query('insert into auth.refresh_tokens(user_id) values($1)',[user]);
await db.query("insert into public.kitna_records(group_id,kind,id,payload,actor_id) values($1,'expense',$2,$3,$4)",[shared,randomUUID(),{amount:10001,notes:'Private content'},user]);
await db.query("insert into public.kitna_revisions(group_id,expense,reason,time,actor_id) values($1,'{}','Old',1,$2)",[shared,user]);
await db.query("insert into storage.objects(bucket_id,name,owner_id) values('kitna-receipts',$1,$2)",[shared+'/receipt.jpg',user]);
await db.query("insert into public.kitna_receipt_metadata(group_id,id,metadata) values($1,'receipt','{}')",[shared]);
await db.query("insert into kitna_private.friend_invites(id,sender_id,invitee_name,email,token,token_hash,accepted_by) values($1,$2,'A','requester@example.test','token','hash',$3)",[randomUUID(),peer,user]);
await db.query("select set_config('kitna.deletion_user_id',$1,false)",[user]);
await db.query("select set_config('kitna.deletion_email','requester@example.test',false)");
after(()=>db.close());

test('deletion inventory identifies exact account dependencies, sole-owner decisions and private receipt ownership',async()=>{
  const data=(await db.query(audit)).rows[0].account_deletion_audit;
  assert.equal(data.targetMatched,true); assert.equal(data.verifiedGoogleIdentity,true);
  assert.equal(data.automaticDeletionReady,false); assert.equal(data.requiresContentReview,true);
  assert.equal(data.sessions,1); assert.equal(data.refreshTokens,1); assert.equal(data.authoredRecords,1);
  assert.equal(data.authoredRevisions,1); assert.equal(data.ownedStorageObjects,1); assert.equal(data.relatedReceiptMetadata,1);
  assert.equal(data.friendInvitations,1);
  assert.equal(data.ownedGroups.find(g=>g.id===solo).requiresSoleOwnerDecision,true);
  assert.equal(data.ownedGroups.find(g=>g.id===shared).otherRegisteredMembers,1);
  assert.equal(data.ownedGroups.find(g=>g.id===shared).requiresSoleOwnerDecision,false);
  for (const table of ['kitna_groups','kitna_participants','kitna_records','kitna_revisions','kitna_activity','commands','invites','email_invites','friend_invites','friendships','join_attempts']) assert.ok(data.authForeignKeys.some(k=>k.table===table),table);
  assert.equal(JSON.stringify(data).includes('Private content'),false);
  assert.equal(JSON.stringify(data).includes('requester@example.test'),false);
});

test('inventory cannot modify data and wrong verified email never selects another account',async()=>{
  const before=await db.query('select (select count(*) from auth.users) users,(select payload from public.kitna_records limit 1) payload');
  await db.exec('begin transaction read only');
  await db.query(audit);
  await db.exec('rollback');
  const after=await db.query('select (select count(*) from auth.users) users,(select payload from public.kitna_records limit 1) payload');
  assert.deepEqual(after.rows,before.rows);
  await db.query("select set_config('kitna.deletion_email','wrong@example.test',false)");
  const invalid=(await db.query(audit)).rows[0].account_deletion_audit;
  assert.equal(invalid.targetMatched,false); assert.equal(invalid.verifiedGoogleIdentity,false);
  assert.equal(invalid.authoredRecords,0); assert.equal(invalid.ownedStorageObjects,0);
  await db.query("select set_config('kitna.deletion_email','requester@example.test',false)");
  await assert.rejects(()=>db.query('delete from auth.users where id=$1',[user]),e=>e.code==='23503');
});

test('inventory is operator-only and cannot be exposed by an authenticated app role',async()=>{
  await db.exec('set role authenticated');
  await assert.rejects(()=>db.query(audit),e=>e.code==='42501');
  await db.exec('reset role');
});
