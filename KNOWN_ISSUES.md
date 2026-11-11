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

## M2 (0.2.0)
- Chặn popup: thông báo bị xóa ngay khi xuất hiện nên popup của hệ thống có thể lóe lên rất nhanh
  trước khi biến mất; thông báo không còn trong khay (đã cảnh báo trong hộp thoại khi bật).
- Đo độ ồn: hệ thống chỉ cho dịch vụ dùng micro khi được bật lúc ứng dụng đang mở. Sau khi khởi động
  lại máy (hoặc dịch vụ bị hệ thống tắt rồi tự chạy lại), số dB hiện "--" cho tới khi mở ứng dụng một lần.
- Đảo tải lên/xuống: theo kế hoạch, thông báo tiến trình bị xóa (kể cả do hủy tải) cũng hiện "Hoàn tất".
- Đảo cuộc gọi chỉ bắt được ứng dụng đặt category cuộc gọi hoặc dùng CallStyle cho thông báo.
- Chưa kiểm tra được trên máy ảo: cuộc gọi, tiến trình tải, đo dB (máy ảo không có micro thật), chặn popup,
  các ô Control Center mới (lệnh bấm ô qua dòng lệnh không hoạt động trên máy ảo).

## Phản hồi máy thật: HONOR BRT-AN00, Android 17 (MagicOS), bản 0.2.0 (2026-11-12)
- Chạm vào viên thuốc quanh camera không mở rộng: giống máy ảo AOSP, thanh trạng thái giữ thao tác chạm.
  Bản 0.2.1 thêm "tay nắm" (vạch nhỏ ngay dưới thanh trạng thái, dưới viên thuốc), bật mặc định, tắt được ở
  Giao diện. Trên máy ảo: chạm tay nắm mở rộng, chạm ngoài thu lại, giữ lâu mở app. Chờ xác nhận trên HONOR.
- Chặn popup cho một ứng dụng cụ thể "không thấy được": chưa rõ là không tìm thấy chỗ chọn ứng dụng hay đã chọn
  mà popup vẫn hiện. Bản 0.2.1 làm rõ nút "Chọn ứng dụng" và ghi nhật ký lý do (không chứa tên app/nội dung).
  Chờ nhật ký từ người dùng.
