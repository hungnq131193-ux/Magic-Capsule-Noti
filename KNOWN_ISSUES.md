# KNOWN_ISSUES — Magic Capsule Noti (trước 1.0.0: H Origin)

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

## 0.2.2 (2026-11-12)
- Người dùng không muốn vạch tay nắm. Thay bằng: viên thuốc bắt đầu trong vùng thanh trạng thái được kéo dài
  tới 12dp dưới thanh trạng thái (bật mặc định, tắt ở Giao diện). Máy ảo AOSP 14: chạm phần trên (trong thanh
  trạng thái) không tới app, chạm phần dưới mở rộng, chạm ngoài thu lại, giữ lâu mở app.
- Nhật ký 0.2.1 từ HONOR BRT-AN00: nhiều lần chạm tới app và đảo có mở rồi thu lại do chạm ngoài, nhưng nhật ký
  không phân biệt chạm vào viên thuốc hay vào vạch. Bản 0.2.2 ghi thêm số đo màn hình (dòng "Geo").
- Lỗi đã sửa: dịch vụ khởi động lúc máy ở màn hình khóa (sau boot / sau cập nhật) đọc được statusBar=0, không có
  cutout và trạng thái toàn màn hình bị kẹt → đảo ẩn hoặc sai vị trí. Giờ đo lại mỗi 3 giây khi màn hình bật và
  khi mở khóa.
- Chặn popup trên HONOR: nhật ký chỉ có "notification from an app that is not selected" → trong lúc thử chưa có
  thông báo nào đến từ ứng dụng nằm trong danh sách đã chọn (hoặc danh sách trống). Chờ nhật ký 0.2.2 (có số app đã chọn).

## 0.2.3 (2026-11-12) — phản hồi HONOR BRT-AN00 với 0.2.2
- "Mở rộng giật lag": cửa sổ WRAP_CONTENT bị đổi kích thước ở mỗi khung hình của animateContentSize. Sửa bằng
  `PillHost`: bản sao vô hình của viên thuốc được đo ở kích thước cuối ngay lập tức, cửa sổ chỉ đổi kích thước một
  lần mỗi chuyển động (lớn lên ngay khi mở; thu lại sau khi chuyển động thu xong). Spring không nảy để viên thuốc
  không vượt kích thước cửa sổ. Chờ người dùng xác nhận độ mượt trên máy thật (máy ảo không đánh giá được).
- Người dùng khẳng định trên máy họ chạm vào viên thuốc quanh camera vẫn ăn → trả hình học mặc định về như 0.2.0
  (`extendPill` mặc định tắt, khóa lưu mới `extend_pill_v2`). Trên máy ảo AOSP thì vùng thanh trạng thái vẫn nuốt chạm.

## 0.8.0 — Capsule thật (chưa thử trên máy)
- Chưa biết trên HONOR BRT-AN00 / Android 17 cách nào hiện viên nang: dữ liệu capsule HONOR, Live Update, cả hai hay không cách
  nào. Dùng "Gửi capsule thử" lần lượt ở 3 chế độ và gửi lại dòng chẩn đoán + nhật ký.
- Có tin báo MagicOS 10 (Android 16) chặn dữ liệu capsule HONOR của app ngoài danh sách trắng; Live Update từng có báo cáo
  chạy trên HONOR Android 17 nhưng chưa xác minh ở đây.
- Mỗi thông báo được đăng lại nên khay thông báo có thêm một dòng của H Origin.
- Google xếp tin nhắn chat vào loại không nên dùng Live Update; chỉ ảnh hưởng nếu đưa lên Play.


## 0.8.1 — Thuần Magic Capsule hệ thống
- Toàn bộ giới hạn của lớp phủ `TYPE_APPLICATION_OVERLAY` và micro nền từ các bản ≤ 0.7.2 không còn áp dụng vì ứng dụng đã bỏ hẳn cơ chế vẽ lớp phủ.
- Hiển thị thực tế của viên nang phụ thuộc vào SystemUI / MagicOS và cấu hình Magic Capsule / Live Update trên máy.

## 0.8.5
- Máy ảo Android 17 AOSP không có API capsule HONOR nên chỉ kiểm tra được vòng đời và Live Update. Hình dáng viên nang thật,
  phụ đề và "Hiệu ứng HONOR thử nghiệm" trên BRT-AN00 chưa được xác nhận.
- Viên nang không hiện khi đang mở chính H Origin (hệ thống ẩn), nên nút xem thử chờ 3 giây để về màn hình chính.
- Nếu gỡ H Origin khi "Tự động tắt" biểu ngữ đang bật, các kênh đã đổi không tự trở lại: tắt công tắc trước khi gỡ.
- Danh sách kênh có biểu ngữ chỉ gồm kênh đã có tin từ lúc tiến trình ứng dụng chạy.

## 0.8.7
- Chưa xác nhận trên BRT-AN00: chạm viên nang có mở thẳng app / trình phát hay MagicOS vẫn mở thẻ của máy trước.
- Mở trình phát làm app đang ở trước tạm mất tiêu điểm; vài app video có thể tự tạm dừng.
- App phát âm thanh không dùng MediaSession thì không nhận ra được.
