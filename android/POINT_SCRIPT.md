# Kịch bản điểm chạm

Màn khởi động mới là `ScriptActivity`. Một bộ điều phối Kotlin (`ScriptRunner`) sở hữu toàn bộ phiên. Rust cung cấp quan sát qua `readLoot`, `readSlot` và `findSample`; bộ điều phối mới không gọi `Native.step`.

## Thiết lập

- Chọn hồ sơ trên màn chính, nhập ba ngưỡng và số trận. Số trận 0 nghĩa là chạy đến khi Dừng.
- Trong **Điểm nút và trạng thái**, mở ảnh và chạm vị trí nút. Khung dùng nhận diện được lưu riêng với điểm chạm. Mẫu cũ được nhập cùng điểm gợi ý, cần xác nhận trước khi chạy.
- Trong **Quân, tướng và phép**, đặt điểm chọn ô, số lượng, A–B cho quân hoặc một điểm cho tướng/máy. Với phép, chấm các điểm theo thứ tự và chỉnh số lượng tại từng điểm. Có thể thêm ô nguồn cùng loại.
- Ảnh phải có đúng kích thước khung game đã hiệu chỉnh. Hai ngón zoom/kéo ảnh. Chạm đặt điểm hoặc kéo điểm để di chuyển. Tọa độ luôn tính theo ảnh gốc.
- **Camera và thời gian** lưu khoảng vuốt lên, sang trái và xuống, thời gian ổn định sau vuốt và thời hạn đọc tài nguyên.
- Trong màn này có **Tốc độ triển khai (%)**, lưu riêng thiết bị và dùng chung mọi hồ sơ. 100% là nhịp cũ, 150% giảm thời gian chờ thao tác xuống khoảng 2/3, 50% tăng gấp đôi. Nhịp chụp không dưới 350 ms; thời gian kéo, giữ, ổn định camera và các thời hạn phục hồi giữ nguyên. Phiên đang chạy dùng tốc độ tại lúc bắt đầu.
- Mẫu nhận diện dùng chung giữa các hồ sơ trên cùng thiết bị. Mỗi hồ sơ giữ riêng đội hình, thứ tự, điểm, số lượng và thời gian. Các tướng có mốc nhận diện gần nhất.

## Quy tắc chạy

1. Nhận màn hiện tại, mở game và đi qua Chiến đấu → Tìm trận đấu → Tấn công bằng điểm đã lưu.
2. Đọc đầy đủ ba số, yêu cầu hai lần đọc trùng trên cảnh ổn định rồi so từng số ≥ ngưỡng. Rust đọc trước, ML Kit đóng gói offline bổ sung dòng chưa đọc được. Hết hạn thì lưu ảnh và Next.
3. Vuốt camera theo cấu hình, dùng trực tiếp A–B. Quân thường nhấn giữ 650 ms tại A rồi kéo đến B; thời gian kéo chỉnh riêng từng quân trong khoảng 350–10000 ms, mặc định 1650 ms. App đợi theo cấu hình rồi yêu cầu hai ảnh ô quân ổn định, tính số đã thả bằng số trước trừ số sau. Chưa đạt mục tiêu thì kéo ngược B–A, tiếp tục qua lại. Mục tiêu là số nhỏ hơn giữa số đặt và số mang theo. Một lượt kéo có thể thả vượt mục tiêu; app ghi số thực tế và dừng ô đó sau lượt kéo. Tướng và máy vẫn chạm một điểm, phép dùng các điểm riêng.
4. Tướng, máy và quân có A trùng B liên tiếp được gom thành nhóm tối đa 4 ô, giữ thứ tự danh sách. App đọc trước các ô, gửi chuỗi chọn/thả, rồi xác nhận riêng từng ô qua hai ảnh ổn định. Chỉ bổ sung ô còn thiếu; số không đọc chắc thì lưu ảnh và bỏ ô đó, không báo thành công. Sau đội hình, đợi 3 giây, kích hoạt kỹ năng theo logic riêng, rồi vuốt camera cho phép.
5. Mỗi điểm phép có số lượng riêng, mặc định 1. Các lần thả tại cùng điểm được gom tối đa 3/lô, đọc trước/sau lô trên hai ảnh; tuyệt đối không gộp qua ranh giới hai điểm. Nếu mới giảm một phần, đợi hết hạn cập nhật rồi bổ sung phần thiếu tại cùng điểm. Thiếu phép thì dùng lần lượt đến khi hết; nhiều ô cùng loại tiếp tục cùng danh sách điểm. Không đọc chắc, giảm vượt lô hoặc không giảm sau hai lần thử thì lưu ảnh và bỏ phần còn lại của loại đó.
6. Bấm 1x khi thấy mẫu nếu đã bật, đợi kết quả tối đa 3 phút, bấm Về làng và xác nhận làng chính tối đa 45 giây. Chỉ cộng trận đã có kết quả và về làng; lặp đến giới hạn.

## Gián đoạn và phục hồi

Hai trạng thái đã lấy mẫu là **Có thể tấn công sau** và **Không thể tấn công làng này**. App chờ 120 giây rồi mở lại và thử tìm tiếp. Màn lỗi tìm nhà có điểm Về làng riêng. Màn lạ khác dùng tối đa ba lần phục hồi, mỗi lần 120 giây, rồi tạm dừng và lưu ảnh.

