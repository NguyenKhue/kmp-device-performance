# Thiết kế v2: đo năng lực máy thay vì đoán

Thay §5, §6 và §8 của [bản v1](2026-12-10-architecture.md). Engine (memo, cache MPC, luồng) giữ nguyên.

## 1. Vì sao phải đổi

Đối chiếu với điểm Geekbench 6 (GB6) thật của các SoC Android:

| Cách ước lượng điểm đơn nhân | Sai số trung bình | Cặp chip lệch >25% bị xếp sai |
|---|---|---|
| v1: xung nhịp tối đa (đã căn theo luỹ thừa tốt nhất) | 27% | 13,0% |
| v2: loại nhân × xung nhịp (bỏ từng SoC ra để kiểm chéo) | 4,7% | 0,3% |

(27% và 4,7%: 169 / 157 SoC có số đo Notebookcheck; 13,0% và 0,3%: 254 SoC, tính trên chính tập đã khớp. Kiểm
chéo trên cùng 157 SoC thì là 8,7% và 0,25%.) Sai khác giữa hai nguồn
benchmark cho cùng một SoC là 6,2%, nên 4,7% đã ở mức nhiễu của phép đo.

Lỗi khác của v1:
- Android 17 thêm media performance class 1, 10, 20 (CDD 17 §2.2.7). Mức 1 chỉ cần 1,37 GiB RAM, nên luật
  "MPC > 0 → High" là sai.
- iOS chỉ nhìn RAM, bỏ qua chip.
- Không trả lời được "chạy AI local được không", "đủ cho tính năng X không", "lúc này máy có đang nóng không".

## 2. Mô hình CPU

Mỗi cụm nhân có loại nhân (`CPU implementer` + `CPU part` trong `/proc/cpuinfo`) và xung tối đa (cpufreq).

    đơn nhân = max(điểmMỗiGHz × GHz)
    đa nhân  = 0,506 × (Σ số nhân × điểmMỗiGHz × GHz)^1,024     (sai số 8,3% khi kiểm chéo 10 phần)

Cùng thang GB6 cho cả iOS, nơi chip tra từ định danh máy (`iPhone17,1` → A18 Pro).
Nhân Oryon của Qualcomm dùng chung mã cho nhân nhanh và nhân chậm: cụm nhanh nhất của máy là nhân nhanh.
C2-Pro dùng chung mã `0xd8b` với C1-Pro (theo GCC và `/proc/cpuinfo` của một máy Dimensity 9600 Pro), nên được chấm như C1-Pro;
chưa có số đo để biết nó nhanh hơn bao nhiêu.

**Cụm nhân đang tắt** (2027-01-02). Khi mọi nhân của một cụm tắt, các nhân đó không có trong `/proc/cpuinfo`, nên không biết
loại nhân. Xung tối đa thì tùy bản nhân Linux (mã gốc `cpufreq.c`): từ v6.1 trả `EBUSY`, tới v5.15 vẫn đọc được. Trước đây cụm không
đọc được xung thì bị bỏ qua, cụm còn xung thì bị chấm như nhân lạ: Exynos 1580 tắt bốn nhân lớn, hay Helio G99 tắt hai nhân A76, thành
`Low` tới khi app tắt. Nay cụm nào `/proc/cpuinfo` không liệt kê nhân nào (trong khi có liệt kê nhân khác) thì vẫn nằm trong danh sách nhưng
không có xung. Xét theo số thứ tự nhân được liệt kê, không theo mã nhân, vì có máy liệt kê đủ nhân mà không cho mã. Máy không có
thư mục policy thì nhân tắt được tính chung với nhân anh em đang chạy, theo `related_cpus`. Điểm của phần còn lại thường là mức tối thiểu,
nên chỉ chứng minh được máy nhanh chứ không chứng minh được máy chậm (ngoại lệ: nhân lạ, khi nhân đã biết để chặn trần cho nó đang tắt). Hồ sơ như vậy được đọc lại sau 1, 2, 4… giây, tối đa mỗi phút
một lần, vì nhân có thể tắt mãi và người gọi có thể ở luồng chính. Chưa biết máy thật có hay gặp không: `core_ctl` cũ của Qualcomm
tắt hẳn nhân, bản sau chỉ cho nhân nghỉ.

Dự phòng, theo thứ tự: nhân lạ → `58,8 × GHz^2,816` (sai số trung vị 25%, `EstimateBasis.Frequency`), nhưng không hơn một
nhân đã biết trong cùng máy có xung bằng hoặc cao hơn;
không đọc được gì → không có điểm. iPhone mới hơn bảng → điểm của thế hệ mới nhất đã biết, không tụt hạng.

Không chấm điểm GPU; xem mục 4b.

## 3. Phân hạng

Override → cờ low-RAM = Low → MPC ≥ 31 = High → còn lại:

| Hạng | Android | iOS |
|---|---|---|
| Low nếu | RAM ≤ 4 GB **hoặc** đơn nhân < 550 | RAM ≤ 3 GB **hoặc** đơn nhân < 550 |
| High nếu | RAM ≥ 8 GB **và** đơn nhân ≥ 1300 **và** đa nhân ≥ 3200 | RAM ≥ 6 GB **và** cùng ngưỡng CPU |
| Mid | còn lại | còn lại |

