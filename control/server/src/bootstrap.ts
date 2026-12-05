import './env.js';
import {connect} from './db.js';
import {passwordHash} from './auth.js';
const db=connect();try {
 const email=process.env.ADMIN_EMAIL,password=process.env.ADMIN_PASSWORD,username=process.env.ADMIN_USERNAME??'admin';
 if(!email||!password) throw new Error('Set ADMIN_EMAIL and ADMIN_PASSWORD securely before bootstrapping');
 if(!/^[a-zA-Z0-9._-]{3,32}$/.test(username))throw new Error('ADMIN_USERNAME must have 3–32 letters, digits, dot, dash or underscore');
 await db.execute('INSERT INTO admins(id,username,email,password_hash) VALUES(?,?,?,?)',['owner',username.toLowerCase(),email,await passwordHash(password)]);
 console.log('Owner created; public registration is disabled');
}finally{await db.end();}
