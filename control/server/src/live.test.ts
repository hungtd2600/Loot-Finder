import {test} from 'node:test';
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {LiveRelay,type LivePeer} from './live.js';
function fixture(){
 let time=1000;const relay=new LiveRelay(()=>time);
 const peer=(role:'device'|'admin',id:string)=>{const messages:any[]=[];const p:LivePeer={role,id,send:m=>messages.push(m)};relay.attach(p);return {p,messages};};
 const d=peer('device','device-A'),a=peer('admin','owner'),b=peer('admin','owner');relay.watch(a.p,d.p.id);
 const frame=(game=true)=>{relay.message(a.p,{type:'live.capture'});const requestId=d.messages.at(-1).requestId;const frameId=randomUUID();relay.message(d.p,{type:'live.frame',requestId,frameId,width:2304,height:1440,game,jpeg:Buffer.from([255,216,0,0,255,217]).toString('base64')});return frameId;};
 const acquire=()=>{relay.message(a.p,{type:'live.acquire'});const leaseId=d.messages.at(-1).leaseId;return leaseId;};
 return {relay,d,a,b,frame,acquire,advance:(n:number)=>time+=n};
}
test('watching and receiving frames never acquires control or pauses farmer',()=>{
 const f=fixture(),id=f.frame();assert.equal(f.a.messages.at(-1).frameId,id);assert.equal(f.d.messages.some(m=>m.type==='live.acquire'),false);
});

test('slow screenshot survives periodic refresh instead of being superseded every two seconds',()=>{
 const f=fixture();f.relay.message(f.a.p,{type:'live.capture'});const requestId=f.d.messages.at(-1).requestId,count=f.d.messages.length;
 f.advance(2000);f.relay.message(f.a.p,{type:'live.capture'});f.advance(2000);f.relay.message(f.a.p,{type:'live.capture'});
 assert.equal(f.d.messages.length,count);const frameId=randomUUID();
 f.relay.message(f.d.p,{type:'live.frame',requestId,frameId,width:2304,height:1440,game:false,jpeg:'/9gAAP/Z'});
 assert.equal(f.a.messages.at(-1).frameId,frameId);
});

test('failed screenshot permits retry and an expired screenshot cannot replace the current request',()=>{
 const f=fixture();f.relay.message(f.a.p,{type:'live.capture'});const old=f.d.messages.at(-1).requestId;
 f.relay.message(f.d.p,{type:'live.error',message:'Display is asleep'});f.advance(2000);f.relay.message(f.a.p,{type:'live.capture'});
 assert.notEqual(f.d.messages.at(-1).requestId,old);const next=f.d.messages.at(-1).requestId;
 f.advance(10001);f.relay.message(f.a.p,{type:'live.capture'});assert.notEqual(f.d.messages.at(-1).requestId,next);
 const count=f.a.messages.length;f.relay.message(f.d.p,{type:'live.frame',requestId:next,frameId:randomUUID(),width:2304,height:1440,game:false,jpeg:'/9gAAP/Z'});assert.equal(f.a.messages.length,count);
});

test('offline viewer learns when device reconnects without inheriting a manual lease',()=>{
 const messages:any[]=[],relay=new LiveRelay();const admin:LivePeer={role:'admin',id:'owner',send:m=>messages.push(m)};
 relay.watch(admin,'sleeping');assert.equal(messages.at(-1).connected,false);
 const sent:any[]=[],device:LivePeer={role:'device',id:'sleeping',send:m=>sent.push(m)};relay.attach(device);
 assert.deepEqual(messages.at(-1),{type:'live.available',connected:true});assert.equal(sent.length,0);
 relay.message(admin,{type:'live.capture'});assert.equal(sent.at(-1).type,'live.capture');
 relay.detach(device);assert.ok(messages.some(m=>m.type==='live.available'&&m.connected===false));
 assert.equal(sent.some(m=>m.type==='live.acquire'),false);
});

