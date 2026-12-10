# Phân hạng hiệu năng thiết bị: Google làm thế nào, thư viện có sẵn, cách làm

Ngày tìm hiểu: 2026-12-10. Ghi chú để chọn thiết kế cho `deviceperf-core`. Chưa triển khai gì.

## 1. Google phân hạng thiết bị thế nào

Google **không có một API "low/mid/high" chung**. Có bốn cơ chế, mỗi cái trả lời một câu hỏi khác:

| Cơ chế | Trả lời câu hỏi | Đọc ở đâu | Ghi chú |
|---|---|---|---|
| **Media Performance Class (MPC)** | "Máy này có phải cao cấp không?" | `Build.VERSION.MEDIA_PERFORMANCE_CLASS` (API 31+); Jetpack `androidx.core:core-performance` + `core-performance-play-services` (1.0.0) bổ sung cho Android 11+ bằng dữ liệu Play services | Các mức 30, 31, 33, 34, 35 (không có 32); `0` = không xác định. Mỗi mức là một bộ yêu cầu trong CDD §2.2.7, ví dụ MPC 35: ≥ 8 GB RAM (≥ 6.64 GB theo `totalMem`), màn ≥ 1080p, ≥ 400 dpi. Chỉ gắn cho máy flagship mỗi năm, nên **phần lớn máy trả về 0**. |
| **Low-RAM / Android Go** | "Máy này có phải rất yếu không?" | `ActivityManager.isLowRamDevice()` ← `ro.config.low_ram` | Do OEM đặt. Hồi xưa là lớp 512 MB, với Android Go là ≤ 1 GB. Bộ kill bộ nhớ (lmkd) cũng đọc cờ này. |
| **Play device targeting** (beta) | "Gói asset nào giao cho nhóm máy nào?" | Cấu hình XML lúc build + Play Console; **không có API runtime** | Nhóm do dev tự định nghĩa theo RAM (min/max bytes), model (`brand`/`device`), SoC (API 31+), system features. **Không có tier mặc định**. Ví dụ trong docs là `high_ram` = ≥ 8 GB. |
| **ADPF Thermal** | "Ngay lúc này máy có đang nóng/bóp xung không?" | `PowerManager.getThermalHeadroom()` / `currentThermalStatus` | Trạng thái động, không phải tier. Không gọi dày quá (docs ghi 1 s hoặc 10 s, hai bản docs khác nhau). Trả NaN khi máy không hỗ trợ. |

Nguồn MPC qua Play services là `com.google.android.gms:play-services-deviceperformance` (16.0.0, 16.1.0): `DevicePerformance.getClient(context).mediaPerformanceClass(): Task<Int>`, trả về `0` nếu máy không đạt mức nào. API này **chỉ có MPC**, không có điểm số, RAM hay tier. Jetpack `core-performance-play-services:1.0.0` phụ thuộc chính artifact này (16.0.0) cộng với `datastore-preferences` để cache kết quả. Dùng thẳng client GMS thì bỏ được DataStore, nhưng mất phần fallback về `Build.VERSION.MEDIA_PERFORMANCE_CLASS` và phải tự cache. Không chạy được trên máy không có Google Play services (Huawei, máy bán ở Trung Quốc).

Cách Google dùng trong thực tế (Google Maps, 01/2025): giao diện mới làm tăng độ trễ trên máy yếu. Maps tách số liệu theo mức MPC: máy không có MPC bị chậm nhiều nhất. Vì vậy Maps **chỉ bật tính năng cho máy có MPC > 0**, các máy còn lại giữ giao diện cũ. Kết luận: MPC là tín hiệu "High" rất chắc, nhưng không phân biệt được Low với Mid.

Chromium (Chrome Android) coi máy là "low-end" theo **RAM vật lý**: ngưỡng xưa 512 MB, sau chuyển thành feature param (khoảng 1 GB). Máy 3.2–6 GB vào chế độ "partial low-end". Đây cũng chính là logic của Google, chỉ dựa trên RAM.

## 2. Thư viện / mã có sẵn

| Tên | Nền tảng | Cách làm | Tình trạng |
|---|---|---|---|
| Jetpack Core Performance | Android | Chỉ trả về MPC | Còn bảo trì; chỉ phân biệt được "cao cấp hay không" |
| Facebook `device-year-class` | Android | Quy ra "năm máy đó là flagship". Cách năm 2016 chủ yếu theo `totalMem`: ≤ 768 MB → 2010 … ≤ 2 GB → 2013, ≤ 3 GB → 2014, ≤ 5 GB → 2015, còn lại 2016 | Đã archive, bản cuối 2.1.0 (2018), ngưỡng đã lỗi thời |
| Telegram `SharedConfig.measureDevicePerformanceClass()` | Android (mã nguồn mở, GPL) | LOW / AVERAGE / HIGH theo số core, `memoryClass` (heap/app), tần số max trung bình các core, RAM < 2 GB → LOW, danh sách SoC yếu theo `Build.SOC_MODEL` (Exynos 850/7870/7880, MSM8917/8937/8953, SDM439…). AVERAGE nếu < 8 core, `memoryClass` ≤ 160 hoặc tần số ≤ 2055 MHz | Đang dùng thật ở quy mô lớn; là heuristic tham khảo tốt nhất. GPL nên chỉ học ý tưởng, không chép mã |
| Unity Adaptive Performance | Game (Unity) | Điều chỉnh chất lượng động theo nhiệt / độ nghẽn (ADPF) | Không phải phân hạng tĩnh; Samsung GameSDK bị bỏ từ Android 16 |
| DeviceKit, `ptrkstr/devices` | iOS (Swift) | Ánh xạ mã model (`iPhone14,2`) → tên/enum | Chỉ cho biết tên máy, **không có tier**; phải cập nhật mỗi năm |
| **KMP Android + iOS** | — | — | **Không tìm thấy thư viện nào**: đây là khoảng trống mà lib này lấp |

