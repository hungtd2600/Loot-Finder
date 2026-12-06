import {test} from 'node:test';
import assert from 'node:assert/strict';
import {configSchema,expiration,isExpired,mayAcknowledge,online,createCommand,telemetry} from './protocol.js';
test('resource steps and non-negative integer battle target match APK',()=>{
 const valid={profileId:'default',gold:1000000,elixir:600000,dark:10000,battleLimit:0};
 assert.equal(configSchema.safeParse(valid).success,true);
 for(const change of [{gold:1475000},{dark:10500},{battleLimit:-1},{battleLimit:1.5}]) assert.equal(configSchema.safeParse({...valid,...change}).success,false);
});
test('start, resume and photos expire; stops survive extended offline periods',()=>{
 for(const type of ['START','RESUME','PHOTO'] as const) {const expiresAt=expiration(type,10);assert.equal(isExpired({expiresAt},120010),true);}
 for(const type of ['STOP_NOW','STOP_AFTER_BATTLE','CONFIG'] as const) assert.equal(isExpired({expiresAt:expiration(type,10)},99e12),false);
});
test('acknowledgments cannot regress or revive canceled actions',()=>{
 assert.equal(mayAcknowledge('received','completed'),true);
 assert.equal(mayAcknowledge('executing','received'),false);
 assert.equal(mayAcknowledge('superseded','executing'),false);
 assert.equal(mayAcknowledge('completed','completed'),true);
});
test('configuration payload cannot masquerade as control action',()=>{
 const c={id:'f23ad1d9-b1cc-443e-8e0a-123456789abc',sessionId:null,type:'CONFIG'};
 assert.equal(createCommand.safeParse(c).success,false);
 assert.equal(createCommand.safeParse({...c,type:'START'}).success,true);
});
test('stale telemetry is not shown as online',()=>{
 assert.equal(online(null,100000),false);assert.equal(online(1000,91000),false);assert.equal(online(1000,90000),true);
});

test('old APK telemetry remains valid and new wake/update capabilities are bounded',()=>{
 const old={version:1,sessionId:null,phase:'PAUSED',desired:'PAUSED',completed:0,house:0,configRevision:0,pendingRevision:0,ready:false,missing:[],profiles:[],config:null,message:''};
 assert.equal(telemetry.safeParse(old).success,true);
 const latest={...old,configReady:true,screenState:'WAKEABLE',capabilities:['wake','live','update'],apkVersion:'0.5.4',apkVersionCode:13,updateState:'WAIT_SYNC',updateMessage:'Waiting for newer commands'};
 assert.equal(telemetry.safeParse(latest).success,true);
 assert.equal(telemetry.safeParse({...latest,apkVersionCode:-1}).success,false);
 assert.equal(telemetry.safeParse({...latest,screenState:'UNLOCK_WITH_PIN'}).success,false);
 assert.equal(telemetry.safeParse({...latest,updateMessage:'x'.repeat(501)}).success,false);
});
