# Kiến trúc `kmp-device-performance` (bản thiết kế v1)

Ngày: 2026-12-10. Trạng thái: **đã làm; §5, §6 và §8 được thay bằng [v2](2026-12-24-v2-capability.md)**. Dựa trên [docs/research/device-tiering.md](../research/device-tiering.md).
Hướng: dùng chung cho mọi loại app (theo yêu cầu "thiết kế theo hướng dùng chung").

## 1. Mục đích và định nghĩa "đúng"

App gọi một lần là biết máy thuộc `Low` / `Mid` / `High`, rồi tự quyết định co giãn công việc theo đó
(kích thước ảnh, animation, preload, ngân sách cache).

Low/Mid/High **không có đáp án gốc để so**, nên "chính xác 100%" không đo được và không hứa được.
Thay vào đó, lib cam kết bốn điều đo được:

| Cam kết | Thiết kế bảo đảm bằng |
|---|---|
| **Máy nào cũng có tier**: không crash, không treo, kể cả máy không có Google Play services | Mỗi tín hiệu đọc trong `runCatching`, thiếu thì `null`; luật xử lý được `null`; không có I/O mạng |
| **Ổn định**: cùng máy, cùng bản OS → cùng tier; trong một process tier không đổi | Luật là hàm thuần; ghi nhớ kết quả đầu tiên trong process |
| **Sửa được ngay** khi một dòng máy bị xếp sai, không cần ra bản lib mới | App ghi đè theo model/SoC và chỉnh ngưỡng, lấy từ remote config của app |
| **Đo được** đúng hay sai | Trả kèm tín hiệu thô + lý do quyết định để app gửi telemetry; có bảng máy mẫu trong test |

## 2. Mục tiêu / không làm / phản mục tiêu

- **Mục tiêu**: Android (minSdk 24) + iOS, điện thoại và tablet; API đọc đồng bộ dùng được ngay trong `Application.onCreate`;
  core không phụ thuộc GMS; luật test được trên cả hai nền tảng.
- **Không làm ở v1**: micro-benchmark, đọc thông tin GPU (cần GL context), tự gọi mạng/remote config,
  Wear OS / TV / desktop, điều chỉnh chất lượng game theo khung hình.
- **Phản mục tiêu** (chạy được vẫn tính là hỏng): làm chậm startup (> vài ms trên luồng chính);
  tier nhảy qua lại trong một phiên; kéo theo GMS hoặc DataStore cho app không cần; ném exception ra ngoài.

## 3. Các cách đã cân nhắc

| Cách | Ưu | Nhược | Chọn? |
|---|---|---|---|
| **A. Luật trên tín hiệu tĩnh** (RAM, CPU, SoC, MPC, low-RAM) + ngưỡng cấu hình được + ghi đè | Nhanh (< 5 ms), đoán trước được, chạy offline, test được | Cần hiệu chỉnh ngưỡng theo số liệu thật | **Có** |
| B. Micro-benchmark lúc chạy | Đo trực tiếp | Tốn 100 ms–vài s, nhiễu, phụ thuộc nhiệt độ/pin, phải cache | Không (để sau, có thể cắm vào như một nguồn tín hiệu) |
| C. Bảng tra model máy (cơ sở dữ liệu) | Chính xác cho máy đã biết | Hàng nghìn model Android, phải cập nhật liên tục, máy mới luôn thiếu | Không làm bảng chính; chỉ giữ cơ chế **ghi đè** theo model cho các ngoại lệ |

## 4. Module

```
deviceperf-core                 KMP (android + iosArm64 + iosSimulatorArm64), không Compose, không GMS
  commonMain   API công khai, DeviceSignals, TierPolicy (hàm thuần), ghi nhớ kết quả
  androidMain  AndroidSignalReader, DevicePerformance.create(context, …)
  iosMain      IosSignalReader, DevicePerformance.create(…)
deviceperf-play-services        Android-only, tuỳ chọn
  PlayServicesMpcSource: lấy MPC qua com.google.android.gms:play-services-deviceperformance
sample/                         (đã có) hiển thị tier + toàn bộ tín hiệu + lý do
```

`deviceperf-play-services` gọi thẳng client GMS (`DevicePerformance.getClient(context).mediaPerformanceClass()`)
chứ không qua Jetpack `core-performance-play-services`, để không kéo theo DataStore. Lib tự cache kết quả (xem §7).

## 5. API công khai (phác thảo)

