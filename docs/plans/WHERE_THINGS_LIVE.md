# Cái gì ở đâu, làm gì, ai quyết

Trang này để trả lời một câu: **muốn thêm một loại kỹ năng mới thì sửa file nào.**
Không thuật ngữ kiến trúc. Chỉ vị trí và việc phải làm.

---

## Ba khu vực, ba việc khác nhau

| Khu vực | Ở đâu | Chứa gì | Ai được sửa |
|---|---|---|---|
| **Luật chơi** | `src/gameplay/java/dev/vdfrunrender/gameplay/` | Kỹ năng tính toán thế nào: bay bao xa, trúng ai, gây bao nhiêu sát thương. **Không biết Minecraft tồn tại.** | Ai làm gameplay |
| **Cầu nối** | `src/next/java/dev/vdfrunrender/gameplay/runtime/` | Nối luật chơi với Minecraft: đọc entity, áp damage, gửi packet | Ai làm runtime |
| **Hiển thị** | `src/core/` + `src/next/.../render/` | Vẽ VFX. **Không biết gameplay tồn tại.** | Ai làm render |

Nguyên tắc duy nhất cần nhớ: **luật chơi không được import `net.minecraft`.** Nếu import là sai chỗ.

---

## Muốn thêm một loại kỹ năng mới thì làm gì

Ví dụ: thêm **Chain Lightning** — sét đánh một mục tiêu rồi nhảy sang mục tiêu gần.

### Bước 1 — Viết luật (trong `:gameplay`)

Nhìn một loại đã có để bắt chước. **Laser** là gần nhất (đánh nhiều mục tiêu trên một đường).
Nó có **8 file** trong `:gameplay`:

```
LaserSpec.java       ← dữ liệu: tầm, sát thương, số mục tiêu tối đa
LaserEngine.java     ← luật: mỗi tick làm gì
LaserBeam.java       ← trạng thái: đang bắn ở đâu
LaserCast.java       ← một lần bắn
LaserTargets.java    ← chọn ai trúng
LaserDamage.java     ← áp sát thương
LaserPulse.java      ← nhịp gây sát thương
LaserCandidate.java  ← một mục tiêu có thể trúng
```

Chain Lightning cần số file tương tự (6–8, tuỳ độ phức tạp):

```
ChainSpec.java         ← tầm nhảy, số lần nhảy, sát thương mỗi lần
ChainEngine.java       ← luật: nhảy từ mục tiêu này sang mục tiêu kia
ChainCast.java         ← một lần bắn
ChainState.java        ← đang ở mục tiêu thứ mấy
ChainTargets.java      ← tìm mục tiêu gần nhất chưa bị đánh
ChainDamage.java       ← áp sát thương
ChainHop.java          ← một lần nhảy
```

**Không có interface chung.** Mỗi loại kỹ năng tự đứng. Đây là **có chủ đích** — mỗi loại có luật khác nhau, ép chung interface sẽ làm cả hai khó hiểu.

### Bước 2 — Viết cầu nối (trong `:runtime`)

Nhìn `LaserAdapter` và `LaserRuntime`:

```
src/next/java/dev/vdfrunrender/gameplay/runtime/
  LaserAdapter.java     ← Minecraft entity → LaserCandidate
  LaserRuntime.java     ← giữ LaserEngine, tick, gửi packet
  LaserSessions.java    ← mỗi player một session
```

Chain Lightning cần 3 file:

```
ChainAdapter.java
ChainRuntime.java
ChainSessions.java
```

### Bước 3 — Đăng ký

Sửa 2 file có sẵn:

- `VfxNetwork.java` — thêm import + case cho `ChainRuntime`
- `VfxServerEvents.java` — thêm `ChainRuntime.tick()`

### Bước 4 — Viết test

Nhìn `tests/gameplay/java/dev/vdfrunrender/gameplay/LaserEngineTest.java`
(223 dòng). Viết `ChainEngineTest.java` tương tự.

---

