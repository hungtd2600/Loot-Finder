import {apkRelease} from '../../../../lib/release';
export const dynamic='force-dynamic';
export function GET(){return Response.json({...apkRelease,packageName:'io.github.lootfinder',minSdk:30,abi:'arm64-v8a',notes:'Loot Finder 0.6.12 tự mở thẻ thưởng sự kiện có 3 biểu tượng kiếm và thêm nút Đổi tên hồ sơ trên trang chính. Cài đè để giữ hồ sơ và kết nối quản trị.'},{headers:{'Cache-Control':'public, max-age=60','X-Content-Type-Options':'nosniff'}});}
