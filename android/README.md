# Loot Finder — triển khai bằng tọa độ

Bản mới **0.5.0-control** bổ sung quản trị nhiều máy qua web: ghép mã 8 số, Bắt đầu/Tiếp tục, Dừng ngay/Dừng sau trận, cấu hình chờ về làng, log và ảnh theo yêu cầu/lúc lỗi. Mở **Kết nối quản trị** trong APK. Dữ liệu ghép mã hóa bằng Android Keystore, tách khỏi ZIP hồ sơ. Hướng dẫn, URL và kết quả bàn giao nằm trong [control/HANDOFF.md](../control/HANDOFF.md); kiến trúc/deploy trong [control/README.md](../control/README.md).

Bản 0.4.0 dùng tọa độ và thời gian đã cấu hình cho quân/tướng/phép. Không nhận diện chân dung, đọc số quân/phép, hoặc kiểm tra ảnh thanh quân. OCR tài nguyên, các nút/màn chung, tìm nhà, Về làng và phục hồi vẫn giữ.

- Quân A–B: chọn ô → giữ 650 ms tại A → kéo A→B một lượt theo thời gian nhập. Không tự kéo ngược; tự tăng thời gian nếu còn quân.
- Quân Một điểm: chạm N lần theo số lượng nhập, có khoảng chờ.
- Tướng/máy: chạm thả một lần. Mỗi tướng có trường kỹ năng sau thả tính bằng ms (2000 = 2 giây; 0 = bấm ngay). Mốc kỹ năng được ưu tiên trước lượt kéo dài.
- Phép: nhập N và đủ N điểm P1…PN, mỗi mục chạm một lần. Thiếu/thừa điểm hoặc nhiều ô nguồn chưa chia số lượng sẽ được báo trước khi chạy.
- Cử chỉ triển khai bị ngắt: bỏ thao tác đang dở, tiếp tục bước kế khi cửa sổ game phù hợp. Thoát game thật giữ quy tắc phục hồi 120 giây. Camera lỗi vẫn phục hồi.

Trong **Quân, tướng và phép**, thêm mục bằng tên/loại rồi chấm ô nguồn và điểm thả trên ảnh chụp hoặc ảnh Thư viện. Hai ngón zoom/kéo ảnh, một ngón chấm điểm. Không cần khoanh hay xác nhận mẫu quân. Nút và tài nguyên vẫn được hiệu chỉnh/kiểm tra ảnh thứ hai trong mục tương ứng.

Bắt đầu vẫn yêu cầu trợ năng Loot Finder. Ngưỡng vàng/tiên dược theo bước 100.000; dầu đen theo bước 1.000. Số trận 0 chạy tới khi Dừng. Back trong app giữ chức năng quay lại/thu nhỏ, có hỏi với bản nháp. Cấu hình đang chạy là bản chụp riêng; chỉnh cấu hình không thay đổi giữa phiên.

Hồ sơ, nhân bản và ZIP giữ dữ liệu cũ. POINT cũ có 999 cần nhập lại số chạm cụ thể; LINE bỏ mục tiêu số lượng. Phép cũ nhiều lần tại một tọa độ được chuyển thành các mục điểm tương ứng; số mục phải bằng N. Gói ZIP vẫn có sao lưu/AtomicFile và kiểm tra cùng độ phân giải.

Log `files/diagnostics/script/session.log` ghi lệnh gửi, callback Android và thao tác bỏ qua; không chứng minh game đã dùng đủ quân/phép. Khả năng rải hết quân phụ thuộc điểm và thời gian bạn đặt. Build: `gradlew -p android assembleDebug testDebugUnitTest lintDebug`; Rust: `cargo test --manifest-path android/native/Cargo.toml --locked`.
