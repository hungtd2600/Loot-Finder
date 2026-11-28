# Loot Finder cho Android

APK ARM64 chạy trực tiếp trên điện thoại và đọc Gold, Elixir, Dark Elixir ngay trên máy. Luồng tự mở game và điều hướng được hiệu chỉnh cho Galaxy S21+ ở chế độ ngang 2400 × 1080 với giao diện Clash of Clans tiếng Việt.

## Bắt đầu tìm nhà

1. Bật **Loot Finder** trong cài đặt trợ năng. Trong Loot Finder, bấm **Bắt đầu tìm** rồi đồng ý chia sẻ toàn màn hình.
2. App tự mở Clash of Clans. Nếu đang ở làng chính, app chụm hai ngón một lần để thu nhỏ rồi bấm **Chiến đấu → Tìm trận đấu → Tấn công**. Nếu game mở ở một màn đã nhận ra giữa luồng, app tiếp tục ở bước đó.
3. Khi thấy màn xem nhà đối thủ có nút **Tiếp theo**, app đọc ba số. Nếu kẹt khi chuyển màn, app tạm dừng và báo tên nút đã bấm trong thông báo. Nếu gặp màn lạ, app tạm dừng để bạn kiểm tra.

Bạn có thể bấm **Dừng** trong thông báo. Khi bắt đầu phiên mới, Android sẽ hỏi quyền chia sẻ lại.

| Kết quả | Ứng dụng |
| --- | --- |
| Gold ≥ 1.000.000, Elixir ≥ 1.000.000 và Dark Elixir ≥ 10.000 | Dừng ở nhà hiện tại và rung ngắn một lần. |
| Đọc chắc cả ba số và có số dưới ngưỡng | Bấm Next một lần và chờ đến khi xác nhận nhà đã đổi. |
| Không đọc chắc hoặc không xác nhận được sau 12 giây kể từ quyết định Next | Tạm dừng để bạn kiểm tra màn hình. |

## Hiệu chỉnh trên điện thoại

1. Chụp ảnh toàn màn hình ngang khi game đang hiển thị ba dòng loot và nút Next. Dùng ảnh gốc chưa cắt.
2. Mở **Loot Finder → Hiệu chỉnh** và chọn ảnh. Đánh dấu lần lượt ba vùng số, nút Next và một phần lớn bố cục nhà. Vùng số cần ôm chiều cao của chữ số, chừa chiều ngang cho số dài hơn và tránh các biểu tượng. Chọn vùng bố cục gồm sân và công trình, tránh đồng hồ và các nút.
3. Nhập các số nhìn thấy trong ảnh rồi lưu. Nếu ứng dụng báo còn thiếu chữ số, chụp nhà khác và chọn **Thêm ảnh mẫu**. Ảnh bổ sung cần cùng kích thước và vị trí các dòng loot.

Để xác nhận đã đổi nhà, Rust cần thấy nút Next biến mất, sau đó màn hình xem nhà xuất hiện lại với bố cục khác đủ rõ và ổn định qua nhiều ảnh. Hai nhà có cùng loot vẫn có thể được phân biệt bằng bố cục. Nếu cảnh tải quá nhanh hoặc bố cục quá giống nhau, ứng dụng có thể tạm dừng.

## Build và kiểm thử

Cần JDK 21, SDK 36.1, NDK 27.2.12479018, Rust 1.85 trở lên và target `aarch64-linux-android`. Đặt `ANDROID_HOME` tới SDK. Nếu NDK nằm ngoài SDK, đặt thêm `ANDROID_NDK_HOME` tới thư mục phiên bản NDK.

Từ thư mục này trên Windows:

```powershell
rustup target add aarch64-linux-android
cargo test --locked --manifest-path native/Cargo.toml
.\gradlew.bat assembleDebug
```

APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`. Kotlin mở game, quản lý quyền và phiên chụp, gửi cử chỉ và rung. Rust nhận diện màn hình và điều khiển vòng tìm nhà. Các mẫu điều hướng trong `native/calibration/s21-vi` là các lưới màu lấy từ ảnh hiệu chỉnh, dùng riêng với bộ mẫu chữ số trên điện thoại.
