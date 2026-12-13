import {apkRelease} from '../../../../lib/release';
export const dynamic='force-dynamic';
export function GET(){return Response.json({...apkRelease,packageName:'io.github.lootfinder',minSdk:30,abi:'arm64-v8a',notes:'Loot Finder 0.6.8 ưu tiên phần thưởng được gợi ý, thả lính thưởng, xử lý phép bị gián đoạn và tự nhận Thưởng Sao, mở rương. Cài đè để giữ hồ sơ và kết nối quản trị.'},{headers:{'Cache-Control':'public, max-age=60','X-Content-Type-Options':'nosniff'}});}
