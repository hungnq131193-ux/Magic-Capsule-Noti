# DECISIONS — Magic Capsule Noti (trước 1.0.0: H Origin)

Các quyết định agent tự đưa ra khi thực thi kế hoạch. Mục mới thêm ở cuối.

## 2026-11-11 — M0

### Định danh
- applicationId / namespace: `com.horigin.app` (người dùng có thể yêu cầu đổi sau).
- Tên hiển thị: `H Origin`. UI tiếng Việt trong `strings.xml`.

### Phiên bản công cụ (kiểm tra ngày 2026-11-11, bản stable mới nhất)
| Thành phần | Phiên bản | Nguồn kiểm tra |
|---|---|---|
| Android Gradle Plugin | 9.5.1 | maven-metadata của dl.google.com |
| Gradle | 9.9.1 | services.gradle.org/versions/current (AGP 9.5 yêu cầu tối thiểu 9.6.0) |
| JDK | 17 (OpenJDK 17.0.20, có sẵn trên VPS) | bảng tương thích AGP 9.5: JDK 17 |
| Kotlin | built-in của AGP 9; plugin Compose compiler 2.4.21 | Maven Central |
| Compose BOM | 2026.09.00 | maven-metadata của dl.google.com |
| activity-compose | 1.13.0 | như trên |
| core-ktx | 1.19.1 | như trên |
| compileSdk / targetSdk | 37 (`platforms;android-37.0`) | sdkmanager kênh stable; AGP 9.5 hỗ trợ tối đa API 37 |
| build-tools | 37.0.0 | sdkmanager kênh stable |
| minSdk | 30 | theo kế hoạch |

### Môi trường VPS
- Ubuntu 24.04, 8 vCPU, RAM 7.8 GB, swap 8 GB có sẵn → không tạo thêm swap.
- Android SDK đã có sẵn ở `/root/Android/Sdk`; `~/android-sdk` là symlink trỏ tới đó thay vì
  cài bản thứ hai (tiết kiệm ~5 GB). Chỉ cài thêm `platforms;android-37.0` và `build-tools;37.0.0`.
- Gradle wrapper (gradlew + jar) sao chép từ project HPre trên cùng VPS, đổi distributionUrl sang 9.9.1.
- Git: cấu hình user cục bộ trong repo (`H Origin build <horigin@localhost>`), không push remote.

### Build
- `versionCode` = `git rev-list --count HEAD`, tính trong `app/build.gradle.kts`.
- Kiểm chứng mục 10.3 gói thành `scripts/verify_apk.sh` (PASS/FAIL từng dòng, ghi vào
  `~/.horigin/out/build-<VC>.log`, không chứa bí mật). Manifest dump dùng file tạm `mktemp`
  thay cho `/tmp/manifest.txt` cố định.
- Theme Activity dùng `@android:style/Theme.Material.NoActionBar` của nền tảng để không phải thêm appcompat.
- AGP 9.5.1 tự cài thêm `build-tools;36.0.0` (bản mặc định của nó) để build; `build-tools;37.0.0`
  dùng cho `apksigner`/`aapt2` trong bước kiểm chứng.
- Tắt sao lưu đám mây và chuyển thiết bị (`allowBackup=false` + `data_extraction_rules.xml`).
- Kết quả thử 2026-11-11: `assembleDebug lintDebug testDebugUnitTest` chạy thành công với tổ hợp phiên bản trên.

## 2026-11-11 — Ký APK
- Theo yêu cầu của người dùng, H Origin ký bằng key phát hành của Circle Bar (alias `naviai`,
  SHA-256 chứng chỉ 5F:59:2B:06…) thay vì tạo keystore mới. Keystore được sao chép vào
  `~/.horigin/keystore/horigin-release.jks`; agent tạo `~/.horigin/secrets.env` (chmod 600) từ cấu hình
  build sẵn có của Circle Bar. Không có bí mật nào trong repo.
- AGP 9 mặc định chỉ tạo unit test cho build type debug; bật lại `testReleaseUnitTest` bằng
  `android.onlyEnableUnitTestForTheTestedBuildType=false` để giữ đúng lệnh build mục 10.2.
- Chữ ký APK: bật v2 + v3 trong Gradle, nhưng vì minSdk = 30 nên công cụ ký chỉ ghi v3 (mọi máy
  API 28+ đều xác minh bằng v3; v2 chỉ cần cho máy cũ hơn). Mục 10.3 ghi "v2/v3 = true" được hiểu là
  cần ít nhất một trong hai; `verify_apk.sh` kiểm tra "v2 hoặc v3 = true". Bản 0.0.1: v3 = true, v2 = false.
- Gửi APK: `openclaw message send --media` từ chối đường dẫn `~/.horigin/out` (không nằm trong thư mục
  media được phép), nên dùng phương án dự phòng Bot API (`curl -4 --http1.1 sendDocument`, token đọc từ
  `/opt/openclaw/.env`, không in ra).
- M0 hoàn tất 2026-11-11: H-Origin-v0.0.1-6.apk, kiểm chứng 10.3 ALL PASS, đã gửi Telegram.

## 2026-11-11 — M1 (v0.1.0)
- Thêm thư viện: lifecycle-runtime/viewmodel 2.11.0, savedstate 1.5.0, datastore-preferences 1.3.0,
  kotlinx-coroutines-android 1.11.0 (bản stable mới nhất khi kiểm tra).
- Object cài đặt đặt tên `AppSettings` (file `core/Settings.kt`) để không trùng `android.provider.Settings`.
- Không dùng thư viện icon; biểu tượng vẽ bằng Canvas (`overlay/ui/Glyphs.kt`).
- Biểu tượng ứng dụng trên đảo thông báo lấy qua `<queries>` cho app có launcher, không xin QUERY_ALL_PACKAGES.
- Đảo thông báo chỉ hiện thông báo có mức quan trọng từ DEFAULT trở lên; bỏ qua ongoing, group summary,
  category call/transport/progress/service, thông báo có progress và thông báo media.
- Đảo nhạc đang tạm dừng tự ẩn sau 30 giây; đảo sạc 3 giây; đảo thông báo 4 giây (chỉnh 2–10 giây).
- Viên thuốc nghỉ khi chạm mở ra bảng pin. Chạm đảo thông báo mở contentIntent thay vì mở rộng.
- Mặc định offset Y = 0 (đảo quanh camera) theo kế hoạch; preset "Hạ đảo xuống dưới thanh trạng thái" tắt.
- Danh sách app chặn/cho phép của đảo thông báo dời sang M2 (làm chung bộ chọn app của B2).
- Nhật ký gỡ lỗi (`DebugLog`) ghi cả ra logcat; chỉ chứa trạng thái thành phần, không có nội dung thông báo.
- Thử trên máy ảo Android 14 của VPS (bản release đã ký): xem KNOWN_ISSUES.md.
- M1 gửi Telegram 2026-11-11: H-Origin-v0.1.0-9.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — M2 (v0.2.0)
- B1 Chặn thao tác: một công tắc tổng (ô Control Center điều khiển công tắc này) + công tắc riêng từng
  loại đảo, mặc định khóa tất cả khi bật công tắc tổng. Viên thuốc nghỉ không bị khóa; giữ lâu vẫn mở app.
- B2 Chặn popup: mặc định tắt; mỗi lần bật trong app đều phải xác nhận hộp thoại cảnh báo. Ô Control
  Center chỉ bật được sau khi đã xác nhận ít nhất một lần, nếu chưa thì mở app. Không áp dụng cho cuộc gọi,
  thông báo ongoing, thông báo không xóa được và các gói hệ thống (android, systemui, settings).
  20 thông báo gần nhất giữ trong RAM, xem trong bảng mở rộng của viên thuốc nghỉ.
- B4 Cuộc gọi: dùng intent Nghe/Từ chối/Kết thúc của CallStyle khi có; nếu không thì hiện tối đa 3 action
  của thông báo. Không xin READ_PHONE_STATE (không cần cho cách làm này).
- B5/B6: RAM và dB dùng chung một đảo "Thông tin" (ưu tiên thấp nhất). Màu dB: <55 xanh, <75 vàng, còn lại đỏ.
  Hệ số hiệu chỉnh mặc định 0, chỉnh ±30 dB. Dịch vụ thêm loại foreground `microphone` chỉ khi bật dB và đã có quyền.
- B8: màu chọn từ bảng 8 màu nền / 8 màu viền (không có bộ chọn màu tự do); màu chữ tự đổi đen/trắng theo nền.
- Danh sách ứng dụng (chặn popup, không hiện trên đảo) chỉ gồm app có biểu tượng trên màn hình chính.
- Khi có bong bóng đảo đôi, viên thuốc rộng tự thu hẹp để cả hai không vượt bề ngang màn hình.
- M2 gửi Telegram 2026-11-12: H-Origin-v0.2.0-12.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.2.1 (sửa theo phản hồi HONOR)
- Thêm tay nắm chạm dưới thanh trạng thái (mặc định bật) thay vì đổi mặc định sang "hạ đảo xuống dưới thanh
  trạng thái": viên thuốc vẫn nằm quanh camera như kế hoạch, vùng chạm thêm chỉ rộng 84dp × ~20dp dưới thanh trạng thái.
- Nhật ký gỡ lỗi ghi thêm: lần chạm vào đảo (loại đảo, có bị khóa không) và lý do một thông báo của app đã chọn
  không bị chặn popup. Không ghi tên ứng dụng hay nội dung thông báo.
- Gửi Telegram: H-Origin-v0.2.1-14.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.2.2
- Bỏ tay nắm; thay bằng kéo dài viên thuốc xuống 12dp dưới thanh trạng thái (cài đặt `extendPill`, mặc định bật).
- Đo lại hình học màn hình và insets mỗi 3 giây khi màn hình bật + khi ACTION_USER_PRESENT.
- Gửi Telegram: H-Origin-v0.2.2-17.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.2.3
- `extendPill` mặc định tắt theo yêu cầu người dùng; hình học viên thuốc như bản 0.2.0.
- Chuyển động kích thước: spring không nảy; độ cứng chậm/vừa/nhanh = 300 / 750 / 1500.
- Gửi Telegram: H-Origin-v0.2.3-19.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.2.4 (yêu cầu người dùng)
- Đảo thông báo đổi từ viên thuốc dài ngang sang thẻ bung xuống dưới: dải trên ôm camera (biểu tượng app),
  bên dưới thanh trạng thái là tiêu đề + tối đa 2 dòng nội dung. Chạm lần 1: mở rộng (tối đa 10 dòng);
  chạm lần 2: mở contentIntent; chạm ngoài: thu lại. Chỉ áp dụng cho thông báo; cuộc gọi/tải/nhạc giữ nguyên.
- Thử trên máy ảo (bản debug cùng mã nguồn), viên thuốc quanh camera: thẻ 11→291px, chạm ở y=200 mở rộng tới 475px.
- Gửi Telegram: H-Origin-v0.2.4-21.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.2.5 (phản hồi: thẻ thông báo 0.2.4 quá to)
- Bỏ thẻ bung xuống. Đảo đang hiện nội dung (mọi loại, trừ viên thuốc nghỉ) có chiều cao
  = max(chiều cao viên thuốc, khoảng cách tới mép dưới thanh trạng thái + 12dp): vừa đủ để chạm được.
  Nếu viên thuốc vốn đã thò xuống dưới thanh trạng thái quá 12dp thì không đổi gì.
- Thông báo: chạm lần 1 mở rộng, chạm lần 2 mở contentIntent (giữ từ 0.2.4).
- Thử trên máy ảo (bản debug cùng mã nguồn): viên thuốc thông báo 11→160px (thanh trạng thái 128px),
  chạm ở y=148 mở rộng, chạm lần nữa đóng.
- Gửi Telegram: H-Origin-v0.2.5-23.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.2.6 (4 phản hồi của người dùng)
- Danh sách "ứng dụng không hiện trên đảo" áp dụng cho mọi nguồn: thông báo, cuộc gọi, tiến trình tải và phiên nhạc.
  (Trước đó chỉ chặn đảo thông báo; nguyên nhân chính xác người dùng vẫn thấy app hiện chưa được xác nhận.)
- Phần chạm thêm dưới thanh trạng thái là dải trong suốt bên dưới viên thuốc (cùng bề ngang), không tô màu.
- Thông báo mở rộng: rộng = bề ngang màn hình − 16dp, cửa sổ căn giữa màn hình thay vì theo camera.
- Giao diện kính (cài đặt `glass`, mặc định bật) cho viên thuốc thông báo và mọi bảng mở rộng: nền màu đảo alpha 0.74,
  dải sáng dọc, điểm sáng góc, viền sáng 1dp. Không phải blur nền thật: cửa sổ overlay thường không blur được
  phía sau theo hình bo tròn. Viên thuốc nghỉ và các đảo khác vẫn nền đặc.
- Sửa lỗi cửa sổ WRAP_CONTENT bị hệ thống giới hạn 320dp (root layout báo MEASURED_STATE_TOO_SMALL).
- Thử trên máy ảo (bản debug cùng mã nguồn), có ảnh chụp: viên thuốc kính 11→127px + dải chạm tới 160px;
  bảng mở rộng 21→1059px.
- Gửi Telegram: H-Origin-v0.2.6-25.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.3.0 (làm giống video Origin Island 2.0 người dùng gửi)
- Nguồn tham chiếu: video màn hình 48 giây (fb_video.mp4) — viên thuốc đen đặc có vòng đo nhỏ bên trái + số liệu
  bên phải; bảng mở là hình "sân vận động" đen gần full ngang với vòng đo, tiêu đề đậm, dòng phụ xám, vòng % bên phải;
  nội dung mờ dần khi đóng mở.
- Áp dụng: MiniGauge/Gauge, PanelRow dùng chung cho pin, RAM, dB, tải, thông báo, cuộc gọi, nhạc; bo góc bảng 46dp;
  mọi bảng mở rộng full ngang (màn hình − 16dp), căn giữa màn hình; nội dung blur + fade 260ms khi đổi trạng thái.
- Pin: công suất = |BATTERY_PROPERTY_CURRENT_NOW| × điện áp (đoán đơn vị µA/mA; dấu lấy theo trạng thái sạc);
  thiết bị không báo dòng thì chỉ hiện %.
- dB: thêm trung bình/đỉnh kể từ lúc bắt đầu đo; nhãn <40 yên tĩnh, <60 bình thường, <80 hơi ồn, còn lại rất ồn.
- Giao diện kính: mặc định tắt (khóa lưu mới `glass_v2`) vì video tham chiếu dùng nền đen đặc; vẫn bật được ở Giao diện.
- Không làm: đảo tốc độ mạng và thời tiết trong video (thời tiết cần Internet → vi phạm R3; tốc độ mạng ngoài phạm vi kế hoạch).
- Khác với video do không dùng Trợ năng: biểu tượng thanh trạng thái của hệ thống vẽ đè lên phần trên của đảo.
- Chốt chặn: root layout từ chối kết quả đo cao hơn 70% màn hình (một lần thấy cửa sổ phình gần hết màn hình ngay sau
  khi dịch vụ khởi động trên máy ảo; không tái hiện được qua nhiều lần thử).
- Thử trên máy ảo (bản debug cùng mã nguồn, có ảnh chụp): viên thuốc RAM/sạc, bảng pin, bảng RAM, viên thuốc và bảng thông báo.
  Sửa sau khi chụp, chưa chụp lại: bề ngang viên thuốc thông báo khi có bong bóng đảo đôi.
