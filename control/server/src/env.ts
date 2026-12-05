import {config} from 'dotenv';
import {fileURLToPath} from 'node:url';
// npm workspace scripts run inside server/, so resolve the ignored config explicitly.
config({path:fileURLToPath(new URL('../../.env',import.meta.url)),quiet:true});