- 550 nằm ở khoảng trống tự nhiên giữa đời A73 (Snapdragon 685: 476) và đời A76 (Helio G99: 730); mô hình CPU
  không xếp sai SoC nào trong 254 qua mốc này, còn ngưỡng xung nhịp tốt nhất xếp sai 45.
- MPC 30 không tính: nó có cả trên chip chậm như Helio G96 (680). MPC 31 bắt đầu từ Dimensity 8100 (1279/4099).
  MPC 0 nghĩa là "không biết": S25 Ultra trả 0 cả từ build lẫn Play services.
- 1300/3200 tách Exynos 1480, Snapdragon 865 (~1150–1210) khỏi Tensor G2, Exynos 1580, Snapdragon 7 Gen 4.
- Bỏ ngưỡng số nhân, ngưỡng xung và danh sách SoC yếu: điểm CPU đã bao hết.

## 4. AI chạy trên máy

`profile.fit(model)` trả lời ba câu: vừa bộ nhớ không, nhanh cỡ nào, có nên bật không.

- **Bộ nhớ cần:** app tự khai nếu đã đo; không thì `1,3 × file + 0,4 GB` (khớp từ các đỉnh đo được đã công bố).
- **Ngân sách:** một nửa RAM. Con số này luôn nằm dưới hạn mức mềm của Memory Limiter Android 17 ở mọi cỡ RAM
  thật (máy 4 GB: ~1,75 so với 1,8 GiB). iOS chặn thêm ở 3,3 GiB vì iPhone 8 GB không có entitlement chỉ được
  ngần ấy. Khi có số đọc trực tiếp (`DeviceConditions.appMemoryRemainingBytes`, iOS) thì dùng số đó.
- **Thoải mái** khi cần ≤ 70% ngân sách; **sát** khi ≤ 100%.
- **Tốc độ:** token/giây ≈ băng thông ÷ số byte đọc mỗi token, băng thông GB/s ≈ `0,019 × đa nhân^0,845`,
  chặn trên 60. So với 18 số đo đã công bố: 17 số lệch dưới 25%, một số lệch 1,8 lần (Phi-2 trên iPhone 12 4 GB,
  sát trần bộ nhớ). Các số đó đều từ máy cận cao cấp trở lên.
  Để kiểm máy rẻ, đo riêng một vòng nhân ma trận 4-bit đọc hết 256 MB trọng số bằng CPU: Galaxy M21 (A73, không có
  dot product) 8,6 GB/s so với 8,1 của công thức; Galaxy S25 Ultra 55,7 so với 45,6. Đó là trần của CPU, engine
  thật chậm hơn, nên tốc độ trên máy rẻ có thể thấp hơn ước lượng.
- **Nên bật** khi thoải mái và ≥ 8 token/giây.

Tiến trình 32-bit và máy low-RAM: không hỗ trợ.

## 4b. GPU, NPU và nơi chạy model

**Tên, không phải điểm.** `profile.gpu` tra từ mã SoC (Android) hoặc chip (iOS). Không có điểm GPU vì:

- Điểm 3DMark đo được cho hơn 200 chip, nhưng EULA của UL giữ quyền sở hữu kết quả và cấm dựng hệ thống ước
  lượng hiệu năng tự động từ chúng (mục 2.2 và 5.4). Không đưa số nào của UL vào bảng.
- Tính từ thông số (số nhân × phép tính mỗi xung × xung nhịp) thì hợp lệ nhưng tệ hơn: xếp ngược 9,7% số cặp chip,
  so với 3,8% khi suy từ điểm CPU đa nhân (175 chip). Lấy trung bình hai cách: 5,4%. Mỗi hãng đếm phép tính một kiểu.
- Suy từ CPU sai nhiều ở vài chip: Unisoc T606–T616 chỉ bằng khoảng nửa, Dimensity 9200 và 8350 gấp khoảng 1,7 lần.

Đọc tên GPU lúc chạy phải dựng một EGL context, đo được 3,5 ms (Galaxy M21) đến 28 ms (Galaxy S25 Ultra); tra bảng
thì không tốn gì. Họ GPU quan trọng hơn tốc độ: OpenCL của llama.cpp bỏ mọi GPU điện thoại trừ Adreno.

**NPU là gợi ý.** `profile.npu.engines` lấy từ mã nguồn LiteRT, ExecuTorch, llama.cpp ngày 2026-12-24 (`Socs.kt`). Chạy được
hay không còn tùy model có được biên dịch cho đúng chip đó. Android không có API công khai trả lời câu này:
`NpuManager` của Android 17 chỉ dành cho app hệ thống, còn `NpuCompatibilityChecker` của LiteRT chỉ xem hãng và API level.

**Thứ tự thử** (`backendsFor`), token/giây đọc prompt / sinh chữ, theo model card của LiteRT và arXiv 2607.05475:

