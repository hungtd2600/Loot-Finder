'use client';
import {useCallback,useEffect,useRef,useState,type PointerEvent} from 'react';
import {unpackFrame} from '../../shared/src/live-frame';
import {imagePoint} from './live-point';
import {LiveRate} from './live-rate';
import {useFeedback} from './feedback';
import {prepareLiveDevice} from './live-connection';
import {Hand,Eye,Home,ArrowLeft,Maximize,Minimize,Layers,Power,RefreshCw,AlertCircle} from 'lucide-react';
type Frame={frameId:string;width:number;height:number;game:boolean;url:string;at:number};
type Lease={id:string;ready:boolean};
export default function LiveView({deviceId,supported,ready,capabilities=[]}:{deviceId:string;supported:boolean;ready:boolean;capabilities?:string[]}) {
 const [frame,setFrame]=useState<Frame|null>(null),[lease,setLease]=useState<Lease|null>(null),[pending,setPending]=useState(false),[waking,setWaking]=useState(false),[status,setStatus]=useState('Đang mở kết nối…'),[error,setError]=useFeedback(),[clock,setClock]=useState(Date.now());
 const socket=useRef<WebSocket|null>(null),frameRef=useRef(frame),leaseRef=useRef(lease),sequence=useRef(0),busy=useRef(false);
 const panel=useRef<HTMLElement|null>(null),urlRef=useRef(''),rate=useRef(new LiveRate()),requested=useRef(0),captureAt=useRef(0),decodeEpoch=useRef(0);
 const [expanded,setExpanded]=useState(false);
 useEffect(()=>{const change=()=>setExpanded(!!document.fullscreenElement);const key=(e:KeyboardEvent)=>{if(e.key==='Escape')setExpanded(false);};document.addEventListener('fullscreenchange',change);document.addEventListener('keydown',key);return()=>{document.removeEventListener('fullscreenchange',change);document.removeEventListener('keydown',key);};},[]);
 async function fullscreen(){if(expanded){if(document.fullscreenElement)await document.exitFullscreen();setExpanded(false);}else{setExpanded(true);try{await panel.current?.requestFullscreen();}catch{setStatus('Đã mở rộng trong trang · Trình duyệt không cho toàn màn hình');}}}
 useEffect(()=>{if(!expanded)return;const previous=document.activeElement as HTMLElement|null;const oldOverflow=document.body.style.overflow;document.body.style.overflow='hidden';panel.current?.focus();const trap=(e:KeyboardEvent)=>{if(e.key!=='Tab')return;const buttons=Array.from(panel.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)')??[]);const first=buttons[0],last=buttons.at(-1);if(e.shiftKey&&(document.activeElement===first||document.activeElement===panel.current)){e.preventDefault();last?.focus();}else if(!e.shiftKey&&document.activeElement===last){e.preventDefault();first?.focus();}};document.addEventListener('keydown',trap);return()=>{document.body.style.overflow=oldOverflow;document.removeEventListener('keydown',trap);previous?.focus();};},[expanded]);
 const down=useRef<{x:number;y:number;at:number;frame:Frame}|null>(null);
 const prepareRef=useRef<((manual:boolean)=>void)|null>(null),sleepRequested=useRef(false);
 frameRef.current=frame;leaseRef.current=lease;
 const send=useCallback((value:unknown)=>{if(socket.current?.readyState!==WebSocket.OPEN)return false;const v=value as {type?:string};if(v.type==='live.capture'){if(requested.current&&Date.now()-requested.current<10000)return false;if(Date.now()-captureAt.current<rate.current.interval(!!leaseRef.current?.ready))return false;captureAt.current=Date.now();requested.current=Date.now();value={...v,low:rate.current.level>0};}socket.current.send(JSON.stringify(value));return true;},[]);
 useEffect(()=>{
  if(!supported)return;
  let disposed=false,retry:ReturnType<typeof setTimeout>|undefined,fetchAbort:AbortController|undefined,wakeAbort:AbortController|undefined;
  let deviceOnline=false,awakened=false,wantsControl=false,acquiring=false,preparing:Promise<void>|null=null,lastPrepare=0,lastFrame=Date.now(),attempts=0,renewAt=0,lastClock=0;
  const viewingStatus=()=>leaseRef.current?.ready?'Điều khiển tay · Farming đã tạm dừng':'Chỉ xem · Máy vẫn farm theo phiên hiện tại';
  function clearControl(){wantsControl=false;acquiring=false;setLease(null);leaseRef.current=null;setPending(false);busy.current=false;down.current=null;sequence.current=0;}
  function proceed(){
   if(disposed||document.hidden||!awakened||!deviceOnline||sleepRequested.current)return;
   if(wantsControl&&!leaseRef.current&&!acquiring){acquiring=true;setPending(true);send({type:'live.acquire'});}
   else if(!acquiring&&!busy.current)send({type:'live.capture'});
  }
  async function prepare(force=false){
   if(disposed||document.hidden||sleepRequested.current)return;
   if(preparing)return preparing;
   if(!force&&(attempts>=2||Date.now()-lastPrepare<15000))return;
   lastPrepare=Date.now();attempts++;awakened=false;setWaking(true);setError('');setStatus('Đang bật màn hình và kết nối lại thiết bị…');
   const controller=new AbortController();wakeAbort=controller;
   preparing=(async()=>{try{
    await prepareLiveDevice(deviceId,controller.signal);
    if(disposed||document.hidden)return;
    awakened=true;lastFrame=Date.now();setStatus(deviceOnline?'Màn hình đã bật · Đang nhận ảnh mới…':'Màn hình đã bật · Chờ kết nối ảnh trực tiếp…');proceed();
   }catch(e){if(!disposed&&!document.hidden){wantsControl=false;acquiring=false;setPending(false);setError((e as Error).message);setStatus('Chưa kết nối được màn hình · Có thể thử lại');}}
   finally{preparing=null;if(!disposed)setWaking(false);}})();
   return preparing;
  }
  prepareRef.current=(manual)=>{
   sleepRequested.current=false;attempts=0;
   if(manual){wantsControl=true;setPending(true);}
   if(manual&&awakened&&deviceOnline&&frameRef.current&&Date.now()-frameRef.current.at<=5000){proceed();return;}
   void prepare(true);
  };
  async function connect(){
   if(disposed||document.hidden)return;
   setStatus('Đang kết nối ảnh trực tiếp…');fetchAbort=new AbortController();
   try {
    const response=await fetch('/api/control/realtime/ticket',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({role:'admin'}),signal:fetchAbort.signal});
    const ticket=await response.json();if(!response.ok)throw Error(ticket.error??'Không lấy được quyền xem');
    if(disposed||document.hidden)return;
    const ws=new WebSocket(ticket.url+'?ticket='+encodeURIComponent(ticket.ticket));socket.current=ws;ws.binaryType='arraybuffer';
    ws.onopen=()=>{if(disposed||document.hidden){ws.close();return;}ws.send(JSON.stringify({type:'live.watch',deviceId,binary:true}));};
    ws.onmessage=event=>{
     if(disposed||socket.current!==ws)return;
     let m;let imageUrl='';try{if(event.data instanceof ArrayBuffer){const f=unpackFrame(new Uint8Array(event.data));m=f.header;imageUrl=URL.createObjectURL(new Blob([f.jpeg.slice().buffer],{type:'image/jpeg'}));}else m=JSON.parse(event.data);}catch{return;}if(m.type==='live.frame'){rate.current.sample(requested.current?Date.now()-requested.current:500,m.limited===true);requested.current=0;}
     switch(m.type){
      case 'live.watching':deviceOnline=m.connected!==false;void prepare(true);break;
      case 'live.available':deviceOnline=m.connected===true;if(deviceOnline)proceed();else{awakened=false;setFrame(null);frameRef.current=null;void prepare();}break;
      case 'live.frame':{const epoch=++decodeEpoch.current,url=imageUrl||'data:image/jpeg;base64,'+m.jpeg;const image=new Image();image.src=url;void image.decode().then(()=>{if(disposed||epoch!==decodeEpoch.current||!awakened||sleepRequested.current||down.current||busy.current){if(imageUrl)URL.revokeObjectURL(imageUrl);return;}lastFrame=Date.now();attempts=0;if(urlRef.current.startsWith('blob:'))URL.revokeObjectURL(urlRef.current);urlRef.current=url;const next={frameId:m.frameId,width:m.width,height:m.height,game:m.game,url,at:lastFrame};frameRef.current=next;setFrame(next);setError('');setStatus(viewingStatus());}).catch(()=>{if(imageUrl)URL.revokeObjectURL(imageUrl);});break;}
      case 'live.lease':{const next={id:m.leaseId,ready:m.ready===true};leaseRef.current=next;setLease(next);setPending(!next.ready);rate.current.lastInput=Date.now();busy.current=false;sequence.current=0;if(next.ready){acquiring=false;wantsControl=false;lastFrame=Date.now();setFrame(null);frameRef.current=null;send({type:'live.capture'});}setStatus(next.ready?'Điều khiển tay · Farming đã tạm dừng':'Chờ máy tạm dừng và bật màn hình…');break;}
      case 'live.deferred':requested.current=0;captureAt.current=Date.now()+Math.min(2000,Math.max(50,Number(m.retryAfter)||100))-rate.current.interval(!!leaseRef.current?.ready);break;
      case 'live.ack':busy.current=false;setPending(false);if(!m.ok){sleepRequested.current=false;setError(m.message||'Thao tác bị ngắt');}if(sleepRequested.current){awakened=false;setFrame(null);frameRef.current=null;setStatus('Màn hình đã tắt · Bấm “Bật màn hình / Kết nối lại” khi cần');}else send({type:'live.capture'});break;
      case 'live.ended':clearControl();setStatus(m.message||'Đã đóng phiên điều khiển');break;
      case 'live.error':requested.current=0;if(preparing&&!busy.current){setStatus('Đang bật màn hình và khôi phục kết nối ảnh…');break;}setError(m.message||'Không nhận được ảnh');setPending(false);if(busy.current){clearControl();ws.close();}else if(!acquiring)void prepare();break;
     }
    };
    ws.onerror=()=>ws.close();
    ws.onclose=()=>{if(socket.current!==ws)return;socket.current=null;requested.current=0;deviceOnline=false;awakened=false;clearControl();setFrame(null);frameRef.current=null;setStatus('Mất kết nối · Điều khiển tay giữ tạm dừng');if(!disposed&&!document.hidden)retry=setTimeout(connect,10000);};
   }catch(e){if(!disposed&&!document.hidden){setError((e as Error).message);retry=setTimeout(connect,10000);}}
  }
  function visibility(){if(document.hidden){fetchAbort?.abort();wakeAbort?.abort();socket.current?.close();clearControl();setStatus('Đã ngừng xem khi tab bị ẩn');}else{attempts=0;if(retry)clearTimeout(retry);if(!socket.current||socket.current.readyState>=WebSocket.CLOSING)void connect();}}
  const interval=setInterval(()=>{
   if(Date.now()-lastClock>1000){lastClock=Date.now();setClock(lastClock);}if(document.hidden)return;
   const l=leaseRef.current;if(l&&Date.now()-renewAt>3000){renewAt=Date.now();send({type:'live.renew',leaseId:l.id});}
   if(sleepRequested.current||preparing||down.current||busy.current||acquiring)return;
   if(awakened&&deviceOnline)send({type:'live.capture'});
   if(Date.now()-lastFrame>12000){
    if(attempts<2)void prepare();
    else{awakened=false;setStatus('Chưa nhận được ảnh · Bấm “Bật màn hình / Kết nối lại” để thử lại');setPending(false);}
   }
  },100);
  document.addEventListener('visibilitychange',visibility);void connect();
  return()=>{disposed=true;decodeEpoch.current++;prepareRef.current=null;clearInterval(interval);if(retry)clearTimeout(retry);wakeAbort?.abort();fetchAbort?.abort();document.removeEventListener('visibilitychange',visibility);socket.current?.close();socket.current=null;requested.current=0;if(urlRef.current.startsWith('blob:'))URL.revokeObjectURL(urlRef.current);urlRef.current='';};
 },[deviceId,supported,send]);
 function acquire(){setError('');if(prepareRef.current)prepareRef.current(true);else setError('Chưa mở được kết nối thiết bị');}
 function input(kind:string,points:Record<string,number|string>={},source=frameRef.current){
  const l=leaseRef.current;if(!l?.ready||!source||busy.current||Date.now()-source.at>5000)return;
  rate.current.lastInput=Date.now();busy.current=true;setPending(true);setError('');
  if(kind==='lock')sleepRequested.current=true;
  if(!send({type:'live.input',id:crypto.randomUUID(),leaseId:l.id,sequence:++sequence.current,frameId:source.frameId,kind,...points})){sleepRequested.current=false;busy.current=false;setPending(false);setError('Mất kết nối, thao tác chưa gửi');}
 }
 function pointerDown(e:PointerEvent<HTMLImageElement>){if(!lease?.ready||pending||!frame||clock-frame.at>5000)return;const p=imagePoint(e.currentTarget.getBoundingClientRect(),frame.width,frame.height,e.clientX,e.clientY);if(!p)return;e.preventDefault();rate.current.lastInput=Date.now();down.current={...p,at:Date.now(),frame};e.currentTarget.setPointerCapture(e.pointerId);}
 function pointerUp(e:PointerEvent<HTMLImageElement>){const start=down.current;down.current=null;if(!start)return;const p=imagePoint(e.currentTarget.getBoundingClientRect(),start.frame.width,start.frame.height,e.clientX,e.clientY);if(!p)return;const {x,y}=p;if(Math.hypot(x-start.x,y-start.y)<.01)input('tap',{x,y},start.frame);else input('swipe',{x:start.x,y:start.y,toX:x,toY:y,duration:1500},start.frame);}
 const fresh=!!frame&&clock-frame.at<=5000,canInput=lease?.ready&&fresh&&!pending&&!waking;
 if(!supported)return <section className="panel pad"><h2>Xem và điều khiển thiết bị</h2><p className="muted">Thiết bị cần APK hỗ trợ xem ảnh và điều khiển tay. Các lệnh farming hiện tại vẫn sử dụng bình thường.</p></section>;
 return <section ref={panel} tabIndex={-1} role={expanded?'dialog':undefined} aria-modal={expanded||undefined} aria-label="Xem và điều khiển thiết bị" className={`panel pad live-panel ${expanded?'live-expanded':''}`}><div className="section-heading"><div><h2><Eye size={18}/> Xem và điều khiển thiết bị</h2><p className="muted" role="status">{status}</p></div><span className={`pill ${fresh?'good':'neutral'}`}>{fresh?'Ảnh mới':'Chờ ảnh mới'}</span></div>
  {error&&<div className="banner danger" role="alert"><AlertCircle size={18}/>{error}</div>}
  <div className={`live-image ${lease?.ready?'manual':''}`}>{frame?<img src={frame.url} alt="Ảnh màn hình mới nhất từ thiết bị; bật Điều khiển tay để chạm hoặc vuốt" draggable={false} onPointerDown={pointerDown} onPointerUp={pointerUp} onPointerCancel={()=>{down.current=null;}}/>:<div className="empty" role="status">{status}</div>}</div>
  <p className="muted live-caption">{frame?`Nhận lúc ${new Date(frame.at).toLocaleTimeString('vi-VN')} · ${frame.width} × ${frame.height}${frame.game?'':' · Giao diện thiết bị'}`:'Ảnh chỉ truyền khi đang xem, không tự lưu vào lịch sử.'}</p>
  <div className="toolbar-live"><button className="secondary" disabled={waking} onClick={()=>prepareRef.current?.(false)}><RefreshCw size={17}/>{waking?'Đang bật màn hình…':'Bật màn hình / Kết nối lại'}</button>{lease?<button className="primary" disabled={pending||!lease.ready||waking} onClick={()=>{if(send({type:'live.release',leaseId:lease.id})){setPending(true);}}}>Kết thúc điều khiển tay và farm tiếp</button>:<button className="primary" disabled={pending||waking} onClick={acquire}><Hand size={17}/>Điều khiển tay</button>}
   <button className="secondary" disabled={!canInput} onClick={()=>input('home')}><Home size={17}/>Home</button><button className="secondary" disabled={!canInput} onClick={()=>input('back')}><ArrowLeft size={17}/>Back</button><button className="secondary" disabled={!canInput} onClick={()=>input('recents')}><Layers size={17}/>Gần đây</button><button className="secondary" disabled={!canInput} onClick={()=>input('lock')}><Power size={17}/>Tắt màn hình</button><button className="secondary" onClick={()=>void fullscreen()}>{expanded?<Minimize size={17}/>:<Maximize size={17}/>} {expanded?'Thu nhỏ':'Toàn màn hình'}</button>
  </div><p className="muted live-caption">Mở mục này sẽ bật màn hình để lấy ảnh, không ngắt farming. Khi tiếp quản, chạm vào ảnh để chạm trên máy; kéo để vuốt. Kết thúc sẽ đóng/mở game và farm tiếp, giữ quy tắc chờ 2 phút nếu ngắt giữa trận.</p>
</section>;
}
