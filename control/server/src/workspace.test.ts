import {test} from 'node:test';
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import Fastify from 'fastify';
import {workspaceRoutes} from './workspace.js';
import type {Store} from './store.js';

test('wake acknowledgment updates admin only: never sends FCM back to the device or restarts its live socket',async()=>{
 const app=Fastify(),notifications:unknown[][]=[],updates:unknown[][]=[];
 const store={db:{execute:async(...args:unknown[])=>{updates.push(args);return [[]]}}} as unknown as Store;
 await workspaceRoutes(app,store,async()=>{},async()=>'authenticated-device',(...args)=>notifications.push(args));
 try{
  const response=await app.inject({method:'POST',url:'/device/workspace/'+randomUUID(),payload:{state:'completed',result:{screen:'AWAKE'}}});
  assert.equal(response.statusCode,200);assert.equal(updates.length,1);assert.deepEqual(notifications,[['authenticated-device',false]]);
 }finally{await app.close();}
});
