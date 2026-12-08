import {test} from 'node:test';
import assert from 'node:assert/strict';
import {prepareLiveDevice} from '../../web/app/live-connection.js';

test('viewer wakes through the durable API and waits for APK acknowledgment without starting farming',async()=>{
 const calls:{url:string;method:string;body:any}[]=[];let reads=0;
 const fetcher:typeof fetch=async(url,init)=>{calls.push({url:String(url),method:init?.method??'GET',body:init?.body?JSON.parse(String(init.body)):undefined});return Response.json(String(url).endsWith('/connect')?{jobId:'wake-job'}:++reads===1?{state:'queued'}:{state:'completed',result:{screen:'AWAKE'}});};
 await prepareLiveDevice('tablet',new AbortController().signal,{fetcher,pollMs:1});
 assert.equal(calls[0]!.url,'/api/control/admin/devices/tablet/live/connect');assert.equal(calls[0]!.method,'POST');assert.ok(calls[0]!.body.id);
 assert.equal(reads,2);assert.equal(calls.some(c=>/commands|acquire/.test(c.url)),false);
});

test('secure lock or failed wake surfaces APK reason rather than waiting for pictures forever',async()=>{
 let i=0;const fetcher:typeof fetch=async()=>Response.json(++i===1?{jobId:'wake-job'}:{state:'rejected',result:{error:'Cần mở khóa thủ công'}});
 await assert.rejects(prepareLiveDevice('tablet',new AbortController().signal,{fetcher}),/Cần mở khóa thủ công/);
});

test('hidden/unmounted viewer cancels preparation before transmitting a wake request',async()=>{
 const controller=new AbortController();controller.abort();let calls=0;const fetcher:typeof fetch=async()=>{calls++;return Response.json({})};
 await assert.rejects(prepareLiveDevice('tablet',controller.signal,{fetcher}),/Đã hủy/);assert.equal(calls,0);
});

test('offline wake is bounded and can be retried explicitly',async()=>{
 const fetcher:typeof fetch=async(url)=>Response.json(String(url).endsWith('/connect')?{jobId:'wake-job'}:{state:'queued'});
 await assert.rejects(prepareLiveDevice('tablet',new AbortController().signal,{fetcher,pollMs:5,timeoutMs:15}),/Hết thời gian chờ/);
});
