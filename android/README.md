# Loot Finder cho Android

APK Kotlin + Rust ARM64 chạy độc lập qua Trợ năng trên Android 11 trở lên. Chỉ còn một giao diện và một bộ chạy kịch bản điểm chạm; MainActivity, ProjectionService và bộ FSM Rust cũ đã bỏ. Thuật toán đọc ảnh/chữ số và định dạng đọc dữ liệu cũ được giữ để chuyển đổi cấu hình.

## Thiết lập và chạy

1. Bật Loot Finder trong Cài đặt trợ năng.
2. Chọn hồ sơ, nhập ngưỡng vàng/tiên dược theo bước 100.000 và dầu đen theo bước 1.000. Số trận 0 nghĩa là đến khi Dừng.
3. Trong **Điểm nút và trạng thái**, lấy vùng nhận diện và đặt riêng điểm bấm. Mẫu mới phải được kiểm tra trên ảnh thứ hai và xác nhận kết quả.
4. Trong **Hiệu chỉnh tài nguyên và ô thanh quân**, khoanh ba số loot, Tiếp theo, vùng cảnh và toàn bộ một ô quân chưa chọn. Hai ngón zoom/kéo ảnh; một ngón khoanh/chỉnh góc. Kiểm tra trên ảnh thứ hai.
5. Trong **Quân, tướng và phép**, chọn mẫu, thứ tự, số lượng, vị trí và thời gian. Quân thường chọn riêng **Một điểm** hoặc **Giữ kéo A–B**; tướng và máy công thành chỉ có **Điểm thả**. Phép có P1…Pn và số lượng riêng từng điểm.
6. Bấm **Bắt đầu tìm**, xác nhận đội hình. Không cần cấp MediaProjection; app chụp qua trợ năng. Dừng bằng nút nổi hoặc nút Dừng trong app.

Mẫu cũ thiếu ảnh nguồn vẫn giữ mô hình nhận diện và khả năng chạy khi đủ cấu hình. App hiển thị phần thiếu và cho chọn ảnh mới để sửa. Không tự coi mẫu mới là đã xác nhận.

## Hồ sơ và dữ liệu

**Hồ sơ đánh** ở giao diện chính hỗ trợ tạo, nhân bản, đổi tên và xóa. Nhân bản giữ điểm, số lượng, thứ tự và thời gian riêng, dùng chung mã mẫu ổn định. Đổi tên không làm mất liên kết mẫu.

**Xuất / nhập toàn bộ dữ liệu** tạo ZIP gồm tất cả cấu hình, hồ sơ, ảnh gốc, chữ số và xác nhận mẫu. Nhập chỉ hỗ trợ cùng độ phân giải khung game. Cùng độ phân giải giữ trạng thái xác nhận; bố cục game khác vẫn cần tự chỉnh điểm.

Nhập yêu cầu dừng phiên, kiểm tra định dạng/checksum/đường dẫn/schema và tạo bản sao lưu trước khi thay thế. Dữ liệu được ghi vào thư mục mới rồi chuyển con trỏ AtomicFile; lỗi trước commit giữ bộ cũ. Các bản sao lưu trước nhập có nút xuất riêng trong app. Phiên đang chạy và quyền Android không nằm trong gói.

Lần đầu nâng cấp tự đọc và chuyển dữ liệu cũ. Sau đó app chỉ đọc kho mới `files/datasets/<id>/data.json`, ảnh và mẫu tài nguyên trong cùng dataset. `files/active-dataset` chọn bộ đang dùng. Bản gốc cũ không dùng cho vận hành.

## Back và phiên chạy

Back quay về trang cha. Bản nháp hỏi Lưu / Bỏ thay đổi / Ở lại. Ở trang chính, Back thu nhỏ và giữ phiên; đang chạy thì mở lại game. Mở cài đặt trong Loot Finder tạm giữ lệnh; khi quay lại game đọc lại số thực tế, chỉ bổ sung phần thiếu. Mỗi phiên dùng bản chụp cấu hình riêng.

Vào trận → đọc đủ ba số ổn định → vuốt camera → thả theo thứ tự → kiểm tra từng ô (theo nhóm khi phù hợp) → kỹ năng tướng → camera phép → phép theo các điểm → 1x nếu có → Về làng → trận tiếp theo. Xem chi tiết trong [POINT_SCRIPT.md](POINT_SCRIPT.md).

Thoát game giữa trận bỏ tiến độ cũ và chờ 120 giây. Lỗi lạ phục hồi tối đa 3 lần, mỗi lần chờ 120 giây, rồi lưu ảnh và dừng. Log: `files/diagnostics/script/session.log`.

## Build

Cần JDK 17+, SDK/NDK 27.2.12479018, Rust target aarch64-linux-android. Đặt ANDROID_HOME và ANDROID_NDK_HOME; chạy `gradlew -p android assembleDebug testDebugUnitTest lintDebug`. Rust: `cargo test --manifest-path android/native/Cargo.toml --locked`.
