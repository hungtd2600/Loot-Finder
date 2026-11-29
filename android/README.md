# Loot Finder cho Android

APK ARM64 chạy trực tiếp trên điện thoại và đọc Gold, Elixir, Dark Elixir ngay trên máy. Luồng tự mở game và điều hướng được hiệu chỉnh cho Galaxy S21+ ở chế độ ngang 2400 × 1080 với giao diện Clash of Clans tiếng Việt.

## Bắt đầu tìm nhà

1. Bật **Loot Finder** trong cài đặt trợ năng. Với đội hình tự thả quân, chọn **Đủ số trận đã đặt** hoặc **Đến khi bấm Dừng**. Bấm **Bắt đầu tìm**, xác nhận đội hình và đồng ý chia sẻ toàn màn hình.
2. App tự mở Clash of Clans. Nếu đang ở làng chính, app chụm hai ngón một lần để thu nhỏ rồi bấm **Chiến đấu → Tìm trận đấu → Tấn công**. Nếu game mở ở một màn đã nhận ra giữa luồng, app tiếp tục ở bước đó.
3. Khi thấy màn xem nhà đối thủ có nút **Tiếp theo**, app đếm chữ số và nhận diện chữ số đầu của từng tài nguyên. Nếu kẹt khi chuyển màn, app tạm dừng và báo tên nút đã bấm trong thông báo. Nếu gặp màn lạ, app tạm dừng để bạn kiểm tra.

Bạn có thể bấm **Dừng** trong thông báo. Khi bắt đầu phiên mới, Android sẽ hỏi quyền chia sẻ lại.

Nhập ngưỡng **Vàng** và **Tiên dược** theo bội số của 100.000, **Hắc tiên dược** theo bội số của 1.000. Có thể nhập 0. Loot Finder lưu bộ ngưỡng dùng gần nhất khi bắt đầu phiên.

| Kết quả | Ứng dụng |
| --- | --- |
| Giá trị nhỏ nhất suy ra của cả ba tài nguyên đều đạt ngưỡng | Nếu đã chọn mẫu **Quân chính**, app chuẩn bị thả quân. Khi chọn **Thả quân thủ công**, app dừng ở nhà đang xem. |
| Giá trị nhỏ nhất suy ra của ít nhất một dòng thấp hơn ngưỡng | Bấm **Tiếp theo** một lần và chờ xác nhận nhà đã đổi. Ví dụ, 7 chữ số bắt đầu bằng `1` bảo đảm ít nhất 1.000.000. Nếu ngưỡng là 1.200.000, app bỏ qua nhà. |
| Hết 8 giây vẫn chưa đọc chắc, nhưng màn xem nhà và nút **Tiếp theo** hiện ổn định | Bấm **Tiếp theo** một lần để tìm tiếp. |
| Chưa xác nhận được màn xem nhà sau 8 giây hoặc chưa xác nhận nhà mới sau 25 giây | Tạm dừng để bạn kiểm tra màn hình. |

App chờ tối đa 45 giây để game xuất hiện ở chế độ ngang, 15 giây cho mỗi lần chuyển màn sau **Chiến đấu** hoặc **Tìm trận đấu**, và 60 giây để thấy nhà đầu tiên sau **Tấn công**. Khi nhận ra màn kế tiếp, app tiếp tục ngay.

## Chọn quân để tự thả

1. Mở **Đội hình → Thêm mẫu quân** và chọn ảnh toàn màn hình 2400 × 1080 chụp khi ô quân còn lính. Chạm đúng ô trên ảnh, kiểm tra chân dung, đặt tên và lưu. Với tướng, dùng **Thêm mẫu tướng** và ảnh thanh quân lúc tướng chưa xuống sân.
2. Trong thư viện mẫu, chạm thẻ để chọn quân chính hoặc thêm quân bổ sung. Chạm thẻ đang triển khai để đổi thứ tự trong nhóm hoặc thay ảnh. Mỗi thẻ tướng hiện lần gần nhất app nhận ra tướng đó khi đối chiếu thanh quân. Với thẻ thiếu ảnh, app sẽ tự bổ sung khi nhận diện đúng mẫu. Bạn có thể dùng **Thay ảnh hiển thị** để chọn ảnh khác.
3. Khi gặp nhà đạt ngưỡng, app vuốt lên rồi sang trái, tìm vạch đỏ ở cạnh dưới bên phải và tính hai đầu đường thả. App chạm A rồi kéo qua lại cho đến khi quân chính hết. Sau đó app dùng cùng đoạn để thả từng loại quân bổ sung đã chọn. App bỏ qua quân bổ sung vắng mặt hoặc đã hết, và tạm dừng nếu không phân biệt được mẫu hoặc hai lượt kéo liên tiếp không làm số quân giảm.
4. Trước khi thả quân đầu tiên, app đối chiếu đủ bốn tướng đã xác nhận với thanh quân. Sau khi thả từng tướng tại điểm A, app kiểm tra ô tướng đã chuyển sang trạng thái chiến đấu. App đợi 3 giây sau tướng cuối rồi bấm từng kỹ năng còn sẵn sàng và kiểm tra ô đã chuyển xám.
5. App chờ tối đa 3 phút để thấy **Về làng**, dù thắng hay thua. Khi nút hiện ổn định, app bấm một lần và chờ tối đa 45 giây để xác nhận làng chính. Sau đó app tính trận vừa đánh và tìm tiếp với đội hình cùng ngưỡng đã xác nhận đầu phiên, hoặc dừng nếu đủ số trận.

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
