import {randomBytes,createHash,scrypt as scryptCallback,timingSafeEqual} from 'node:crypto';
import {promisify} from 'node:util';
const scrypt=promisify(scryptCallback);
export const token=()=>randomBytes(32).toString('base64url');
export const hash=(value:string)=>createHash('sha256').update(value).digest('hex');
export async function passwordHash(value:string) {
 if(value.length<12||value.length>256) throw new Error('Password must have 12–256 characters');
 const salt=randomBytes(16).toString('hex');
 return salt+':'+(await scrypt(value,salt,64) as Buffer).toString('hex');
}
export async function checkPassword(value:string,record:string) {
 const [salt,encoded]=record.split(':');if(!salt||!encoded||value.length>256) return false;
 const expected=Buffer.from(encoded,'hex');const actual=await scrypt(value,salt,64) as Buffer;
 return expected.length===actual.length&&timingSafeEqual(expected,actual);
}
