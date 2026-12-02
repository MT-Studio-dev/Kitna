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
const migration=await readFile(new URL('../migrations/202612020001_member_management.sql',import.meta.url),'utf8');
await db.exec(migration);
const owner=randomUUID(),friend=randomUUID(),stranger=randomUUID();
for (const [id,email] of [[owner,'owner@example.test'],[friend,'friend@example.test'],[stranger,'stranger@example.test']]) {
  await db.query('insert into auth.users(id,email,email_confirmed_at) values($1,$2,now())',[id,email]);
  await db.query("insert into auth.identities(user_id,provider,identity_data) values($1,'google',$2)",[id,{email,email_verified:true}]);
}
const types={kitna_status:[],kitna_share_group:['uuid','jsonb','jsonb','jsonb'],kitna_member_details:['uuid','uuid'],kitna_invite_email:['uuid','uuid','text','text'],kitna_invite:['uuid','uuid'],kitna_accept_invite:['text'],kitna_accept_group_email:['uuid'],kitna_remove_member:['uuid','uuid'],kitna_group_code:['uuid'],kitna_apply:['uuid','uuid','text','uuid','bigint','jsonb'],kitna_sync:['jsonb']};
async function as(id,role='authenticated') { await db.exec('reset role');await db.query("select set_config('request.jwt.claim.sub',$1,false)",[id??'']);await db.exec('set role '+role); }
async function rpc(name,args=[]) { const signature=types[name];return (await db.query(`select public.${name}(${args.map((_,i)=>'$'+(i+1)+'::'+signature[i]).join(',')}) data`,args.map((v,i)=>signature[i]==='jsonb'?JSON.stringify(v):v))).rows[0].data; }
async function admin(sql,args=[]) {await db.exec('reset role');return db.query(sql,args);}
async function denied(action,code='42501'){await assert.rejects(action,e=>e.code===code);}
async function share(others=[]) {await as(owner);const id=randomUUID(),self=randomUUID();const snapshot=await rpc('kitna_share_group',[randomUUID(),{id,name:'Trip',kind:'Trip'},[{id:self,name:'Owner',isSelf:true},...others],[]]);return {id,self,snapshot};}
function bill(g,peer,id=randomUUID()){return {id,groupId:g.id,description:'Dinner',amount:10001,payers:{[g.self]:10001},shares:{[g.self]:5001,[peer]:5000},category:'Food',date:'2026-12-02',splitMode:'Equal',splitWeights:{},receipts:[],notes:'History',deleted:false};}
async function apply(g,kind,payload,version=0){return rpc('kitna_apply',[randomUUID(),g.id,kind,payload.id,version,payload]);}
after(()=>db.close());

test('v4 capability and member-details authorization never expose a directory',async()=>{
  await as(null,'anon');const status=await rpc('kitna_status');assert.equal(status.schemaVersion,4);assert.equal(status.memberDetailsReady,true);assert.equal(status.inactiveParticipantsReady,true);
  await denied(()=>rpc('kitna_member_details',[randomUUID(),randomUUID()]));
  const g=await share([{id:randomUUID(),name:'Local'}]);
  await as(stranger);await denied(()=>rpc('kitna_member_details',[g.id,g.self]));
  await as(owner);await denied(()=>rpc('kitna_member_details',[g.id,randomUUID()]),'22023');
  const self=await rpc('kitna_member_details',[g.id,g.self]);assert.equal(self.email,'owner@example.test');assert.equal(self.emailSource,'account');assert.equal(self.canEditEmail,false);
  const local=await rpc('kitna_member_details',[g.id,g.snapshot.participants.find(p=>!p.userId).id]);assert.equal(local.email,null);assert.equal(local.status,'local');assert.equal(local.canEditEmail,true);
  await denied(()=>db.query('select * from kitna_private.email_invites'));
});

test('only owner reads an entered invitation email and acceptance never reassigns historical identity',async()=>{
  const slot=randomUUID(),g=await share([{id:slot,name:'Rahul'}]);
  await rpc('kitna_invite_email',[g.id,slot,'Rahul','friend@example.test']);
  const contact=await rpc('kitna_member_details',[g.id,slot]);assert.equal(contact.email,'friend@example.test');assert.equal(contact.emailSource,'invitation');assert.equal(contact.status,'invited');
  await as(friend);const joined=await rpc('kitna_accept_group_email',[g.id]);assert.equal(joined.myParticipantId,slot);
  const own=await rpc('kitna_member_details',[g.id,slot]);assert.equal(own.email,'friend@example.test');assert.equal(own.emailSource,'account');assert.equal(own.canEditEmail,false);
  const ownerContact=await rpc('kitna_member_details',[g.id,g.self]);assert.equal(ownerContact.email,null);assert.equal(ownerContact.expiresAt,null);assert.equal(ownerContact.canEditEmail,false);
  await denied(()=>rpc('kitna_invite_email',[g.id,g.self,'Owner','stranger@example.test']));
  await as(owner);await denied(()=>rpc('kitna_invite_email',[g.id,slot,'Rahul','stranger@example.test']),'22023');
  assert.equal((await rpc('kitna_member_details',[g.id,slot])).status,'joined');
});

