import {unpackFrame} from '../../shared/src/live-frame.js';
import {randomUUID} from 'node:crypto';
import {z} from 'zod';

export interface LivePeer {role:'admin'|'device';id:string;send:(message:unknown)=>void;sendBinary?:(bytes:Uint8Array)=>boolean;close?:()=>void;}
type Lease={id:string;owner:LivePeer;device:LivePeer;ready:boolean;expires:number;sequence:number;pending?:{id:string;expires:number}};
type Frame={id:string;at:number;width:number;height:number;game:boolean};
const identifier=z.uuid();
const input=z.object({type:z.literal('live.input'),id:identifier,leaseId:identifier,frameId:identifier,sequence:z.number().int().positive(),kind:z.enum(['tap','swipe','double','hold','drag','pinch','spread','power','volumeUp','volumeDown','insert','enter','text','recents','notifications','settings','lock','home','back','open','close']),x:z.number().min(0).max(1).optional(),y:z.number().min(0).max(1).optional(),toX:z.number().min(0).max(1).optional(),toY:z.number().min(0).max(1).optional(),duration:z.number().int().min(100).max(10000).optional(),text:z.string().max(4000).optional()}).strict().superRefine((v,c)=>{
 if(['tap','swipe','double','hold','drag','pinch','spread'].includes(v.kind)&&(v.x===undefined||v.y===undefined))c.addIssue({code:'custom',message:'Missing point'});
 if(['swipe','drag','pinch','spread'].includes(v.kind)&&(v.toX===undefined||v.toY===undefined||v.duration===undefined))c.addIssue({code:'custom',message:'Missing swipe endpoint'});
});

