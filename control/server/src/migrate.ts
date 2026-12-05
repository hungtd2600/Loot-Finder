import './env.js';
import {connect} from './db.js';
import {schema} from './schema.js';
const db=connect();try {
 await db.query('CREATE TABLE IF NOT EXISTS schema_migrations (version INT PRIMARY KEY,applied_at BIGINT NOT NULL)');
 for(let i=0;i<schema.length;i++) {
  const [seen]=await db.query<import('mysql2').RowDataPacket[]>('SELECT version FROM schema_migrations WHERE version=?',[i+1]);
  if(seen.length)continue;
  await db.query(schema[i]!);await db.execute('INSERT IGNORE INTO schema_migrations(version,applied_at) VALUES(?,?)',[i+1,Date.now()]);
 }
 console.log('Schema ready');
}finally{await db.end();}