test('editing a pending address reuses its slot, revokes old targeted links and never auto-claims',async()=>{
  const slot=randomUUID(),g=await share([{id:slot,name:'Local'}]);const historical=bill(g,slot);await apply(g,'expense',historical);
  await rpc('kitna_invite_email',[g.id,slot,'Local','friend@example.test']);
  const oldLink=(await rpc('kitna_invite',[g.id,slot])).token;
  const snapshot=await rpc('kitna_invite_email',[g.id,slot,'Untrusted rename','stranger@example.test']);
  assert.equal(snapshot.participants.length,2);assert.equal(snapshot.participants.find(p=>p.id===slot).name,'Local');assert.equal(snapshot.participants.find(p=>p.id===slot).userId,null);assert.deepEqual(snapshot.records[0].payload,historical);
  await as(friend);await denied(()=>rpc('kitna_accept_group_email',[g.id]));await denied(()=>rpc('kitna_accept_invite',[oldLink]),'22023');
  await as(stranger);const before=await rpc('kitna_sync',[{}]);assert.ok(!before.memberGroupIds.includes(g.id));
  assert.equal((await rpc('kitna_accept_group_email',[g.id])).myParticipantId,slot);
});

test('removal retains allocations and revokes reads, writes and general-link rejoining',async()=>{
  const slot=randomUUID(),g=await share([{id:slot,name:'Friend',email:'friend@example.test'}]);
  await as(friend);await rpc('kitna_accept_group_email',[g.id]);await as(owner);
  const historical=bill(g,slot);await apply(g,'expense',historical);
  await denied(()=>rpc('kitna_remove_member',[g.id,g.self]),'22023');
  await as(stranger);await denied(()=>rpc('kitna_remove_member',[g.id,slot]));await as(owner);
  const removed=await rpc('kitna_remove_member',[g.id,slot]);assert.equal(removed.participants.find(p=>p.id===slot).active,false);assert.deepEqual(removed.records[0].payload,historical);
  assert.equal((await rpc('kitna_member_details',[g.id,slot])).status,'left');assert.equal((await rpc('kitna_member_details',[g.id,slot])).canEditEmail,false);
  const code=(await rpc('kitna_group_code',[g.id])).code;
  await as(friend);await denied(()=>rpc('kitna_member_details',[g.id,g.self]));assert.ok((await rpc('kitna_accept_invite',[code])).error);
  assert.ok(!(await rpc('kitna_sync',[{}])).memberGroupIds.includes(g.id));
});

test('inactive expense role guards preserve editable history and allow repayments to former people',async()=>{
  const slot=randomUUID(),g=await share([{id:slot,name:'Local'}]);const historical=bill(g,slot);await apply(g,'expense',historical);await rpc('kitna_remove_member',[g.id,slot]);
  await denied(()=>apply(g,'expense',bill(g,slot)),'22023');
  await denied(()=>apply(g,'expense',{...historical,payers:{[slot]:10001}},1),'22023');
  const edited=await apply(g,'expense',{...historical,notes:'Corrected'},1);assert.equal(edited.records[0].version,2);
  const removedRole={...historical,notes:'Corrected',shares:{[g.self]:10001}};await apply(g,'expense',removedRole,2);
  await denied(()=>apply(g,'expense',historical,3),'22023');
  const repayment={id:randomUUID(),groupId:g.id,from:slot,to:g.self,amount:100,method:'Cash',date:'2026-12-02',reference:'',deleted:false};
  const paid=await apply(g,'settlement',repayment);assert.deepEqual(paid.records.find(r=>r.kind==='settlement').payload,repayment);
});

test('sharing inactive history preserves IDs, allocations and receipts without sending email invitations',async()=>{
  await as(owner);const id=randomUUID(),self=randomUUID(),slot=randomUUID(),command=randomUUID(),g={id,self};
  const photo={id:'receipt',name:'receipt.jpg',mimeType:'image/jpeg',sha256:'a'.repeat(64),sizeBytes:100};
  const historical={...bill(g,slot),receipts:[photo]};
  const participants=[{id:self,name:'Owner',isSelf:true},{id:slot,name:'Former',inactive:true,email:'stranger@example.test'}];
  const records=[{kind:'expense',id:historical.id,payload:historical}];
  const imported=await rpc('kitna_share_group',[command,{id,name:'History'},participants,records]);
  assert.equal(imported.participants.find(p=>p.id===slot).active,false);assert.deepEqual(imported.records[0].payload,historical);
  assert.equal((await rpc('kitna_member_details',[id,slot])).email,null);
  const retry=await rpc('kitna_share_group',[command,{id,name:'History'},participants,records]);assert.deepEqual(retry.participants,imported.participants);
  const count=(await admin('select count(*) n from kitna_private.email_invites where group_id=$1',[id])).rows[0].n;assert.equal(count,0);
  assert.deepEqual((await admin('select metadata from public.kitna_receipt_metadata where group_id=$1',[id])).rows[0].metadata,photo);
});

test('invalid inactive flags and inactive self roll back and v4 reapplication preserves data',async()=>{
  await as(owner);
  for(const flag of [true,'true',null]) {
    const id=randomUUID();const participant={id:randomUUID(),name:'Self',isSelf:true,inactive:flag};
    await denied(()=>rpc('kitna_share_group',[randomUUID(),{id,name:'Bad'},[participant],[]]),'22023');
    assert.equal((await admin('select count(*) n from public.kitna_groups where id=$1',[id])).rows[0].n,0);await as(owner);
  }
  const before=(await admin('select count(*) n from public.kitna_records')).rows[0].n;await db.exec(migration);
  assert.equal((await admin('select count(*) n from public.kitna_records')).rows[0].n,before);
  await as(owner);await denied(()=>db.query("select kitna_private.validate_record($1,'expense',$2,'{}',true)",[randomUUID(),randomUUID()]));
});
