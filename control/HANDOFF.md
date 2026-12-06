# Bàn giao Loot Finder Control · 05/12/2026

Cập nhật tài khoản 06/12: đăng nhập bằng username **admin**, mật khẩu hiện tại giữ nguyên. Vào **Tài khoản → Đổi mật khẩu**, nhập mật khẩu hiện tại và mật khẩu mới hai lần (có thể dùng mật khẩu ngắn như `123`, không để trống). Đổi xong đăng nhập lại; các thiết bị đã ghép giữ kết nối. Không cần cập nhật APK cho tính năng này.

Cập nhật 06/12: APK **0.5.1-resume** đã cài trên tablet và chép `Download/Loot-Finder-0.5.1-Resume.apk`, sửa vòng chờ RECOVER khiến Tiếp tục phiên không mở game. Người dùng đã tự bấm và log xác nhận vào màn xem nhà, đọc tài nguyên rồi chuyển triển khai. Chi tiết trong [kiểm tra Resume](../android/TESTING-2026-12-06-RESUME.md). Các số phiên bản/trạng thái bên dưới là bản bàn giao ban đầu 05/12.

Website: <https://loot-finder-control-hungtd2600.vercel.app>

APK mới nhất **0.5.3** (code 12): **Tiếp tục phiên** buộc dừng game rồi mở lại để tìm nhà/farm; vẫn giữ cooldown giữa trận và bộ đếm. Chi tiết/giới hạn kiểm thử trong [ghi chú 0.5.3](../android/TESTING-2026-12-06-REMOTE-RESTART.md). File `Loot-Finder-0.5.3.apk`, **22.633.796 byte**, SHA-256 `9731aa46ed037ff84dbd4cfbf5d94b77eb1b14ef03a78f11ddefbf7d2ea9b529`. Tải ở [/download](https://loot-finder-control-hungtd2600.vercel.app/download). Cùng chữ ký cũ, cập nhật giữ cấu hình; chưa tự mở khóa màn hình. Không cài lên thiết bị trong lần phát hành này.

Cập nhật tải ứng dụng 06/12: favicon kính lúp/đồng vàng và trang công khai [/download](https://loot-finder-control-hungtd2600.vercel.app/download), có nút tải ở màn đăng nhập và trang quản trị. APK **0.5.2** (code 11), ARM64/Android 11+, **22.617.416 byte**, SHA-256 `3937f19aac50859226eab3d5a8e438e06d221e260864345e9189dd59f50d3f42`, được phân phối qua GitHub Releases. Build release không debuggable, giữ chữ ký cũ để cập nhật tại chỗ; hướng dẫn ký/phát hành trong [android/RELEASE.md](../android/RELEASE.md). Bản này bao gồm sửa Resume 0.5.1 đã thử thành công. Không tự cài hoặc khởi chạy phiên trên thiết bị trong lần phát hành web này.

API: <https://loot-finder-api.onrender.com> · health: `/health`

Username quản trị: `admin`. Mật khẩu ban đầu được tạo riêng và lưu trên máy tính trong `.toolchain/remote-2026-12-05/THONG-TIN-DANG-NHAP.txt`; cấu hình DB riêng trong `control/.env`. Sau khi người dùng đổi mật khẩu trên web, file ban đầu không tự cập nhật. Hai file đều bị Git bỏ qua. Không có credential DB trong APK hoặc tài nguyên web.

## APK

- Tên: `Loot-Finder-0.5.0-Control.apk`, versionCode **9**, versionName **0.5.0-control**.
- Máy tính: `F:\clash-of-clans-tool\android\Loot-Finder-0.5.0-Control.apk`.
- Tablet: **Tải về/Download → Loot-Finder-0.5.0-Control.apk**, đã cài cập nhật trên SM-X526B.
- Dung lượng: **25.126.810 byte**.
- SHA-256: `dd9da9537d6328b3b49db795cb617996592eedf1f16736b7bd26fff39c328810`.
- File build, bản trong Download và APK đang cài có cùng checksum.
- Hồ sơ/ảnh mẫu giữ nguyên: hash `data.json` trước và sau cài là `b7d4cbe5b09e370d9cb569d697dcfd878132420b4f4b88abe8340a29c0e720ba`. Sao lưu đầy đủ trước nâng cấp: `.toolchain/remote-2026-12-05/tablet-before.tar`.

## Đã triển khai

| Phần | Kết quả |
|---|---|
| Thiết kế | Đã cài và dùng UI/UX Pro Max chính thức; design system trong `design-system/loot-finder-control/`. Giao diện xanh đậm/vàng, responsive, thao tác tối thiểu 44 px. |
| Quản trị | Một tài khoản, cookie HttpOnly/Secure, mã ghép dùng một lần/10 phút, đổi tên và thu hồi từng máy. |
| Điều khiển | Bắt đầu, Tiếp tục, Phiên mới, Dừng ngay, Dừng sau trận. Trạng thái từng lệnh và lỗi từ thiết bị. |
| Cấu hình | Ngưỡng, số trận, chọn hồ sơ tại máy; bản chờ chỉ áp dụng khi controller xác nhận làng trước lần tìm tiếp. Giữ số trận đã hoàn tất. |
| Kết nối | HTTPS/WSS; hàng đợi DB bền vững; nhật ký UUID trên APK, revision, hết hạn, chống lặp, đồng bộ lại. Máy tiếp tục khi mất mạng quản trị. |
| Quan sát | Trạng thái/thời điểm cập nhật, hồ sơ và mục thiếu, lịch sử phiên/lệnh, log offline, ảnh lỗi/ảnh theo yêu cầu. |
| Ảnh | JPEG tối đa 512 KiB, 50 ảnh/máy, tối đa 7 ngày tính cả tuổi chụp khi gửi bù; API ảnh có xác thực. |
| Hạ tầng | Vercel Hobby, Render Free/Singapore, TiDB Starter/Singapore, spending cap TiDB $0. Migration có phiên bản; owner bootstrap đã thực hiện một lần. |
| APK | Kết nối quản trị, credential mã hóa bằng Android Keystore, SQLite journal/outbox tách khỏi dữ liệu export; bảo toàn dữ liệu hiện có. |

## Kết quả kiểm tra

- Web: type check và production build PASS. Kiểm tra giao diện fixture và production tại desktop, 390 px và 1024 px; không thấy tràn ngang, ghép máy và ảnh hiển thị đúng.
- Node: 11 unit/API/socket tests PASS. TiDB integration PASS: ghép một lần, trùng lệnh đồng thời, cách ly máy, ack muộn, reconnect DB, ảnh retry/concurrent hard cap 50, hết hạn theo lúc nhận/lúc chụp, thu hồi.
- Production: HTTPS, đăng nhập, tách quyền admin/device, gate cấu hình, WSS admin/device, từ chối Origin sai, wakeup và lệnh UUID retry đều PASS bằng thiết bị QA dùng riêng. Dữ liệu QA đã dọn.
- Android: 22 unit tests PASS; 4 Rust tests PASS; build/lint PASS, không lỗi chặn build. Lint còn 40 cảnh báo, chủ yếu các cảnh báo UI hiện hữu.
- Kiểm tra cách ly trên tablet PASS: SQLite qua đóng/mở, không phát lại lệnh, pending config, ack race, event dedupe, photo 50/7d, reset khi ghép danh tính mới, Keystore và dữ liệu hỏng bị từ chối. Không gửi cử chỉ hoặc network trong bộ kiểm tra này.
- Kết nối thật: SM-X526B đã ghép, web nhận đủ 3 hồ sơ và cấu hình Event **400.000 / 400.000 / 4.000**, số trận **0**, không thiếu cấu hình. Dừng ngay và Dừng sau trận lúc máy nghỉ đều được APK xác nhận; log của APK cuối và ảnh theo yêu cầu đã lên web. Kết nối vẫn còn sau các lần cập nhật APK/backend.
- Không chạy trận thật trong đợt bàn giao này; các tình huống kéo quân/kỹ năng/tạm dừng được kiểm tra bằng quy tắc và hàng đợi mô phỏng. Chưa chạy farming đồng thời trên 2–5 máy thật.

## Bạn tự thử

1. Tablet đã ghép sẵn. Giữ máy mở khóa, Trợ năng Loot Finder bật. Trên web chọn **SM-X526B**.
2. Chọn ngưỡng, hồ sơ và số trận rồi **Lưu cấu hình chờ**. Bản chờ sẽ áp dụng sau khi app nhận làng chính; đang đánh thì giữ cấu hình trận đó.
3. Để thử một phiên mới, chọn **Phiên mới** và xác nhận. **Tiếp tục phiên** giữ lại bộ đếm cũ (hiện 22 trận từ phiên trước), nên khi thử giới hạn 1 trận nên dùng Phiên mới.
4. Theo dõi lịch sử lệnh đến khi **Đã hoàn tất**; xem Nhật ký hoặc bấm Chụp ảnh. Dừng ngay ngăn thao tác mới, chờ cử chỉ đang gửi kết thúc. Dừng sau trận đợi về làng nếu đã đánh.
5. Máy khác: cài APK, chuẩn bị cấu hình riêng hoặc import dữ liệu cùng độ phân giải, vào **Kết nối quản trị** rồi nhập mã 8 số từ web. Mỗi máy cần ghép riêng; export hồ sơ không mang theo credential quản trị.

Render Free có thể cần khoảng một phút để thức lại. Khi web mất kết nối, trạng thái hiển thị là lần cập nhật gần nhất; APK vẫn dùng cấu hình tại máy. Lệnh chưa được thiết bị xác nhận không được coi là đã thực thi.

## Vận hành và khôi phục

- Render: workspace Clash's workspace, service `loot-finder-api` (`srv-dca19s59el5s73ft47j0`). Chỉ dùng Free. Source branch `codex/remote-control`, root `control`, `/health`.
- Vercel: team `hungtd2600s-projects`, project `loot-finder-control-hungtd2600`, source `main`, root `control/web`, Next.js/Node 24; include outside-root files, install `cd .. && npm ci`.
- TiDB: database `loot_finder`, instance `10086786816072008366`. Kiểm tra RU/dung lượng trong Usage; Render Usage/Billing theo dõi giờ Free; Vercel Usage theo dõi request/function. Chưa bật gói trả phí.
- Redeploy backend: dùng source và biến môi trường hiện có; build chạy migration idempotent. Không chạy lại owner bootstrap nếu tài khoản đã tồn tại. Backend lấy lại lệnh, trạng thái, log, phiên và ảnh từ TiDB sau restart.
- APK mất liên kết: thu hồi máy cũ trên web, tạo mã mới và ghép lại; không import credential từ máy khác. Dữ liệu game/config nằm riêng trong dataset và có thể xuất ZIP từ APK.
- Khôi phục dữ liệu cấu hình: ưu tiên ZIP export đã có từ APK; import sao lưu trước và kiểm tra độ phân giải. `tablet-before.tar` là bản backup kỹ thuật riêng trước cài, không đưa lên repository hoặc web.

Phiên trên tablet đang **PAUSED**; không để lệnh Bắt đầu/Tiếp tục còn chờ. Dừng công việc sau bàn giao để người dùng tự kiểm tra.
