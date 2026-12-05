import {test} from 'node:test';
import assert from 'node:assert/strict';
import {buildApp} from './app.js';
import {Store,Problem,photoValid} from './store.js';
import {PHOTO_BYTES} from '@loot/shared';
import {WebSocket} from 'ws';
import {once} from 'node:events';
const adminToken='admin-test-token-1234567890';
const deviceToken='device-test-token-1234567890';
test('login accepts username and legacy email without accepting mixed or extra fields',async()=>{
 const identifiers:string[]=[];const fake={login:async(name:string)=>{identifiers.push(name);return adminToken;}};
 const app=await buildApp(fake as unknown as Store,'https://example.com');
 try {
  for(const payload of [{username:'admin',password:'a-password-long-enough'},{email:'owner@example.com',password:'a-password-long-enough'}])assert.equal((await app.inject({method:'POST',url:'/auth/login',payload})).statusCode,200);
  for(const payload of [{username:'admin',email:'owner@example.com',password:'test'},{username:'admin',password:'test',role:'admin'},{username:'<script>',password:'test'}])assert.equal((await app.inject({method:'POST',url:'/auth/login',payload})).statusCode,400);
  assert.deepEqual(identifiers,['admin','owner@example.com']);
 }finally{await app.close();}
});
test('password change requires admin auth, current password and valid new length',async()=>{
 let changed=0;const fake={authenticate:async(t:string)=>t===adminToken?'owner':null,account:async()=>({username:'admin'}),changePassword:async(credential:string,current:string,next:string)=>{assert.equal(credential,adminToken);assert.equal(next,'123');if(current!=='current-password')throw new Problem(400,'Mật khẩu hiện tại không đúng');changed++;}};
 const app=await buildApp(fake as unknown as Store,'https://example.com');
 const payload={currentPassword:'current-password',newPassword:'123'};
 try {
  assert.equal((await app.inject({method:'POST',url:'/auth/password',payload})).statusCode,401);
  assert.equal((await app.inject({method:'POST',url:'/auth/password',headers:{authorization:`Bearer ${deviceToken}`},payload})).statusCode,401);
  const headers={authorization:`Bearer ${adminToken}`};
  for(const newPassword of ['', 'x'.repeat(257)])assert.equal((await app.inject({method:'POST',url:'/auth/password',remoteAddress:'127.0.0.2',headers,payload:{...payload,newPassword}})).statusCode,400);
  assert.equal((await app.inject({method:'POST',url:'/auth/password',headers,payload:{...payload,currentPassword:'wrong'}})).statusCode,400);
  assert.equal((await app.inject({method:'POST',url:'/auth/password',headers,payload})).statusCode,200);
  assert.equal(changed,1);assert.deepEqual((await app.inject({url:'/auth/account',headers})).json(),{username:'admin'});
 }finally{await app.close();}
});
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
test('password rotation closes admin sockets and leaves device sockets connected',async()=>{
 let valid=true;const fake={authenticate:async(t:string,d=false)=>t===(d?deviceToken:adminToken)&&(d||valid)?(d?'device-A':'owner'):null,authorizedDigest:async(_digest:string,role:string)=>role==='device'||valid,changePassword:async()=>{valid=false;}};
 const app=await buildApp(fake as unknown as Store,'https://example.com');const sockets:WebSocket[]=[];
 try {
  const address=await app.listen({host:'127.0.0.1',port:0});
  for(const role of ['admin','device']) {
   const ticket=await app.inject({method:'POST',url:'/realtime/ticket',headers:{authorization:`Bearer ${role==='admin'?adminToken:deviceToken}`},payload:{role}});
   const socket=new WebSocket(address.replace('http:','ws:')+'/realtime?ticket='+ticket.json().ticket,{origin:'https://example.com'});sockets.push(socket);await once(socket,'message');
  }
  const closed=once(sockets[0]!,'close');
  assert.equal((await app.inject({method:'POST',url:'/auth/password',headers:{authorization:`Bearer ${adminToken}`},payload:{currentPassword:'current-test-password',newPassword:'new-test-password'}})).statusCode,200);
  const [code]=await closed;assert.equal(code,4001);assert.equal(sockets[1]!.readyState,WebSocket.OPEN);
 }finally{for(const socket of sockets)socket.terminate();await app.close();}
});
