# Kế hoạch: Skill Hub 5 ô + Skill tụ lực hút

Ngày: 2026-11-08. Trạng thái (cập nhật 2026-11-09): **đã triển khai** — xem ghi chú
đối chiếu dưới đây; tài liệu giữ nguyên như bản kế hoạch gốc để tra quyết định.

> **Đối chiếu source 2026-11-09 (khác với kế hoạch gốc):**
>
> Đã ship: `GravityOrbSpec`, `GravityOrbEngine`, `GravityOrbPull`, `GravityOrbRuntime`,
> `GravityOrbAdapter`, `GravityOrbPullTicker`, `GravityOrbSessions`,
> `GravityOrbPayloads`, `GravityOrbClientInput`, `GravityOrbHudOverlay`,
> `SkillSlotState`, `SkillHubHud`, `SkillRadialMenu`, `SkillRadialInput`,
> `SkillActivationInput` + 2 test gameplay.
>
> Không tồn tại (tên trong kế hoạch không được dùng): `GravityOrbCharge.java`
> (ramp nằm trong `GravityOrbSpec`/`GravityOrbPull`), `GravityOrbCandidate.java`,
> `GravityOrbTargets.java` (chọn mục tiêu nằm trong `GravityOrbAdapter`),
> `SkillHubState.java` (đổi tên thành `SkillSlotState`). Cầu nối là **4** file
> runtime, không phải 3 (`GravityOrbPullTicker` thêm sau).
>
> Vẽ hub: kế hoạch ghi ô 20×20 px; thực tế `SkillHubHud` dùng `SLOT_HEIGHT = 18` và
> **chiều rộng suy từ font** vì chiều rộng cố định 18 px làm nhãn "Laser"/"Sweep"
> dính nhau. Đừng "sửa" về 20×20.

Yêu cầu gốc (người dùng): hub 5 ô cạnh hotbar, keymap được, chuyển skill bằng nút
keymap được, và một skill tụ lực dạng cầu có hút entity vào tâm khi tụ max, có áp
dụng khí động học.

Quyết định đã chốt:

| Vấn đề | Chốt |
|---|---|
| Hub hiển thị | 5 ô có nhãn chữ, ô đang chọn nổi bật |
| Chuyển skill | Nút mở **radial menu** bằng chuột |
| Tụ lực | Tuyến tính, dừng ở **2 giây** (40 tick) |
| Hút | Chỉ **entity sống** (player + mob) |
| Khí động học | Dùng **có sẵn** — vệt khí + shockwave |

---

## Phần A — Skill tụ lực hút (GravityOrb)

### A1. Hiện trạng tái sử dụng được

`ChargedOrb*` đã có đúng cấu trúc cần: spec, charge ramp, engine, runtime, input, HUD.
Skill mới **khác ba điểm**:

1. Có **lực hút** thay vì chỉ nổ
2. **Bán kính hút** tăng theo thời gian tụ
3. Dùng **AerodynamicsSpec** để có vệt khí

### A2. File mới trong `:gameplay` (6 file)

```
src/gameplay/java/dev/vdfrunrender/gameplay/
  GravityOrbSpec.java       ← dữ liệu: thời gian tụ, bán kính, lực hút, sát thương
  GravityOrbCharge.java     ← ramp tuyến tính 0..40 tick
  GravityOrbPull.java       ← LUẬT MỚI: chọn entity nào bị hút, hút mạnh bao nhiêu
  GravityOrbEngine.java     ← luật: mỗi tick cập nhật hút, phóng khi nhả
  GravityOrbCandidate.java  ← một entity có thể bị hút
  GravityOrbTargets.java    ← tìm entity trong bán kính hút
```

### A3. Luật hút — phần chưa có ở đâu cả

Đây là phần **mới hoàn toàn**, không copy được:

```
Mỗi tick, khi đang tụ:
  bán kính hút = lerp(minRadius, maxRadius, chargeProgress)
  lực hút      = lerp(minPull, maxPull, chargeProgress)

  cho mỗi entity sống trong bán kính:
    khoảng cách = distance(entity, orbCenter)
    nếu khoảng cách < 0.5  → bỏ qua (đã ở tâm)
    hướng      = normalize(orbCenter - entityPos)
    độ mạnh    = lực * (1 - khoảng cách / bán kính)   ← gần tâm hút mạnh hơn
    entity.velocity += hướng * độ mạnh * dt
```

**Quy tắc cần chốt khi code:**
- Hút **tỉ lệ nghịch với khoảng cách** (gần mạnh hơn) — như trên
- Không hút chính người tụ
- Không hút entity đã ở trong 0.5 block (tránh rung)
- Có giới hạn số entity bị hút mỗi tick (dùng `MAX_PULLED = 32`)

### A4. Số liệu khởi điểm (chỉnh được sau)

| Tham số | Giá trị | Ghi chú |
|---|---|---|
| `maxChargeTicks` | **40** | 2 giây theo yêu cầu |
| `minChargeTicks` | 8 | 0.4 giây, dưới mức này không phóng được |
| `cooldownTicks` | 60 | 3 giây |
| `minRadiusBlocks` | 2.0 | bán kính hút khi vừa đủ tụ |
| `maxRadiusBlocks` | 6.0 | bán kính hút khi tụ max |
| `minPullStrength` | 0.05 | block/tick |
| `maxPullStrength` | 0.35 | block/tick — đủ để kéo player |
| `minDamage` | 4.0 | sát thương khi nổ ở mức tụ tối thiểu |
| `maxDamage` | 12.0 | sát thương khi nổ ở mức max |

### A5. Cầu nối trong `:runtime` (3 file)

