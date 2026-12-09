import {bodyHeaders} from '../../../http-body';
import {cookies} from 'next/headers';
import {NextRequest,NextResponse} from 'next/server';
export const dynamic='force-dynamic';
export const maxDuration=120;
const cookieName='loot_session';
const allowed=[/^admin\/devices\/[a-f0-9-]{36}\/live\/connect$/,/^admin\/devices\/[a-f0-9-]{36}\/artifacts(\/[a-f0-9-]{36}\/(ready|[0-9]+))?$/,/^admin\/devices\/[a-f0-9-]{36}\/artifacts\/[a-f0-9-]{36}\/ticket$/,/^auth\/(login|logout|account|password)$/,/^admin\/devices$/,/^admin\/pairing$/,/^admin\/devices\/[a-f0-9-]{36}(\/(commands|logs|photos|sessions|workspace|artifacts)(\/[a-f0-9-]{36})?)?$/,/^realtime\/ticket$/];
async function handle(req:NextRequest,context:{params:Promise<{path:string[]}>}) {
 const path=(await context.params).path.join('/');
 if(!allowed.some(p=>p.test(path)))return NextResponse.json({error:'Không tìm thấy API'},{status:404});
 if(!['GET','HEAD'].includes(req.method)&&req.headers.get('origin')!==req.nextUrl.origin)return NextResponse.json({error:'Nguồn yêu cầu không hợp lệ'},{status:403});
 const base=process.env.BACKEND_URL;
 if(!base)return NextResponse.json({error:'Chưa cấu hình địa chỉ backend trên Vercel'},{status:503});
 const backend=new URL(base);
 if(backend.protocol!=='https:'&&!['localhost','127.0.0.1'].includes(backend.hostname))return NextResponse.json({error:'Backend cần HTTPS'},{status:503});
 const jar=await cookies(),credential=jar.get(cookieName)?.value;
 if(path!=='auth/login'&&!credential)return NextResponse.json({error:'Cần đăng nhập'},{status:401});
 const url=new URL(path+req.nextUrl.search,backend.href.replace(/\/?$/,'/'));
 try {
  const binary=req.headers.get('content-type')==='application/octet-stream';
  const body=['GET','HEAD'].includes(req.method)?undefined:binary?await req.arrayBuffer():await req.text();
  const hasBody=body instanceof ArrayBuffer?body.byteLength>0:!!body?.length;
  const upstream=await fetch(url,{method:req.method,headers:{...bodyHeaders(body,binary),...(credential?{Authorization:`Bearer ${credential}`}:{})},body:hasBody?body:undefined,cache:'no-store',signal:AbortSignal.timeout(90000)});
  if(path.endsWith('/ticket')&&path.includes('/artifacts/')&&upstream.ok){const v=await upstream.json();return NextResponse.json({...v,url:new URL(v.path,backend).href});}
  if(path==='auth/login'&&upstream.ok){const value=await upstream.json();if(typeof value.token!=='string')throw Error('Invalid login');jar.set(cookieName,value.token,{httpOnly:true,secure:process.env.NODE_ENV==='production',sameSite:'lax',path:'/',maxAge:7*86400});return NextResponse.json({ok:true});}
  if((['auth/logout','auth/password'].includes(path)&&upstream.ok)||upstream.status===401)jar.delete(cookieName);
  if(path==='realtime/ticket'&&upstream.ok){const value=await upstream.json();const ws=new URL('/realtime',backend);ws.protocol=backend.protocol==='https:'?'wss:':'ws:';return NextResponse.json({...value,url:ws.href});}
  return new NextResponse(upstream.body,{status:upstream.status,headers:{'Content-Type':upstream.headers.get('content-type')??'application/json','Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff',...(upstream.headers.get('content-disposition')?{'Content-Disposition':upstream.headers.get('content-disposition')!}:{})}});
 }catch{return NextResponse.json({error:'Chưa kết nối được backend. Render Free có thể đang khởi động lại; hãy thử lại.'},{status:503});}
}
export const GET=handle,POST=handle,PATCH=handle,DELETE=handle;
