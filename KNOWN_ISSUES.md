# KNOWN_ISSUES — H Origin

## Chạm vào đảo khi đảo nằm trong vùng thanh trạng thái
- Máy ảo Android 14 (AOSP, API 34), bản 0.1.0: khi viên thuốc nằm quanh camera (trong vùng thanh
  trạng thái), chạm và giữ lâu không tới được đảo vì thanh trạng thái của hệ thống nằm trên lớp phủ
  `TYPE_APPLICATION_OVERLAY` và nhận hết thao tác chạm. Đảo vẫn hiển thị và đổi nội dung bình thường.
- Cách xử lý: bật Giao diện → "Hạ đảo xuống dưới thanh trạng thái". Khi đó chạm để mở rộng, chạm ra
  ngoài để thu lại và giữ lâu để mở ứng dụng đều hoạt động.
- Chưa có kết quả trên OriginOS / HyperOS / ColorOS — chờ người dùng báo lại.

## Giới hạn do không dùng Trợ năng
- Đảo không hiển thị trên màn hình khóa.

## Chưa kiểm tra được trên máy ảo
- Đảo nhạc với ứng dụng nhạc thật, ẩn khi toàn màn hình, ô Control Center, tự chạy sau khởi động lại.