/** Ephemeral frames and short-lived input, deliberately separate from durable farm commands. */
export class LiveRelay {
 private watchers=new Map<LivePeer,string>();
 private binaryViewers=new Set<LivePeer>();
 private devices=new Map<string,LivePeer>();
 private leases=new Map<string,Lease>();
 private frames=new Map<string,Frame[]>();
 private captures=new Map<string,{id:string;at:number}>();
 private captureAt=new Map<string,number>();
 constructor(private now=Date.now){}
 attach(peer:LivePeer){if(peer.role==='device'){const old=this.devices.get(peer.id);if(old)this.detach(old);this.devices.set(peer.id,peer);for(const [w,id]of this.watchers)if(id===peer.id)w.send({type:'live.available',connected:true});}}
 detach(peer:LivePeer){
  const watched=this.watchers.get(peer);this.watchers.delete(peer);this.binaryViewers.delete(peer);
  for(const [id,l]of this.leases)if(l.owner===peer||l.device===peer)this.cancel(id,'Kết nối điều khiển đã đóng');
  if(peer.role==='device'&&this.devices.get(peer.id)===peer){this.devices.delete(peer.id);this.frames.delete(peer.id);this.captures.delete(peer.id);this.captureAt.delete(peer.id);for(const [w,id]of this.watchers)if(id===peer.id){w.send({type:'live.available',connected:false});w.send({type:'live.error',message:'Thiết bị mất kết nối'});}}
  if(watched&&!this.hasWatchers(watched)){this.frames.delete(watched);this.captures.delete(watched);}
 }
 private hasWatchers(id:string){return [...this.watchers.values()].includes(id);}
 private error(peer:LivePeer,message:string){peer.send({type:'live.error',message});}
 invalidate(id:string,message='Có lệnh điều khiển mới hơn'){this.cancel(id,message);this.frames.delete(id);}
 revoke(id:string){this.invalidate(id,'Thiết bị đã bị xóa khỏi web');this.captures.delete(id);this.captureAt.delete(id);for(const [peer,deviceId]of this.watchers)if(deviceId===id){this.watchers.delete(peer);this.binaryViewers.delete(peer);peer.send({type:'live.error',message:'Thiết bị đã bị xóa; cần ghép lại để quản trị'});peer.close?.();}}
 private cancel(id:string,message:string){const l=this.leases.get(id);if(!l)return;this.leases.delete(id);l.device.send({type:'live.cancel',leaseId:l.id});l.owner.send({type:'live.ended',leaseId:l.id,message});}
 tick(){for(const [id,l]of this.leases)if(this.now()>=l.expires||l.pending&&this.now()>=l.pending.expires)this.cancel(id,'Hết thời hạn điều khiển; máy giữ tạm dừng');for(const [id,f]of this.frames)if(!f.some(v=>this.now()-v.at<=5000))this.frames.delete(id);for(const [id,c]of this.captures)if(this.now()-c.at>10000)this.captures.delete(id);}
 /** Caller authorizes watch against its device store before calling this method. */
 watch(peer:LivePeer,id:string,binary=false){if(binary)this.binaryViewers.add(peer);else this.binaryViewers.delete(peer);if(peer.role!=='admin')return;const previous=this.watchers.get(peer);if(previous&&previous!==id&&this.leases.get(previous)?.owner===peer)this.cancel(previous,'Đã chuyển thiết bị');this.watchers.set(peer,id);peer.send({type:'live.watching',deviceId:id,connected:this.devices.has(id)});}
 message(peer:LivePeer,raw:unknown){
  this.tick();
  if(!raw||typeof raw!=='object')return;
  const m=raw as Record<string,unknown>;
  if(peer.role==='device'){this.fromDevice(peer,m);return;}
  const deviceId=this.watchers.get(peer);if(!deviceId){this.error(peer,'Chưa chọn thiết bị xem');return;}
  const device=this.devices.get(deviceId);
  if(m.type==='live.unwatch'){this.detach(peer);return;}
  if(!device){this.error(peer,'Thiết bị chưa có kết nối trực tiếp');return;}
  if(m.type==='live.capture'){
   const pending=this.captures.get(deviceId);if(pending&&this.now()-pending.at<=10000)return;
   const owned=this.leases.get(deviceId);const minimum=owned?.owner===peer&&owned.ready?500:1000;
   const elapsed=this.now()-(this.captureAt.get(deviceId)??-Infinity);
   if(elapsed<minimum){peer.send({type:'live.deferred',retryAfter:minimum-elapsed+50});return;}
   this.captureAt.set(deviceId,this.now());
   const capture={id:randomUUID(),at:this.now()};this.captures.set(deviceId,capture);device.send({type:'live.capture',requestId:capture.id,binary:this.binaryViewers.has(peer),low:m.low===true});return;
  }
  if(m.type==='live.acquire'){
   const prior=this.leases.get(deviceId);if(prior){if(prior.owner===peer)peer.send({type:'live.lease',leaseId:prior.id,ready:prior.ready});else this.error(peer,'Thiết bị đang được điều khiển ở cửa sổ khác');return;}
   const l:Lease={id:randomUUID(),owner:peer,device,ready:false,expires:this.now()+15000,sequence:0};this.leases.set(deviceId,l);device.send({type:'live.acquire',leaseId:l.id,ttl:15000});peer.send({type:'live.lease',leaseId:l.id,ready:false});return;
  }
  const lease=this.leases.get(deviceId);
  if(!lease||lease.owner!==peer||lease.id!==m.leaseId){this.error(peer,'Phiên điều khiển không còn hợp lệ');return;}
  if(m.type==='live.renew'){lease.expires=this.now()+15000;device.send({type:'live.renew',leaseId:lease.id,ttl:15000});return;}
  if(m.type==='live.release'){
   if(!lease.ready||lease.pending){this.error(peer,'Chờ thao tác hiện tại hoàn tất trước khi kết thúc');return;}
   this.leases.delete(deviceId);device.send({type:'live.release',leaseId:lease.id});peer.send({type:'live.ended',leaseId:lease.id,message:'Đã yêu cầu khởi động lại game và farm tiếp'});return;
  }
  if(m.type==='live.input'){
   const parsed=input.safeParse(m);if(!parsed.success){this.error(peer,'Thao tác không hợp lệ');return;}
   const v=parsed.data,frame=this.frames.get(deviceId)?.find(f=>f.id===v.frameId);
   if(!lease.ready||lease.pending||v.sequence!==lease.sequence+1){this.error(peer,'Chờ máy xác nhận thao tác trước');return;}
   if(!frame||frame.id!==v.frameId||this.now()-frame.at>5000){this.error(peer,'Ảnh cũ hoặc đang ngoài game; hãy nhận ảnh mới');return;}
   lease.sequence=v.sequence;lease.pending={id:v.id,expires:this.now()+Math.max(10000,(v.duration??0)+4000)};device.send({...v,ttl:5000,width:frame.width,height:frame.height});
  }
 }
 binary(peer:LivePeer,bytes:Uint8Array){
  if(peer.role!=='device'||this.devices.get(peer.id)!==peer)return;
  let decoded;try{decoded=unpackFrame(bytes);}catch{return;}const {header:f,jpeg}=decoded,c=this.captures.get(peer.id);
  if(!c||c.id!==f.requestId||this.now()-c.at>10000||!this.hasWatchers(peer.id))return;
  this.captures.delete(peer.id);const previous=(this.frames.get(peer.id)??[]).filter(v=>this.now()-v.at<=5000&&v.width===f.width&&v.height===f.height&&v.game===f.game);this.frames.set(peer.id,[{id:f.frameId,at:this.now(),width:f.width,height:f.height,game:f.game},...previous].slice(0,4));
  for(const [w,id]of this.watchers)if(id===peer.id){if(this.binaryViewers.has(w)&&w.sendBinary)w.sendBinary(bytes);else{const {imageWidth,imageHeight,limited,...legacy}=f;w.send({...legacy,jpeg:Buffer.from(jpeg).toString('base64')});}}
 }
 private fromDevice(peer:LivePeer,m:Record<string,unknown>){
  if(this.devices.get(peer.id)!==peer)return;
  if(m.type==='live.error'){this.captures.delete(peer.id);for(const [w,id]of this.watchers)if(id===peer.id)this.error(w,typeof m.message==='string'?m.message.slice(0,300):'Không nhận được ảnh');return;}
  if(m.type==='live.frame'){
   const parsed=z.object({type:z.literal('live.frame'),requestId:identifier,frameId:identifier,width:z.number().int().min(100).max(10000),height:z.number().int().min(100).max(10000),game:z.boolean(),jpeg:z.string().min(8).max(700000)}).strict().safeParse(m);
   if(!parsed.success)return;const f=parsed.data,c=this.captures.get(peer.id);
   if(!c||c.id!==f.requestId||this.now()-c.at>10000||!this.hasWatchers(peer.id))return;
   const bytes=Buffer.from(f.jpeg,'base64');if(bytes.length>512*1024||bytes[0]!==255||bytes[1]!==216||bytes.at(-2)!==255||bytes.at(-1)!==217)return;
   this.captures.delete(peer.id);const previous=(this.frames.get(peer.id)??[]).filter(v=>this.now()-v.at<=5000&&v.width===f.width&&v.height===f.height&&v.game===f.game);this.frames.set(peer.id,[{id:f.frameId,at:this.now(),width:f.width,height:f.height,game:f.game},...previous].slice(0,4));
   for(const [w,id]of this.watchers)if(id===peer.id)w.send({...f,receivedAt:this.now()});return;
  }
  const lease=this.leases.get(peer.id);if(!lease||lease.device!==peer||lease.id!==m.leaseId)return;
  if(m.type==='live.abort'){this.cancel(peer.id,'Đã dừng tại thiết bị; farming giữ tạm dừng');return;}
  if(m.type==='live.ready'){if(lease.ready&&m.ok===true)return;lease.ready=m.ok===true;if(lease.ready){lease.owner.send({type:'live.lease',leaseId:lease.id,ready:true});}else this.cancel(peer.id,typeof m.message==='string'?m.message.slice(0,300):'Không tiếp quản được');}
  if(m.type==='live.ack'&&lease.pending?.id===m.id){lease.pending=undefined;lease.owner.send({type:'live.ack',id:m.id,ok:m.ok===true,message:typeof m.message==='string'?m.message.slice(0,300):''});}
 }
}
