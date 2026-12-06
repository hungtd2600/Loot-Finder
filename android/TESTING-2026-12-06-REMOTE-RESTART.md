# Tiếp tục phiên bằng khởi động lại game · 06/12/2026

Thay đổi này thuộc bản phát hành **0.5.3** (versionCode 12), thay cho hành vi Tiếp tục cũ của bản 0.5.2. Chưa cài hoặc kiểm thử luồng Buộc dừng trên thiết bị thật; các kiểm tra dưới đây chạy ở mức mã nguồn/biên dịch.

## Hành vi mới

- Lệnh web `RESUME` luôn mở thông tin ứng dụng Clash of Clans trong Cài đặt Android bằng Trợ năng, bấm **Buộc dừng**, xác nhận hộp thoại rồi chờ nút Buộc dừng bị vô hiệu hóa. Game đã dừng sẵn cũng được chấp nhận, khi nhận đúng trang thông tin game.
- Chỉ sau khi xác nhận đã đóng mới mở game. Bỏ hàng đợi thả quân/phép/kỹ năng, ảnh và trạng thái tìm nhà của lượt cũ; chuyển về NAV để nhận popup, làng và đi lại luồng tìm nhà/farm. Giữ session ID, hồ sơ, ngưỡng và số trận đã hoàn thành. Cấu hình web chờ vẫn chỉ áp dụng khi nhận làng chính; đạt giới hạn trận thì dừng tại làng như trước.
- Nếu ngắt giữa trận hoặc đang triển khai/chờ kết quả, vẫn giữ quy tắc chờ 120 giây. Đóng game ngay, mở lại sau hạn chờ. RESUME trong thời gian phục hồi giữ deadline đang có; không cộng lại hai phút. Thời gian điều khiển Cài đặt được tính vào thời gian chờ này.
- Khi hết 8 giây mà chưa xác nhận Buộc dừng, không mở game hoặc farm: tạm dừng, ghi log/ảnh và từ chối lệnh. Không coi việc chạm OK là bằng chứng đã đóng game.
- Trong lúc đóng game, bộ quan sát game và hàng đợi cử chỉ đều ngừng. Callback cũ bị loại theo token/revision khi có Dừng hoặc RESUME mới. Trợ năng kết nối lại ở giai đoạn RESTART sẽ thử lại bước đóng, giữ deadline đã lưu.
- Chỉ đổi hành vi RESUME từ web. START/Phiên mới và việc tiếp tục nội bộ để hoàn thành Dừng sau trận không bị buộc đóng game.

## Kiểm tra đã chạy

`gradlew -p android testDebugUnitTest compileReleaseKotlin lintDebug --offline`

- 33 Kotlin unit tests PASS, gồm kiểm tra quy trình Buộc dừng: đúng trang game, xác nhận một lần, chờ trạng thái disabled, game đã dừng sẵn và giao diện không nhận ra.
- Kiểm tra deadline: mở sau khi đóng từ trạng thái không đánh, 120 giây khi ngắt trận, giữ deadline qua RESUME lặp/reconnect. Các kiểm tra cũ về lệnh trùng, revision/Dừng và hàng đợi quân/kỹ năng vẫn PASS.
- Biên dịch debug/release Kotlin PASS. Lint 0 errors, 40 warnings hiện hữu.
- Chưa xác minh giao diện Buộc dừng trên thiết bị thật ở đợt này. Các hãng/ngôn ngữ Cài đặt khác mẫu Việt/Anh hoặc không cung cấp ID nút xác nhận chuẩn sẽ báo không đóng được và tạm dừng.

Lần kiểm tra thiết bị sau cần đối chiếu: Home/danh sách ứng dụng → RESUME → Cài đặt đúng game → nút Buộc dừng disabled → mở game → popup/làng → tìm nhà; sau đó thử Dừng ngay giữa lúc đóng và thử RESUME khi trận đang diễn ra. Không tự chạy các lượt này khi chưa có yêu cầu thử bản mới.