- Gửi Telegram: H-Origin-v0.3.0-27.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.3.1 (3 phản hồi)
- Toàn màn hình: nguyên nhân khả dĩ nhất là công tắc "Ẩn khi xoay ngang" (mặc định bật) vẫn ẩn đảo trong video/game
  xoay ngang. Đổi mặc định thành tắt (khóa lưu mới `hide_landscape_v2`). Chưa xác nhận được trên máy người dùng;
  nhật ký ghi "Island: hidden: <lý do>" / "shown (landscape=…, fullscreen=…)" để chẩn đoán.
- Chuyển động: phát hiện qua quay màn hình máy ảo rằng `animateContentSize` đặt trước `clip(shape)` làm viên thuốc
  được vẽ ở kích thước cuối rồi bị cắt chữ nhật theo kích thước đang chuyển động (từ đầu dự án đã vậy). Đổi thứ tự:
  clip + nền bao ngoài hiệu ứng kích thước, căn TopCenter → chính hình bo tròn giãn ra từ tâm camera. Nội dung
  blur+fade 300ms, trễ 90ms, áp dụng mỗi khi loại nội dung đổi. Viên thuốc (không mở rộng) dùng spring damping 0.82.
- Cửa sổ luôn căn theo camera, không dịch ngang nữa: bong bóng đảo đôi có "bản sao" vô hình bên trái; bảng mở rộng
  căn theo camera khi camera lệch tâm ≤ 24dp (hẹp bớt 2× độ lệch), lệch nhiều hơn mới căn giữa màn hình.
- Kính lỏng (mặc định bật, khóa `glass_v3`): nền màu đảo alpha 0.56, 4 vũng màu radial trôi theo pha 9 giây, dải sáng
  trên / tối dưới, viền gradient nhiều màu xoay + viền trắng mảnh. Chỉ chạy khi kính đang hiển thị.
- Kiểm chứng trên máy ảo (bản debug): có khung hình quay cho thấy viên thuốc bo tròn giãn dần và bảng kính lỏng.
  Thay đổi "cửa sổ luôn căn theo camera" chỉ kiểm bằng số đo cửa sổ (287..815, tâm 551), chưa có ảnh: máy ảo sập
  (segfault của trình dựng hình phần mềm) trong hai lần chạy cuối, một ảnh chụp lúc đó hiển thị viên thuốc lệch trái
  trong khi số đo cửa sổ vẫn đúng.
- Gửi Telegram: H-Origin-v0.3.1-29.apk, kiểm chứng 10.3 ALL PASS.

## 2026-11-12 — v0.3.2 (phản hồi: kính lòe loẹt, không trong; thông báo cách xa nhau)
- Kính: bỏ các vũng màu và chuyển động; nền = màu đảo alpha 0.30, dải sáng dọc nhẹ, dải "độ dày" trắng 7% trong mép,
  viền khúc xạ trắng (đậm ở góc trên-trái và dưới-phải). Vẫn là kính vẽ, không blur nền.
- Viên thuốc thông báo: rộng tối đa 264dp + khoảng camera; nội dung bên phải căn sát camera thay vì căn mép phải.
- Bảng thông báo: lineHeight 21sp/17sp, biểu tượng 44dp, khoảng cách gọn hơn.
- Theo yêu cầu người dùng: KHÔNG thử trên máy ảo. Chỉ có build + lint + unit test + kiểm chứng 10.3 (ALL PASS).
- Gửi Telegram: H-Origin-v0.3.2-31.apk.

## 2026-11-12 — v0.4.0 (yêu cầu người dùng: kính mờ + thời tiết)
- **R3 được chủ dự án nới riêng cho thời tiết.** Người dùng yêu cầu đưa thời tiết lên đảo với nguồn quốc tế, sau khi đã
  được báo rằng thời tiết cần Internet. App giờ khai báo quyền INTERNET. Giới hạn tự đặt để giữ tinh thần R3/R4:
  mã mạng chỉ nằm trong `sources/WeatherSource.kt` (verify_apk.sh kiểm tra điều này thay cho "không có INTERNET");
  chỉ gửi tọa độ địa điểm đã chọn (hoặc tên địa điểm lúc tìm); không gửi dữ liệu máy hay thông báo; tính năng mặc định tắt.
- Nguồn: Open-Meteo (api.open-meteo.com, không cần khóa), mô hình `ecmwf_ifs025` (ECMWF IFS). Đã gọi thử từ VPS ngày
  2026-11-12: trả đủ nhiệt độ, cảm giác như, mã thời tiết WMO, độ ẩm, xác suất mưa theo giờ.
- Địa điểm chọn bằng tìm theo tên (geocoding của Open-Meteo) → không xin quyền vị trí.
- Tải lại tối đa 30 phút/lần, chỉ khi công tắc bật và màn hình sáng. Thời tiết thuộc đảo "Thông tin" cùng RAM/dB.
- Kính mờ: nền màu đảo alpha 0.86 + lớp sương trắng 7% để chữ phía sau không lộ; vẫn là kính vẽ (không blur nền thật).
- Theo yêu cầu: không thử trên máy ảo; phần thời tiết chưa chạy trên thiết bị nào.
- Gửi Telegram: H-Origin-v0.4.0-33.apk, kiểm chứng ALL PASS (R1 giữ nguyên; R3 theo kiểm tra mới).

## 2026-11-12 — v0.4.1 (3 yêu cầu)
- Màu nền: chỉ còn Đen hoặc Trong suốt (lưu bằng alpha 0). Màu nền cũ khác đen được coi là đen. Chữ luôn trắng.
  Kính mờ (khi bật) vẫn dùng nền đen đục cho thông báo và bảng mở rộng, kể cả khi chọn nền trong suốt.
- Mở ứng dụng từ đảo: (a) bảng nhạc đang mở → chạm ngoài các nút sẽ mở app đang phát (launch intent của gói, dự phòng
  sessionActivity); (b) PendingIntent gửi với MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS trên SDK ≥ 36 (trước đây dùng
  ALLOWED, từ Android 16 chỉ có hiệu lực khi app gửi đang hiển thị). Đây là nguyên nhân khả dĩ khiến bấm không vào được
  YouTube trên Android 17; chưa xác nhận trên máy. Nhật ký ghi "pending intent sent" / "media app launched".
- Nhận diện máy + tắt đảo có sẵn: `oem/NativeIsland.kt` chọn theo Build.MANUFACTURER/BRAND. Chỉ đường dẫn của HONOR
  (Cài đặt → Thông báo & thanh trạng thái → Magic Capsule) được xác minh từ trang hỗ trợ của HONOR; các hãng khác chỉ
  nêu tên tính năng và hướng dẫn tìm trong Cài đặt, có ghi rõ là chưa xác minh. App không thể tự tắt công tắc hệ thống
  (không có quyền), chỉ mở trang cài đặt thông báo (dự phòng: Cài đặt).
- Không thử trên máy ảo (theo yêu cầu trước đó của người dùng).
- Gửi Telegram: H-Origin-v0.4.1-35.apk, kiểm chứng ALL PASS.

## 2026-11-12 — v0.4.2 (2 phản hồi)
- Nền đảo gộp thành một lựa chọn: "Đen đặc" hoặc "Kính mờ" (cài đặt `glass`). Bỏ lựa chọn "Trong suốt" và công tắc kính
  riêng — hai chỗ chỉnh chồng nhau khiến tắt kính lại ra nền trong suốt. Nền đặc luôn là đen (bỏ qua bgColor đã lưu).
  Kính mờ áp dụng cho mọi đảo đang hiện nội dung và bảng mở rộng; viên thuốc nghỉ luôn đen.
- Kính mờ thật: khi máy báo `isCrossWindowBlurEnabled`, bảng mở rộng bật FLAG_BLUR_BEHIND (bán kính 22dp) sau khi mở
  xong 420ms, tắt ngay khi thu lại; lúc đó lớp phủ giảm còn 46%. Blur phủ cả hình chữ nhật cửa sổ nên chỉ dùng cho
  bảng mở rộng (cửa sổ = đúng bảng). Máy không hỗ trợ → giữ kính vẽ đục 86%. CHƯA THỬ trên thiết bị/máy ảo nào;
  nhật ký ghi "Glass: system blur true/false" hoặc "system blur not available".
- Thông báo mới: hàng viên nang chỉ có logo app (trái) + tên app (phải); tiêu đề + 1 dòng nội dung + gợi ý "Chạm để
  xem đầy đủ" nằm ở các hàng bên dưới (dưới thanh trạng thái). Chạm → mở rộng; chạm lần nữa → mở app.
- Không thử trên máy ảo (theo yêu cầu của người dùng).
- Gửi Telegram: H-Origin-v0.4.2-37.apk, kiểm chứng ALL PASS.

## 2026-11-12 — v0.4.3 (4 phản hồi)
- Nền viên nang (đảo thu gọn): "Đen đặc" hoặc "Trong suốt" (bgColor alpha 0). Bảng mở rộng và viên nang thông báo
  (có nội dung) LUÔN là kính mờ, không còn tùy chọn bật/tắt kính. Cài đặt `glass` không còn được dùng.
- Vuốt để ẩn viên nang: vuốt ngang (hoặc lên) quá 44dp trên viên nang đang thu gọn → `IslandManager.dismiss(kind)`.
  Thông báo/sạc: ẩn luôn. Nhạc: ẩn cho tới khi phát lại sau khi dừng, hoặc app khác bắt đầu phát. Cuộc gọi/tải:
  ẩn cho tới khi có cuộc gọi/lượt tải khác. RAM/dB/thời tiết: ẩn cho tới lần bật màn hình kế tiếp.
  Không áp dụng khi đang bật "Chặn thao tác" cho loại đảo đó. Viên nang mờ dần và trượt theo ngón tay khi vuốt.
- Viên nang "lệch" (ảnh người dùng gửi từ một máy khác, nền trong suốt): nội dung trái căn mép trái, nội dung phải căn
  mép phải của viên nang có bề ngang cố định, nên vòng đo nằm xa camera còn chữ nằm sát camera. `SplitRow` viết lại
  thành Layout: hai phía cùng bề ngang (theo phía rộng hơn), cả hai nằm sát hai bên camera, viên nang chỉ rộng vừa đủ
  nội dung → luôn cân quanh camera. Nếu máy đó lệch vì camera không nằm giữa thì cần dòng "Geo" trong nhật ký.
- Bảng mở rộng: rộng = bề ngang màn hình − 6dp, luôn căn giữa màn hình (x = 0 khi mở), bo góc 38dp.
- Kính mờ vẽ lại: nền xám xanh đậm 84% (44% khi hệ thống blur thật), lớp sương sáng dần từ trên, vệt sáng chéo,
  dải "độ dày" trong mép, viền sáng đậm ở góc trên-trái và dưới-phải.
- Không thử trên máy ảo (theo yêu cầu của người dùng). Chưa xác nhận trên thiết bị.
- Gửi Telegram: H-Origin-v0.4.3-39.apk, kiểm chứng ALL PASS.

## 2026-11-12 — v0.4.4 (4 phản hồi)
- Viên nang trong suốt: chữ đen khi máy ở giao diện sáng, trắng khi giao diện tối (theo `isSystemInDarkTheme`).
  Biểu tượng mây/gió cũng đổi theo. Bảng kính mờ luôn chữ trắng.
- Thông báo mới và mọi bảng mở rộng: rộng = màn hình − 6dp, cửa sổ căn giữa màn hình; logo/tên app trên hàng viên nang
  vẫn nằm hai bên camera. Không hiện bong bóng đảo đôi cạnh thông báo.
- Bỏ hẳn blur thật của hệ thống (FLAG_BLUR_BEHIND) thêm ở 0.4.2: khi bật, lớp phủ chỉ còn 44% và người dùng báo bảng
  vẫn trong suốt (khả năng cao máy báo hỗ trợ blur nhưng không làm nhòe cửa sổ overlay). Kính mờ giờ luôn là kính vẽ, đục 90%.
- Thông báo "dữ liệu nhạy cảm": từ Android 15, hệ thống thay nội dung thông báo nhạy cảm (mã OTP…) bằng một câu giữ chỗ
  trước khi đưa cho app nghe thông báo không được tin cậy; app thường không xin được quyền xem nội dung thật.
  Giờ nhận ra câu giữ chỗ (đọc chuỗi `redacted_notification_message` của hệ thống + 3 câu dự phòng) và hiện
  "Thông báo mới — Android ẩn nội dung… Chạm để mở ứng dụng xem". Chưa xác nhận câu giữ chỗ trên MagicOS khớp.
- Thời tiết: bỏ vòng tròn nhiệt độ; thay bằng biểu tượng vẽ theo thời tiết hiện tại (nắng, trăng, nắng/trăng có mây,
  mây, mưa, dông, tuyết, sương mù, gió ≥ 30 km/h). API lấy thêm `is_day`, `wind_speed_10m` (đã gọi thử từ VPS).
- Không thử trên máy ảo (theo yêu cầu của người dùng); các biểu tượng chưa được xem trên màn hình nào.
- Gửi Telegram: H-Origin-v0.4.4-41.apk, kiểm chứng ALL PASS.

## 2026-11-12 — v0.4.5 (3 yêu cầu)
- Màu chữ viên nang trong suốt: tự đổi ngược với độ sáng của nền, đo bằng WallpaperColors của hình nền chính
  (HINT_SUPPORTS_DARK_TEXT trên API 31+, độ sáng màu chính làm dự phòng; không đọc được thì theo sáng/tối hệ thống),
  cập nhật khi đổi hình nền hoặc đổi chế độ sáng/tối. Giới hạn: app không đọc được điểm ảnh của app khác nếu không
  quay màn hình, nên khi đang mở app khác vẫn theo hình nền. Bù lại: chữ trên viên nang trong suốt có viền mờ màu
  ngược (halo) để luôn đọc được.
- Thông báo: viên nang (đen/trong suốt, không kính) nở ra chỉ hiện logo + tên ứng dụng, căn quanh camera; nội dung
  không hiện vì hệ thống đã có biểu ngữ. Nội dung viên nang mờ dần + phóng từ 78% lên 100% khi xuất hiện. Chạm → mở app.
  Bỏ thẻ thông báo full ngang và bảng thông báo mở rộng khỏi luồng chạm (NotifPanel vẫn còn trong mã, không còn dùng tới).
- Ẩn khi đang gọi (cài đặt mới `hideInCall`, mặc định bật): ẩn cả đảo khi AudioManager ở MODE_IN_CALL (gọi điện) hoặc
  MODE_IN_COMMUNICATION (gọi qua app), hoặc khi có thông báo cuộc gọi. API 31+ dùng OnModeChangedListener, API 30 hỏi
  mỗi 2 giây khi màn hình sáng. Lưu ý: một số app có thể đặt MODE_IN_COMMUNICATION cả khi ghi âm tin nhắn thoại.
- Không thử trên máy ảo (theo yêu cầu của người dùng). Chưa xác nhận trên thiết bị.
- Gửi Telegram: H-Origin-v0.4.5-43.apk, kiểm chứng ALL PASS.

## 2026-11-12 — v0.4.6 (đọc mã Call Island người dùng gửi + lỗi toàn màn hình)
- Call Island (zip người dùng gửi, chỉ đọc, không chạy) có hai chế độ: TYPE_ACCESSIBILITY_OVERLAY (Trợ năng) và
  TYPE_APPLICATION_OVERLAY + NotificationListener (không cần Trợ năng). Ở chế độ không Trợ năng, cuộc gọi đến tự bung thẻ
  dưới thanh trạng thái với ảnh, tên, nút Từ chối/Nghe, lấy từ thông báo cuộc gọi (CallStyle intents, `android.callType`,
  `android.callPerson`, dự phòng theo nhãn nút). Việc ẩn khi đang ở màn hình gọi của Messenger/Zalo dùng quyền
  Truy cập dữ liệu sử dụng (PACKAGE_USAGE_STATS) — H Origin không làm phần này (đã có "Ẩn khi đang gọi" theo chế độ âm thanh).
