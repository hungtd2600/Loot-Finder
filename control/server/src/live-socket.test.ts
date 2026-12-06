import {test} from 'node:test';
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {WebSocket} from 'ws';
import {once} from 'node:events';
import {buildApp} from './app.js';
import {Store} from './store.js';

test('authenticated websocket relays ephemeral frames, pause ACK, manual input and STOP cancellation',async()=>{
 const deviceId=randomUUID(),adminKey='test-admin-key-1234567890',deviceKey='test-device-key-1234567890';
 let photos=0;
 const fake={authenticate:async(t:string,d=false)=>t===(d?deviceKey:adminKey)?(d?deviceId:'owner'):null,authorizedDigest:async()=>true,
  device:async(id:string)=>{assert.equal(id,deviceId);return {id,revoked:false};},photo:async()=>{photos++;},enqueue:async(id:string,payload:any)=>({...payload,deviceId:id,state:'queued'})};
 const app=await buildApp(fake as unknown as Store,'https://example.com');const sockets:WebSocket[]=[];
 try {
  const address=await app.listen({host:'127.0.0.1',port:0});
  async function connect(role:'admin'|'device'){
   const r=await app.inject({method:'POST',url:'/realtime/ticket',headers:{authorization:`Bearer ${role==='device'?deviceKey:adminKey}`},payload:{role}});assert.equal(r.statusCode,200);
   const socket=new WebSocket(address.replace('http:','ws:')+'/realtime?ticket='+r.json().ticket,{origin:'https://example.com'});sockets.push(socket);
   const messages:any[]=[];socket.on('message',raw=>messages.push(JSON.parse(raw.toString())));await once(socket,'open');
   return {socket,send:(v:unknown)=>socket.send(JSON.stringify(v)),next:async(type:string)=>{
    const until=Date.now()+2000;while(Date.now()<until){const i=messages.findIndex(m=>m.type===type);if(i>=0)return messages.splice(i,1)[0];await new Promise(r=>setTimeout(r,5));}throw Error('Missing '+type);
   }};
  }
  const d=await connect('device'),a=await connect('admin');
  a.send({type:'live.watch',deviceId});await a.next('live.watching');
  a.send({type:'live.capture'});const request=await d.next('live.capture');const frameId=randomUUID();
  d.send({type:'live.frame',requestId:request.requestId,frameId,width:2304,height:1440,game:true,jpeg:Buffer.from([255,216,0,0,255,217]).toString('base64')});
  assert.equal((await a.next('live.frame')).frameId,frameId);assert.equal(photos,0);
  a.send({type:'live.acquire'});const acquire=await d.next('live.acquire');assert.equal((await a.next('live.lease')).ready,false);
  d.send({type:'live.ready',leaseId:acquire.leaseId,ok:true});assert.equal((await a.next('live.lease')).ready,true);
  const gesture={type:'live.input',id:randomUUID(),leaseId:acquire.leaseId,frameId,sequence:1,kind:'tap',x:.4,y:.4};a.send(gesture);
  const forwarded=await d.next('live.input');assert.equal(forwarded.id,gesture.id);assert.equal(forwarded.width,2304);
  d.send({type:'live.ack',leaseId:acquire.leaseId,id:gesture.id,ok:true});assert.equal((await a.next('live.ack')).ok,true);
  const stop=await app.inject({method:'POST',url:`/admin/devices/${deviceId}/commands`,headers:{authorization:`Bearer ${adminKey}`},payload:{id:randomUUID(),type:'STOP_NOW',sessionId:null}});assert.equal(stop.statusCode,200);
  assert.equal((await d.next('live.cancel')).leaseId,acquire.leaseId);await a.next('live.ended');
  a.send({...gesture,id:randomUUID(),sequence:2});assert.equal((await a.next('live.error')).message,'Phiên điều khiển không còn hợp lệ');assert.equal(photos,0);
 }finally{for(const s of sockets)s.terminate();await app.close();}
});
