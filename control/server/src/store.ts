import type { Pool,PoolConnection } from 'mysql2/promise';
import { randomInt,randomUUID } from 'node:crypto';
import {isDeepStrictEqual} from 'node:util';
import {z} from 'zod';
import {type Command,type Telemetry,createCommand,expiration,isControl,mayAcknowledge,RETENTION_MS,PHOTO_COUNT,PHOTO_BYTES} from '@loot/shared';
import {rows,transaction,json} from './db.js';
import {hash,token,checkPassword,passwordHash} from './auth.js';

export class Problem extends Error {constructor(public status:number,message:string){super(message);}}
interface DeviceRow {id:string;name:string;model:string;created_at:number;last_seen:number|null;revoked_at:number|null;revision:number;telemetry:unknown;}
interface CommandRow {id:string;device_id:string;revision:number;type:Command['type'];session_id:string|null;config:unknown;created_at:number;expires_at:number|null;state:Command['state'];message:string;}
function command(r:CommandRow):Command {return {id:r.id,deviceId:r.device_id,revision:Number(r.revision),type:r.type,sessionId:r.session_id,config:json(r.config),createdAt:Number(r.created_at),expiresAt:r.expires_at===null?null:Number(r.expires_at),state:r.state,message:r.message};}
export function photoValid(image:Buffer) {return image.length>=4&&image.length<=PHOTO_BYTES&&image[0]===0xff&&image[1]===0xd8&&image.at(-2)===0xff&&image.at(-1)===0xd9;}
export class Store {
 constructor(public db:Pool,private readonly ownerId='owner') {}
 async login(identifier:string,password:string) {
  return transaction(this.db,async db=>{
   // Lock the account through session creation so an old-password login cannot
   // race password rotation and create a valid session after revocation.
   const normalized=identifier.trim().toLowerCase();
   const [owner]=await rows<{password_hash:string}>(db,'SELECT password_hash FROM admins WHERE id=? AND (username=? OR email=?) FOR UPDATE',[this.ownerId,normalized,normalized]);
   const record=owner?.password_hash??'00000000000000000000000000000000:'+ '00'.repeat(64);
   const ok=await checkPassword(password,record);
   if(!owner||!ok) throw new Problem(401,'Tên đăng nhập hoặc mật khẩu không đúng');
   const value=token();await db.execute('INSERT INTO admin_sessions(digest,expires_at,admin_id) VALUES(?,?,?)',[hash(value),Date.now()+7*86400000,this.ownerId]);
   return value;
  });
 }
 async account() {
  const [owner]=await rows<{username:string}>(this.db,'SELECT username FROM admins WHERE id=?',[this.ownerId]);
  if(!owner)throw new Problem(401,'Cần đăng nhập');return owner;
 }
 async changePassword(credential:string,currentPassword:string,newPassword:string) {
  if(newPassword.length<1||newPassword.length>256)throw new Problem(400,'Mật khẩu mới không được để trống hoặc dài quá 256 ký tự');
  const nextHash=await passwordHash(newPassword);
  await transaction(this.db,async db=>{
   const [owner]=await rows<{password_hash:string}>(db,'SELECT password_hash FROM admins WHERE id=? FOR UPDATE',[this.ownerId]);
   const [session]=await rows(db,'SELECT digest FROM admin_sessions WHERE digest=? AND admin_id=? AND expires_at>? FOR UPDATE',[hash(credential),this.ownerId,Date.now()]);
   if(!owner||!session)throw new Problem(401,'Phiên đăng nhập đã hết hạn; hãy đăng nhập lại');
   if(!await checkPassword(currentPassword,owner.password_hash))throw new Problem(400,'Mật khẩu hiện tại không đúng');
   await db.execute('UPDATE admins SET password_hash=? WHERE id=?',[nextHash,this.ownerId]);
   await db.execute('DELETE FROM admin_sessions WHERE admin_id=?',[this.ownerId]);
  });
 }
 async authenticate(value:string,device=false):Promise<string|null> {
  if(device){const [r]=await rows<{id:string}>(this.db,'SELECT id FROM devices WHERE token_hash=? AND revoked_at IS NULL',[hash(value)]);return r?.id??null;}
  const [r]=await rows<{digest:string}>(this.db,'SELECT digest FROM admin_sessions WHERE digest=? AND admin_id=? AND expires_at>?',[hash(value),this.ownerId,Date.now()]);return r?this.ownerId:null;
 }
 async logout(value:string){await this.db.execute('DELETE FROM admin_sessions WHERE digest=? AND admin_id=?',[hash(value),this.ownerId]);}
 async authorizedDigest(digest:string,role:'device'|'admin') {
  const list=role==='device'?await rows(this.db,'SELECT id FROM devices WHERE token_hash=? AND revoked_at IS NULL',[digest]):await rows(this.db,'SELECT digest FROM admin_sessions WHERE digest=? AND admin_id=? AND expires_at>?',[digest,this.ownerId,Date.now()]);
  return list.length>0;
 }
 async pairing() {
  const code=randomInt(0,100_000_000).toString().padStart(8,'0');const expiresAt=Date.now()+600000;
  await this.db.execute('INSERT INTO pairing_codes(digest,expires_at) VALUES(?,?)',[hash(code),expiresAt]);return {code,expiresAt};
 }
 async pair(code:string,name:string,model:string) {
  return transaction(this.db,async db=>{
   const [r]=await rows<{expires_at:number;used_at:number|null}>(db,'SELECT expires_at,used_at FROM pairing_codes WHERE digest=? FOR UPDATE',[hash(code)]);
   if(!r||r.used_at!==null||Number(r.expires_at)<=Date.now()) throw new Problem(400,'Mã ghép không đúng hoặc đã hết hạn');
   const credential=token(),id=randomUUID(),now=Date.now();
   await db.execute('UPDATE pairing_codes SET used_at=? WHERE digest=?',[now,hash(code)]);
   await db.execute('INSERT INTO devices(id,name,model,token_hash,created_at) VALUES(?,?,?,?,?)',[id,name,model,hash(credential),now]);
   return {id,credential,version:1};
  });
 }
 async devices() {
  const values=await rows<DeviceRow>(this.db,'SELECT id,name,model,created_at,last_seen,revoked_at,revision,telemetry FROM devices ORDER BY created_at DESC');
  return values.map(r=>({id:r.id,name:r.name,model:r.model,createdAt:Number(r.created_at),lastSeen:r.last_seen===null?null:Number(r.last_seen),revoked:r.revoked_at!==null,revision:Number(r.revision),telemetry:json<Telemetry|null>(r.telemetry)}));
 }
 async device(id:string){const d=(await this.devices()).find(d=>d.id===id);if(!d) throw new Problem(404,'Không tìm thấy thiết bị');return d;}
 async rename(id:string,name:string){await this.device(id);await this.db.execute('UPDATE devices SET name=? WHERE id=?',[name,id]);}
 async revoke(id:string){await transaction(this.db,async db=>{await db.execute('UPDATE devices SET revoked_at=COALESCE(revoked_at,?) WHERE id=?',[Date.now(),id]);await db.execute("UPDATE commands SET state='superseded',message='Thiết bị đã bị thu hồi' WHERE device_id=? AND state IN ('queued','received','executing')",[id]);await db.execute("UPDATE remote_jobs SET state='rejected',result=? WHERE device_id=? AND state='queued'",[JSON.stringify({error:'Thiết bị đã bị thu hồi'}),id]);});}
 async telemetry(id:string,value:Telemetry){
  const now=Date.now();await this.db.execute('UPDATE devices SET telemetry=?,last_seen=? WHERE id=? AND revoked_at IS NULL',[JSON.stringify(value),now,id]);
  if(value.sessionId)await this.db.execute('INSERT INTO run_sessions(device_id,session_id,started_at,updated_at,completed,house,phase,desired,config) VALUES(?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE updated_at=VALUES(updated_at),completed=VALUES(completed),house=VALUES(house),phase=VALUES(phase),desired=VALUES(desired),config=VALUES(config)',[id,value.sessionId,now,now,value.completed,value.house,value.phase,value.desired,value.config?JSON.stringify(value.config):null]);
 }
 async sessions(id:string){return rows(this.db,'SELECT session_id AS id,started_at AS startedAt,updated_at AS updatedAt,completed,house,phase,desired,config FROM run_sessions WHERE device_id=? ORDER BY updated_at DESC LIMIT 100',[id]);}
 async enqueue(id:string,input:z.infer<typeof createCommand>) {
  return transaction(this.db,async db=>{
   const [d]=await rows<DeviceRow>(db,'SELECT id,revision,revoked_at,telemetry FROM devices WHERE id=? FOR UPDATE',[id]);
   if(!d||d.revoked_at!==null) throw new Problem(404,'Thiết bị không tồn tại hoặc đã thu hồi');
   const [old]=await rows<CommandRow>(db,'SELECT * FROM commands WHERE id=? FOR UPDATE',[input.id]);
   if(old){const c=command(old);if(c.deviceId!==id||c.type!==input.type||c.sessionId!==input.sessionId||!isDeepStrictEqual(c.config,input.config??null)) throw new Problem(409,'Mã lệnh đã dùng cho yêu cầu khác');return c;}
   const state=json<Telemetry|null>(d.telemetry);
   if(['START','RESUME'].includes(input.type) && (!state?.ready||state.missing.length)) throw new Problem(409,'Thiết bị chưa đủ cấu hình hoặc quyền để chạy');
   if(input.type==='CONFIG' && !state?.profiles.some(p=>p.id===input.config?.profileId)) throw new Problem(409,'Hồ sơ chưa được máy xác nhận');
   const revision=Number(d.revision)+1,createdAt=Date.now();
   await db.execute('UPDATE devices SET revision=? WHERE id=?',[revision,id]);
   if(isControl(input.type)) await db.execute("UPDATE commands SET state='superseded',message='Có lệnh điều khiển mới hơn' WHERE device_id=? AND type IN ('START','RESUME','STOP_NOW','STOP_AFTER_BATTLE') AND state IN ('queued','received')",[id]);
   if(input.type==='CONFIG') await db.execute("UPDATE commands SET state='superseded',message='Có cấu hình mới hơn' WHERE device_id=? AND type='CONFIG' AND state IN ('queued','received')",[id]);
   const c:Command={id:input.id,deviceId:id,revision,type:input.type,sessionId:input.sessionId,config:input.config??null,createdAt,expiresAt:expiration(input.type,createdAt),state:'queued',message:''};
   await db.execute('INSERT INTO commands(id,device_id,revision,type,session_id,config,created_at,expires_at,state) VALUES(?,?,?,?,?,?,?,?,?)',[c.id,id,revision,c.type,c.sessionId,c.config?JSON.stringify(c.config):null,createdAt,c.expiresAt,c.state]);
   return c;
  });
 }
 async commands(id:string,pending=false) {
  await this.db.execute("UPDATE commands SET state='expired',message='Hết hạn trước khi máy thực thi' WHERE device_id=? AND expires_at IS NOT NULL AND expires_at<=? AND state IN ('queued','received')",[id,Date.now()]);
  const list=await rows<CommandRow>(this.db,`SELECT * FROM commands WHERE device_id=? ${pending?"AND state IN ('queued','received','executing')":''} ORDER BY revision ${pending?'ASC':'DESC'} LIMIT 100`,[id]);
  return list.map(command);
 }
 async ack(deviceId:string,id:string,state:'received'|'executing'|'completed'|'rejected',message:string) {
  return transaction(this.db,async db=>{
   const [r]=await rows<CommandRow>(db,'SELECT * FROM commands WHERE id=? AND device_id=? FOR UPDATE',[id,deviceId]);
   if(!r) throw new Problem(404,'Không tìm thấy lệnh');
   if(!mayAcknowledge(r.state,state)) return command(r);
   if((r.state==='queued'||r.state==='received')&&r.expires_at!==null&&Number(r.expires_at)<=Date.now()) {await db.execute("UPDATE commands SET state='expired' WHERE id=?",[id]);return {...command(r),state:'expired'};}
   await db.execute('UPDATE commands SET state=?,message=? WHERE id=?',[state,message,id]);return {...command(r),state,message};
  });
 }
 async events(id:string,events:Array<{id:string;at:number;sessionId:string|null;phase:string;message:string;commandId:string|null}>) {
  // No upsert: a duplicate event ID from another device must never overwrite its data.
  for(const e of events) await this.db.execute('INSERT IGNORE INTO device_events(id,device_id,occurred_at,received_at,session_id,phase,message,command_id) VALUES(?,?,?,?,?,?,?,?)',[e.id,id,e.at,Date.now(),e.sessionId,e.phase,e.message,e.commandId]);
 }
 async logs(id:string,before:number) {return rows(this.db,'SELECT id,occurred_at AS at,received_at AS receivedAt,session_id AS sessionId,phase,message,command_id AS commandId FROM device_events WHERE device_id=? AND received_at<? AND received_at>? ORDER BY received_at DESC,id DESC LIMIT 100',[id,before,Date.now()-RETENTION_MS]);}
 async photo(id:string,image:Buffer,info:{capturedAt:number;sessionId:string|null;phase:string;reason:string},photoId:string=randomUUID()) {
  if(!photoValid(image)) throw new Problem(400,'Ảnh phải là JPEG hợp lệ, tối đa 512 KiB');
  if(info.capturedAt<Date.now()-RETENTION_MS||info.capturedAt>Date.now()+300000)throw new Problem(400,'Ảnh đã quá 7 ngày hoặc đồng hồ thiết bị không đúng');
  return transaction(this.db,async db=>{
   const [device]=await rows<{id:string}>(db,'SELECT id FROM devices WHERE id=? AND revoked_at IS NULL FOR UPDATE',[id]);
   if(!device)throw new Problem(401,'Thiết bị đã bị thu hồi');
   // A write fence also serializes concurrent uploads in optimistic TiDB mode.
   await db.execute('UPDATE devices SET photo_revision=photo_revision+1 WHERE id=?',[id]);
   const [existing]=await rows<{device_id:string;image:Buffer;captured_at:number}>(db,'SELECT device_id,image,captured_at FROM device_photos WHERE id=?',[photoId]);
   if(existing){if(existing.device_id!==id||!existing.image.equals(image)||Number(existing.captured_at)!==info.capturedAt)throw new Problem(409,'Mã ảnh đã dùng');return {id:photoId};}
   await db.execute('INSERT INTO device_photos(id,device_id,captured_at,received_at,session_id,phase,reason,bytes,image) VALUES(?,?,?,?,?,?,?,?,?)',[photoId,id,info.capturedAt,Date.now(),info.sessionId,info.phase,info.reason,image.length,image]);
   await this.prunePhotos(id,db);return {id:photoId};
  });
 }
 async photos(id:string){const cutoff=Date.now()-RETENTION_MS;return rows(this.db,'SELECT id,captured_at AS capturedAt,received_at AS receivedAt,session_id AS sessionId,phase,reason,bytes FROM device_photos WHERE device_id=? AND received_at>? AND captured_at>? ORDER BY received_at DESC,id DESC LIMIT 50',[id,cutoff,cutoff]);}
 async image(deviceId:string,id:string){const cutoff=Date.now()-RETENTION_MS;const [r]=await rows<{image:Buffer}>(this.db,'SELECT image FROM device_photos WHERE id=? AND device_id=? AND received_at>? AND captured_at>?',[id,deviceId,cutoff,cutoff]);if(!r)throw new Problem(404,'Ảnh không tồn tại hoặc đã hết hạn');return r.image;}
 async prunePhotos(deviceId:string,db:Pool|PoolConnection=this.db) {
  const cutoff=Date.now()-RETENTION_MS;await db.execute('DELETE FROM device_photos WHERE device_id=? AND (received_at<=? OR captured_at<=?)',[deviceId,cutoff,cutoff]);
  const old=await rows<{id:string}>(db,`SELECT id FROM device_photos WHERE device_id=? ORDER BY received_at DESC,id DESC LIMIT 1000 OFFSET ${PHOTO_COUNT} FOR UPDATE`,[deviceId]);
  for(const r of old) await db.execute('DELETE FROM device_photos WHERE id=?',[r.id]);
 }
 async cleanup() {
  const now=Date.now();await this.db.execute('DELETE FROM admin_sessions WHERE expires_at<=?',[now]);await this.db.execute('DELETE FROM pairing_codes WHERE expires_at<=?',[now]);
  await this.db.execute('DELETE FROM device_events WHERE received_at<=?',[now-RETENTION_MS]);
  for(const d of await this.devices()) {
   await this.prunePhotos(d.id);
   const old=await rows<{id:string}>(this.db,'SELECT id FROM device_events WHERE device_id=? ORDER BY received_at DESC,id DESC LIMIT 1000 OFFSET 10000',[d.id]);
   for(const r of old) await this.db.execute('DELETE FROM device_events WHERE id=?',[r.id]);
  }
 }
}
