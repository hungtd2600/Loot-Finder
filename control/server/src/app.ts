import {sendPush} from './push.js';
import {rows} from './db.js';
import {workspaceRoutes} from './workspace.js';
import Fastify from 'fastify';
import rateLimit from '@fastify/rate-limit';
import {z} from 'zod';
import {randomUUID} from 'node:crypto';
import {WebSocketServer,WebSocket} from 'ws';
import {createCommand,telemetry,ackSchema,eventSchema,VERSION,PHOTO_BYTES} from '@loot/shared';
import {Store,Problem} from './store.js';
import {token,hash} from './auth.js';
import {LiveRelay,type LivePeer} from './live.js';
export async function buildApp(store:Store,webOrigin:string) {
 const app=Fastify({logger:{redact:['req.headers.authorization','req.headers.cookie','body.password','body.currentPassword','body.newPassword','body.credential']},bodyLimit:600*1024,trustProxy:(_address,hop)=>hop===0});
 await app.register(rateLimit,{max:300,timeWindow:'1 minute'});
 const tickets=new Map<string,{role:'admin'|'device';id:string;digest:string;expires:number}>();
 const clients=new Set<{socket:WebSocket;role:'admin'|'device';id:string;digest:string;peer:LivePeer}>();
 const live=new LiveRelay();
 const wss=new WebSocketServer({noServer:true,maxPayload:750000});
 const notify=(deviceId:string,wakeDevice=true)=>{if(wakeDevice)void rows<{push_token:string|null}>(store.db,'SELECT push_token FROM devices WHERE id=? AND revoked_at IS NULL',[deviceId]).then(r=>{if(r[0]?.push_token)return sendPush(r[0].push_token);}).catch(()=>{});for(const c of clients) if(c.role==='admin'||wakeDevice&&c.id===deviceId) if(c.socket.readyState===WebSocket.OPEN)c.socket.send(JSON.stringify({type:'sync',deviceId}));};
 const bearer=(request:{headers:{authorization?:string}})=>request.headers.authorization?.match(/^Bearer ([A-Za-z0-9_-]{20,200})$/)?.[1]??'';
 const admin=async(request:{headers:{authorization?:string}})=>{if(!await store.authenticate(bearer(request)))throw new Problem(401,'Cần đăng nhập');};
 const device=async(request:{headers:{authorization?:string}})=>{const id=await store.authenticate(bearer(request),true);if(!id)throw new Problem(401,'Máy chưa ghép hoặc đã thu hồi');return id;};
 const id=(value:unknown)=>z.uuid().parse(value);
 app.post('/device/push',async req=>{const d=await device(req);const v=z.object({token:z.string().min(10).max(4096)}).strict().parse(req.body);await store.db.execute('UPDATE devices SET push_token=? WHERE id=?',[v.token,d]);return {ok:true};});
 await workspaceRoutes(app,store,admin,device,notify);
 // A viewer may wake the display without acquiring input or changing the farm session.
 // Persist the request before FCM so it also works while the device socket is asleep.
 app.post<{Params:{id:string}}>('/admin/devices/:id/live/connect',{config:{rateLimit:{max:20,timeWindow:'1 minute'}}},async req=>{
  await admin(req);const deviceId=id(req.params.id),target=await store.device(deviceId);
  if(target.revoked)throw new Problem(404,'Thiết bị đã thu hồi');
  if(!target.telemetry?.capabilities?.includes('workspace-v1'))throw new Problem(409,'Cần APK 0.6.0 trở lên để bật màn hình từ xa');
  const value=z.object({id:z.uuid()}).strict().parse(req.body),now=Date.now();
  const [previous]=await rows<any>(store.db,'SELECT id,device_id,kind,expires_at FROM remote_jobs WHERE id=?',[value.id]);
  if(previous&&(previous.device_id!==deviceId||previous.kind!=='WAKE'))throw new Problem(409,'ID yêu cầu đã được dùng');
  if(previous&&Number(previous.expires_at)<=now)throw new Problem(410,'Yêu cầu bật màn hình đã hết hạn; hãy thử lại');
  const [queued]=previous?[]:await rows<any>(store.db,"SELECT id,expires_at FROM remote_jobs WHERE device_id=? AND kind='WAKE' AND state='queued' AND created_at>? AND expires_at>? ORDER BY created_at DESC LIMIT 1",[deviceId,now-30000,now]);
  const jobId=previous?.id??queued?.id??value.id,expiresAt=Number(previous?.expires_at??queued?.expires_at??now+120000);
  if(!previous&&!queued)await store.db.execute('INSERT INTO remote_jobs(id,device_id,kind,payload,state,created_at,expires_at) VALUES(?,?,?,?,?,?,?)',[jobId,deviceId,'WAKE','{}','queued',now,expiresAt]);
  notify(deviceId);return {jobId,expiresAt};
 });
 app.setErrorHandler((e,_request,reply)=>{
  if(e instanceof z.ZodError) return reply.code(400).send({error:'Dữ liệu không hợp lệ',details:e.issues.map(i=>i.message)});
  if(e instanceof Problem)return reply.code(e.status).send({error:e.message});
  if(e&&typeof e==='object'&&'statusCode' in e&&Number(e.statusCode)<500)return reply.code(Number(e.statusCode)).send({error:'Yêu cầu không hợp lệ hoặc quá giới hạn'});
  app.log.error({err:e},'Request failed');return reply.code(503).send({error:'Dịch vụ tạm chưa sẵn sàng; thử kết nối lại'});
 });
 app.get('/health',async()=>({ok:true,version:VERSION,features:['live-control','workspace-v1','artifact-download','push-configurable'],commit:process.env.RENDER_GIT_COMMIT?.slice(0,40)??null}));
 app.post('/auth/login',{config:{rateLimit:{max:8,timeWindow:'1 minute'}}},async req=>{
  const password=z.string().min(1).max(256);
  const v=z.union([z.object({username:z.string().trim().regex(/^[a-zA-Z0-9._-]{3,32}$/),password}).strict(),z.object({email:z.email().max(254),password}).strict()]).parse(req.body);
  return {token:await store.login('username' in v?v.username:v.email,v.password)};
 });
 app.post('/auth/logout',async req=>{await admin(req);await store.logout(bearer(req));for(const c of clients)if(c.role==='admin'&&c.digest===hash(bearer(req)))c.socket.close(4001,'logout');return {ok:true};});
 app.get('/auth/account',async req=>{await admin(req);return store.account();});
 app.post('/auth/password',{config:{rateLimit:{max:5,timeWindow:'15 minutes'}}},async req=>{
  await admin(req);
  const value=z.object({currentPassword:z.string().min(1).max(256),newPassword:z.string().min(1).max(256)}).strict().parse(req.body);
  await store.changePassword(bearer(req),value.currentPassword,value.newPassword);
  // Device sockets and credentials belong to the APK and remain independent.
  for(const c of clients)if(c.role==='admin')c.socket.close(4001,'password changed');
  return {ok:true};
 });
 app.get('/admin/devices',async req=>{await admin(req);return {devices:await store.devices()};});
 app.post('/admin/pairing',async req=>{await admin(req);return store.pairing();});
 app.patch<{Params:{id:string}}>('/admin/devices/:id',async req=>{await admin(req);const v=z.object({name:z.string().trim().min(1).max(100)}).strict().parse(req.body);await store.rename(id(req.params.id),v.name);notify(req.params.id);return {ok:true};});
 app.delete<{Params:{id:string}}>('/admin/devices/:id',async req=>{await admin(req);await store.revoke(id(req.params.id));live.revoke(req.params.id);for(const c of clients)if(c.role==='device'&&c.id===req.params.id)c.socket.close(4001,'revoked');notify(req.params.id);return {ok:true};});
 app.post<{Params:{id:string}}>('/admin/devices/:id/commands',async req=>{await admin(req);const c=await store.enqueue(id(req.params.id),createCommand.parse(req.body));if(['START','RESUME','STOP_NOW','STOP_AFTER_BATTLE'].includes(c.type))live.invalidate(req.params.id);notify(req.params.id);return c;});
 app.get<{Params:{id:string}}>('/admin/devices/:id/commands',async req=>{await admin(req);return {commands:await store.commands(id(req.params.id))};});
 app.get<{Params:{id:string}}>('/admin/devices/:id/sessions',async req=>{await admin(req);return {sessions:await store.sessions(id(req.params.id))};});
 app.get<{Params:{id:string};Querystring:{before?:string}}>('/admin/devices/:id/logs',async req=>{await admin(req);const before=z.coerce.number().int().positive().parse(req.query.before??Date.now()+1);return {events:await store.logs(id(req.params.id),before)};});
 app.get<{Params:{id:string}}>('/admin/devices/:id/photos',async req=>{await admin(req);return {photos:await store.photos(id(req.params.id))};});
 app.get<{Params:{device:string;photo:string}}>('/admin/devices/:device/photos/:photo',async(req,reply)=>{await admin(req);return reply.header('Cache-Control','private, no-store').header('X-Content-Type-Options','nosniff').type('image/jpeg').send(await store.image(id(req.params.device),id(req.params.photo)));});
 app.post('/device/pair',{config:{rateLimit:{max:6,timeWindow:'1 minute'}}},async req=>{const v=z.object({code:z.string().regex(/^\d{8}$/),name:z.string().trim().min(1).max(100),model:z.string().min(1).max(100)}).strict().parse(req.body);return store.pair(v.code,v.name,v.model);});
 app.post('/device/sync',async req=>{const deviceId=await device(req);const v=telemetry.parse(req.body);await store.telemetry(deviceId,v);notify(deviceId,false);return {version:VERSION,serverTime:Date.now(),commands:await store.commands(deviceId,true)};});
 app.post<{Params:{id:string}}>('/device/commands/:id/ack',async req=>{const deviceId=await device(req);const v=ackSchema.parse(req.body);const c=await store.ack(deviceId,id(req.params.id),v.state,v.message);notify(deviceId,false);return c;});
 app.post('/device/events',async req=>{const deviceId=await device(req);const events=z.array(eventSchema).max(100).parse(req.body);await store.events(deviceId,events);notify(deviceId,false);return {accepted:events.map(e=>e.id)};});
 app.post('/device/disconnect',async req=>{const deviceId=await device(req);await store.revoke(deviceId);notify(deviceId);return {ok:true};});
 app.addContentTypeParser('image/jpeg',{parseAs:'buffer',bodyLimit:PHOTO_BYTES},(_req,body,done)=>done(null,body));
 app.post<{Querystring:{id?:string;capturedAt?:string;sessionId?:string;phase?:string;reason?:string}}>('/device/photos',async req=>{
  const deviceId=await device(req);const v=z.object({id:z.uuid(),capturedAt:z.coerce.number().int().nonnegative(),sessionId:z.string().max(100).nullable(),phase:z.string().max(80),reason:z.string().max(300)}).parse({...req.query,sessionId:req.query.sessionId||null});
  if(!Buffer.isBuffer(req.body))throw new Problem(400,'Cần dữ liệu ảnh JPEG');const result=await store.photo(deviceId,req.body,v,v.id);notify(deviceId,false);return result;
 });
 app.post<{Body:{role?:string}}>('/realtime/ticket',async req=>{
  const role=req.body?.role==='device'?'device':'admin';const identity=role==='device'?await device(req):(await admin(req),'owner');
  const now=Date.now();for(const [key,t]of tickets)if(t.expires<now)tickets.delete(key);
  if(tickets.size>1000)throw new Problem(429,'Quá nhiều yêu cầu kết nối');
  const value=token();tickets.set(hash(value),{role,id:identity,digest:hash(bearer(req)),expires:now+30000});return {ticket:value,expiresAt:now+30000};
 });
 app.server.on('upgrade',(req,socket,head)=>{
  const url=new URL(req.url??'/', 'http://local');const key=hash(url.searchParams.get('ticket')??'');const entry=tickets.get(key);tickets.delete(key);
  if(url.pathname!=='/realtime'||!entry||entry.expires<Date.now()||(entry.role==='admin'&&req.headers.origin!==webOrigin)) {socket.write('HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n');socket.destroy();return;}
  void store.authorizedDigest(entry.digest,entry.role).then(valid=>{
   if(!valid){socket.destroy();return;}
   wss.handleUpgrade(req,socket,head,ws=>{
    const peer:LivePeer={close:()=>ws.close(4001,'device revoked'),sendBinary:(bytes)=>{if(ws.readyState!==WebSocket.OPEN||ws.bufferedAmount>600000)return false;ws.send(bytes,{binary:true});return true;},role:entry.role,id:entry.id,send:(message)=>{if(ws.readyState!==WebSocket.OPEN)return;if(ws.bufferedAmount>1500000){ws.terminate();return;}ws.send(JSON.stringify(message));}};
    const c={socket:ws,...entry,peer};clients.add(c);live.attach(peer);
    const closed=()=>{clients.delete(c);live.detach(peer);};ws.on('close',closed);ws.on('error',closed);
    ws.on('message',(data,binary)=>{void (async()=>{
     if(binary){if(entry.role!=='device'){ws.close(1009,'binary source');return;}live.binary(peer,new Uint8Array(data as Buffer));return;}
     if(entry.role==='admin'&&Buffer.byteLength(data.toString())>8192){ws.close(1009,'payload limit');return;}
     let message:Record<string,unknown>;try{message=JSON.parse(data.toString());}catch{peer.send({type:'pong'});return;}
     if(typeof message.type!=='string'||!message.type.startsWith('live.')){peer.send({type:'pong'});return;}
     try {
      if(message.type==='live.watch'&&entry.role==='admin') {
       const deviceId=id(message.deviceId);const d=await store.device(deviceId);
       if(d.revoked)throw new Problem(404,'Thiết bị đã thu hồi');
       if(ws.readyState===WebSocket.OPEN)live.watch(peer,deviceId,message.binary===true);
      }else live.message(peer,message);
     }catch{peer.send({type:'live.error',message:'Không mở được phiên xem/điều khiển'});}
    })().catch(()=>ws.close(1011,'live error'));});
    ws.send(JSON.stringify({type:'sync',connectionId:randomUUID()}));
   });
  }).catch(()=>socket.destroy());
 });
 let pulse=0;const heartbeat=setInterval(()=>{live.tick();if(++pulse%10!==0)return;for(const c of clients){c.socket.ping();void store.authorizedDigest(c.digest,c.role).then(valid=>{if(!valid)c.socket.close(4001,'session expired');}).catch(()=>c.socket.close(1011,'auth unavailable'));}},3000);heartbeat.unref();
 app.addHook('onClose',async()=>{clearInterval(heartbeat);for(const c of clients)c.socket.terminate();wss.close();});
 return app;
}
