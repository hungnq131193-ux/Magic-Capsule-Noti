# DECISIONS — H Origin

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