## 3. Phân hạng thế nào (đề xuất cho `deviceperf-core`)

Ba tầng, viết thành một hàm thuần `classify(signals): DeviceTier` trong `commonMain` để unit test được:

1. **Tín hiệu chắc chắn (ghi đè)**
   - Android: `isLowRamDevice()` → **Low**. MPC > 0 (từ `MEDIA_PERFORMANCE_CLASS` hoặc Play services) → **High**, giống cách Maps làm.
2. **Heuristic** (phần lớn máy rơi vào đây)
   - **RAM tổng** là tín hiệu chính (Google, Chromium, Facebook đều dựa vào nó). Ngưỡng gợi ý cho máy năm 2026: < 3 GB → Low (Telegram dùng < 2 GB), 3–6 GB → Mid, ≥ 8 GB → ứng viên High.
   - **CPU**: số core + tần số max của **core mạnh nhất** (`/sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq`). Đọc được hầu hết máy; dùng để kéo một máy RAM cao nhưng chip yếu xuống Mid.
   - **SoC** (`Build.SOC_MODEL`, API 31+): danh sách chip yếu đã biết → Low.
   - iOS: `ProcessInfo.physicalMemory` + `processorCount`. RAM iPhone gần như gắn với đời chip (ước lượng: iPhone 11–13 4 GB, iPhone 13 Pro–15 6 GB, 15 Pro/16 trở lên 8 GB; Apple Intelligence cũng yêu cầu 8 GB). Có thể thêm bảng `hw.machine` → đời chip, nhưng phải cập nhật hằng năm.
3. **Trạng thái động** (API riêng, không trộn vào tier): thermal status/headroom, Battery Saver / Low Power Mode. Tier là hằng số theo máy; app tự quyết có hạ chất lượng tạm thời hay không.

Benchmark ngắn (micro-benchmark): không làm ở bản đầu. Tốn thời gian khởi động, nhiễu, bị nhiệt ảnh hưởng; các tín hiệu tĩnh ở trên đã đủ cho 3 mức.

Cache: tín hiệu tĩnh đọc dưới vài ms, nên chỉ cần ghi nhớ trong process (lazy). Lưu xuống đĩa chỉ cần khi có benchmark, khoá theo `Build.FINGERPRINT` / phiên bản OS.

Hiệu chỉnh: cho app ghi đè ngưỡng (hoặc lấy từ remote config) và public `DeviceSignals` để gửi telemetry. Sau đó đối chiếu với số liệu jank/startup thật để chỉnh ngưỡng, giống cách Maps tách số liệu theo MPC.

## Nguồn

- Performance class: https://developer.android.com/topic/performance/performance-class
- Blog giới thiệu Jetpack Core Performance (2022): https://android-developers.googleblog.com/2022/03/using-performance-class-to-optimize.html
- Google Maps dùng MPC (2025): https://android-developers.googleblog.com/2025/01/performance-class-helps-google-maps-deliver-premium-experiences.html
- Android 16 CDD §2.2.7: https://source.android.com/docs/compatibility/16/android-16-cdd
- Play device targeting: https://developer.android.com/google/play/device-targeting
- `ActivityManagerCompat.isLowRamDevice`: https://developer.android.com/reference/kotlin/androidx/core/app/ActivityManagerCompat
- AOSP low-RAM: https://android.googlesource.com/platform/docs/source.android.com/+/android-5.1.1_r36/src/devices/low-ram.jd
- ADPF Thermal API: https://developer.android.com/games/optimize/adpf/thermal
- Chromium `sys_info.cc`: https://chromium.googlesource.com/chromium/src.git/+/main/base/system/sys_info.cc
- Facebook Year Class: https://engineering.fb.com/2014/11/06/android/year-class-a-classification-system-for-android/ và mã nguồn `facebookarchive/device-year-class` (`YearClass.java`)
- Telegram `SharedConfig.java`: https://github.com/DrKLO/Telegram/blob/master/TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java
- Unity Adaptive Performance / Samsung: https://developer.samsung.com/galaxy-gamedev/ap-userguide/faq.html
- DeviceKit: https://github.com/devicekit/DeviceKit
