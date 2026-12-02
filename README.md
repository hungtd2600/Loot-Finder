# Loot Finder

Ứng dụng Android Kotlin + Rust chạy trực tiếp trên điện thoại và tablet, dùng ảnh mẫu và điểm chạm được hiệu chỉnh riêng trên từng thiết bị.

Giao diện **kịch bản điểm chạm** quản lý hồ sơ, ngưỡng, số lượng quân, đường A–B, tướng và nhiều loại phép có điểm thả riêng. Kotlin điều phối phiên và các thao tác Android; Rust đọc ảnh và số. Bộ đọc tài nguyên đọc đầy đủ ba giá trị; OCR đóng gói offline bổ sung các dòng khó đọc.

Luồng chạy gồm tự mở game, tìm nhà đạt ngưỡng, thả đội hình và phép theo cấu hình, về làng rồi lặp trận. Có nút Dừng nổi, lưu ảnh khi lỗi và phục hồi theo chu kỳ 120 giây. Giao diện mới dùng chụp qua trợ năng trên Android 11+.

Xem [hướng dẫn kịch bản điểm chạm](android/POINT_SCRIPT.md) và [build, thư viện mẫu và hiệu chỉnh](android/README.md).