| Máy, model | CPU | GPU | NPU |
|---|---|---|---|
| Galaxy S26, MNN-Pocket-0.3B, LiteRT-LM | 697 / 87 | 5984 / 120 | 11199 / 158 |
| Dimensity 9500, Qwen3-0.6B, LiteRT-LM | 165 / 9 | 580 / 21 | 1472 / 36 |
| Dimensity 8300, Qwen3-0.6B, LiteRT-LM | 95 / 9,3 | 254 / 12,1 | – |
| Pixel 8a, Qwen3-0.6B, LiteRT-LM | 98 / 13 | 723 / 43 | – |
| Pixel 11 Pro (PowerVR), MNN-Pocket-0.3B | 247 / 76 | 2864 / 33 | – |
| Xiaomi 15, Qwen2.5-1.5B, llama.cpp đọc prompt | 329 | 681 | 82 |

- Ngưỡng để GPU đứng trước CPU là máy yếu nhất từng đo thấy GPU thắng: đa nhân 1800 khi đọc prompt (Snapdragon 480/695),
  3800 khi sinh chữ (Tensor G3, Dimensity 8300; trừ biên cho sai số ước lượng). Dưới đó không có số liệu, nên CPU trước.
- iPhone: GPU sinh chữ nhanh hơn Neural Engine (38–55 so với 33 token/giây trên iPhone 17 Pro); với ảnh thì ngược lại.
- `Vision` trên Android mượn ngưỡng 1800 của việc đọc prompt, chưa có số đo riêng. Số đo duy nhất dưới ngưỡng: một model
  ảnh trên Galaxy M21 mất 469 ms trên GPU (fp16), 874 ms trên CPU (int8, 4 luồng) khi chạy riêng, nhưng cạnh camera thì GPU
  kéo khung ngắm từ ~30 xuống 18 khung/giây. Vì vậy CPU vẫn đứng trước, do tranh GPU chứ không phải do nhanh hơn.
  Đo thêm một model ảnh nhỏ (2026-12-26, M21, LiteRT 2.5.0, trong app camera, đọc liên tục, ba lượt 30 giây mỗi bên): chạy riêng
  GPU fp32 86–107 ms, CPU int8 113–133; cạnh camera GPU 221–248 ms, CPU 136–218. Khung ngắm hai bên đều 29–30 khung/giây; GPU nạp
  5,7–6,0 giây so với 0,5–0,7 và thêm khoảng 60 MB RAM. GPU fp16 (mặc định) sai đáp án mẫu (0,899), fp32 đúng (0,999).
- Không nhận tham số về cách dùng (chạy thưa, dùng chung GPU, file chạy được ở đâu): lọc theo file là một dòng code của
  app, còn hai cái kia chưa đủ số đo để đặt ngưỡng. README hướng dẫn cách tự tính. Xem lại khi có số đo máy tầm trung.
- Bảng arXiv đọc qua bản trích văn bản bị lỗi vài ô; chỉ dùng để xếp thứ tự.

## 5. Tính năng và trạng thái

- `profile.check(FeatureRequirements(...))`: khai điều kiện một chỗ, nhận lại đạt hay chưa và **thiếu gì**.
  Tín hiệu không đọc được được báo riêng (`unknown`), không lặng lẽ coi là đạt.
  Cờ low-RAM là ngoại lệ trên iOS: ở đó không có cờ này nên luôn đạt, nếu không mọi iPhone đều trượt.
- `classifier.conditions()`: nhiệt, tiết kiệm pin, thiếu RAM, hạn mức bộ nhớ còn lại. Không cache.
- `classifier.conditionsFlow()`: nhiệt và tiết kiệm pin, báo khi hệ thống báo. Hai số bộ nhớ luôn `null` vì không nền tảng
  nào báo khi chúng đổi; giữ số cũ sẽ khiến app tưởng máy vẫn thiếu RAM.
- `profile.tierUnder(conditions)`: hạ một bậc khi máy nóng / tiết kiệm pin / thiếu RAM, về Low khi quá nhiệt.
  `countPowerSaving = false` bỏ qua tiết kiệm pin: app đầu tiên dùng thư viện cần vậy, vì nhiều người bật nó cả ngày.
  Hồ sơ gốc không đổi.

## 6. Cố ý không làm

- **Benchmark lúc chạy:** đo thử trên hai máy, 40–80 ms đầu của mỗi lượt thấp hơn hẳn (M21: 13 → 71 → 119)
  vì xung chưa lên; muốn đúng phải chiếm một nhân lớn hàng trăm ms lúc mở app.
- **`advertisedMem`:** S25 Ultra 12 GB trả 16 GB.
- **`android.hardware.npu`:** S25 Ultra có NPU nhưng không khai cờ này. Vắng cờ không có nghĩa gì.
- **`MemoryBudgetManager` (Android 37.2):** chưa có máy để thử, tài liệu không nói trả hạn mức mềm hay cứng.
- **Gemini Nano / Apple Foundation Models:** hỏi thẳng `checkStatus()` / `SystemLanguageModel.availability`;
  suy từ cấu hình sẽ sai.
- **Dung lượng trống:** trên iOS là API phải khai lý do trong privacy manifest; app tự hỏi khi cần tải.