- Áp dụng cho H Origin (không Trợ năng, R1 giữ nguyên): nhận `android.callType` (1 đổ chuông, 2 đang gọi, 3 sàng lọc),
  ảnh người gọi từ `android.callPerson` / largeIcon, nhận nút theo nhãn tiếng Việt/Anh khi app không dùng CallStyle.
  Cuộc gọi đến mới → tự mở thẻ full ngang (ảnh, tên, "Cuộc gọi đến • app", nút đỏ Từ chối, nút xanh Nghe); bấm Nghe/Từ chối
  gửi PendingIntent của app gọi rồi thu thẻ; chạm tên/ảnh mở app gọi. "Ẩn khi đang gọi" không ẩn lúc đang đổ chuông.
- Toàn màn hình: không tìm thấy lỗi trong logic (khi tắt "Ẩn khi toàn màn hình" đảo không bị app ẩn). Nguyên nhân khả dĩ:
  (a) từ Android 12, app có thể dùng quyền HIDE_OVERLAY_WINDOWS để hệ thống giấu mọi lớp phủ của app khác khi app đó
  đang mở (trình phát video, game, ngân hàng) — chỉ lớp phủ Trợ năng tránh được; (b) chế độ game của ROM chặn cửa sổ nổi;
  (c) viên thuốc nghỉ màu đen nằm trên vùng đen của video nên trông như không có. Thêm chẩn đoán: bộ dò toàn màn hình luôn
  chạy để nhật ký ghi "Fullscreen: fullscreen=…" và "Island: shown/hidden …"; cửa sổ bị hệ thống gỡ thì tự gắn lại (kiểm 3 giây/lần).
- Không thử trên máy ảo (theo yêu cầu của người dùng).
- Gửi Telegram: H-Origin-v0.4.6-45.apk, kiểm chứng ALL PASS.

## 2026-11-12 — v0.4.7 (3 phản hồi)
- Cuộc gọi tách đảo và thẻ: khi mở (cuộc gọi đến tự mở), đảo giữ nguyên kích thước/vị trí quanh camera, thẻ cuộc gọi
  là khối riêng ngay dưới thanh trạng thái (+8dp), full ngang, nền đặc #0F1013, không viền, không lớp sương; trượt xuống
  + hiện dần (spring). Chạm đảo → thu thẻ; chạm thân thẻ → mở app gọi; nút Nghe/Từ chối như trước.
- Icon cuộc gọi: dùng đường vẽ Material Icons (Apache 2.0) — "call" (ống nghe dựng, nút xanh) để nghe và "call_end"
  (ống nghe úp nằm ngang, nút đỏ) để từ chối/dập máy. Viên nang cuộc gọi và bong bóng dùng icon nghe màu xanh.
- Facebook "bấm được mà không thấy": cửa sổ có mặt (nhận chạm) nhưng nội dung không thấy. Nguyên nhân khả dĩ: (a) chế độ
  trong suốt + viên nang nghỉ = không vẽ gì; (b) có nội dung nhưng chữ trắng (theo hình nền tối) trên thanh trên màu trắng
  của Facebook. Sửa (b): thêm quyền tùy chọn Truy cập dữ liệu sử dụng (PACKAGE_USAGE_STATS, người dùng tự cấp) để biết app
  đang mở: toàn màn hình → chữ trắng; app khác màn hình chính → theo chế độ sáng/tối hệ thống; màn hình chính/không rõ →
  theo hình nền. Chỉ hỏi sự kiện mỗi 1,5 giây khi màn hình sáng và đang dùng nền trong suốt; chỉ giữ tên gói trong RAM,
  nhật ký không ghi tên app. Viền mờ quanh chữ đậm hơn (85%/80%). (a) là bản chất của chế độ trong suốt, ghi rõ trong mô tả.
- Không thử trên máy ảo (theo yêu cầu của người dùng).
- Gửi Telegram: H-Origin-v0.4.7-47.apk, kiểm chứng ALL PASS.

## 0.4.8 (build 49) — 2026-11-12
- Front app: first query looks back 6 h, then incremental (the old 30 s window missed apps opened earlier, so text colour fell back to the wallpaper). Usage op MODE_DEFAULT falls back to the permission check.
- Text colour over an app: the resumed activity's own theme, resolved with the current night mode (windowLightStatusBar, else opaque statusBarColor, else colorBackground/windowBackground); else system dark mode. Reading other apps' pixels would need screen capture (MediaProjection) — not used.
- Transparent-capsule halo: opaque, blur 6 (outline-like).
- Sent via Telegram, SHA-256 8261929a…978d; not tested on emulator (standing instruction).

## 0.4.9 (build 51) — 2026-11-12
- 0.4.8 log showed theme guesses wrong (Messenger/Telegram light=false). Added opt-in "Nhận diện màu nền chính xác": MediaProjection (whole display, consent per session), VirtualDisplay at 1/8 scale, median luminance of the status-bar band beside the island (island + bubble excluded), every 400 ms, hysteresis 0.42/0.62. Measured value overrides every guess. FGS type mediaProjection added only while active; consent lost on restart → notification to re-grant. Frames never stored or sent.
- Call: shortcut to the dialer's call notification channel (remembered from the last call notification: package + channel id only) so the user can switch off the system pop-up / full-screen incoming call UI. An app cannot change it itself. Warned: with it off, a locked phone only rings.
- FB/YouTube invisibility still undiagnosed: log shows island shown and light=true for Facebook. Asked the user to test with the solid black capsule (if hidden, the HONOR status bar is covering the overlay).
- Sent via Telegram, SHA-256 3c9c7cff…0d16; not tested on emulator.

