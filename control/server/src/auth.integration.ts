import './env.js';
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {connect,rows} from './db.js';
import {Store} from './store.js';
import {hash,passwordHash} from './auth.js';

test('TiDB auth: username, password rotation, stale sessions and concurrent old-password login',async()=>{
 const db=connect(),id='qa_'+randomUUID().replaceAll('-','').slice(0,16),username=id,email=`${id}@example.invalid`;
 const store=new Store(db,id),live=new Store(db);
 const old='qa-old-'+randomUUID(),next='123';
 try {
  const [liveBefore]=await rows<{password_hash:string}>(db,"SELECT password_hash FROM admins WHERE id='owner'");
  await db.execute('INSERT INTO admins(id,username,email,password_hash) VALUES(?,?,?,?)',[id,username,email,await passwordHash(old)]);
  const a=await store.login(username.toUpperCase(),old),b=await store.login(email,old);
  assert.equal(await store.authenticate(a),id);assert.equal(await live.authenticate(a),null);
  assert.equal((await store.account()).username,username);
  await assert.rejects(store.changePassword(a,'wrong',next),/hiện tại/);assert.equal(await store.authenticate(a),id);
  await assert.rejects(store.changePassword(a,old,''),/trống/);
  await assert.rejects(store.changePassword(a,old,'x'.repeat(257)),/256/);
  const concurrent=await Promise.allSettled([store.login(username,old),store.changePassword(a,old,next)]);
  assert.equal(concurrent[1]!.status,'fulfilled');
  if(concurrent[0]!.status==='fulfilled')assert.equal(await store.authenticate(concurrent[0]!.value),null);
  assert.equal(await store.authenticate(a),null);assert.equal(await store.authenticate(b),null);
  assert.equal(await store.authorizedDigest(hash(a),'admin'),false);
  await assert.rejects(store.login(username,old),/không đúng/);
  await assert.rejects(store.changePassword(a,next,old),/hết hạn/);
  const fresh=await store.login(username,next);assert.equal(await store.authenticate(fresh),id);
  await store.changePassword(fresh,next,next);
  assert.equal(await store.authenticate(fresh),null);
  assert.equal(await store.authenticate(await store.login(username,next)),id);
  const [owner]=await rows<{n:number}>(db,"SELECT COUNT(*) AS n FROM admins WHERE id='owner'",[]);assert.equal(Number(owner!.n),1);
  const [liveAfter]=await rows<{password_hash:string}>(db,"SELECT password_hash FROM admins WHERE id='owner'");assert.equal(liveBefore!.password_hash===liveAfter!.password_hash,true);
 }finally {
  // Scope cleanup strictly to this generated QA account. Never change the live owner.
  await db.execute('DELETE FROM admin_sessions WHERE admin_id=?',[id]);
  await db.execute('DELETE FROM admins WHERE id=? AND username=?',[id,username]);
  await db.end();
 }
});
