import './env.js';
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {connect,rows} from './db.js';
import {Store} from './store.js';
import {hash} from './auth.js';
import {telemetry} from '@loot/shared';

test('real TiDB: pairing, durable commands, isolation, replay, photo retention, revocation',async()=>{
 const db=connect(),store=new Store(db),ids:string[]=[],codes:string[]=[];let login='';
 try {
  login=await store.login(process.env.ADMIN_EMAIL!,process.env.ADMIN_PASSWORD!);
  assert.equal(await store.authenticate(login),'owner');
  const pair=await store.pairing();codes.push(pair.code);
  const a=await store.pair(pair.code,'QA - integration A','test-only');ids.push(a.id);
  await assert.rejects(store.pair(pair.code,'QA - duplicate','test-only'));
  const another=await store.pairing();codes.push(another.code);
  const b=await store.pair(another.code,'QA - integration B','test-only');ids.push(b.id);
  assert.equal(await store.authenticate(a.credential,true),a.id);
  assert.equal(await store.authenticate(a.credential),null);
  const cfg={profileId:'default',gold:1000000,elixir:1000000,dark:10000,battleLimit:2};
  await store.telemetry(a.id,telemetry.parse({version:1,sessionId:'qa-session',phase:'LOOT',desired:'RUNNING',completed:0,house:1,configRevision:0,pendingRevision:0,ready:true,missing:[],profiles:[{id:'default',name:'QA',missing:[]}],config:cfg,message:'Test fixture only'}));
  const input={id:randomUUID(),type:'START' as const,sessionId:'qa-session'};
  const concurrent=await Promise.allSettled(Array.from({length:3},()=>store.enqueue(a.id,input)));
  for(const result of concurrent)if(result.status==='rejected')throw result.reason;
  const same=concurrent.map(r=>(r as PromiseFulfilledResult<Awaited<ReturnType<Store['enqueue']>>>).value);
  assert.equal(new Set(same.map(c=>c.revision)).size,1);
  const stop=await store.enqueue(a.id,{id:randomUUID(),type:'STOP_NOW',sessionId:'qa-session'});
  assert.equal(stop.expiresAt,null);assert.equal((await store.commands(a.id,true)).some(c=>c.id===input.id),false);
  await assert.rejects(store.ack(b.id,stop.id,'completed',''),/Không tìm thấy/);
  await store.ack(a.id,stop.id,'completed','QA stopped');
  assert.equal((await store.ack(a.id,stop.id,'received','late')).state,'completed');
  const c=await store.enqueue(a.id,{id:randomUUID(),type:'CONFIG',sessionId:'qa-session',config:cfg});
  const reordered={battleLimit:2,dark:10000,elixir:1000000,gold:1000000,profileId:'default'};
  assert.equal((await store.enqueue(a.id,{id:c.id,type:'CONFIG',sessionId:'qa-session',config:reordered})).id,c.id);
  const fresh=connect();try {assert.ok((await new Store(fresh).commands(a.id,true)).some(v=>v.id===c.id));}finally{await fresh.end();}
  const event={id:randomUUID(),at:Date.now(),sessionId:'qa-session',phase:'QA',message:'fixture',commandId:null};
  await store.events(a.id,[event,event]);assert.equal((await store.logs(a.id,Date.now()+1000)).length,1);
  const jpeg=Buffer.from([255,216,255,217]);const info={capturedAt:Date.now(),sessionId:'qa-session',phase:'QA',reason:'Integration fixture'};
  const photoId=randomUUID();await store.photo(a.id,jpeg,info,photoId);await store.photo(a.id,jpeg,info,photoId);
  assert.equal((await store.photos(a.id)).length,1);
  await assert.rejects(store.image(b.id,photoId),/Ảnh không tồn tại/);
  for(let i=0;i<50;i++)await store.photo(a.id,jpeg,{...info,capturedAt:Date.now()});
  assert.equal((await store.photos(a.id)).length,50);
  const uploads=await Promise.allSettled(Array.from({length:3},()=>store.photo(a.id,jpeg,{...info,capturedAt:Date.now()})));
  for(const result of uploads)if(result.status==='rejected')throw result.reason;
  const [count]=await rows<{n:number}>(db,'SELECT COUNT(*) AS n FROM device_photos WHERE device_id=?',[a.id]);assert.equal(Number(count!.n),50);
  const [first]=await rows<{id:string}>(db,'SELECT id FROM device_photos WHERE device_id=? LIMIT 1',[a.id]);
  await db.execute('UPDATE device_photos SET received_at=? WHERE id=?',[Date.now()-8*86400000,first!.id]);
  await assert.rejects(store.image(a.id,first!.id),/hết hạn/);
  await store.prunePhotos(a.id);assert.equal((await store.photos(a.id)).length,49);
  const [offline]=await rows<{id:string}>(db,'SELECT id FROM device_photos WHERE device_id=? LIMIT 1',[a.id]);
  await db.execute('UPDATE device_photos SET captured_at=? WHERE id=?',[Date.now()-8*86400000,offline!.id]);
  await assert.rejects(store.image(a.id,offline!.id),/hết hạn/);
  assert.equal((await store.photos(a.id)).length,48);await store.prunePhotos(a.id);
  await store.revoke(a.id);assert.equal(await store.authenticate(a.credential,true),null);
 }finally {
  for(const id of ids){for(const table of ['commands','device_events','device_photos','run_sessions'])await db.execute(`DELETE FROM ${table} WHERE device_id=?`,[id]);await db.execute("DELETE FROM devices WHERE id=? AND name LIKE 'QA - %'",[id]);}
  for(const code of codes)await db.execute('DELETE FROM pairing_codes WHERE digest=?',[hash(code)]);
  if(login)await store.logout(login);
  await db.end();
 }
});
