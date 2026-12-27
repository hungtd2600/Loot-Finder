import {apkRelease} from '../../../../lib/release';
export const dynamic='force-dynamic';
export function GET(){return Response.json({...apkRelease,packageName:'io.github.lootfinder',minSdk:30,abi:'arm64-v8a',notes:'Loot Finder 0.6.11 đơn giản hóa thiết lập điểm chạm, cải thiện nhận diện nút Chiến đấu và tự mở rương Săn lùng kho báu. Cài đè để giữ hồ sơ và kết nối quản trị.'},{headers:{'Cache-Control':'public, max-age=60','X-Content-Type-Options':'nosniff'}});}