```kotlin
public enum class DeviceTier { Low, Mid, High }            // đã có; khai báo thấp → cao để so sánh

public interface DeviceClassifier {                        // đã có, mở rộng thêm
    public suspend fun classify(): DeviceTier               // = profile().tier
    public suspend fun profile(): DeviceProfile             // chờ nguồn bất đồng bộ (MPC từ GMS) tối đa `asyncTimeout`
    public fun profileNow(): DeviceProfile                  // đồng bộ: chỉ tín hiệu tĩnh + MPC đã cache từ lần trước
}

public class DeviceProfile(public val tier: DeviceTier, public val signals: DeviceSignals, public val reason: TierReason)

public class DeviceSignals(                                 // class thường, không data class: thêm field không vỡ binary
    public val platform: Platform,                          // Android | Ios
    public val totalRamBytes: Long?,                        // Android MemoryInfo.totalMem, iOS ProcessInfo.physicalMemory
    public val cpuCores: Int?,
    public val maxCpuFreqKhz: Long?,                        // core nhanh nhất; iOS = null
    public val isLowRamDevice: Boolean?,                    // Android
    public val mediaPerformanceClass: Int?,                 // Android; 0 = không đạt mức nào, null = không biết
    public val socModel: String?,                           // Android 31+ Build.SOC_MODEL
    public val deviceModel: String,                         // Build.MODEL / hw.machine ("iPhone14,2")
    public val manufacturer: String,
    public val osVersion: String,
)

public sealed interface TierReason {                        // để log và debug: vì sao ra tier này
    public data class Override(val key: String) : TierReason
    public data object LowRamFlag : TierReason
    public data class MediaPerformanceClass(val level: Int) : TierReason
    public data class Heuristic(val ramClassGb: Int, val limitedBy: String?) : TierReason
}

public class TierConfig(                                    // mọi con số đều chỉnh được
    public val android: AndroidThresholds = AndroidThresholds(),
    public val ios: IosThresholds = IosThresholds(),
    public val overrides: Map<String, DeviceTier> = emptyMap(),  // khoá: deviceModel | "soc:<SOC_MODEL>"
    public val asyncTimeout: Duration = 2.seconds,
)

public fun interface MediaPerformanceClassSource { public suspend fun mediaPerformanceClass(): Int? }

// Tạo instance (mỗi app một instance, giữ ở Application/DI):
// androidMain: DevicePerformance.create(context, config = TierConfig(), mpcSource = null)
// iosMain:     DevicePerformance.create(config = TierConfig())
```

App muốn thay toàn bộ luật thì truyền `TierPolicy` riêng (`fun interface`, nhận `DeviceSignals` + `TierConfig`, trả `DeviceTier` + `TierReason`).

## 6. Luật phân hạng (`TierPolicy` mặc định, hàm thuần trong commonMain)

Chạy theo thứ tự, gặp quy tắc đầu tiên khớp thì dừng:

1. **Ghi đè** của app: `overrides[deviceModel]`, rồi `overrides["soc:$socModel"]`.
2. **Tín hiệu chắc chắn** (Android):
   - `isLowRamDevice == true` → `Low`.
   - `mediaPerformanceClass > 0` → `High`. Google chỉ gắn MPC cho máy đạt chuẩn cao cấp; CDD yêu cầu ≥ 8 GB RAM cho MPC 35.
3. **Heuristic**:
   - **Quy RAM về dung lượng danh nghĩa**: RAM hệ điều hành báo luôn thấp hơn số in trên hộp (máy 8 GB báo khoảng 7.4 GB).
     Vì vậy làm tròn **lên** về cỡ chuẩn gần nhất {1, 2, 3, 4, 6, 8, 10, 12, 16, 24} GB. Máy không thể báo nhiều hơn RAM thật, nên làm tròn lên là an toàn, gọi là `ramClassGb`.
   - Android (giá trị mặc định ban đầu, sẽ hiệu chỉnh):
     - `Low` nếu `ramClassGb ≤ 4`, hoặc `cpuCores ≤ 4`, hoặc core nhanh nhất `< 2.0 GHz`, hoặc `socModel` nằm trong danh sách chip yếu.
     - `High` nếu `ramClassGb ≥ 8` **và** core nhanh nhất `≥ 2.84 GHz` (`cpuinfo_max_freq ≥ 2 840 000` kHz).
       Không lấy mốc 2.8 GHz: Snapdragon 685 (máy rẻ, core A73 cũ, báo khoảng 2 803 200 kHz) sẽ lọt vào High.
       Snapdragon 865/888 báo 2 841 600 kHz, Tensor G3 báo 2 910 000 kHz.
     - Còn lại là `Mid`.
     - Không đọc được tần số CPU thì bỏ qua điều kiện CPU, chỉ dùng RAM, nhưng **không lên quá `Mid`**.
   - iOS (RAM iPhone gần như đi theo đời chip; con số dưới đây là ước lượng, cần kiểm lại trong bảng máy mẫu):
     - `Low` nếu `ramClassGb ≤ 3` (iPhone X/XR và cũ hơn).
     - `Mid` nếu bằng 4 (iPhone 11–13, SE 3).
     - `High` nếu `≥ 6` (iPhone 13 Pro, 14 trở lên).
   - Lấy tần số **core nhanh nhất**, không lấy trung bình như Telegram. Lấy trung bình sẽ phạt oan chip big.LITTLE nhiều core nhỏ.