test('auto-refresh preserves a recent frame while the user finishes a pointer gesture',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 f.advance(2000);f.frame();
 f.relay.message(f.a.p,{type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'swipe',x:.4,y:.4,toX:.5,toY:.5,duration:500});
 assert.equal(f.d.messages.at(-1).type,'live.input');assert.equal(f.d.messages.at(-1).frameId,frameId);
});
test('input waits for pause ACK and rejects competing admin window',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();
 const value={type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'tap',x:.4,y:.6};
 f.relay.message(f.a.p,value);assert.equal(f.a.messages.at(-1).type,'live.error');
 f.relay.watch(f.b.p,'device-A');f.relay.message(f.b.p,{type:'live.acquire'});assert.equal(f.b.messages.at(-1).type,'live.error');
 f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});f.relay.message(f.a.p,value);assert.equal(f.d.messages.at(-1).type,'live.input');
});
test('input is ordered, one at a time, ACK-bound and never replayed',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 const first={type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'tap',x:0,y:1};
 f.relay.message(f.a.p,first);const count=f.d.messages.length;
 f.relay.message(f.a.p,first);assert.equal(f.d.messages.length,count);
 f.relay.message(f.d.p,{type:'live.ack',leaseId,id:'wrong',ok:true});
 f.relay.message(f.a.p,{...first,id:randomUUID(),sequence:2});assert.equal(f.d.messages.length,count);
 f.relay.message(f.d.p,{type:'live.ack',leaseId,id:first.id,ok:true});
 const readyMessages=f.a.messages.filter(m=>m.type==='live.lease').length;f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});assert.equal(f.a.messages.filter(m=>m.type==='live.lease').length,readyMessages);
 f.relay.message(f.a.p,{...first,id:randomUUID(),sequence:2});assert.equal(f.d.messages.length,count+1);
});
test('expired/stale frames and off-screen coordinates cannot reach device',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});const count=f.d.messages.length;
 const value={type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'swipe',x:0,y:1,toX:2,toY:0,duration:500};
 f.relay.message(f.a.p,value);assert.equal(f.d.messages.length,count);
 f.advance(5001);f.relay.message(f.a.p,{...value,toX:1});assert.equal(f.d.messages.length,count);
});
test('STOP fences old input and old release, no auto-resume on disconnect',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 f.relay.invalidate('device-A');const count=f.d.messages.length;
 f.relay.message(f.a.p,{type:'live.release',leaseId});assert.equal(f.d.messages.length,count);
 f.relay.message(f.a.p,{type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'home'});assert.equal(f.d.messages.length,count);
 f.relay.detach(f.a.p);assert.equal(f.d.messages.some(m=>m.type==='live.release'),false);
});
test('lease and in-flight timeout cancel only, device reconnect cannot inherit owner',()=>{
 const f=fixture(),leaseId=f.acquire();f.advance(15001);f.relay.tick();assert.equal(f.d.messages.at(-1).type,'live.cancel');
 f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});assert.notEqual(f.a.messages.at(-1).type,'live.lease');
});
test('unrequested and cross-device frames are not shown',()=>{
 const f=fixture(),before=f.a.messages.length;
 f.relay.message(f.d.p,{type:'live.frame',requestId:randomUUID(),frameId:randomUUID(),width:200,height:100,game:true,jpeg:'/9gAAP/Z'});
 assert.equal(f.a.messages.length,before);
 const other:LivePeer={role:'device',id:'device-B',send:()=>{}};f.relay.attach(other);
 f.relay.message(other,{type:'live.ready',leaseId:f.acquire(),ok:true});assert.equal(f.a.messages.at(-1).ready,false);
});
test('only explicit release after pause ACK resumes; pending gestures block release',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.a.p,{type:'live.release',leaseId});assert.notEqual(f.d.messages.at(-1).type,'live.release');
 f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 const id=randomUUID();f.relay.message(f.a.p,{type:'live.input',id,leaseId,frameId,sequence:1,kind:'home'});
 f.relay.message(f.a.p,{type:'live.release',leaseId});assert.notEqual(f.d.messages.at(-1).type,'live.release');
 f.relay.message(f.d.p,{type:'live.ack',id,leaseId,ok:true});f.relay.message(f.a.p,{type:'live.release',leaseId});assert.equal(f.d.messages.at(-1).type,'live.release');
});

test('device local Stop aborts owner control without resuming and stale ACK cannot revive it',()=>{
 const f=fixture(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 f.relay.message(f.d.p,{type:'live.abort',leaseId});assert.equal(f.a.messages.at(-1).type,'live.ended');
 f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 assert.equal(f.d.messages.some(m=>m.type==='live.release'),false);assert.equal(f.a.messages.at(-1).type,'live.ended');
});

test('in-flight timeout, device replacement and rotated credentials never inherit a lease',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 f.relay.message(f.a.p,{type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'home'});
 f.advance(10001);f.relay.tick();assert.equal(f.d.messages.at(-1).type,'live.cancel');
 f.relay.message(f.a.p,{type:'live.acquire'});const oldLease=f.d.messages.at(-1).leaseId;
 const messages:any[]=[];f.relay.attach({role:'device',id:'device-A',send:m=>messages.push(m)});
 f.relay.message(f.d.p,{type:'live.ready',leaseId:oldLease,ok:true});assert.equal(messages.length,0);
 assert.ok(f.a.messages.some(m=>m.type==='live.ended'&&m.leaseId===oldLease));
});

test('manual gestures can operate outside game but still require a fresh leased frame',()=>{
 const f=fixture(),frameId=f.frame(false),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 f.relay.message(f.a.p,{type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'double',x:.4,y:.5});
 assert.equal(f.d.messages.at(-1).kind,'double');
 f.relay.message(f.d.p,{type:'live.ack',leaseId,id:f.d.messages.at(-1).id,ok:true});
 f.advance(5001);f.relay.message(f.a.p,{type:'live.input',id:randomUUID(),leaseId,frameId,sequence:2,kind:'back'});
 assert.equal(f.a.messages.at(-1).type,'live.error');
});
test('long drag completion budget is separate from freshness at admission',()=>{
 const f=fixture(),frameId=f.frame(),leaseId=f.acquire();f.relay.message(f.d.p,{type:'live.ready',leaseId,ok:true});
 f.relay.message(f.a.p,{type:'live.input',id:randomUUID(),leaseId,frameId,sequence:1,kind:'drag',x:.2,y:.3,toX:.8,toY:.5,duration:10000});
 assert.equal(f.d.messages.at(-1).kind,'drag');f.advance(11000);f.relay.tick();assert.notEqual(f.a.messages.at(-1).type,'live.ended');
 f.advance(3001);f.relay.tick();assert.equal(f.a.messages.at(-1).type,'live.ended');
});
