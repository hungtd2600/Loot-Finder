import {createSign} from 'node:crypto';
let cached:{token:string;expires:number}|undefined;
export function pushConfigured(){return !!process.env.FCM_SERVICE_ACCOUNT_JSON;}
/** Only a reconnect hint. Durable authenticated state remains authoritative. */
export async function sendPush(token:string){
 const raw=process.env.FCM_SERVICE_ACCOUNT_JSON;if(!raw)return false;
 const account=JSON.parse(raw);const now=Math.floor(Date.now()/1000);
 if(!cached||cached.expires<now+60){
  const encode=(v:unknown)=>Buffer.from(JSON.stringify(v)).toString('base64url');
  const unsigned=encode({alg:'RS256',typ:'JWT'})+'.'+encode({iss:account.client_email,scope:'https://www.googleapis.com/auth/firebase.messaging',aud:'https://oauth2.googleapis.com/token',iat:now,exp:now+3600});
  const sign=createSign('RSA-SHA256');sign.update(unsigned);const assertion=unsigned+'.'+sign.sign(account.private_key,'base64url');
  const response=await fetch('https://oauth2.googleapis.com/token',{method:'POST',body:new URLSearchParams({grant_type:'urn:ietf:params:oauth:grant-type:jwt-bearer',assertion}),signal:AbortSignal.timeout(15000)});
  if(!response.ok)throw Error('FCM OAuth unavailable');const v=await response.json() as {access_token:string;expires_in:number};cached={token:v.access_token,expires:now+v.expires_in};
 }
 const response=await fetch(`https://fcm.googleapis.com/v1/projects/${encodeURIComponent(account.project_id)}/messages:send`,{method:'POST',headers:{Authorization:'Bearer '+cached.token,'Content-Type':'application/json'},body:JSON.stringify({message:{token,data:{type:'reconnect'},android:{priority:'high',ttl:'120s',collapse_key:'loot-connect'}}}),signal:AbortSignal.timeout(15000)});
 if(!response.ok)throw Error('FCM send unavailable');return true;
}
