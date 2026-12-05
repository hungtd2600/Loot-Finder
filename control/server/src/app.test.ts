import {test} from 'node:test';
import assert from 'node:assert/strict';
import {buildApp} from './app.js';
import {Store,photoValid} from './store.js';
import {PHOTO_BYTES} from '@loot/shared';
import {WebSocket} from 'ws';
import {once} from 'node:events';
const adminToken='admin-test-token-1234567890';
const deviceToken='device-test-token-1234567890';
test('admin and device endpoints reject unauthenticated/cross-role requests',async()=>{
 const fake={authenticate:async(t:string,d=false)=>t===(d?deviceToken:adminToken)?(d?'device-A':'owner'):null,devices:async()=>[]};
 const app=await buildApp(fake as unknown as Store,'https://example.com');
 try {
  assert.equal((await app.inject('/health')).statusCode,200);
  assert.equal((await app.inject('/admin/devices')).statusCode,401);
  assert.equal((await app.inject({url:'/admin/devices',headers:{authorization:`Bearer ${deviceToken}`}})).statusCode,401);
  assert.equal((await app.inject({url:'/admin/devices',headers:{authorization:`Bearer ${adminToken}`}})).statusCode,200);
  assert.equal((await app.inject({method:'POST',url:'/device/sync',headers:{authorization:`Bearer ${adminToken}`},payload:{}})).statusCode,401);
 }finally{await app.close();}
});
test('device acknowledgment is bound to authenticated identity, not payload',async()=>{
 let called=false;
 const fake={authenticate:async()=> 'device-A',ack:async(deviceId:string)=>{assert.equal(deviceId,'device-A');called=true;return {state:'completed'};}};
 const app=await buildApp(fake as unknown as Store,'https://example.com');
 try {
  const url='/device/commands/40bfc322-16a6-4df1-b461-123456789abc/ack';
  const headers={authorization:`Bearer ${deviceToken}`};
  assert.equal((await app.inject({method:'POST',url,headers,payload:{state:'completed',deviceId:'device-B'}})).statusCode,400);
  assert.equal(called,false);
  assert.equal((await app.inject({method:'POST',url,headers,payload:{state:'completed'}})).statusCode,200);assert.equal(called,true);
 }finally{await app.close();}
});
test('photo input enforces type and byte limit before storing',()=>{
 assert.equal(photoValid(Buffer.from([0xff,0xd8,0xff,0xd9])),true);
 assert.equal(photoValid(Buffer.from('not-an-image')),false);
 const huge=Buffer.alloc(PHOTO_BYTES+1);huge[0]=255;huge[1]=216;huge[huge.length-2]=255;huge[huge.length-1]=217;
 assert.equal(photoValid(huge),false);
});
test('telemetry does not wake its sender into an infinite sync loop',async()=>{
 const fake={authenticate:async()=> 'device-A',authorizedDigest:async()=>true,telemetry:async()=>{},commands:async()=>[]};
 const app=await buildApp(fake as unknown as Store,'https://example.com');
 let socket:WebSocket|undefined;
 try {
  const address=await app.listen({host:'127.0.0.1',port:0});
  const reply=await app.inject({method:'POST',url:'/realtime/ticket',headers:{authorization:`Bearer ${deviceToken}`},payload:{role:'device'}});
  socket=new WebSocket(address.replace('http:','ws:')+'/realtime?ticket='+reply.json().ticket);
  let messages=0;socket.on('message',()=>messages++);
  await once(socket,'message');
  const body={version:1,sessionId:null,phase:'PAUSED',desired:'PAUSED',completed:0,house:0,configRevision:0,pendingRevision:0,ready:false,missing:[],profiles:[],config:null,message:''};
  assert.equal((await app.inject({method:'POST',url:'/device/sync',headers:{authorization:`Bearer ${deviceToken}`},payload:body})).statusCode,200);
  await new Promise(resolve=>setTimeout(resolve,50));assert.equal(messages,1);
 }finally{socket?.terminate();await app.close();}
});
