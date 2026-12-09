import {test} from 'node:test';
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {packFrame,unpackFrame} from '../../shared/src/live-frame.js';
import {LiveRelay,type LivePeer} from './live.js';
import {LiveRate} from '../../web/app/live-rate.js';
const jpeg=new Uint8Array([255,216,0,0,255,217]);
const header=()=>({type:'live.frame',requestId:randomUUID(),frameId:randomUUID(),width:2560,height:1600,imageWidth:960,imageHeight:600,game:false});
test('binary validates envelope, metadata, JPEG and payload limits',()=>{const h=header(),packet=packFrame(h,jpeg);assert.deepEqual(unpackFrame(packet).header,h);for(const bad of [packet.slice(0,10),new Uint8Array(526345),packet.map((v,i)=>i===0?0:v),packet.slice(0,-1)])assert.throws(()=>unpackFrame(bad));assert.throws(()=>packFrame({...h,width:0},jpeg));assert.throws(()=>packFrame(h,new Uint8Array(524289)));});
test('binary source/request/expiry, single flight, backward compatibility and manual pacing',()=>{
 let time=1000;const relay=new LiveRelay(()=>time),sent:any[]=[],binary:Uint8Array[]=[],legacy:any[]=[],adminMessages:any[]=[];
 const device:LivePeer={role:'device',id:'qa',send:m=>sent.push(m)},admin:LivePeer={role:'admin',id:'owner',send:m=>adminMessages.push(m),sendBinary:b=>{binary.push(b);return true;}},old:LivePeer={role:'admin',id:'owner',send:m=>legacy.push(m)};
 relay.attach(device);relay.watch(admin,'qa',true);relay.watch(old,'qa');relay.message(admin,{type:'live.capture'});const request=sent.at(-1);relay.message(admin,{type:'live.capture'});assert.equal(sent.length,1);
 const h={...header(),requestId:request.requestId},packet=packFrame(h,jpeg);
 relay.binary({...device},packet);relay.binary(device,packFrame({...h,requestId:randomUUID()},jpeg));assert.equal(binary.length,0);relay.binary(device,packet);assert.equal(binary.length,1);assert.equal(legacy.at(-1).jpeg,Buffer.from(jpeg).toString('base64'));relay.binary(device,packet);assert.equal(binary.length,1);
 time+=500;relay.message(admin,{type:'live.capture'});assert.equal(sent.length,1);assert.equal(adminMessages.at(-1).type,'live.deferred');assert.equal(adminMessages.at(-1).retryAfter,550);
 relay.message(admin,{type:'live.acquire'});const leaseId=sent.at(-1).leaseId;relay.message(device,{type:'live.ready',leaseId,ok:true});relay.message(admin,{type:'live.capture'});assert.equal(sent.at(-1).type,'live.capture');const count=sent.length;
 time+=500;relay.message(admin,{type:'live.capture'});assert.equal(sent.length,count);time+=10001;relay.binary(device,packFrame({...header(),requestId:sent.at(-1).requestId},jpeg));assert.equal(binary.length,1);
 relay.revoke('qa');relay.message(admin,{type:'live.capture'});assert.equal(sent.filter(m=>m.type==='live.capture').length,2);
});
test('adaptive rate changes only after consecutive samples and idle or power cap wins',()=>{const r=new LiveRate(),now=Date.now();r.lastInput=now;assert.equal(r.interval(true,now),500);assert.equal(r.interval(false,now),1000);assert.equal(r.interval(true,now+16000),1000);assert.equal(r.interval(true,now+61000),2000);for(let n=0;n<3;n++)r.sample(801);assert.equal(r.level,1);for(let n=0;n<10;n++)r.sample(499);assert.equal(r.level,0);r.sample(100,true);assert.equal(r.interval(true,now),1000);});

import {imagePoint} from '../../web/app/live-point.js';
test('contain coordinates respect top/side bars, resize and portrait',()=>{const r={left:10,top:20,width:1000,height:1000};assert.equal(imagePoint(r,2000,1000,510,100),null);assert.deepEqual(imagePoint(r,2000,1000,510,520),{x:.5,y:.5});assert.equal(imagePoint(r,1000,2000,100,520),null);assert.deepEqual(imagePoint(r,1000,2000,510,520),{x:.5,y:.5});});