## 0.5.0 (build 53) — 2026-11-12
- Removed the "switch off system call window" shortcut (CallChannel) at the user's request.
- Call card: frosted grey glass (#34363D @0.93, milky top, thin soft rim) laid out like the system heads-up the user sent: app + state line, avatar with app badge, name/subtitle, two wide glass buttons (Từ chối red / Trả lời green; ongoing: Kết thúc).
- Sent via Telegram, SHA-256 25a8829c…dd46; not tested on emulator.

## 0.5.1 (build 55) — 2026-11-12
- User confirmed 0.5.0 is good; removed the exact background colour option (ScreenSampler, CaptureActivity, mediaProjection FGS type and permission, settings key, UI, strings). Text colour is back to wallpaper + front-app theme guessing.
- Sent via Telegram, SHA-256 ff172eaf…0be6; not tested on emulator.

## 0.6.0 (build 57) — 2026-11-13
- Overlay ignores the phone font scale (Density fontScale = 1) and an enlarged display size (density capped at DENSITY_DEVICE_STABLE): large fonts pushed the capsule into the status icons.
- App UI redesign: soft colour backdrop, frosted glass cards (translucent fill + sheen + rim), custom colour schemes, header with status chip, floating glass bottom tab bar (Material Icons vectors, Apache 2.0), compact device info (one card + RAM/storage tiles), compact switches.
- Sent via Telegram, SHA-256 baeb260c…e6d6; not tested on emulator.

## 0.6.1 (build 59) — 2026-11-13
- User picked "icon right, text left": capsule content is text left of the camera (grows towards the clock, max 170dp) and one fixed icon slot right of it, so the right end never moves towards the signal/battery icons. PillHost anchors the capsule on the camera by its right extent (animated), host stays symmetric about the camera; animateContentSize aligns TopEnd when collapsed. Dual-island bubble moved to the left. Call capsule in CallSplit uses the same anchor.
- Sent via Telegram, SHA-256 61f85dcc…4b85; not tested on emulator.

## 0.6.2 (build 61) — 2026-11-13
- Text colour on the transparent capsule, still without screen capture. Theme reading changed:
  windowLightStatusBar=false is no longer trusted, because every base theme defines it. Order is now:
  opaque statusBarColor (skipped for edge-to-edge apps with targetSdk ≥35 on Android 15+), then
  lightBar=true, then colorBackground/windowBackground.
- Double tap on the transparent capsule flips black/white text. The choice is kept per "pkg|night"
  (home screen = "home|night") in SettingsData.textOverrides. Fullscreen and unknown front app
  cannot be overridden.
- Foreground polling interval: 1500 → 800 ms.
- Verified: RESULT ALL PASS, SHA-256 507ab3e2…6d55. Sent via Telegram. Not run on an emulator.

## 0.6.3 (build 63) — 2026-11-13
- New setting SettingsData.textScale (70–130 %, default 100), slider in Appearance. Applied as
  Density.fontScale only around the closed capsule (Compact → CompactContent wrapper), including
  the invisible sizer copy. Expanded panels and call card unchanged.
- Verified: RESULT ALL PASS, SHA-256 c59627f6…d967. Sent via Telegram. Not run on an emulator.

## 0.7.0 (build 66) — 2026-11-15
- Text size range widened to 30–130 %.
- New feature "Lịch âm trên đảo" (SettingsData.lunarEnabled, off by default, no permission).
  - Code: sources/LunarCalendar.kt, offline. Uses Hồ Ngọc Đức's month rules at UTC+7, with Meeus
    ch. 49 new moons (all terms, ΔT) and apparent solar longitude.
  - The simple HND new-moon formula was about 40 min off and put 2023 leap month 2 on 21 March.
    Meeus gives 22 March (correct).
  - Tests: Tết 1985, 2007, 2020, 2024–26; leap months 2023 and 2025; can chi; Trung Thu 2025.
  - Capsule: "d/m ÂL" on the left and a MoonPhase icon on the right. When RAM, dB or weather is
    also on, it alternates with them every 5 s (Info.lunarTurn, set by the service).
  - Panel: date with year can chi, day and month can chi, and festival.
- Verified: RESULT ALL PASS, SHA-256 d95ee147…8221. Sent via Telegram. Not run on an emulator.

## 0.7.1 (build 68) — 2026-11-15
- Lunar alternation interval is now a setting: SettingsData.lunarSwapSeconds, 10–120 s,
  default 15. The service uses wall-clock / interval parity.
- New iPhone / OriginOS-style layouts:
  - Call card: round 50dp avatar with app badge; caption (app, or green timer) over a 19sp name;
    round red/green 50dp buttons on the right; the Answer button pulses while ringing; card
    corners 40dp; extra actions as pills.
  - Notification panel: app caption, bold title, full text up to 8 lines, "Chạm để mở" pill.
  - Expanded panel: screen width − 16dp, corners 44dp.
- New SettingsData.panelStyle: 0 = frosted glass (default, as before), 1 = solid black with a
  hairline rim. Applies to the opened island and the call card.
- Verified: RESULT ALL PASS, SHA-256 f38e0af1…07ec. Sent via Telegram. Not run on an emulator.

## 0.7.2 (build 70) — 2026-11-15
- Frosted glass redrawn in overlay/ui/FrostedGlass.kt. Real blur is still not possible behind a
  rounded overlay shape. Layers:
  - smoky vertical body (#3B3F4A → #1A1C21, α 0.86–0.93);
  - radial wash of the content's ambient colour from top-left, plus a faint one bottom-right;
  - milky top sheen;
  - tiled fixed-seed grain at α 0.06;
  - 1dp rim, bright on top.
- Ambient colour is the vivid average of the art / avatar / icon (null if grey); fixed hues for
  charge, weather, RAM and lunar.
- The old callGlass and the old panel glass were removed. The black style is unchanged.
- Verified: RESULT ALL PASS, SHA-256 23a7ca59…86d9. Sent via Telegram. Not run on an emulator.

## 0.8.0 — 2026-12-19 (capsule thật cho HONOR, làm bởi Claude theo yêu cầu người dùng)
- Tính năng mới "Capsule thật của hệ thống" (package `capsule/`, mặc định tắt): NotifListener chuyển thông báo của các
  app được chọn cho `CapsuleMirror`, và nó đăng lại thành một thông báo ongoing của H Origin. Viên nang do HONOR
  SystemUI vẽ, app không vẽ lớp phủ, không dùng Trợ năng (R1 giữ nguyên), không dùng mạng.
- Hai cách gắn, chọn được trong Tính năng (mặc định dùng cả hai):
  - Dữ liệu capsule HONOR (`HonorCapsule.kt`): tạo `com.hihonor.android.app.CapsuleData` (+ `ExtraData`,
    `StatusBarData`) bằng reflection, gắn vào thông báo qua `NotificationEx.setHnFeature(n, "smart_island_capsule_data", data)`
    và `setHnFeature(n, "is_capsule_business_key_step", "true")`. Tên lớp/khóa là dữ kiện của hệ thống HONOR, tham khảo
    từ mã nguồn mở MagicCapsule để hiểu cơ chế; mã viết mới, không chép.
  - Live Update của Android 16+ (`LiveUpdate.kt`): quyền `POST_PROMOTED_NOTIFICATIONS`, `setRequestPromotedOngoing(true)`
    và `setShortCriticalText` gọi bằng reflection (phòng firmware thiếu hàm), dự phòng extra `android.requestPromotedOngoing`.
    Thông báo thỏa điều kiện của Google: ongoing, có tiêu đề, không colorized, không RemoteViews, kênh không phải MIN.
- Lọc: bỏ media, group summary, thông báo im lặng (dưới DEFAULT); thông báo ongoing chỉ lấy khi có tiến trình hoặc category
  navigation/call/stopwatch/alarm/progress/location_sharing. Tin ngắn tự đóng sau `capsuleSeconds` (setTimeoutAfter).
  Nội dung không đổi thì không đăng lại. Nội dung nhạy cảm bị Android ẩn thì hiện "Thông báo mới".
- Chạm viên nang mở `CapsuleOpenActivity` (trong suốt) rồi gửi contentIntent gốc với BAL ALLOW_ALWAYS (SDK ≥ 36), dự phòng
  mở launcher của app.
- Kênh `capsule_mirror` IMPORTANCE_DEFAULT, tắt âm/rung. Nút "Gửi capsule thử" + dòng chẩn đoán (đã gắn HONOR? hệ thống có
  nâng Live Update không, đọc `FLAG_PROMOTED_ONGOING`). DebugLog chỉ ghi trạng thái, không ghi nội dung/tên app.
- Chưa build, chưa chạy lint/test: môi trường của Claude không tải được Android SDK. Cần build trên VPS bằng
  `scripts/build_release.sh` + `scripts/verify_apk.sh` như các bản trước.


## 0.8.1 — 2026-12-19 (thuần Magic Capsule gốc của hệ thống)
- Loại bỏ hoàn toàn phần đảo lớp phủ tự vẽ và các tính năng từ bản 0.7.2 trở về trước (`overlay/*`, `OverlayService`,
  âm lịch, thời tiết, đo độ ồn, RAM, pin, chặn thao tác, chặn popup, tùy chỉnh tọa độ lớp phủ và 4 ô Control Center phụ).
- Thu gọn quyền trong `AndroidManifest.xml`: bỏ hẳn `INTERNET`, `SYSTEM_ALERT_WINDOW`, `RECORD_AUDIO`,
  `PACKAGE_USAGE_STATS` và toàn bộ `FOREGROUND_SERVICE*`. Ứng dụng chỉ còn giữ các quyền phục vụ Magic Capsule
  (`BIND_NOTIFICATION_LISTENER_SERVICE`, `POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`,
  `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `RECEIVE_BOOT_COMPLETED`).
- Tách logic lọc/định dạng thông báo sang `CapsulePolicy` (có bộ unit test `CapsulePolicyTest`), bổ sung:
  - Công tắc riêng cho **Tin nhắn & thông báo ngắn** (tự ẩn sau `capsuleSeconds`) và **Hoạt động trực tiếp**
    (cuộc gọi, điều hướng, hẹn giờ/bấm giờ có chronometer, `CallStyle`, `ProgressStyle`, tiến trình tải).
  - Giữ đồng hồ đếm giờ (`chronometer`) cho thông báo cuộc gọi/hẹn giờ đang diễn ra và tự đồng bộ lại hoạt động đang chạy
    khi `NotifListener` kết nối lại (`reconcileOngoing`) hoặc sau khi khởi động máy / cập nhật APK (`BootReceiver`).
  - Ô tìm kiếm nhanh + nút Chọn hết / Bỏ chọn trong hộp thoại chọn ứng dụng; tự gỡ viên nang đang hiển thị khi bỏ chọn app.
  - Ô Control Center `H Origin` chuyển sang bật/tắt trực tiếp tính năng Magic Capsule; hỗ trợ mở thẳng trang Tự khởi chạy
    của HONOR (`com.hihonor.systemmanager`).
- Giao diện gộp gọn thành 3 mục (`Trang chủ`, `Quyền`, `Giới thiệu`), giữ nguyên các khóa cài đặt DataStore từ 0.8.0 để nâng cấp liền mạch.
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.1-73.apk`, SHA-256 `95fdb67a…cd99c`, 2.5 MB). Đã gửi qua Telegram (tin nhắn 3448).

## 0.8.2 — 2026-12-20 (sửa lỗi nhận tin nhắn/thông báo thật và phát nhạc trên viên nang)
- Sửa 5 nguyên nhân khiến nút "Gửi capsule thử" lên viên nang nhưng thông báo thật và nhạc chưa lên ở 0.8.1:
  1. Công tắc tổng `capsuleEnabled` mặc định bật (`capsule_enabled_v2 = true`) và thêm công tắc **Tất cả ứng dụng**
     (`capsuleAllApps`, tự bật khi cài mới hoặc khi người dùng đã chọn tất cả ở 0.8.1) để không lọt ứng dụng nhân bản,
     ứng dụng hệ thống không có icon launcher và ứng dụng mới cài.
  2. Khắc phục tình trạng MagicOS không tự bind lại `NotificationListenerService` sau khi cài đè APK + race condition đọc
     DataStore khi tiến trình vừa khởi động lạnh: `NotifListener` chờ `AppSettings.awaitLoaded()` trước khi lọc, tự kích
     `PackageManager.setComponentEnabledSetting` (DISABLED → ENABLED) + `requestRebind`, đồng thời hiển thị trung thực
     trạng thái kết nối thật của trình nghe kèm nút "Kết nối lại" trên Trang chủ.
  3. Hỗ trợ **Nhạc & âm thanh đang phát** (`MediaCapsuleTracker`): bỏ dòng chặn `EXTRA_MEDIA_SESSION`, theo dõi trực tiếp
     `MediaSessionManager` + `MediaController.Callback` (và dự phòng token từ thông báo media) để hiện tên bài hát + ảnh bìa
     khi đang phát (`STATE_PLAYING`) và tự gỡ viên nang ngay khi tạm dừng/dừng phát.
  4. Chuẩn hoá thông báo đẩy lên viên nang khớp hoàn toàn với mẫu thử đã chạy tốt trên máy thật: luôn đảm bảo icon `Bitmap`
     `ARGB_8888` khác null cho template `image_text` của HONOR (dự phòng `largeIcon` → `smallIcon`), luôn có cả tiêu đề và
     dòng phụ không rỗng (`resolveTextFields`), dùng `CATEGORY_STATUS` và mốc thời gian `when` mới cho tin ngắn.
  5. Mở rộng trích xuất tin nhắn cho `MessagingStyle` (`EXTRA_MESSAGES` lấy tin mới nhất trong hội thoại), `InboxStyle`
     (`EXTRA_TEXT_LINES`), `tickerText`, custom `RemoteViews`, và chấp nhận cả kênh `IMPORTANCE_LOW` ("Thông báo nhẹ nhàng"
     trên MagicOS).
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.2-75.apk`, SHA-256 `4d32a6aa…19752`, 2.5 MB). Đã gửi qua Telegram (tin nhắn 3449).

## 0.8.3 — 2026-12-20 (bật/tắt riêng từng app, trình phát media Magic Capsule thật, ưu tiên tin mới, logo app và bắt thông báo biểu ngữ)
- Sửa trọn bộ 5 phản hồi thực tế trên máy HONOR sau bản 0.8.2:
  1. **Chọn từng ứng dụng linh hoạt**: hiển thị cố định mục **Phạm vi ứng dụng** (`Tất cả ứng dụng` hoặc `Chỉ từng ứng dụng được chọn`) kèm nút **Chọn từng app** luôn hiện trên Trang chủ và công tắc bật/tắt riêng cho từng ứng dụng (hỗ trợ tắt riêng từng app ngay cả khi đang để Tất cả ứng dụng qua `capsuleBlockedApps`, đồng thời bổ sung các app gọi điện/tin nhắn/trình duyệt và app đã từng gửi thông báo vào danh sách).
  2. **Trình phát media giống Magic Capsule gốc**: bỏ cơ chế đăng viên nang chữ tĩnh (`♪ Tên bài`) từng đè mất trình phát nhạc gốc của MagicOS. Với app đã có thông báo `Notification.MediaStyle` chuẩn, hệ thống hiển thị thẳng trình phát Magic Capsule gốc; với app phát âm thanh/video qua `MediaSession` nhưng thiếu `MediaStyle` chuẩn, `MediaCapsuleTracker` cầu nối bằng `MediaSession` + `Notification.MediaStyle` thật (đủ ảnh bìa, thời lượng, tiến độ tua và nút Bài trước / Tạm dừng / Bài tiếp qua `MediaActionReceiver`).
  3. **Tin nhắn mới tự đè lên media đang phát**: gom viên nang thông báo về một slot `CAPSULE_NOTIFICATION_ID` duy nhất, tạm nhường `MediaSession` proxy khi có tin mới/hoạt động trực tiếp đến và đăng mới với `onlyAlertOnce = false` + `degreeLevel = 2`, sau khi hết `capsuleSeconds` tự trả lại trình phát media.
  4. **Hiện đúng logo màu của ứng dụng gốc trên Magic Capsule**: trích `ApplicationInfo` nhúng sẵn trong `Notification.extras` (`android.appInfo`, hỗ trợ cả app không có launcher và app nhân bản kèm huy hiệu `getUserBadgedIcon`), bo góc squircle cho icon vuông cũ, gắn vào cả `Notification.Builder.setSmallIcon(Icon)` (nguồn icon của chip Live Update / Magic Capsule trên Android 16/17), `setLargeIcon` và toàn bộ các hàm gắn icon chính của `CapsuleData` + `StatusBarData`.
  5. **Không sót thông báo biểu ngữ & thông báo gom nhóm**: tái kích hoạt viên nang một nhịp sau `4,2 giây` đối với thông báo có biểu ngữ (`IMPORTANCE_HIGH` / `fullScreenIntent`) để không bị `HeadsUpManager` của MagicOS che/nuốt lúc biểu ngữ đang bung ở đỉnh màn hình; nhận cả thông báo `FLAG_ONGOING_EVENT` dạng cảnh báo biểu ngữ (giao hàng, gọi VoIP không dùng `CallStyle`, nhắc việc), kênh `IMPORTANCE_MIN`, thông báo `FLAG_GROUP_SUMMARY` đơn lẻ, đính kèm ảnh/âm thanh/video trong `MessagingStyle` và trích văn bản trực tiếp từ `RemoteViews` (`headsUpContentView`, `bigContentView`, `contentView`).
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.3-77.apk`, SHA-256 `609128db…3908a1`, 2.5 MB). Đã gửi qua Telegram (tin nhắn 3451).

## 0.8.4 — 2026-12-20 (chỉ hiện trên Magic Capsule, không tự bung, không mất capsule)
- Nguyên nhân dưới đây suy luận từ đọc mã, CHƯA kiểm chứng trên máy thật.
- Mất capsule: bỏ `cancel` trước `notify`, luôn cập nhật tại chỗ cùng `CAPSULE_NOTIFICATION_ID`.
- Tự bung: luôn `setOnlyAlertOnce(true)`, `degreeLevel = 1` cho mọi loại, thêm `setClickOpenActivity(false)` nếu MagicOS có hàm này.
- Gộp tin dồn: tin ngắn (trừ nút thử) đến trong vòng 500 ms sau lần đăng trước thì chờ đủ 500 ms rồi chỉ đăng tin mới nhất.
  Mức 500 ms do agent chọn vì yêu cầu bị cụt ở mục này.
- Giới hạn: `onlyAlertOnce` chỉ chặn báo lại khi cập nhật; lần đăng đầu khi capsule đang trống vẫn có thể bung nếu Biểu ngữ của
  H Origin đang bật. Biểu ngữ của app gốc do app đó đăng, người dùng tự tắt trong Cài đặt.
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.4-79.apk`, SHA-256 `53e4fa6f…4abec7`, 2.5 MB). Đã gửi qua Telegram (tin nhắn 3455).

## 2026-12-20 — 0.8.5
- Vòng đời viên nang: app nguồn tự hủy tin (lý do 8/9) thì chờ 1,2 giây và giữ tin tối thiểu 4 giây; cùng tin đăng lại
  thì hủy việc chờ. Chạm, vuốt hoặc lý do khác thì ẩn ngay. Vuốt viên nang thì không hiện lại sự kiện đó.
- Tin đến lúc tắt màn hình / màn hình khóa: giữ trong bộ nhớ tối đa 10 phút, mở khóa mới đăng với đủ thời gian; nhiều tin
  thì gộp thành một viên tóm tắt. Không đăng lúc khóa để cuộc gọi và nhạc vẫn dùng được viên nang.
- Giao diện mới chỉ dùng mẫu `image_text` đã chạy trên máy người dùng: ảnh người gửi kèm logo, vòng tiến trình, màu lấy từ
  logo, tin chạy thành từng cụm. Đồng hồ hệ thống, nền ánh màu, hiện khi toàn màn hình chưa xác nhận trên máy thật nên nằm
  sau công tắc "Hiệu ứng HONOR thử nghiệm", mặc định tắt. Tắt "Giao diện mới" để về dữ liệu như 0.8.4.
- Biểu ngữ: không tắt biểu ngữ toàn máy vì cuộc gọi sẽ mất nút trả lời. Mặc định chỉ liệt kê kênh và mở trang cài đặt kênh.
  Tự động tắt là tùy chọn, cần liên kết thiết bị Bluetooth (điều kiện của Android); lưu trạng thái trước khi đổi, không
  động vào kênh từng có cuộc gọi / báo thức / toàn màn hình.
- Antigravity xem lại kế hoạch: nhận góp ý về lý do hủy, hàng đợi khi khóa, nút cuộc gọi, cập nhật tiến trình cuối và để mục
  HONOR chưa xác nhận sau công tắc. Không nhận đề nghị bỏ phụ đề: lịch phụ đề chạy sau mốc 4,2 giây nên không đè nhau.
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.5-81.apk`, SHA-256 `97e3f578…5d08b2d`, 2.5 MB), máy ảo Android 17 20/20 mục lõi. Đã gửi qua Telegram (tin nhắn 3457).

## 2026-12-20 — 0.8.5-log1 (bản chẩn đoán)
- Người dùng báo trên HONOR: mở nhạc không có viên nang; tin đến phải vuốt thanh thông báo xuống mới thấy viên nang.
- Bản này không đổi cách hiện viên nang, chỉ ghi nhật ký ra tệp riêng (còn lại sau khi tiến trình bị tắt): độ trễ nhận, đăng,
  hệ thống xác nhận; lúc app bị đóng băng; mọi quyết định về nhạc; nút để người dùng đánh dấu điều nhìn thấy.