## Tổng kết: thêm một kỹ năng = bao nhiêu việc

| Việc | Số file | Có mẫu để copy |
|---|---|---|
| Luật chơi | **6–8** | `Laser*` (8 file) |
| Cầu nối | **3** | `LaserRuntime`, `LaserAdapter`, `LaserSessions` |
| Đăng ký | **2** (sửa) | `VfxNetwork`, `VfxServerEvents` |
| Test | **1** | `LaserEngineTest` (223 dòng) |
| **Tổng** | **12–14** | |

**Không cần sửa** `:core`, không cần sửa render, không cần sửa VDF.

---

## Trả lời câu hỏi của anh

> "tôi muốn nó có thể tạo nhiều loại skill. miễn là có ý tưởng. khi thiếu thì có thể thêm mã vào để bổ sung tính năng"

**Đúng như anh muốn — nhưng với điều kiện hiện tại:**

✅ **Được:** thêm loại kỹ năng mới bằng cách viết 6 file luật + 3 file cầu nối + 2 chỗ đăng ký.
Mỗi loại mới **không ảnh hưởng** loại cũ.

✅ **Được:** dùng lại phần đã có. Chain Lightning dùng lại `PulseGate`, `StrikeOrdering`,
`SegmentBoxContact` — những thứ chung cho mọi kỹ năng.

❌ **Chưa được:** định nghĩa kỹ năng bằng **file dữ liệu** để không phải viết code.
Hiện mỗi kỹ năng là **code Java**, không phải JSON. Muốn thêm phải lập trình viên.

❌ **Chưa có:** editor trực quan.

---

## Vậy "miễn là có ý tưởng" nghĩa là gì trong thực tế

| Ý tưởng | Cần gì | Ai làm |
|---|---|---|
| Đạn bay thẳng, nổ khi chạm | Đã có: `Projectile*` | — |
| Laser bắn liên tục | Đã có: `Laser*` | — |
| Đánh quét hình quạt | Đã có: `Sweep*` | — |
| Cầu lửa tích lực rồi ném | Đã có: `ChargedOrb*` | — |
| Cầu tụ lực hút entity | Đã có: `GravityOrb*` (5 file luật + 4 file cầu nối) | — |
| Sét nhảy nhiều mục tiêu | **Viết mới ~12 file** | Lập trình viên |
| Đạn nảy tường | **Sửa `Projectile*`** (thêm luật nảy) | Lập trình viên |
| Khiên chặn đòn | **Viết mới** (chưa có khái niệm khiên) | Lập trình viên |
| Teleport | **Viết mới** | Lập trình viên |
| Triệu hồi sinh vật | **Viết mới** | Lập trình viên |

**Đây là mức trưởng thành hiện tại:** có 5 loại làm mẫu (`Projectile`, `Laser`, `Sweep`,
`ChargedOrb`, `GravityOrb`), thêm loại mới cần code.
Đó là **bình thường** ở giai đoạn này. Editor và định nghĩa bằng dữ liệu chỉ nên làm
**sau khi** có đủ loại để biết dữ liệu cần biểu diễn gì.

---

## Nếu muốn đi xa hơn (định nghĩa bằng dữ liệu)

Cần thêm một tầng nữa, **chưa có**:

```
JSON kỹ năng  →  bộ đọc  →  ChainSpec / LaserSpec / ...  →  engine
```

Với tầng này, thêm kỹ năng = viết JSON, không cần code. **Nhưng chỉ làm được khi:**
mọi loại kỹ năng đều ghép được từ các khối có sẵn (activation, delivery, targeting,
effects). Hiện 5 loại đã có **không** ghép được như vậy — mỗi cái có luật riêng.

Nên thứ tự đúng:

1. Thêm 2–3 loại nữa bằng code (như hiện tại)
2. Nhìn lại xem chúng có gì chung
3. Rồi mới thiết kế tầng dữ liệu cho phần chung đó

Làm ngược lại sẽ thiết kế tầng dữ liệu cho những thứ không tồn tại.