```
src/next/java/dev/vdfrunrender/gameplay/runtime/
  GravityOrbRuntime.java    ← giữ engine, tick, gửi packet
  GravityOrbAdapter.java    ← Minecraft LivingEntity → GravityOrbCandidate, áp velocity
  GravityOrbSessions.java   ← mỗi player một session
```

### A6. Aerodynamic

`AerodynamicsSpec` (Model.java:4050) là **dữ liệu VDF**, không phải gameplay.
Nên khí động học **không** ảnh hưởng luật hút — nó chỉ hiển thị.

Cách áp dụng: skill này dùng VDF có `aerodynamics` block với
`preset: "AIR_TUNNEL"` (đã có `AerodynamicStylePreset.AIR_TUNNEL`). Không cần code mới.

---

## Phần B — Hub 5 ô + radial menu

### B1. Hiện trạng

Đã có 4 key mapping riêng lẻ (`ChargedOrbClientInput.ORB_KEY`, `LaserClientInput.LASER_KEY`,
`ProjectileClientInput.PROJECTILE_KEY`, + sweep). Mỗi skill một nút, không có hub.

Đã có `ChargedOrbHudOverlay` — vẽ thanh tụ lực bằng `GuiGraphics.fill`, không cấp phát.

> **Đã thay đổi:** `SkillHubHud`, `SkillRadialMenu`, `SkillRadialInput`,
> `SkillActivationInput`, `SkillSlotState` hiện là bộ điều khiển chính; các key
> mapping riêng lẻ ở trên vẫn còn cho từng kỹ năng.

### B2. File mới (3 file)

```
src/next/java/dev/vdfrunrender/client/
  SkillHubState.java       ← ô nào đang chọn, danh sách 5 skill
  SkillHubHud.java         ← vẽ 5 ô cạnh hotbar
  SkillRadialMenu.java     ← vòng tròn chọn khi giữ nút chuyển
```

### B3. Keymap

| Nút | Hành động | Mặc định |
|---|---|---|
| `skill_activate` | Dùng skill đang chọn | Chuột phải (giữ chuột phải để tụ) |
| `skill_cycle` | Giữ để mở radial menu | `R` |

Cả hai đăng ký qua `RegisterKeyMappingsEvent`, keymap được trong Controls của Minecraft.

### B4. Vẽ hub

Vị trí: **ngay phải hotbar**, 5 ô cao 18 px (bản gốc ghi 20×20; xem ghi chú đầu
tài liệu — chiều rộng hiện suy từ font), cách nhau 2 px.

```
        ┌─────────────────┐
        │ [1][2][3][4][5] │  ← hub
┌───────┴─────────────────┴───────┐
│  hotbar 9 ô                      │
└──────────────────────────────────┘
```

Mỗi ô hiện:
- Nền mờ
- Nhãn chữ: tên ngắn của skill ("Orb", "Laser", "Sweep", "Proj", "Grav")
- Viền sáng nếu đang chọn
- Số 1–5 ở góc dưới phải

Vẽ bằng `GuiGraphics.fill` + `drawString` — **không cấp phát mỗi frame**.

### B5. Radial menu

Khi giữ `skill_cycle`:
- Hiện 5 nút quanh tâm màn hình, bán kính 80 px
- Di chuột vào vùng nào thì ô đó sáng
- Thả nút → chọn ô đang sáng

Vẽ bằng `GuiGraphics.fill` hình tròn xấp xỉ (hoặc chỉ vẽ 5 ô chữ nhật quanh vòng tròn —
đơn giản hơn và dễ đọc hơn).

---

## Phần C — Thứ tự thực hiện

| Bước | Việc | Kiểm chứng |
|---|---|---|
| **C1** | `GravityOrbSpec` + `GravityOrbCharge` | unit test: ramp tuyến tính, clamp |
| **C2** | `GravityOrbPull` — luật hút thuần | unit test: entity trong/ngoài bán kính, tỉ lệ nghịch khoảng cách |
| **C3** | `GravityOrbEngine` + `GravityOrbTargets` | unit test: tụ → hút → nhả → nổ |
| **C4** | `GravityOrbAdapter` + `Runtime` + `Sessions` | compile + integration test |
| **C5** | `SkillHubState` + `Hud` + `RadialMenu` | **không tự kiểm được** — cần anh xem |
| **C6** | Keymap + đăng ký | **không tự kiểm được** — cần anh bấm thử |
| **C7** | VDF cho gravity orb có `aerodynamics` | verify bằng `VdfLoader` chạy thật |

---

## Phần D — Tôi KHÔNG kiểm được

Nói trước để anh không chờ:

1. **Hub trông thế nào** — tôi không chạy client. Cần anh xem và nói "ô quá to/nhỏ/lệch".
2. **Radial menu có mượt không** — cần anh giữ nút và di chuột.
3. **Hút có cảm giác đúng không** — entity có bị kéo quá mạnh hay quá yếu, cần anh thử.
4. **Khí động học có hiện không** — cần anh xem VFX.

Những gì tôi **kiểm được**: luật hút tính đúng, ramp đúng, test xanh, compile được.

---

## Phần E — Câu hỏi còn mở

1. **Hub có hiện khi mở inventory/chat không?** Mặc định tôi làm giống `ChargedOrbHudOverlay`
   (ẩn khi có screen hoặc F1).
2. **5 ô chứa skill nào?** Đề xuất: `ChargedOrb`, `Projectile`, `Laser`, `Sweep`, `GravityOrb`
   (4 cái đã có + cái mới).
3. **Aim khi tụ có khóa không?** `ChargedOrbSpec` hiện lấy `getLookAngle()` lúc bắt đầu.
   Giữ nguyên hay cho đổi hướng khi tụ?
