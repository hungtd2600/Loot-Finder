import {apkRelease} from '../../../../lib/release';
export const dynamic='force-dynamic';
export function GET(){return Response.json({...apkRelease,packageName:'io.github.lootfinder',minSdk:30,abi:'arm64-v8a',notes:'Loot Finder 0.6.3 thêm ảnh binary thích ứng, điều khiển gọn, toàn màn hình và xóa thiết bị. Cài cập nhật giữ hồ sơ, ảnh mẫu và kết nối quản trị.'},{headers:{'Cache-Control':'public, max-age=60','X-Content-Type-Options':'nosniff'}});}
