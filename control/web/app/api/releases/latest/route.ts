import {apkRelease} from '../../../../lib/release';
export const dynamic='force-dynamic';
export function GET(){return Response.json({...apkRelease,packageName:'io.github.lootfinder',minSdk:30,abi:'arm64-v8a',notes:'Loot Finder 0.6.4 sửa xóa thiết bị, thêm gói chẩn đoán nhẹ và preview/áp dụng/hoàn tác bản sửa hồ sơ. Logo tải lại trang chủ và nút Đăng xuất được căn lại. Cập nhật giữ dữ liệu và kết nối quản trị.'},{headers:{'Cache-Control':'public, max-age=60','X-Content-Type-Options':'nosniff'}});}