Khi game rời màn hình trong trận hoặc phiên được phục hồi sau khi tiến trình ngắt, app bỏ tiến độ triển khai cũ và quay lại luồng tìm nhà. Không tiếp tục thả từ bước cũ sau khi mở lại game. Mất quyền chụp/trợ năng cần cấp lại; khi trợ năng kết nối lại, phiên còn lưu được tiếp tục qua thời gian chờ phục hồi.

Nút **Dừng Loot Finder** nổi trên game cho phép ngắt mà không phải mở app khác. Dừng hủy việc chụp và các thao tác/lần thử đang chờ.

Cử chỉ thông thường có thời hạn chờ callback 10 giây; kéo thả quân có thêm thời gian giữ và kéo đã đặt, tránh bị báo quá hạn khi kéo dài. Ảnh chụp có thời hạn 15 giây. Quá hạn thì lưu ảnh và phục hồi. Mỗi thao tác mang mã riêng, nên callback cũ trả về sau phục hồi sẽ bị bỏ qua. Cửa sổ nút Dừng giữ màn hình sáng trong phiên.

Sau một lượt kéo, app dành thời gian chờ đã đặt cộng thêm 4 giây để kiểm tra số quân. Hai lượt kéo ngược chiều liên tiếp không giảm quân thì lưu ảnh toàn màn và ô quân, bỏ phần còn lại của ô đó rồi tiếp tục đội hình. Số không đọc được, không ổn định hoặc tăng bất thường cũng có thời hạn và lưu ảnh trước khi bỏ qua. Log ghi chiều kéo, thời gian, số trước/sau và tổng số đã dùng.

Trên tablet Samsung đã thử, **Game Booster → Bảo vệ cảm ứng tự động** được đổi từ **3 phút** sang **Không bao giờ**. Lớp khóa chạm của Game Booster từng chặn cử chỉ và làm tối màn, vì vậy cần kiểm tra thiết lập này khi hiệu chỉnh máy Samsung mới. [Hướng dẫn Touch protection của Samsung](https://www.samsung.com/latin_en/support/apps-services/how-to-use-touch-protection-in-the-game-booster-app/).

## Popup khi mở game

Đã thêm mẫu **Chào mừng Chỉ Huy quay lại** từ ảnh thực tế trên tablet. App nhận phần tiêu đề cố định qua hai ảnh, bấm điểm OK đã lưu một lần rồi đợi popup biến mất trên hai ảnh liên tiếp. Sau đó app tiếp tục bước đang chờ; thời gian bị popup che được cộng lại vào thời hạn bước đó. Nếu sau 10 giây popup vẫn còn, app lưu ảnh và chuyển sang phục hồi.

Trong **Điểm nút và trạng thái → Thêm popup lúc mở game**, khoanh phần chữ/khung ổn định để nhận diện, sau đó đặt riêng điểm đóng/OK. Mẫu popup dùng chung giữa các hồ sơ trên cùng thiết bị. Những popup chưa có mẫu vẫn đi qua nhánh lỗi lạ đã giới hạn, để bổ sung mẫu từ ảnh thực tế.

## Bằng chứng và kiểm thử

Log nằm tại `files/diagnostics/script/session.log`; ảnh lỗi ở cùng thư mục, giữ tối đa 40 ảnh. Tiến độ nằm trong `script_session`, cấu hình và thư viện mẫu nằm trong `files/datasets/<id>/data.json`; `files/active-dataset` chọn kho hiện tại. `android/tools/tablet_probe.py` chỉ dùng cho kiểm thử qua ADB, APK không phụ thuộc máy tính.

Đội hình trên tablet được cập nhật theo yêu cầu: Công tước (Mẫu 1) tại A, Queen (Mẫu 4) tại B, Rồng kéo A–B 2400 ms, sau đó máy, Witch, Quản giáo (Mẫu 3) và Hoàng tử (Mẫu 2) ở trung điểm A–B. Quân thường chọn kiểu Một điểm hoặc Giữ kéo A–B trong chi tiết; tướng/máy chỉ hiện một điểm; nhóm chỉ cần một quân sẽ chạm một lần. Đội hình theo đúng thứ tự danh sách; kỹ năng được xử lý sau khi đã triển khai hết đội hình. Mẫu phép từng ghi nhầm “Hồi sinh” đã đổi thành “Tăng tốc”. Ba điểm Tăng tốc mới sau camera phép là (25%,35%), (50%,20%), (75%,35%), mỗi điểm 1 bình, ưu tiên nửa màn hình trên; Vật tổ giữ các điểm đã đặt. Đây là cấu hình tablet, không áp cứng những tọa độ này lên thiết bị mới.

Đã chạy thành công một phiên hai trận trên SM-X526B: đủ 17 Rồng, Witch, máy công thành, bốn tướng, 8 Vật tổ và 3 phép ở ô thứ hai; tự về làng, tự vào trận kế và dừng đúng 2 trận. Đã quan sát chu kỳ phục hồi 120 giây sau khi buộc đóng game giữa lượt thả. Kiểm thử dài hơn và các nhánh lỗi tiếp tục được ghi riêng theo bản APK.

Nguồn API: [AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService), [ML Kit bundled OCR](https://developers.google.com/ml-kit/vision/text-recognition/v2/android).
