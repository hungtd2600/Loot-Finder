import { z } from 'zod';

export const VERSION = 1;
export const PHOTO_BYTES = 512 * 1024;
export const PHOTO_COUNT = 50;
export const RETENTION_MS = 7 * 86400_000;
export const commandType = z.enum(['START', 'RESUME', 'STOP_NOW', 'STOP_AFTER_BATTLE', 'PHOTO', 'CONFIG']);
export const commandState = z.enum(['queued', 'received', 'executing', 'completed', 'rejected', 'expired', 'superseded']);
export const configSchema = z.object({
  profileId: z.string().min(1).max(100),
  gold: z.number().int().min(0).max(2_000_000_000).multipleOf(100000),
  elixir: z.number().int().min(0).max(2_000_000_000).multipleOf(100000),
  dark: z.number().int().min(0).max(2_000_000_000).multipleOf(1000),
  battleLimit: z.number().int().min(0).max(1_000_000),
}).strict();
export type RunConfig = z.infer<typeof configSchema>;
export const createCommand = z.object({
  id: z.uuid(), type: commandType, sessionId: z.string().max(100).nullable(),
  config: configSchema.optional(),
}).strict().superRefine((v, ctx) => {
  if ((v.type === 'CONFIG') !== !!v.config) ctx.addIssue({code:'custom',message:'CONFIG requires config; other commands must not include it'});
});
export const telemetry = z.object({
  version: z.literal(VERSION), sessionId: z.string().max(100).nullable(),
  phase: z.string().max(80), desired: z.enum(['RUNNING','PAUSED','DRAINING']),
  completed: z.number().int().nonnegative(), house: z.number().int().nonnegative(),
  configRevision: z.number().int().nonnegative(), pendingRevision: z.number().int().nonnegative(),
  configReady: z.boolean().optional(),
  apkVersion: z.string().max(80).optional(), apkVersionCode: z.number().int().nonnegative().optional(),
  updateState: z.string().max(40).optional(), updateMessage: z.string().max(500).optional(),
  screenState: z.enum(['AWAKE','WAKEABLE','MANUAL_UNLOCK_REQUIRED','WAKE_FAILED']).optional(),
  capabilities: z.array(z.string().max(40)).max(30).optional(),
  ready: z.boolean(), missing: z.array(z.string().max(300)).max(100),
  profiles: z.array(z.object({id:z.string().min(1).max(100),name:z.string().min(1).max(100),missing:z.array(z.string().max(300)).max(100)}).strict()).max(100),
  config: configSchema.nullable(), message: z.string().max(2000),
}).strict();
export type Telemetry = z.infer<typeof telemetry>;
export const ackSchema = z.object({state:z.enum(['received','executing','completed','rejected']),message:z.string().max(2000).default('')}).strict();
export const eventSchema = z.object({id:z.uuid(),at:z.number().int().nonnegative(),sessionId:z.string().max(100).nullable(),phase:z.string().max(80),message:z.string().max(4000),commandId:z.uuid().nullable()}).strict();
export interface Command {
  id:string; deviceId:string; revision:number; type:z.infer<typeof commandType>;
  sessionId:string|null; config:RunConfig|null; createdAt:number; expiresAt:number|null;
  state:z.infer<typeof commandState>; message:string;
}
export function expiration(type:Command['type'], now:number):number|null {
  return ['START','RESUME','PHOTO'].includes(type) ? now + 120_000 : null;
}
export function isExpired(c:Pick<Command,'expiresAt'>,now:number) {return c.expiresAt!==null && now>=c.expiresAt;}
export function isControl(type:Command['type']) {return ['START','RESUME','STOP_NOW','STOP_AFTER_BATTLE'].includes(type);}
export function mayAcknowledge(from:Command['state'],to:z.infer<typeof ackSchema>['state']) {
  if(from===to) return true;
  if(['completed','rejected','expired','superseded'].includes(from)) return false;
  if(to==='rejected'||to==='completed') return true;
  return ['queued','received','executing'].indexOf(to)>=['queued','received','executing'].indexOf(from);
}
export function online(lastSeen:number|null, now=Date.now()) {return lastSeen!==null && now-lastSeen<90_000;}
