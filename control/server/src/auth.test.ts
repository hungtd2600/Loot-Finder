import {test} from 'node:test';
import assert from 'node:assert/strict';
import {passwordHash,checkPassword,token,hash} from './auth.js';
test('password hashing salts independently and rejects wrong credentials',async()=>{
 const p='test-only-password-not-production';const a=await passwordHash(p);const b=await passwordHash(p);
 assert.notEqual(a,b);assert.equal(await checkPassword(p,a),true);assert.equal(await checkPassword(p+'x',a),false);
 await assert.rejects(passwordHash('short'));
});
test('device credentials are high entropy and persisted only by digest',()=>{
 const a=token();assert.notEqual(a,token());assert.equal(hash(a).length,64);assert.notEqual(hash(a),a);
});