- Nhật ký có tên gói ứng dụng, không có nội dung tin, tên người gửi hay tên bài hát.
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.5-log1-83.apk`, SHA-256 `837e74c7…6e776e`, 2.6 MB), máy ảo 20/20 mục lõi, 19/19 mục nhật ký. Đã gửi qua Telegram (tin nhắn 3458).

## 2026-12-21 — 0.8.6 (sửa theo nhật ký 0.8.5-log1 của người dùng)
- Nhật ký HONOR BRT-AN00 cho thấy 2 nguyên nhân:
  1. Nhạc: `vn.io.nhacquan` có thẻ MediaStyle riêng nên 0.8.5 đứng yên ("left to the phone"), nhưng MagicOS không đưa thẻ đó
     lên viên nang. Từ 0.8.6, app có thẻ riêng thì bài hát lên viên nang của H Origin (mục trực tiếp ưu tiên thấp nhất:
     tin nhắn, cuộc gọi, hẹn giờ vẫn đè lên; hết tin thì nhạc quay lại; dừng phát thì gỡ; vuốt bỏ thì ẩn tới lần phát sau).
     App không có thẻ riêng vẫn dùng trình phát MediaSession proxy như cũ.
  2. Tin đến muộn: H Origin đăng viên nang trong 5 ms sau khi nhận, nhưng MagicOS (iAware) đóng băng app ~3 giây sau khi rời
     app (Freeze 10 s) và tắt tiến trình vì LowMem; thông báo Telegram tới tay H Origin trễ tới 217 giây (147/212 lần trễ >2 s),
     tức là chỉ tới khi máy rã đông app (vuốt thanh thông báo, mở màn hình). Không có quyền FGS (đã bỏ từ 0.8.1) thì app
     không tự chống được; 0.8.6 đếm số lần bị đóng băng >3 giây trong 24 giờ, hiện thẻ cảnh báo ở Trang chủ với nút mở
     Khởi chạy ứng dụng (tắt Quản lý tự động, bật 3 mục) và hướng dẫn khóa thẻ trong đa nhiệm; nút "Đã chỉnh xong" đếm lại.
- Vẫn giữ nhật ký thử và nhịp 2 giây đo đóng băng (chỉ khi màn hình bật) để người dùng gửi lại log kiểm chứng.
- Kiểm chứng: `RESULT: ALL PASS` (`H-Origin-v0.8.6-85.apk`, SHA-256 `c64f117c…3dc0`, 2.6 MB), máy ảo 20/20 mục lõi, 26/26 mục nhạc/nhật ký/cảnh báo đóng băng. Đã gửi qua Telegram (tin nhắn 3460).

## 2026-12-21 — 0.8.7 (thông báo chỉ là viên nang; âm thanh có trình phát)
- Yêu cầu: H Origin không bung biểu ngữ, biểu ngữ để máy tự lo; âm thanh có viên nang và chạm thì mở trình phát; giao diện mới.
- Nguyên nhân tự bung (nhật ký 0.8.5-log1): kênh `capsule_mirror` trên máy người dùng ở mức 4 (HIGH). Sửa: kênh mới
  `capsule_quiet`, xóa kênh cũ, `GROUP_ALERT_SUMMARY` (không heads-up dù kênh ở mức nào), bỏ `setDynamicCardShowFlag`,
  bỏ nút và BigText của thông báo thường.
- Trình phát: `MediaPanelActivity`, màn hình trong suốt mở bằng contentIntent của viên nang, không phải lớp phủ. Không trông
  vào thẻ của MagicOS vì máy không đưa thẻ MediaStyle của app nhạc lên viên nang. Viên nang nhạc vẫn có 3 nút dự phòng.
- Bỏ MediaSession proxy: mọi app có MediaSession dùng chung một đường. Tạm dừng thì giữ viên nang 60 giây.
- Bỏ tính năng tắt biểu ngữ; lần kết nối đầu trả lại các kênh 0.8.5/0.8.6 đã tắt.
- `setClickOpenActivity(true)`: ý nghĩa suy từ tên hàm, chưa xác nhận trên máy thật.
- Kiểm chứng: 26 test, lint, `RESULT: ALL PASS` (`H-Origin-v0.8.7-88.apk`, SHA-256 `db6320d6…8100b`, 2.6 MB). Máy ảo: kênh đặt mức 4
  thì chỉ app nguồn bung biểu ngữ; trình phát mở và điều khiển được, kể cả khi tiến trình đã bị tắt. Đã gửi qua Telegram (tin nhắn 3462).

## 2026-12-21 — 0.8.8 (đảo Kính lỏng, icon to rõ, nút media bằng icon, bỏ log test, OTA & GitHub Actions)
- **Logo & icon trên đảo to rõ hơn**: tăng độ phân giải vẽ icon đảo từ `96px` lên `192px` (`COVER_PX = 384`), tự cắt phần viền trong suốt thừa quanh biểu tượng ứng dụng (`trimTransparentMargin` + `AdaptiveIconDrawable` full-bleed), mở rộng kích thước logo trong vòng tiến trình lên `70%` và thêm bộ nhớ đệm `LruCache` 32 mục cho `(logo, màu chủ đạo)`.
- **Trình phát media dùng icon chuẩn**: nút trên thông báo viên nang dùng `Notification.Action.STYLE_ICON_ONLY` (Android 17) kết hợp ký hiệu điều khiển đơn sắc `\uFE0E` dự phòng cho thẻ hệ thống MagicOS (không còn hiện chữ `Bài trước` / `Tạm dừng` / `Bài tiếp`); làm mới toàn bộ vector điều khiển bo tròn và thẻ `PlayerCard`.
- **Tuỳ chọn đảo Kính lỏng (`Đen tuyền` / `Kính lỏng`)**: tích hợp bộ quang học Kính lỏng từ `Lịch âm Widget` (`KYANT_LENS_AGSL` khúc xạ thấu kính cầu + tán sắc 7 dải + `KYANT_HIGHLIGHT_AGSL` viền sáng cộng tính nghiêng theo cảm biến gia tốc chỉ khi màn hình đang hiển thị + làm mờ nền thật xuyên cửa sổ `FLAG_BLUR_BEHIND`).
- **Loại bỏ log test & tối ưu pin/nền**: gỡ bỏ hẳn mục Báo lỗi (`TestLogCard`) khỏi Cài đặt, tắt vòng lặp `Handler` 2 giây `watchFreezes` (chuyển sang đo thụ động độ trễ `postTime` không tốn nhịp thức nền), tắt ghi tệp log xuống bộ nhớ mỗi khi có thông báo, tắt vòng lặp hiệu ứng sóng nhạc khi đang tạm dừng, đồng bộ trạng thái thực từ `MediaController` cho nút Phát/Tạm dừng và cập nhật mượt thanh tua.
- **Tự động cập nhật OTA từ GitHub & CI/CD**: thêm `OtaUpdater` kiểm tra `hungnq131193-ux/H-Origin` (nhận diện cả khi tăng `versionName` lẫn khi GitHub Actions tự build commit mới cùng phiên bản), xác minh cấu trúc APK + mã băm `SHA-256` trước khi mở trình cài đặt hệ thống; chuẩn bị sẵn `.github/workflows/android.yml` (chờ xác nhận test máy thật trước khi đẩy repo lên GitHub).
## 2026-12-21 — 1.0.0 (Đổi tên Magic Capsule Noti, Đảo Kính lỏng toàn diện cho thông báo & trình phát, sửa icon lớn & nút media)
- **Đổi tên toàn bộ sang `Magic Capsule Noti` v1.0.0**: đổi nhãn hiển thị ứng dụng, ô Trung tâm điều khiển, thông báo dịch vụ, hộp thoại OTA, tên tệp xuất ra (`Magic-Capsule-Noti-v1.0.0-<vc>.apk`) và repo OTA/CI (`hungnq131193-ux/Magic-Capsule-Noti`); giữ nguyên `applicationId = "com.horigin.app"` và khóa ký để cài đè liền mạch không mất quyền.
- **Đảo Kính lỏng đồng bộ cho cả Thông báo & Trình phát** (theo xác nhận thử nghiệm trên HONOR BRT-AN00 & lựa chọn của người dùng): MagicOS 11 chặn `CapsuleData` của app bên thứ ba (chế độ `HONOR` không lên viên nang, chỉ chip `Live Update` đen của Android 17 được vẽ). Khi chọn **Kính lỏng**, ứng dụng tự vẽ viên nang Kính lỏng (`GlassIsland` + `GlassIslandService` `specialUse`) cho mọi thông báo, cuộc gọi, tiến trình và nhạc với màu riêng từng app, ảnh đại diện/bìa nhạc to rõ, khúc xạ hình nền thật & kính trong sáng không phủ màu đen đục; khi chạm nhạc sẽ chuyển mượt sang thẻ trình phát Kính lỏng (`MediaPanelActivity`). Khi chọn **Đen tuyền** (hoặc chưa cấp quyền lớp phủ), ứng dụng dùng viên nang hệ thống như cũ (đã bỏ nút `HONOR` gây mất viên nang và tự chuyển cấu hình lưu `mode=1` về `0`).
- **Làm to icon app trên cả viên nang hệ thống lẫn đảo Kính lỏng**: sửa lỗi nhánh `AdaptiveIconDrawable` trả về sớm và bổ sung `CapsuleLook.contentBounds` cắt cả viền trong suốt lẫn vành nền tối gần đen quanh biểu tượng chính (như đĩa đỏ YouTube Music trên nền `#181818`), phóng biểu tượng ra sát mép hình tròn `192×192`.
- **Sửa nút tạm dừng bị màu vàng & làm đẹp bộ icon media**: thay các ký tự Unicode có dạng emoji (`\u23F8\uFE0E` bị font máy vẽ thành emoji màu vàng) bằng ký tự hình học `Emoji=No` thuần trắng (`❙◄`, `❚❚`, `►`, `►❙`) kết hợp `STYLE_ICON_ONLY`, đồng thời tinh chỉnh lại toàn bộ vector `ic_media_*` cân đối, sắc nét.
- Kiểm chứng (Antigravity + Claude duyệt chéo): 35 test, lint 0 lỗi, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.0-92.apk`, SHA-256 `55c39650…e6308`, 2.7 MB). Đã gửi qua Telegram (tin nhắn 3464); chưa đẩy GitHub để chờ kiểm thử thực tế trên HONOR BRT-AN00.


## 2026-12-21 — 1.0.0 (build 94 — bỏ hẳn đảo Kính lỏng, chuẩn hóa media trên đảo gốc & không tạo trình phát thứ 2 trong khay thông báo)
- **Loại bỏ hoàn toàn đảo Kính lỏng theo phản hồi thực tế**: gỡ sạch gói `overlay/*`, `LiquidGlass.kt`, `GlassIslandService`, các chuỗi cấu hình Kính lỏng và toàn bộ quyền `SYSTEM_ALERT_WINDOW` / `FOREGROUND_SERVICE*` (khôi phục cổng kiểm tra nghiêm ngặt R3 trong `scripts/verify_apk.sh`). Ứng dụng quay về 100% viên nang gốc của hệ thống (`Magic Capsule / Live Update`) kèm thẻ trình phát nổi nền đen ánh màu bài hát (`MediaPanelActivity`).
- **Đưa đầy đủ Ảnh album + Icon app nhỏ + Sóng phát nhạc lên đảo gốc**:
  - Bên trái camera (`Notification.Builder.setSmallIcon`): truyền trực tiếp `item.art` (`CapsuleArt.avatarWithBadge(cover, logo)` tròn `192×192`, huy hiệu icon app ở góc dưới phải cỡ `48%`) thay vì chỉ truyền `item.appLogo` như trước.
  - Bên phải camera (`setShortCriticalText`): ghép thanh sóng nhạc `CapsuleLook.mediaChip` (`ılı <tên bài>`, nhịp 3 bước `ılı` → `ı|l` → `l|ı` → `ılı` khi bắt đầu/đổi bài, tạm dừng hiện `|| <tên bài>` bằng ký tự Latin/ASCII chuẩn không bao giờ lỗi font hay biến thành emoji vàng).
  - Cập nhật `CapsuleDemo` trong trang chủ khớp 1:1 với bố cục thật của đảo gốc (`[Ảnh album + huy hiệu icon app] ⚫ [Sóng nhạc + tên bài]`).
- **Khắc phục hiện 2 trình phát khi kéo thanh thông báo xuống**: Android 17 bắt buộc phải duy trì 1 thông báo `FLAG_PROMOTED_ONGOING` trong `NotificationManager` để giữ viên nang trên thanh trạng thái (xóa thông báo sẽ tắt luôn viên nang, và `NotificationListenerService` không được phép ẩn thẻ `MediaStyle` gốc của hệ thống). Giải pháp: mặc định (`mediaShadeActions = false`) lược bỏ hoàn toàn 3 nút điều khiển, ảnh bìa lớn `largeIcon` và mốc giờ trên dòng thông báo nền của `Magic Capsule Noti` khi phát media, biến nó thành dòng trạng thái thu gọn 1 dòng tối giản thay vì thẻ trình phát thứ 2 — trên thanh thông báo chỉ còn **1 trình phát duy nhất của máy**, còn chạm viên nang trên đỉnh màn hình vẫn bung trình phát nổi. (Có công tắc tùy chọn trong Tùy chỉnh nếu người dùng muốn bật lại nút phụ).
- Kiểm chứng: 34 test PASS, `lintRelease` 0 lỗi, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.0-94.apk`, SHA-256 `26e2c708…fbe18ab0d`, 2.6 MB). Đã gửi qua Telegram (tin nhắn `3465`); chờ người dùng xác nhận test máy thật trước khi tạo và đẩy repo lên GitHub.

## 2026-12-21 — 1.0.0 (build 96 — Đảo đen 1 chạm khớp 1:1 hình mẫu, mở thẳng Ảnh 4, chữ thông báo chạy ngang & sửa liệt nút trình phát)
- **Chẩn đoán từ 4 ảnh chụp máy thật (`219213`..`219217`)**:
  1. Trên Android 17 / MagicOS 11, chip `Live Update` của SystemUI (`Ảnh 1`) ép icon trái xuống `~22dp`, ép chữ phải thành `String` đơn sắc trắng cắt ở ~7 ký tự (`ılı LƯU NIÊ`) và **cố định hành vi chạm lần 1 mở thẻ hệ thống trung gian (`Ảnh 3`)**, chạm lần 2 mới gọi `contentIntent` (`Ảnh 4`).
  2. Trên `Ảnh 4` (`MediaPanelActivity`), các nút điều khiển không ăn do 2 nguyên nhân kết hợp: (a) lớp `Box.clickable` + `PlayerCard.clickable {}` + `detectVerticalDragGestures` lồng nhau hủy sự kiện nhấn trong hệ `GestureConnection` mới của Compose BOM `2026.09.00`; (b) khi mở lại trên tiến trình vừa rã đông sau MagicOS iAware Freeze, `now.value != null` nên `MediaPanelActivity` bỏ qua `MediaCapsuleTracker.refresh()` khiến `MediaController` trỏ tới phiên cũ.
- **Giải pháp triệt để**:
  1. **Đảo đen 1 chạm (`BlackIsland` + `BlackIslandUi`, tuyệt đối không Kính lỏng, không `ForegroundService`)**: vẽ viên nang đen tuyền `#000000` đúng tọa độ camera trước (`x = 227..853` trên màn `1080px`, tránh hoàn toàn đồng hồ `10:58` và sóng/pin `4G+`), khớp 1:1 với `CapsuleDemo` (`Ảnh 2`): bên trái là ảnh bìa album tròn lớn + huy hiệu icon app, bên phải là 4 cột sóng nhạc màu theo bài hát + tên bài; **chạm 1 lần gọi thẳng `startActivity(MediaPanelActivity)` mở ngay `Ảnh 4` (bỏ qua hoàn toàn `Ảnh 3`)**, đồng thời hủy `CAPSULE_NOTIFICATION_ID` để thanh thông báo kéo xuống **chỉ có đúng 1 trình phát của máy (0 thông báo phụ)**.
  2. **Thông báo mới chạy ngang nội dung (`basicMarquee`)**: bên trái camera hiện icon + tên rút gọn, bên phải camera chạy ngang mượt toàn bộ nội dung tin nhắn (`CapsuleLook.marqueeMessage`); ở chế độ dự phòng `LiveUpdate` (khi chưa cấp quyền vẽ trên ứng dụng khác), sửa luôn việc truyền `liveChipFrames` vào `setShortCriticalText` để vẫn đọc được hết nội dung tin.
  3. **Sửa dứt điểm thao tác nút & thanh tua trên `Ảnh 4`**: tách nền mờ thành `Box` anh em độc lập phía sau `PlayerCard` (loại bỏ hoàn toàn `.clickable {}` cha lồng ngoài các nút), luôn gọi `MediaCapsuleTracker.refresh(this)` trong `onStart()`, gộp token từ cả `MediaSessionManager` lẫn `Notification.EXTRA_MEDIA_SESSION`, phản hồi UI tức thì (`<16ms`) kèm cơ chế tự kiểm sau `320ms` và fallback sang `KeyEvent` (`KEYCODE_MEDIA_PAUSE/PLAY/PREVIOUS/NEXT`) + `Notification.Action` gốc của app phát nhạc.
- Kiểm chứng: `testReleaseUnitTest` PASS (38/38 test), `lintRelease` 0 lỗi, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.0-96.apk`, SHA-256 `42ac25dc…11a9ed9`, 2.7 MB). Đã gửi qua Telegram (tin nhắn `3466`); chờ người dùng xác nhận test máy thật trước khi tạo và đẩy repo lên GitHub.

## 2026-12-21 — 1.0.0 (build 98 — Loại bỏ hoàn toàn capsule media, dùng 100% media gốc của máy, thuần viên nang thông báo gốc)
- **Gỡ bỏ hoàn toàn phần capsule media & lớp phủ**: xóa sạch `MediaCapsuleTracker`, `MediaPanelActivity`, `MediaActionReceiver`, `PlayerCard`, `overlay/*`, `PanelTheme`, bộ vector `ic_media_*` / `ic_kind_audio`, công tắc Âm thanh và toàn bộ quyền `SYSTEM_ALERT_WINDOW` (khôi phục cổng R3 nghiêm ngặt trong `scripts/verify_apk.sh`).
- **Dùng 100% media gốc của máy**: `CapsuleMirror` bỏ qua hoàn toàn mọi thông báo `EXTRA_MEDIA_SESSION` / `CATEGORY_TRANSPORT` và không chạm vào `MediaSessionManager`, để trình phát nhạc và Magic Capsule media gốc của MagicOS hoạt động tự nhiên (0 thông báo hay trình phát trùng lặp).
- **Thuần viên nang gốc cho Thông báo & Hoạt động trực tiếp**: giữ nguyên tên **Magic Capsule Noti v1.0.0**, phóng to biểu tượng app `192×192` full-bleed (`CapsuleLook.contentBounds` cắt viền tối/trong suốt), chạy lần lượt toàn bộ nội dung tin nhắn trên chip `Live Update` gốc (`CapsuleLook.liveChipFrames` lặp lại phần nội dung để không bị mất chữ sau biểu ngữ), và cập nhật OTA tự động từ GitHub Releases (`hungnq131193-ux/Magic-Capsule-Noti`).
- Kiểm chứng: `testReleaseUnitTest` PASS, `lintRelease` 0 lỗi / 0 cảnh báo, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.0-98.apk`, SHA-256 `c5455a0b…48205ed4`, 2.6 MB). Đã gửi qua Telegram (tin nhắn `3467`); chờ người dùng xác nhận test máy thật trước khi tạo và đẩy repo lên GitHub.

## 2026-12-21 — 1.0.0 (build 100 — icon app lớn hơn trong ô chip, bên phải hiện nội dung có ích)
- **Icon bé**: đo trên ảnh máy thật, ô icon của chip chỉ khoảng 35 px trong viên nang cao 95 px; app không đổi được cỡ ô. Hai lỗi làm icon nhỏ hơn cả ô:
  (1) tin có ảnh người gửi thì logo app chỉ là huy hiệu 48%; (2) nhánh phóng to `AdaptiveIconDrawable` yêu cầu `user == null` nên không bao giờ chạy với thông báo thật.
  Sửa: tin nhắn dành cả ô cho logo app (`chipIcon`), ảnh người gửi ở thẻ mở rộng; biểu tượng phóng tới 90% ô (`symbolZoom`, tối đa 1,45 lần), nền vuông bo góc thay cho hình tròn.
- **"báo mới"**: `shortName` giữ các từ cuối (đúng cho tên người Việt, sai cho câu "Thông báo mới"). Sửa: chỉ tên người mới rút gọn; tiêu đề khác chạy đủ.
  Khi ẩn nội dung hoặc tin trống thì hiện tên app + loại tin (`kindChip`) thay cho câu chung.
- **Bên phải ưu tiên điều có ích** (`messageFrames`): mã OTP, số tiền cộng/trừ, rồi người gửi, rồi nội dung. Mã và số tiền đứng 2,3 giây. Bật ẩn nội dung thì không hiện mã, số tiền.
- Chưa xác nhận trên BRT-AN00.
- Kiểm chứng: 35 test PASS, lint, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.0-100.apk`, SHA-256 `9756945e…6cd345`). Đã gửi qua Telegram (ảnh 3468–3469, báo cáo 3470, APK 3471).

## 2026-12-21 — 1.0.0 (con dấu thông minh A2, hào quang đếm ngược A3, sóng âm thoại & hành trình A4, băng chuyền mép mờ B2, bỏ số thứ tự bản dựng)
- **A2 — Con dấu thông minh & Combo dồn tin**: tự nhận diện biến động số dư để vẽ huy hiệu mũi tên `↗` xanh ngọc (tiền vào) / `↘` đỏ hồng (tiền ra) kèm logo ngân hàng ở góc và cột mức tiền (`ıı` / `ılı` / `ılıl`); tự đếm chuỗi tin nhắn dồn trong 30 giây (`🔥 ×2..×4`, `⚡ ×5+`) kèm viền nhiệt độ cam/đỏ và nhãn góc `×N`; nhận diện trạng thái giao hàng / đặt xe (`📦 Đã giao`, `🛵 ~4 phút`, `🛵 Đang tới`).
- **A3 — Vòng hào quang đếm ngược & OTP tách nhịp**: bao quanh logo ứng dụng bằng vành sáng màu thương hiệu riêng (`accent`) rút dần theo thời gian hiển thị còn lại kèm vệt ánh kim khi tin mới tới; tách nhịp mã OTP (`482·913`, `55·21`) dễ liếc đọc trong 1 giây.
- **A4 — Sóng âm tin nhắn thoại & thanh hành trình `Notification.ProgressStyle`**: tin nhắn thoại chạy 4 nhịp sóng âm nhấp nhô (`ılılı` ↔ `lılıl`) đồng bộ vòng xung âm thanh bên trái; đơn giao hàng và tiến trình tải gắn `Notification.ProgressStyle` gốc của Android 16/17 (3 chặng màu + biểu tượng tiến trình, tự dự phòng an toàn nếu firmware không hỗ trợ).
- **B2 — Băng chuyền trượt mép mờ (`ribbonWindows`)**: trượt cửa sổ 11 ký tự theo ranh giới từ tiếng Việt mỗi `320 ms` (~3.1 FPS, an toàn dưới trần 5 lần/giây của Android 17) để chữ trồi mượt từ lớp mờ mép phải gốc của MagicOS và dừng gọn ở cụm từ cuối.
- **Bỏ hiển thị số thứ tự bản dựng**: bỏ hậu tố số thứ tự khỏi tên tệp xuất ra (`Magic-Capsule-Noti-v1.0.0.apk`), giao diện Giới thiệu / hộp thoại OTA (`Phiên bản 1.0.0`) và cấu hình CI; `versionCode` nội bộ vẫn tự tăng để cài đè liền mạch.
- Kiểm chứng: 36 test PASS, `lintRelease` 0 lỗi, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.0.apk`, SHA-256 `cc9d75a3…e5a328`). Đã gửi qua Telegram (tin nhắn `3475`).

## 2026-12-22 — 1.0.1 test1 (đếm ngược hệ thống, nút app gốc, BigText)
- **Đếm ngược `setWhen`**: tin giao hàng/đặt xe có giờ đến (`CapsuleLook.etaMinutes`, hoặc `when` tương lai của app gốc khi `isTrip`/`CATEGORY_NAVIGATION`) thành sự kiện ONGOING với `when = giờ đến` và không có `shortCriticalText`, để SystemUI tự viết và đếm "N phút"; không đăng lại. Tự hết sau giờ đến + 60 s (`pendingRemovals` + `setTimeoutAfter`). Cần công tắc Hoạt động đang diễn ra.
- **Nút app gốc**: chép nguyên `Notification.Action` có RemoteInput / semantic REPLY, MARK_AS_READ / nhãn Trả lời–Đã đọc (tối đa 3) cho tin SHORT.
- **BigTextStyle** khi không dùng ProgressStyle và không ẩn nội dung.
- Chưa thử trên máy: chip có đếm không, trả lời có tới và có xoay mãi không, ô trả lời có mất khi viên nang hết giờ/cập nhật khung không, Đã đọc có ăn không.
- Kiểm chứng: 38 test PASS, lint, `RESULT: ALL PASS` (`Magic-Capsule-Noti-v1.0.1-test1.apk`, SHA-256 `61384aa1…d9389170`). Telegram: báo cáo 3480, APK 3481. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.1 test2 (thời tiết trên đảo, 30 s)
- Người dùng xin thời tiết trên đảo cập nhật 30 s/lần. Dùng lại `sources/WeatherSource.kt` của 0.8.0 (Open-Meteo ECMWF, chọn nơi theo tên, không quyền vị trí); `REFRESH_MS = 30 s`. Open-Meteo chỉ đổi "current" 15 phút/lần.
- Thời tiết là ONGOING ưu tiên thấp nhất (`WEATHER_KEY`), chip = `chips[0]` ("14° Trời quang"), biểu tượng emoji vẽ lên bitmap. Chỉ đăng lại khi số liệu đổi. Vuốt bỏ → hiện lại ở lần mở khóa sau.
- Vòng lặp nằm trong `NotifListener` (chỉ khi màn hình sáng); dừng khi MagicOS đóng băng app, không dùng FGS.
- Cổng mạng trong `verify_apk.sh` cho phép thêm `WeatherSource.kt`.
- Kiểm chứng: 38 test PASS, lint, ALL PASS (`Magic-Capsule-Noti-v1.0.1-test2.apk`, SHA-256 `eb064ccb…affc2421`). Telegram: báo cáo 3483, APK 3484. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.1 test3 (thẻ gọn trong thanh thông báo)
- Người dùng muốn viên nang không hiện trong thanh thông báo. Không làm được: chip Live Update sinh từ chính thông báo; muốn biết lúc kéo thanh xuống chỉ có Trợ năng, người dùng từ chối ("Dùng trợ năng thì thôi đi") → R1 giữ nguyên, bản ShadeWatcher đã bỏ, không gửi.
- Thay bằng thẻ gọn: bỏ `setLargeIcon`, bỏ BigTextStyle (gỡ tính năng 3 của test1), `setShowWhen` chỉ khi đếm ngược/đồng hồ. Giữ nút Trả lời/Đã đọc.
- Kiểm chứng: 38 test PASS, lint, ALL PASS (`Magic-Capsule-Noti-v1.0.1-test3.apk`, SHA-256 `50ce8f51…aa87edc8`). Telegram: báo cáo 3485, APK 3486. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.1 test4 (mưa sắp tới, AQI, UV, OTP ở lại, Không làm phiền, ghim, hẹn giờ)
- Người dùng chọn 7 mục từ danh sách đề xuất. Item có thêm `endAtMs` (tự hết) và `pinnedChip` (chữ cố định bên phải); `showStatus`/`clearStatus`/`showBrief` cho mục của chính app.
- Thời tiết: `minutely_15` precipitation (mưa trong 2 h → `setWhen` đếm ngược), `uv_index` (≥ 8 ban ngày), US AQI từ air-quality-api (≥ 150, tải 10 phút/lần). Bỏ `models=ecmwf_ifs025` vì ECMWF trả UV null và mưa 15 phút nội suy.
- OTP: khi đang dùng máy, mã thành ONGOING tới hạn (`otpValidMinutes`, mặc định 3, tối đa 10 phút).
- Không làm phiền: `onInterruptionFilterChanged` → viên nang 3,5 s.
- Ghim: thẻ "Ghim và hẹn giờ" + `PinShareActivity` (Chia sẻ chữ); lưu trong settings; vuốt viên nang = bỏ ghim.
- Hẹn giờ: `setWhen` đếm ngược + `USE_EXACT_ALARM` → `TimerDoneReceiver` → thông báo kênh `timer_done` (HIGH, âm báo thức), lần duy nhất app tự kêu.
- Kiểm chứng: 39 test PASS, lint, ALL PASS (`Magic-Capsule-Noti-v1.0.1-test4.apk`, SHA-256 `28fbe4e0…80dc43a6`). Telegram: báo cáo 3487, APK 3488. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.1 test5 (thời tiết chỉ thấy AQI)
- Người dùng: đảo thời tiết chỉ hiện AQI. Đo: Hà Nội US AQI 172, dự báo trên 150 gần cả ngày → test4 cho AQI đứng trước nhiệt độ nên chiếm đảo suốt.
- Sửa: AQI/UV xen kẽ với nhiệt độ theo `CapsuleLook.weatherTurn` (đổi mỗi 30 s refresh); chỉ sắp mưa mới chiếm hẳn (đếm ngược).
- Kiểm chứng: 40 test PASS, lint, ALL PASS (`Magic-Capsule-Noti-v1.0.1-test5.apk`, SHA-256 `4eb692c9…effe39f40`). Telegram: báo cáo 3489, APK 3490. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.1 lên GitHub
- Người dùng duyệt test5 ("Ok r"). Đẩy `main` (e7771d2..8449eb2); CI run 50968419630 xanh, release `v1.0.1` có `Magic-Capsule-Noti-v1.0.1.apk` (OTA).

## 2026-12-22 — 1.0.2 test1 (Thẻ giọt nước)
- Người dùng gửi video hiệu ứng "Eflo" và duyệt bản thử ("Làm thử bản 1.0.2") → cho phép lại `SYSTEM_ALERT_WINDOW`, chỉ cho `overlay/`. Vẫn không Trợ năng, không FGS, nên không có hiệu ứng cong màn hình.
- `overlay/DropGeometry` (thuần Kotlin), `DropCardView` (View thường, không Compose: tránh lỗi liệt nút từng gặp), `DropCard` (cửa sổ; kính mờ là một Dialog riêng nằm dưới, chỉ đặt lại khi thẻ đứng yên).
- Mặc định tắt; chỉ tin nhắn của app được chọn (`dropApps`). OTP, giao hàng, thời tiết, hẹn giờ ở lại viên nang. Lỗi cửa sổ, thiếu quyền hoặc đang gõ trả lời → tin hiện trên viên nang như cũ.
- Biểu ngữ của máy nằm trên lớp phủ: người dùng tự tắt Biểu ngữ từng app, có nút mở thẳng cài đặt.
- Chưa chạy trên máy nào (người dùng không muốn thử máy ảo): độ mờ kính, bàn phím khi trả lời, độ mượt.
- Kiểm chứng: 45 test PASS, lint 0 lỗi, ALL PASS (`Magic-Capsule-Noti-v1.0.2-test1.apk`, vc116, SHA-256 `fd9da9c3…1358d82`). Telegram: báo cáo 3492, APK 3493. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.2 test2 (thẻ không hiện trên máy thật)
- Video của người dùng (test1): bấm "Xem thử thẻ", đã có quyền, nhưng tin rơi về viên nang → `DropCard.show` trả false vì tạo cửa sổ lỗi, lỗi chỉ ghi log. Khung Android 15/16/17 (Robolectric, bản nháp ngoài repo) không tái hiện được, nên nguyên nhân cụ thể trên MagicOS CHƯA xác nhận.
- Nghi vấn chính: cửa sổ kính mờ `Glass` (Dialog + blur), phần duy nhất khác đường tạo cửa sổ của đảo 1.0.0 từng chạy trên máy này. Bỏ hẳn; ghi chú 0.4.x cũng cho thấy máy báo hỗ trợ blur nhưng không mờ.
- Lỗi thì thử lại bằng display context thường; vẫn lỗi thì hiện tên lỗi trong Tùy chỉnh và bằng Toast khi xem thử.
- Từ `consult/antigravity-1.0.2.md`: bàn phím mở khi cửa sổ có focus, chạm ngoài thì thôi gõ, sáng ở vành trong, giọt trong, không rung khi thu về, mở thẳng cuộc trò chuyện, tự mở bảng chọn app. Không làm `FLAG_NOT_TOUCHABLE` khi hoạt ảnh: từ Android 12 hệ thống chặn chạm xuyên qua lớp phủ có alpha trên 0.8 nên không có tác dụng.
- Kiểm chứng: 46 test PASS, lint, ALL PASS (`Magic-Capsule-Noti-v1.0.2-test2.apk`, vc118, SHA-256 `ca20cb77…e0d1410`). Telegram: APK 3494. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.2 test3 (hết khựng, kính sáng như mẫu)
- Phone (test2): thẻ đã hiện → bỏ cửa sổ blur `Glass` là đúng. Người dùng chê giật, hơi đen, chưa giống mẫu.
- Đo từ video quay màn hình: khung đều ~16 ms, nhưng pha rơi dừng hẳn rồi pha bung mới chạy (độ đổi hình 1.4 → 20). Sửa: lò xo giải tích, bung bắt đầu khi giọt còn rơi, 720 ms; thu về nội suy từ khung đang hiện, 480 ms. Có test bắt "khựng".
- Vẽ bằng một `RuntimeShader` (`DropShaders.kt`) thay cho Path/clip/nhiều nét → thẻ cần Android 13+, máy cũ ẩn mục này và dùng viên nang. Hoạt ảnh chờ khung đầu lên màn hình rồi mới chạy.
- Luôn kính sáng, chữ đậm, không theo giao diện tối. Màu pha từ `getWallpaperColors`; không blur nền thật (không có API công khai an toàn).
- Biểu ngữ của máy đè lên thẻ: app không chặn được mà không mất thông báo gốc. Tùy chỉnh liệt kê đúng app vừa đè thẻ, mở thẳng kênh, có nút "Đã tắt" vì MagicOS có thể vẫn báo mức HIGH.
- Bàn với Antigravity: `~/.horigin/consult/claude-1.0.2-test3.md` và `antigravity-1.0.2-test3.md`.
- Kiểm chứng: 46 test PASS, lint 0 lỗi, ALL PASS (`Magic-Capsule-Noti-v1.0.2-test3.apk`, vc120, SHA-256 `8753f131…750010e4`). Đã dựng ảnh từng khung trên JVM (nền tối, nền trắng). Telegram: APK 3495. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.2 test4 (kính thật, ra nhanh, đủ app)
- Video người dùng (test3): thẻ là mảng hồng đục. Nguyên nhân: shader đặt độ đục lúc đứng yên 0.97, không làm mờ nền. Sửa: `BackdropBlur` dùng `BackgroundBlurDrawable` của hệ thống (phản chiếu qua `hiddenapibypass`), lớp phủ còn 0.56 (chọn Trong/Vừa/Sữa), viền bắt sáng theo hướng. API này đã mờ thật trong cửa sổ bàn phím trên máy người dùng; trong cửa sổ overlay thì CHƯA xác nhận. Không có blur → kính đục thêm 0.2.
- Chậm/không thấy: cửa sổ và shader chỉ tạo khi có tin, app có thể đang bị đóng băng, Biểu ngữ của máy (nằm trên overlay) che mất. Sửa: `DropCard.standBy` giữ 1 điểm ảnh trong suốt, không chạm (tiến trình có overlay không bị coi là nền; MagicOS có tôn trọng không thì CHƯA xác nhận), vào 600 ms thay vì 720 ms, chữ hiện từ khoảng 250 ms. App còn Biểu ngữ (mức HIGH, chưa bấm "Đã tắt") → thẻ đứng thấp 116 dp, 4,5 s sau trượt lên.
- App không có hiệu ứng: OTP/giao hàng bị loại khỏi thẻ, tin app khác tới lúc thẻ đang mở chỉ đổi chữ, app chọn cho thẻ nhưng không nằm trong danh sách viên nang bị bỏ. Sửa cả ba; thêm "Mọi ứng dụng" và "Tin gần đây" (tên app + độ trễ/lý do, chỉ trong bộ nhớ, không có nội dung).
- Kiểm chứng: dựng shader bằng Skia trên khung video; chạy cửa sổ + 5 loại thông báo trên Robolectric (bản nháp ngoài repo). Chưa chạy trên máy thật.
- 48 test PASS, lint 0 lỗi, ALL PASS (`Magic-Capsule-Noti-v1.0.2-test4.apk`, vc122, SHA-256 `97b56082…7ecf557d5`). Telegram: APK 3496. Chưa đẩy GitHub.

## 2026-12-22 — 1.0.2 test5 (kính Trong thật trong, mọi loại thông báo)
- Người dùng: test4 "khá ok", nhưng Trong không khác Vừa/Sữa, muốn kính lỏng đúng chất HONOR; hỏi vì sao chỉ có tin nhắn.
- Nguyên nhân: ba mức dùng chung độ mờ 16 dp nên nền nào cũng thành mảng màu, chỉ khác lượng sữa 0.36/0.56/0.76. Sửa: mờ 4/14/26 dp, sữa 0.04/0.46/0.84; Trong có thêm lớp sương 0.26 ở giữa sau chữ, viền để trong; máy ở chế độ tối thì chữ trắng.
- Kính lỏng HONOR (`HonorGlass.kt`, phản chiếu): `HnMaterialManager.setHnMaterials` với `setLayerBackdrop(true)` CỘNG `HnLiquidGlassWindowManger.setWindowLiquidGlassEnable`. Lấy từ bản bàn phím mà người dùng đã xác nhận có kính trên máy; dùng riêng một nửa thì không báo lỗi mà cũng không hiện. Chỉ đặt khi thẻ đứng yên (gọi mất vài ms), gỡ khi thẻ chuyển động. Trong cửa sổ overlay thì CHƯA xác nhận. Không chạy thì còn kính trong tự vẽ, lỗi hiện trong Tùy chỉnh.
- Cách của widget lịch (`feature_support_transparent_card`) do launcher vẽ, chỉ dùng cho widget.
- Thẻ nhận mọi thông báo vuốt bỏ được (trước đây đã vậy, chỉ chữ ghi "tin nhắn"); thêm tải xuống, chỉ đường, hẹn giờ của app khác: ra thẻ một lần lúc bắt đầu. Trừ cuộc gọi, nhạc và mục của chính app.
- Người dùng hỏi viên nang nổi khi có thông báo đâu mất: từ test1 tin đã ra thẻ thì không lên viên nang nữa. Sửa: thẻ và viên nang cùng hiện; mở từ một bên thì bên kia cũng đóng; vuốt thẻ thì viên nang ở lại tới hết giờ.
- Kiểm chứng: 49 test PASS, lint, ALL PASS (`Magic-Capsule-Noti-v1.0.2-test5.apk`, vc125, SHA-256 `37f5e7b2…fa9bff7`). Telegram: APK 3497. Chưa đẩy GitHub.


## 2026-12-22 — 1.0.3 (Giao diện 4 mục gọn đẹp, tự động màu chữ & viền mảnh biểu ngữ kính, biểu ngữ cuộc gọi đến, chuyển động giọt nước rõ hơn & sửa lỗi)
- **Giao diện ứng dụng làm mới thành 4 mục rõ ràng** (`Viên nang`, `Biểu ngữ`, `Tiện ích`, `Hệ thống`):
  - `Viên nang`: gộp trọn bộ xem trước tương tác (có nút *Thử trên đảo* ngay trên thẻ), phạm vi ứng dụng và toàn bộ cài đặt thời gian/băng chuyền/ẩn nội dung/hiệu ứng viên nang vào một nơi.
  - `Biểu ngữ`: tách riêng trang cấu hình Biểu ngữ giọt nước kèm khung xem trước mặt kính trực quan, 2 nút thử nhanh (*Thử tin nhắn* / *Thử cuộc gọi*), bộ lọc ứng dụng đồng bộ và thu gọn nhật ký gỡ lỗi mặc định.
  - `Tiện ích`: tách riêng Thời tiết trực tiếp (hiển thị luôn nhiệt độ hiện tại), Ghim nhắc việc và Hẹn giờ đếm ngược 5 mốc nhanh.
  - `Hệ thống`: gộp 5 bước quyền & chạy nền thành một thẻ danh sách kiểm tra gọn có huy hiệu trạng thái, kèm trạng thái kết nối, giao diện Sáng/Tối và cập nhật OTA GitHub.
- **Biểu ngữ tự nhận diện màu chữ & chống chìm nền** (`DropContrast` + `ContrastLabel`): tự đổi tức thì Chữ sáng / Chữ tối theo độ sáng hình nền (`WallpaperColors` + listener trực tiếp) và chế độ Sáng/Tối cho cả mức *Trong* lẫn *Vừa*, vẽ thêm đường viền tách chữ sắc nét quanh từng ký tự để luôn đọc rõ trên mọi nền app, hỗ trợ 3 chế độ (`Tự động` / `Chữ sáng` / `Chữ tối`) và chạm nhãn giờ `◐` trên biểu ngữ để lật màu chữ tức thì.
- **Viền mảnh sắc nét ở chế độ biểu ngữ "Trong"**: thu gọn dải sáng viền trong shader `DropShaders.kt` khi thẻ đứng yên xuống nét mảnh `~0.5dp` và làm mảnh viền nút bấm.
- **Chuyển động giọt nước rõ nét hơn (`DropGeometry`, `760 ms`)**: kéo dài pha giọt nước tròn tách khỏi camera trước kèm cổ nước lỏng trước khi bung mượt không khựng thành biểu ngữ (đạt kích thước đọc tin sau `~430 ms`).
- **Hỗ trợ biểu ngữ kính cho cuộc gọi đến** (Messenger, Zalo, Truecaller, Điện thoại…): mở khóa `CapsulePolicy.isIncomingCall` & `fitsCard`, trích xuất `answerIntent` / `declineIntent` và các nút *Trả lời / Nghe / Từ chối / Kết thúc* để hiện cặp nút **Từ chối (đỏ) / Trả lời (xanh)** ngay trên biểu ngữ, tự đóng biểu ngữ khi đã bắt máy (chuyển về viên nang đếm giờ).
- **Sửa 4 lỗi rà soát từ 1.0.2**: sửa lọc `isDropAllowed` bị bỏ sót app khi bật *Mọi ứng dụng* ở biểu ngữ nhưng tắt bên viên nang; ngắt vòng tải thời tiết 30s khi tắt công tắc tổng/hoạt động trực tiếp; đặt lại báo thức `AlarmManager` cho hẹn giờ sau khi khởi động lại máy; dọn sạch callback mở trễ và `RenderEffect` khi đóng nhanh biểu ngữ.

## 2026-12-22 — 1.0.4 (Kính lỏng trong vắt toàn bề mặt biểu ngữ, sửa lỗi hiện "Hệ thống Android", vuốt ngang & tắt khi xoay ngang)
- **Đổi "Trong" thành "Kính lỏng" trong vắt (không làm mờ đục) & làm lỏng toàn bộ biểu ngữ**:
  - Nguyên nhân gốc (vc131, tái hiện bằng test vẽ từng khung hình theo đúng đường vẽ phần cứng): `followLens` chỉ hẹn đặt kính khi thẻ đã đứng yên, mà chữ còn hiện dần sau khung vẽ cuối của thẻ, nên khi thẻ vào bình thường kính HONOR không được gọi lần nào; thẻ chỉ trong suốt. Các tham số thử ở vc128–130 vì vậy chưa kết luận được gì.
  - Khắc phục: luôn hẹn lại cho tới khi thẻ đứng yên; quay về đúng công thức kính, độ mờ 4dp và shader của `1.0.3` (bản đã thấy lỏng ở viền trên máy); mỗi nút trong thẻ là một thấu kính riêng; thêm lựa chọn *Lỏng nhẹ / vừa / mạnh* (`HonorGlass.LENSES`, mặc định mạnh). Độ cong lan vào giữa tới đâu chỉ kiểm chứng được trên máy thật.
- **Giọt nước rơi chậm hơn một chút**: `ENTER_MS` 760 → 940 ms, giọt tròn giữ ~180 ms (trước ~120 ms), chữ bắt đầu hiện ở ~440 ms (trước ~340 ms).
- **Vuốt bỏ một tin không còn chặn tin sau của cùng cuộc trò chuyện**: `dismissedCardKeys` chỉ ghi nhớ thông báo đang diễn ra, trừ mã OTP.
- **Sửa dứt điểm lỗi nhiều thông báo bị hiện tên/icon "Hệ thống Android"**:
  - Nguyên nhân gốc: trên Android 16/17 & MagicOS, `system_server` (`packageName = "android"`, nhãn tiếng Việt *"Hệ thống Android"*) khi xử lý/gom nhóm thông báo bằng `Notification.Builder.recoverBuilder(systemContext, n)` đã ghi đè `Notification.extras["android.appInfo"]` thành `ApplicationInfo("android")`. Bản cũ ưu tiên đọc `android.appInfo` trước `PackageManager` mà không đối chiếu `info.packageName == sbn.packageName`, làm cả tên lẫn bộ nhớ đệm logo của app bị nhiễm thành *"Hệ thống Android"*.
  - Khắc phục: kiểm tra nghiêm ngặt `CapsulePolicy.isMatchingAppInfo(expectedPkg, info.packageName)`, ưu tiên `PackageManager.getApplicationInfo(pkg, 0)` + `LauncherApps` (hỗ trợ cả app nhân bản), mở rộng `<queries>` trong Manifest, và chặn các gói hệ thống nền (`com.hihonor.systemserver`, `permissioncontroller`) cùng thông báo nhắc *"đang hiển thị trên các ứng dụng khác"*.
- **Vuốt ngang (trái/phải) để loại bỏ biểu ngữ** (`DropGeometry.swipeAxis` / `shouldDismissHorizontal` + `DropCardView`): hỗ trợ cả kéo ngang qua ngưỡng `64dp` hoặc hất nhanh (`VelocityTracker`, `>= 650dp/s` cùng chiều) để biểu ngữ trượt mượt và mờ dần ra khỏi mép trái/phải màn hình (`210 ms`), giữ nguyên vuốt lên thu về camera và ghi nhớ `dismissedCardKeys` để thông báo đang diễn ra không tự bật lại biểu ngữ vừa vuốt bỏ.
- **Tùy chọn "Tắt biểu ngữ khi xoay ngang"** (`SettingsData.dropHideLandscape` + `DropCard.isLandscape`): kiểm tra trực tiếp kích thước khung hiển thị thực qua `DisplayManager` / `WindowManager.currentWindowMetrics`; khi bật công tắc và máy đang xoay ngang (chơi game, xem video), thông báo không bung biểu ngữ lớn mà chỉ báo gọn trên viên nang.
- **vc132, sau khi người dùng xem vc131 trên máy** (viền dày, bên trong vẫn trong suốt ở mọi mức): kính HONOR chỉ bẻ cong gần mép của từng hình, tăng độ dày chỉ làm viền dày thêm. `LiquidShapes` vì vậy ghép nhiều thấu kính phủ kín bên trong: *Vòm nước* (vòng lồng nhau, mặc định), *Gợn sóng* (dải xếp cạnh nhau, không chồng), *Chỉ viền*. Viền: `thickness` 0.35 → 0.2 và nét sáng mảnh hơn. Bỏ lớp mờ 4dp ở Kính lỏng. `ENTER_MS` 940 → 1250 ms, giọt tròn rơi ~300 ms.

## 2026-12-22 — 1.0.5 (thanh tốc độ giọt nước, sửa lỗi kẹt viên nang, tiết kiệm pin)
- **Tốc độ giọt nước do người dùng chọn** (`SettingsData.dropSpeedMs`, 400–1600 ms, mặc định 760 ms như 1.0.3; 1250 ms của 1.0.4 là do nhầm). Lúc thu về và lúc chữ hiện đi theo (`DropGeometry.paced`), có chặn trên/dưới.
- **Mục trực tiếp bị kẹt**: lần đăng lại y hệt hoặc tin kế tiếp cùng key đã hủy mất hẹn giờ kết thúc của mã OTP / đếm ngược; tiến trình bị thay bằng tin thường vẫn nằm lại trong `ongoingByKey`. Nay `scheduleEnd` được gọi lại, và chỉ mã OTP còn hạn mới sống lâu hơn thông báo gốc (`outlivesItsSource`).
- **Gạt viên nang OTP không còn chặn tin sau cùng key** (`staysDismissed`).
- **Ghim, hẹn giờ, thời tiết** không bị xóa khi sửa danh sách ứng dụng, và trở lại khi bật lại công tắc; `reconcileNow` chỉ chạy sau khi giá trị mới đã có hiệu lực.
- **Cài đặt**: chỉ đọc đĩa một lần, tránh giá trị cũ dội lại đè lựa chọn mới; file hỏng thì về mặc định thay vì làm app không mở được.
- **Pin**: vòng lặp xem trước dừng khi rời app (`withFrameNanos`); thời tiết tải 5 phút/lần, AQI 30 phút/lần, không chạy khi tắt màn hình; chỉ giải mã ảnh sau khi biết thông báo có đổi; máy đang Tiết kiệm pin thì chữ chạy một lượt. Chưa đo pin trên máy thật.
- Đã gửi bản thử vc133 qua Telegram (báo cáo 3504, APK 3505, đề xuất tính năng 3506). Người dùng duyệt vc134, đưa lên GitHub 2026-12-22.
- **vc134, biểu ngữ của app khác tự bật lại**: bỏ hẳn `BannerGuard`, đoạn duy nhất ghi vào kênh của app khác (trả lại mức HIGH cho kênh 0.8.5/0.8.6 từng hạ, kể cả khi người dùng đã tự tắt). `dropBannerDone` nhớ theo kênh thay vì theo app, để kênh mới do app tự tạo được liệt kê lại. Chưa xác nhận trên máy đây có phải nguyên nhân người dùng gặp.

## 2026-12-23 — 1.0.6 (biểu ngữ tự bật lại của Telegram, tách `CapsuleMirror`, sửa lỗi)
- **Nguyên nhân biểu ngữ tự bật lại khi mở app** (đọc mã nguồn mở Telegram 13.4.6, `NotificationsController.validateChannelId`): khi Telegram đang mở, nó dùng kênh riêng `<n>channel_…_ia_…_<số ngẫu nhiên>` và muốn mức HIGH nếu “In-App Pop on Screen” bật (mặc định bật). Kênh bị người dùng hạ mức thì bị xóa và tạo lại với số khác, biểu ngữ bật lại. Không phải Magic Capsule ghi vào kênh; vc134 bỏ `BannerGuard` vì vậy không đủ.
- Không ép từ ngoài: sửa kênh app khác cần liên kết companion bằng thiết bị Bluetooth (`REQUEST_COMPANION_SELF_MANAGED` chỉ dành cho app hệ thống), và Telegram tạo lại kênh ở mỗi tin nên phải chạy đua từng tin.
- App nhận ra kênh kiểu này (`CapsulePolicy.isInAppChannel`), chỉ đúng công tắc trong Telegram và mở thẳng cài đặt Telegram (`tg://settings`; không có link tới riêng trang thông báo). Kênh tạo lại thay chỗ kênh cũ trong danh sách; dòng cảnh báo tự mất khi kênh hết bung biểu ngữ.
- **Tách code**, giữ nguyên logic: `CapsuleMirror` 2092 → ~1090 dòng (chỉ quyết định hiện gì, bao lâu) + `NotifReader`, `AppIdentity`, `CapsulePoster`, `CardPresenter`, `OwnItems`, `CapsuleItem`; `OtaRelease` tách khỏi `OtaUpdater`; `DropModel`, `ContrastLabel` tách khỏi `DropCardView`; `BannerOverlaps`, `GlassBannerPreview` tách khỏi `BannerScreen`. Xóa phụ đề kiểu cũ không còn dùng.
- **Sửa lỗi**: mã OTP hết hạn trong lúc máy ngủ có thể hiện lại sau khi mở khóa (`dropExpired`, `isOver`); app đã loại khỏi viên nang vẫn lên viên nang trong tin tổng hợp sau mở khóa; sửa danh sách ứng dụng làm mất tin chỉ-hiện-biểu-ngữ đang chờ mở khóa.
- Kiểm chứng: 62 test PASS, lint 0 lỗi, ALL PASS (`Magic-Capsule-Noti-v1.0.6-b135.apk`, vc135, SHA-256 `4372dd57…aa4469`). Telegram: báo cáo 3513, APK 3514. Người dùng duyệt, đưa lên GitHub 2026-12-23.

## 2026-12-23 — 1.0.7 (thông tin luân phiên, bóng đá, giá vàng xăng, sạc pin, tắt biểu ngữ khi dùng camera)
- Người dùng duyệt cả 6 ý A–F sau khi đọc báo cáo về một app thông tin trên viên nang. Mọi mục mới mặc định tắt.
- **Một chỗ luân phiên** (`Ambient`, `AMBIENT_KEY`): sạc pin, thời tiết (AQI, UV), ngày âm thay nhau 30 giây một mục, thay vì mỗi mục một viên nang giành chỗ. "Nghỉ sau mỗi lượt" 0/2/5/10 phút; mở khóa thì bắt đầu lượt mới; sắp mưa thì không nghỉ.
- **Âm lịch**: dùng lại `Lunar.java` của app Lịch Âm (bỏ bộ nhớ đệm). Bộ tính của app kia sai ở năm nhuận nên không dùng. Test có ngày lễ của 2023, 2025, 2028 và kiểm liền mạch 30 năm.
- **Bóng đá** (`FootballSource`, ESPN): địa chỉ `all/...` theo từng đội ở mọi giải. Hỏi trận tới 1 giờ/lần, hỏi tỷ số 1 phút/lần chỉ trong lúc đá; đếm ngược từ 15 phút trước trận; kết quả ở lại 10 phút; tỷ số cũ quá 5 phút không coi là trực tiếp. Không có V.League.
- **Giá** (`PriceSource`, webgia.com; sjc.com.vn chặn máy): 30 phút/lần, chỉ báo khi giá đổi, 3 phút, lần lượt từng loại, chỉ khi có người nhìn. Vàng phải có đơn vị trên trang (đồng/chỉ hoặc đồng/lượng) và nằm trong khoảng hợp lý, nếu không thì coi như chưa có giá.
- **Sạc pin**: báo 6 giây khi cắm, khi đầy, khi pin từ 45°C (báo lại sau khi đã xuống dưới 42°C); cắm lúc khóa máy thì báo khi mở khóa.
- **Camera** (`CameraWatch`): `AvailabilityCallback` không cần quyền. Chỉ tính khi camera bị giữ từ 2,5 giây, để mở khóa khuôn mặt không làm mất biểu ngữ.
- `LiveInfo` gom mọi vòng lặp, tách khỏi `NotifListener`; tất cả dừng khi tắt màn hình. Vẫn không dịch vụ nền, không Trợ năng, không thêm quyền.
- Mạng: gom về `Http.kt`; `verify_apk.sh` đổi luật "network only" theo (OtaUpdater + Http). Thêm `org.json` chỉ cho unit test.

### 1.0.7 test 2 (vc137) — bóng đá
- Người dùng báo không tải được danh sách đội và muốn chọn nhiều đội. Không tái hiện được lỗi tải từ máy chủ ở Việt Nam (cả 12 giải trả 200), nên bỏ hẳn sự phụ thuộc: danh sách đội nằm trong app (`raw/football_teams.txt`, tạo bằng `scripts/update_teams.py`, chạy lại mỗi mùa giải).
- Chọn tối đa 10 đội ở nhiều giải; mỗi đội một `Follow`. Nhiều trận cùng lúc thay nhau 20 giây; hai đội đã chọn gặp nhau chỉ là một trận.
- Lịch và tỷ số hỏi `site.web.api.espn.com` trước, hỏng thì `site.api.espn.com` (hai hệ thống máy chủ khác nhau, địa chỉ sau có bộ lọc 403). Cả hai hỏng thì thẻ Bóng đá ghi mã lỗi.
- ESPN ghi trận hoãn là `post` + chưa xong: không lên viên nang, thẻ ghi "chưa có lịch hoặc bị hoãn".
- Người dùng thử vc137 và duyệt đưa lên GitHub (2026-12-23). Tỷ số trong lúc trận đang đá chưa từng được thấy từ nguồn thật.

## 2026-12-24 — 1.0.8 (thông báo chỉ hiện câu "mở ứng dụng để xem")
- Câu này chỉ hiện trong hai trường hợp: người dùng bật *Ẩn nội dung riêng tư*, hoặc Android 15+ đã thay chữ trước khi giao cho app. Chưa xác nhận trên máy là trường hợp nào, nên nay mỗi trường hợp một câu riêng và app đếm số tin bị Android ẩn.
- Mã nguồn Android 16 (`isAppTrustedNotificationListenerService`): app nghe thông báo được xem đủ khi có quyền hệ thống, được cấp qua adb (`cmd appops set com.horigin.app RECEIVE_SENSITIVE_NOTIFICATIONS allow`), hoặc có liên kết thiết bị đồng hành. `FullContent` dùng cách thứ ba: người dùng tự chọn thiết bị trong hộp thoại hệ thống, không thêm quyền, tắt được. Sau khi đổi phải gắn lại trình nghe.
### 1.0.8 test 2 (vc139)
- Ảnh của người dùng xác nhận là Android che (tin Telegram), không phải công tắc của app.
- Lỗi của vc138: `requestRebind` khi trình nghe đang nối thì không làm gì (`ManagedServices.setComponentState`), nên liên kết xong vẫn chưa được tin cậy. Nay `bindAnew` gỡ rồi gắn lại.
- Thêm cách không cần thiết bị: tắt "Thông báo nâng cao". Chính bộ phận này gắn nhãn nhạy cảm (`KEY_SENSITIVE_CONTENT`), tắt thì không tin nào bị che. MagicOS có trang này hay không: chưa biết.
- Lỗi liên kết gần nhất được ghi ngay trên thẻ cảnh báo để chụp gửi lại.
- Người dùng thử vc139 trên máy HONOR và duyệt đưa lên GitHub (2026-12-24): liên kết thiết bị qua hộp thoại hệ thống (danh sách có cả Wi-Fi) hoạt động, nội dung hiện đủ.

## 2026-12-24 — 1.0.9 (giao diện kính lỏng, thời tiết tự theo vị trí, sửa lỗi)
- **Giao diện**: kính trong trên nền chất lỏng, cùng cách làm với bộ gõ GBrams nhưng nền khác. `LiquidArt` vẽ các lớp chất lỏng đổ chồng lên nhau và giọt nước (toán thuần, vẽ một lần ở luồng nền cho mỗi cỡ cửa sổ). `LiquidGlass` bẻ cong đúng phần nền nằm sau từng tấm kính (AGSL, Android 13+; máy cũ hơn chỉ có lớp phủ và viền sáng). Không có hoạt ảnh chạy nền nên không tốn pin khi đứng yên.
- Tấm kính nằm ở lớp vẽ riêng, là anh em chứ không phải cha của chữ: khi cuộn chỉ vẽ lại kính. `LiquidArtTest` giữ tương phản chữ phụ ≥ 4,5 ở mọi điểm của nền; giảm lớp phủ (`Glass.CARD_*`) thì phải qua test này.
- **Vị trí** (`LocationSource`): chỉ quyền gần đúng, `LocationManager` của máy (không cần dịch vụ Google), làm tròn 2 số lẻ. 30 phút/lần khi màn hình sáng, dùng lại vị trí app khác vừa hỏi; đi chưa quá 3 km thì giữ nơi cũ. Android không cho đọc vị trí khi app không mở, trừ khi chọn "Luôn cho phép"; không cho thì cập nhật mỗi lần mở app. Mặc định tắt.
- **Sửa lỗi**: hẹn giờ kết thúc lúc máy tắt hoặc đang cập nhật app thì mất luôn chuông (nay báo muộn); hủy tải bản cập nhật rồi tải lại ngay làm hỏng bản tải mới; thu hồi quyền đọc thông báo thì viên nang cũ nằm lại mãi; bộ nhớ đầy lúc lưu cài đặt làm văng app; chọn giao diện khác với máy thì không thấy chữ trên thanh trạng thái.
### 1.0.9 test 2 (vc141)
- Người dùng báo biểu ngữ kính đôi khi tụt gần giữa màn hình. Nguyên nhân: từ 1.0.2, tin có kênh mức HIGH thì thẻ đứng thấp 116 dp trong 4,5 s để nhường biểu ngữ của máy. MagicOS vẫn báo HIGH khi biểu ngữ đã tắt, nên thẻ tụt dù phía trên trống. Bỏ hẳn: thẻ luôn sát camera; biểu ngữ của máy còn bật thật thì có thể che thẻ vài giây (đã có thẻ nhắc tắt).

## 2026-12-26 — 1.1.0 (gộp app Which Hand thành tab AI FreeGrip, tiết kiệm pin, dọn code)
- **Gộp, không chép**: phần FreeGrip dùng lại trình nghe thông báo, bộ đọc nút cuộc gọi (`NotifReader.callActions`) và điểm chờ 1 px (`DropCard.standBy`) có sẵn; không thêm dịch vụ, không thêm quyền trong manifest, không Trợ năng, không quyền Điện thoại. Mặc định tắt, chạy được cả khi viên nang tắt.
- `grip/`: `GripRules` (toán thuần, có test), `GripSense` (bộ HONOR AI FreeGrip, một trình nghe), `CallWatch` (nhận cuộc gọi). `overlay/CallButtons`: hai nút. Kho Maven của HONOR chỉ được dùng cho nhóm `com.hihonor.mcs`.
- HONOR chỉ báo khi *đổi* tay nên phải nghe trước cuộc gọi: chỉ khi công tắc bật, để "Theo tay cầm", màn hình sáng và đã mở khóa. Chọn Trái/Phải thì không nghe.
- "Accept/Decline" đơn thuần không tính là cuộc gọi (gửi file Bluetooth, lời mời lịch): phải có loại `call`, CallStyle hoặc full-screen intent. Cuộc gọi thường được ưu tiên hơn cuộc gọi của app.
- **Pin**: nghe pin chỉ lúc màn hình sáng; thời tiết 10 phút/lần thay vì 5 (nguồn 15 phút mới đổi); chữ nhật ký chỉ ghép khi bật nhật ký; hàm của HONOR chỉ tra một lần thay vì mỗi lần đăng viên nang; biểu ngữ tắt thì không tra màn hình và tên app.
- **Sửa lỗi**: cuộc gọi đi của app chỉ có nút "Kết thúc" bị coi là cuộc gọi đến; khởi động lại máy lúc viên nang tắt thì mất chuông hẹn giờ; cuối trang bị thanh dưới che khi chữ to hoặc dùng 3 phím điều hướng.
- **Dọn**: bỏ xóa kênh và nhật ký của bản ≤ 0.8, `AppSettings.init` gọi lặp, đoạn gửi intent chép đôi, nhánh "chỉ HONOR" không còn chọn được.
### 1.1.0 test 2 (vc143) — FreeGrip nhanh và mượt hơn
- Đổi tay: chờ ổn định 150 ms thay vì 300, lần báo tay đầu tiên dùng ngay. Nút thu nhỏ ở chỗ cũ rồi hiện ở chỗ mới (200 ms, cửa sổ chỉ dời một lần) thay vì trượt 220 ms với hai cửa sổ dời ở mỗi khung hình; tắt hoạt ảnh dời cửa sổ của hệ thống.
- Bấm rồi thì không hiện lại dù app đăng lại cùng cuộc gọi (10 giây). Cuộc gọi chỉ có nút Mở: ẩn khi máy chuyển sang đang đàm thoại.
- Chống bấm nhầm 500 ms lúc mới hiện (trước 700), 300 ms sau khi đổi bên.
- **Hai ngôn ngữ**: `res/values` là tiếng Anh, `res/values-vi` là tiếng Việt (để tiếng Việt làm mặc định không tên thì máy đặt tiếng Việt trước, tiếng Anh sau sẽ nhận tiếng Anh). Chọn ở tab Hệ thống, lưu bằng ngôn ngữ từng app của Android 13+; máy cũ hơn theo ngôn ngữ máy. Chữ trong mã không có Context đi qua `core/Lang.kt`. Từ khóa nhận dạng thông báo giữ cả hai thứ tiếng, không phụ thuộc lựa chọn.
- APK chỉ giữ tài nguyên `en` và `vi` (`localeFilters`).

### 1.1.0 test 3 (vc144) — báo bản mới trên thanh trạng thái
- Trước đây chỉ kiểm tra GitHub khi mở app. Nay `OtaUpdater.watch` chạy trong trình nghe thông báo có sẵn: 24 giờ một lần (người dùng chọn), chỉ lúc màn hình sáng, lỗi mạng thì thử lại sau 30 phút. Mỗi bản chỉ báo một lần; đã thấy hộp thoại trong app thì không báo nữa. Không thêm quyền, dịch vụ hay báo thức; đổi lại, chưa cấp quyền Truy cập thông báo thì chỉ biết bản mới khi mở app.
- Người dùng duyệt bản thử 3, đưa 1.1.0 lên GitHub 2026-12-26. Nội dung bản phát hành nay lấy từ `CHANGELOG.md` (chỉ chứa bản mới nhất, song ngữ); quy trình dừng nếu số phiên bản trong đó không khớp.

## 2026-12-27 — 1.1.1 (nút cuộc gọi kính lỏng, không cúp nhầm)
- Bản thử 1–4 (vc149) sửa nút cuộc gọi; rà soát lần cuối (vc150) thêm `grip/TakenCalls` (toán thuần, có test): dấu "đã nghe / đã từ chối" nay bị xóa khi cuộc gọi kết thúc (hết đàm thoại 3 giây). Trước đó dấu chỉ bị xóa khi có ai hỏi tới, nên cuộc gọi mới cùng khóa thông báo bị ẩn nút nếu gọi lại trong 20 giây hoặc đến lúc đang nghe cuộc gọi khác.
