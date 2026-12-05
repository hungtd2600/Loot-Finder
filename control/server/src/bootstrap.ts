import './env.js';
import {connect} from './db.js';
import {passwordHash} from './auth.js';
const db=connect();try {
 const email=process.env.ADMIN_EMAIL,password=process.env.ADMIN_PASSWORD;
 if(!email||!password) throw new Error('Set ADMIN_EMAIL and ADMIN_PASSWORD securely before bootstrapping');
 await db.execute('INSERT INTO admins(id,email,password_hash) VALUES(?,?,?)',['owner',email,await passwordHash(password)]);
 console.log('Owner created; public registration is disabled');
}finally{await db.end();}