4. Mọi tín hiệu đều `null` (gần như không xảy ra, vì RAM luôn đọc được) → `Mid` với `TierReason.Heuristic(…, limitedBy = "no-signals")`.

## 7. Luồng chạy, cache, luồng (thread)

```
lần gọi đầu tiên ──► profileNow()  (đồng bộ, ~vài ms: đọc RAM + /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq + Build.*)
               │  dùng MPC = Build.VERSION.MEDIA_PERFORMANCE_CLASS, hoặc MPC từ GMS đã lưu lần trước
               ▼
            ghi nhớ trong process ──► mọi lần gọi sau trả cùng một DeviceProfile
            mpcSource (nếu có) chạy nền 1 lần ──► lưu SharedPreferences, khoá theo Build.FINGERPRINT
                                                    (dùng cho lần mở app sau; KHÔNG đổi tier của phiên đang chạy)
profile() = nếu chưa có profile: chờ mpcSource tối đa asyncTimeout rồi tính; nếu đã có: trả cái đã ghi nhớ
```

- Quy tắc ổn định: tier đầu tiên trả ra trong process là cố định. Kết quả GMS về muộn chỉ có hiệu lực từ lần mở app sau.
- Đọc file `/sys` trên luồng chính có thể làm StrictMode cảnh báo đọc đĩa. Tài liệu sẽ khuyên gọi `profile()` từ coroutine;
  `profileNow()` vẫn an toàn vì chỉ tốn vài ms.
- iOS không có I/O ngoài vài lệnh `sysctl`/`ProcessInfo`, không cần cache xuống đĩa.

## 8. Trạng thái động (tách riêng, làm sau v1)

Tier là hằng số theo máy. Nhiệt độ và tiết kiệm pin là trạng thái tạm thời, nên đặt ở một API riêng để app tự quyết có hạ chất lượng tạm thời hay không:

```kotlin
public interface DeviceConditions { public val state: StateFlow<ConditionsState> }   // thermal: None..Critical, powerSave: Boolean
```

- Android: `PowerManager.currentThermalStatus` + listener (API 29+), `getThermalHeadroom` (API 30+), `isPowerSaveMode`.
- iOS: `ProcessInfo.thermalState`, `isLowPowerModeEnabled` + notification tương ứng.

## 9. Kiểm thử và hiệu chỉnh (cách tiến dần tới "đúng")

- **Bảng máy mẫu** (`commonTest`): khoảng 40–60 máy thật, lấy RAM/SoC/tần số từ thông số công khai, kèm tier kỳ vọng.
  Gồm máy rẻ, tầm trung, flagship qua các năm 2018–2026, các hãng Samsung/Xiaomi/Oppo/Vivo/Pixel, và iPhone từ 8 đến đời mới nhất.
  Đổi ngưỡng mà làm lệch bảng thì test đỏ, nên mỗi lần chỉnh ngưỡng là một quyết định có ghi lại.
- Test riêng cho từng nhánh: thiếu tín hiệu, `null`, ghi đè, MPC, low-RAM, làm tròn RAM ở biên (3.6 GB → 4, 7.4 GB → 8).
- Test reader Android bằng host test với nguồn giả (đọc `/sys` qua một interface để thay được).
- **Hiệu chỉnh ngoài thực tế**: app log `DeviceProfile` (tín hiệu + lý do) cùng chỉ số jank/startup, rồi tách số liệu theo tier
  (như Google Maps tách theo MPC). Dòng máy nào bị lệch thì sửa ngay bằng `overrides` qua remote config, sau đó đưa vào ngưỡng mặc định ở bản lib sau.

## 10. Để lại cho người triển khai

- Danh sách SoC yếu ban đầu: tự tổng hợp từ thông số công khai (Telegram là GPL nên chỉ tham khảo ý tưởng, không chép).
- Đọc `hw.machine` trên iOS qua `sysctlbyname` trong Kotlin/Native (cinterop `platform.posix`).
- Tên module/artifact chính xác của `deviceperf-play-services` và cách publish (cùng tag version với core).
- Sample app: hiển thị toàn bộ `DeviceSignals` và `TierReason`, thay cho classifier giả.
