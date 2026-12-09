import {z} from 'zod';
const meta=z.object({type:z.literal('live.frame'),requestId:z.uuid(),frameId:z.uuid(),width:z.number().int().min(100).max(10000),height:z.number().int().min(100).max(10000),imageWidth:z.number().int().min(1).max(1280),imageHeight:z.number().int().min(1).max(1280),game:z.boolean(),limited:z.boolean().optional()}).strict();
export function packFrame(header:unknown,jpeg:Uint8Array):Uint8Array {
 const h=new TextEncoder().encode(JSON.stringify(meta.parse(header)));if(h.length>2048||jpeg.length>524288)throw Error('Frame too large');
 const out=new Uint8Array(8+h.length+jpeg.length);out.set([76,70,82,49]);new DataView(out.buffer).setUint32(4,h.length);out.set(h,8);out.set(jpeg,8+h.length);return out;
}
export function unpackFrame(bytes:Uint8Array){
 if(bytes.length<12||bytes.length>526344||bytes[0]!==76||bytes[1]!==70||bytes[2]!==82||bytes[3]!==49)throw Error('Invalid frame');
 const n=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength).getUint32(4);if(n<2||n>2048||8+n+4>bytes.length)throw Error('Invalid header');
 const header=meta.parse(JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(bytes.subarray(8,8+n)))),jpeg=bytes.subarray(8+n);
 if(jpeg.length>524288||jpeg[0]!==255||jpeg[1]!==216||jpeg.at(-2)!==255||jpeg.at(-1)!==217)throw Error('Invalid JPEG');return {header,jpeg};
}
