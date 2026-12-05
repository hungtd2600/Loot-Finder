# Sửa Tiếp tục phiên · 06/12/2026

APK `Loot-Finder-0.5.1-Resume.apk`, versionCode 10, versionName `0.5.1-resume`, 24.652.551 byte. SHA-256 `69979f5894756514df72202a19a25101d1363f3034068aaf94b30ada3e0063c8`. Đã cập nhật SM-X526B và chép `/sdcard/Download/Loot-Finder-0.5.1-Resume.apk`.

## Nguyên nhân xác nhận bằng log máy và server

Các lệnh RESUME revision 4–8 đã tới máy và được xác nhận. Controller khởi tạo RECOVER, đưa máy về launcher, sau đó ghi “Tạm giữ thao tác khi mở Loot Finder; giữ phiên và chờ quay lại game”. Cờ toolVisible cũ và nhánh toolPausedAt chặn capture trước nhánh RECOVER: game chưa mở thì không xét hết thời gian phục hồi, nhưng chính nhánh phục hồi mới mở game. remoteResume trên controller chưa remotePaused trả về ngay nên các lần bấm sau không giải phóng vòng chờ. Mỗi lần service kết nối lại còn đặt thời hạn thành now+120 giây, kéo dài chờ không cần thiết.

## Sửa

- Tách `RecoveryFlow`: dùng cửa sổ tool thật ở foreground; khi ở launcher, chờ RECOVER độc lập với game và tự mở game lúc đến hạn.
- Resume sau gián đoạn trận vẫn giữ cooldown 120 giây. Deadline RECOVER đang có không bị cộng lại khi service reconnect hoặc bấm Tiếp tục; deadline đã hết chuyển NAV.
- Phiên đang ở NAV, chưa đánh, mở lại game trực tiếp. Resume một controller vẫn tồn tại có thể đưa game về foreground hoặc giữ hạn phục hồi; không báo nhận lệnh rồi bỏ qua mọi việc.
- Log/ack nói rõ controller khởi động và thời gian còn chờ nếu đang phục hồi.
- Giữ ngưỡng, hồ sơ Event, bộ đếm 22 trận và dữ liệu mẫu. Hash dataset trước/sau đối chiếu ở bằng chứng riêng.

## Kiểm tra

- Build, lint và 27 Kotlin unit tests PASS, gồm 5 regression cases: launcher trong RECOVER, hết hạn khi vừa rời tool, giữ deadline qua reconnect, phục hồi giữa trận so với NAV, giữ chờ game khi tạm mở tool trong triển khai.
- Trợ năng đã được bật lại sau cập nhật. Backend trả ready=true, missing=[]; kết nối quản trị còn nguyên.
- Lượt thử tự gửi RESUME của agent bị auto-review từ chối vì có thể vào trận trước STOP_NOW; không thực hiện hoặc tìm cách lách. Người dùng sau đó tự bấm Tiếp tục và agent chỉ đọc log.
- Lệnh do người dùng bấm: `b35a7b96-31ee-46ac-bbdd-b72edfa48fe8`, hoàn tất. Log khoảng 00:14–00:15 (Asia/Bangkok) xác nhận tự mở Clash of Clans, nhận/đóng popup WELCOME, BATTLE → FIND → ATTACK, nhận nhà 66, đọc đủ `3705478 / 3632180 / 24456`, đạt ngưỡng `400000 / 400000 / 4000`, chuyển CAMERA_LEFT → SELECT. Server báo desired=RUNNING. Không cần mở game bằng tay để giải phóng RECOVER.
- Chỉ xác nhận lỗi Resume đã hết; không coi lượt này là kiểm thử trọn vòng hoặc kiểm chứng đã thả hết quân. Sau bước SELECT, log mới nhất ghi “Đã dừng phiên.”; chưa có lệnh gửi quân. Agent không tự gửi Dừng hoặc đổi cấu hình trong lượt người dùng vừa bắt đầu.

Bằng chứng riêng: `.toolchain/remote-resume-2026-12-06/` chứa bản sao SQLite/log/phiên trước sửa. Không chứa trong source công khai; không in credential quản trị.
