import mysql,{type Pool,type PoolConnection,type RowDataPacket} from 'mysql2/promise';
export function connect() {
 const url=new URL(process.env.DATABASE_URL ?? '');
 if(url.protocol!=='mysql:') throw new Error('DATABASE_URL must use mysql');
 return mysql.createPool({host:url.hostname,port:Number(url.port||4000),user:decodeURIComponent(url.username),password:decodeURIComponent(url.password),database:url.pathname.slice(1),
  ssl:process.env.DB_TLS==='false'?undefined:{rejectUnauthorized:true},connectionLimit:3,enableKeepAlive:true,
  supportBigNumbers:true,bigNumberStrings:false,charset:'utf8mb4',maxIdle:2,idleTimeout:240000});
}
export async function rows<T>(db:Pool|PoolConnection,sql:string,values:unknown[]=[]):Promise<T[]> {
 const [result]=await db.query<RowDataPacket[]>(sql,values);return result as T[];
}
export async function transaction<T>(pool:Pool,run:(db:PoolConnection)=>Promise<T>) {
 // TiDB optimistic transactions can conflict despite SELECT FOR UPDATE. Retry only
 // explicit, rolled-back conflicts; never blindly retry an uncertain network commit.
 for(let attempt=0;;attempt++) {
  const db=await pool.getConnection();
  try {await db.beginTransaction();const value=await run(db);await db.commit();return value;}
  catch(e){await db.rollback();const errno=Number((e as {errno?:number}).errno);
   if(attempt>=3||![1062,1213,9007,8028].includes(errno))throw e;
  }finally{db.release();}
  await new Promise(resolve=>setTimeout(resolve,20*(attempt+1)));
 }
}
export function json<T>(v:unknown):T {return (typeof v==='string'?JSON.parse(v):v) as T;}
