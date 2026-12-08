/** Wake-only preparation. Input still requires an explicit, acknowledged manual lease. */
export async function prepareLiveDevice(deviceId:string,signal:AbortSignal,options:{fetcher?:typeof fetch;pollMs?:number;timeoutMs?:number}={}) {
 const fetcher=options.fetcher??fetch,controller=new AbortController();
 const abort=()=>controller.abort();signal.addEventListener('abort',abort,{once:true});if(signal.aborted)abort();
 const timer=setTimeout(()=>controller.abort(),options.timeoutMs??60000);
 const base='/api/control/admin/devices/'+encodeURIComponent(deviceId);
 async function json(path:string,body?:unknown){if(controller.signal.aborted)throw Error('Đã hủy kết nối');const response=await fetcher(path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json'},body:body===undefined?undefined:JSON.stringify(body),cache:'no-store',signal:controller.signal});const value=await response.json();if(!response.ok)throw Error(value.error??'Không kết nối được thiết bị');return value;}
 try {
  const request=await json(base+'/live/connect',{id:crypto.randomUUID()});
  while(!controller.signal.aborted){
   const job=await json(base+'/workspace/'+request.jobId);
   if(job.state==='rejected')throw Error(job.result?.error??'Không bật được màn hình');
   if(job.state==='completed'){if(job.result?.screen!=='AWAKE')throw Error('Thiết bị chưa bật màn hình');return;}
   await new Promise<void>((resolve,reject)=>{const cancel=()=>{clearTimeout(wait);reject(Error('Đã hủy kết nối'));};const wait=setTimeout(()=>{controller.signal.removeEventListener('abort',cancel);resolve();},options.pollMs??1000);controller.signal.addEventListener('abort',cancel,{once:true});if(controller.signal.aborted)cancel();});
  }
  throw Error('Đã hủy kết nối');
 }catch(error){if(controller.signal.aborted)throw Error(signal.aborted?'Đã hủy kết nối':'Hết thời gian chờ thiết bị. Bấm “Bật màn hình / Kết nối lại” để thử lại.');throw error;}
 finally{clearTimeout(timer);signal.removeEventListener('abort',abort);}
}
