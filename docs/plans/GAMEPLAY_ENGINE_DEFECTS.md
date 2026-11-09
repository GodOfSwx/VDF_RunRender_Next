# Gameplay Engine — Tổng hợp lỗi

> **CẢNH BÁO — tài liệu này KHÔNG nói về repo RunRender Next (rà soát 2026-11-09).**
>
> Phạm vi là **một project khác trên ổ đĩa**: `D:\Gameplay Engine`, không phải
> `D:\VFX-Test\VDF_RunRender_Next`. Nó nằm trong `docs/plans/` của repo này nên
> rất dễ bị trích nhầm như audit của dự án. Không có class nào dưới đây tồn tại
> trong repo RunRender: `DefaultGameplayEngine`, `GameplayServerHost`,
> `NeoForgeCombatAdapter`, `GameplayDefinitions` — tìm hai cách (glob tên file và
> grep nội dung trên `src/`, `tests/`) đều 0 kết quả. Repo này có
> `:gameplay` (38 file, `GameplayEngine` là cooldown gate, `Projectile*`,
> `Laser*`, `Sweep*`, `ChargedOrb*`, `GravityOrb*`) và adapter server dưới
> `src/next/java/dev/vdfrunrender/gameplay/runtime/` (18 file) — khác hoàn toàn.
>
> Kể cả tại project gốc `D:\Gameplay Engine`, phần lớn mục dưới đây **đã lỗi
> thời** so với source ngày 2026-11-09: L1 đảo ngược thứ tự
> (`if(applyCombat(...)){hitTargets.add(...)}`, kèm regression
> `invulnerabilityFrameDoesNotPermanentlyImmuneTarget`), L2 đã có injection qua
> constructor, L3 có `MAX_DEPTH=64`, L4 đã tách `checkSequence`/`commitSequence`,
> L5 áp cho mọi action, L6 có `replay.remove(...)` trong `cancelCast`, L7 bọc
> try/catch từng status, L12 chặn tick trùng. L14 chỉ còn đúng một nửa: tiền đề
> "buộc khai báo `range > 0` cho AREA" **sai** — `SkillDefinition.Delivery` dùng
> `finiteNonNegative(range)` khi `kind == AREA`, nên `range = 0` hợp lệ; nhưng
> `advanceArea` vẫn chỉ dùng `effectiveRadius()` nên `range` đúng là không có tác
> dụng. Đếm lại: 75 file Java và 75 `@Test`, không phải "73 test".
>
> **Cách dùng đúng:** chỉ đọc như ghi chú lịch sử về một engine khác. Không dùng
> để quyết định gì trong repo này. Nếu cần danh sách lỗi gameplay hiện hành của
> RunRender, xem [WHERE_THINGS_LIVE.md](WHERE_THINGS_LIVE.md) và
> [GAMEPLAY_ENGINE_ARCHITECTURE.md](GAMEPLAY_ENGINE_ARCHITECTURE.md) (thiết kế đích).

Phạm vi: `D:\Gameplay Engine` — 75 file Java (44 domain + 22 neoForge + 9 test).
Thời điểm đọc: 2026-11-05. Đã đọc **66/75 file**; 9 file chưa đọc là test và network nhỏ.

Mỗi mục ghi: vị trí (file:dòng), cơ chế, hậu quả, cách sửa. Không có mục nào được
kiểm bằng cách chạy — tất cả là **đọc source**.

---

## Mức 1 — Nghiêm trọng

### L1. Invulnerability frame làm mục tiêu miễn nhiễm vĩnh viễn

> **Trạng thái 2026-11-09: đã lỗi thời.** Source hiện tại gọi combat trước rồi mới đánh
> dấu: `if(applyCombat(cast,hit.target)){cast.hitTargets.add(hit.target.entity());}` tại
> `DefaultGameplayEngine.java:315` và `:351`, và đã có regression
> `invulnerabilityFrameDoesNotPermanentlyImmuneTarget`. Đoạn trích "chạy TRƯỚC
> applyCombat" dưới đây mô tả bản cũ.

**Vị trí:** `DefaultGameplayEngine.java:369` + `NeoForgeCombatAdapter.applyDamage`

```java
// impact(): hitTargets.add() chạy TRƯỚC applyCombat
if (target != null && cast.hitTargets.add(target.entity())) {
    applyCombat(cast,target);
}

// NeoForgeCombatAdapter: hurt() trả false khi invulnerable
boolean hit = target.get().hurt(...);
return new DamageResult(hit, hit ? c.amount() : 0);
```

**Cơ chế:** `queryTargets` lọc `!e.isInvulnerable()` — nhưng đó là trạng thái *vĩnh viễn*.
Trạng thái *frame* (0.5 giây sau khi bị đánh) không được lọc. Target lọt qua query,
`hitTargets.add()` đánh dấu "đã trúng", rồi `hurt()` từ chối → `applied = false`.

**Hậu quả:** với luật "một lần mỗi UUID mỗi lần tung", người chơi bị đánh trúng trong
0.5 giây invulnerability sẽ **không bao giờ** bị chiêu đó đánh lại — vĩnh viễn, không
phải trong 0.5 giây đó.

**Sửa:** chỉ `hitTargets.add()` khi `DamageResult.applied()` là true. Nếu damage bị từ
chối, không đánh dấu — để lần chạm sau còn cơ hội.

**Lưu ý:** không test nào bắt được lỗi này. Test dùng mock `GameplayCombatPort` luôn trả
`applied = true`.

### L2. `GameplayDefinitions.REGISTRY` là static — không test isolation được

**Vị trí:** `GameplayServerHost.java:51,59`

**Hậu quả:** không thể chạy hai server độc lập trong cùng JVM. Đây là nguyên nhân
**3 test `VfxCoreIntegrationTest` fail** (`Missing integration resource`) — test không
tạo được registry riêng.

Nghiêm trọng vì nó **chặn việc kiểm chứng mọi thứ khác**. Không sửa được cái này thì
không có test tích hợp nào chạy được.

**Sửa:** inject `SkillDefinitionRepository` qua constructor thay vì đọc static field.

### L3. JSON parser không giới hạn độ sâu

**Vị trí:** `StrictSkillDefinitionLoader.java:130-145`

```java
private Object value() { ... return switch(input.charAt(index)) {
    case '{' -> object(), case '[' -> array(), ... } }
private Map<String,Object> object() { ... }
```

**Cơ chế:** đệ quy `value() → object() → value() → ...` không có counter độ sâu.

**Hậu quả:** input `"[[[[[..."` với 10.000 dấu `[` → `StackOverflowError`. `load()` chỉ
bắt `LoadFailure` và `IllegalArgumentException` — **không bắt `StackOverflowError`**.
Server crash.

**Sửa:** thêm tham số depth, giới hạn ở 32 hoặc 64, ném `LoadFailure` khi vượt.

---

## Mức 2 — Cao

### L4. `validSequence` tiêu sequence cả khi action bị từ chối

**Vị trí:** `GameplayServerHost.java:97,176`

```java
if(!validSequence(player,intent.clientSequence())
   || (intent.action()==START && !allow(player,tick))) { rejectAction(...); return; }

// validSequence đã chạy sequences.put() trước khi trả về
private boolean validSequence(ServerPlayer p,long seq){
    long prior=sequences.getOrDefault(p.getUUID(),-1L);
    if(seq<=prior||seq-prior>4096) return false;
    sequences.put(p.getUUID(),seq);  // ← ghi ngay
    return true;
}
```

**Hậu quả:** nếu `validSequence` trả `true` nhưng `allow` trả `false` (rate limit), action
bị từ chối **nhưng sequence đã bị tiêu**. Client mất một số sequence cho action không bao
giờ chạy. Sau vài lần rate-limit, `seq - prior > 4096` có thể kích hoạt → **client bị chặn
vĩnh viễn**.

**Sửa:** tách `validSequence` thành `check` và `commit`; chỉ commit khi action được chấp nhận.

### L5. Rate limit chỉ áp cho START

**Vị trí:** `GameplayServerHost.java:97`

```java
intent.action()==SkillIntentC2S.Action.START && !allow(player,tick)
```

**Hậu quả:** RELEASE và CANCEL **không bị rate limit**. Client gửi 1000 CANCEL/giây; mỗi
cái đi qua `runAction → engine.cancel → cancelCast → signalAndStopAll` và gửi packet.

**Sửa:** áp `allow()` cho mọi action, hoặc dùng quota riêng cho cancel.

### L6. `replay` giữ kết quả của cast đã cancel

**Vị trí:** `DefaultGameplayEngine.java:112` (cancel xóa `casts`) vs `:550` (replay chỉ
trim khi > 4096)

**Hậu quả:** client gửi lại cùng `requestId` sau khi cancel → `start():39` trả kết quả
`ACCEPTED` cũ. Engine nói "đã nhận" nhưng không có cast nào tồn tại. Cast "hồi sinh" trong
replay nhưng không trong thực tế.

**Sửa:** xóa `replay` entry khi cast terminal, hoặc đánh dấu terminal state trong entry.

### L7. `applyCombat` không nguyên tử

**Vị trí:** `DefaultGameplayEngine.java:407-417`

```java
DamageResult result = combat.applyDamage(...);
if (result.applied()) {
    if (knockback > 0) combat.applyKnockback(...);   // ← không bọc try
    for (var status : statuses) combat.applyStatus(...);
}
```

**Hậu quả:** nếu `applyKnockback` ném exception: HP đã giảm, knockback không xảy ra, và
`tick():123` bắt exception → cast `FAILED`. Người chơi thấy "chiêu thất bại" nhưng vẫn mất
máu.

`safeVfx` (dòng 548) bọc VFX, nhưng ba port ghi này **không được bọc**.

**Sửa:** bọc từng lời gọi trong try/catch riêng, hoặc gom thành một transaction ở adapter.

### L8. `Map.of(...)` mỗi event — cấp phát lớn nhất

**Vị trí:** `DefaultGameplayEngine.java:549` + mọi chỗ `publish(...)`

```java
public GameplayEvent { data = Map.copyOf(data); }   // ← cấp phát thứ hai
```

**Hậu quả:** mỗi event tạo **hai** cấp phát: record `GameplayEvent` và `Map.copyOf`. Với
beam 2 giây: 40 pulse × (1 CHANNEL_PULSE + N IMPACT_RESOLVED + N DAMAGE_APPLIED +
N HIT_EVALUATED) = **hàng trăm Map mỗi cast**. Và `Map<String,Object>` boxing mọi
`double`/`int` thành `Double`/`Integer`.

**Sửa:** dùng record có kiểu cho từng loại event, hoặc mảng field cố định.

---

## Mức 3 — Trung bình

### L9. Cấp phát trong tick loop (11 chỗ)

| # | Vị trí | Cấp phát |
|---|---|---|
| L9a | `tick():121` | `List.copyOf(casts.values())` mỗi tick |
| L9b | `advanceArea:427` | `new ArrayList<>(world.queryTargets(...))` mỗi pulse |
| L9c | `entityHits:355` | `new ArrayList<>()` mỗi lần gọi (projectile: mỗi tick) |
| L9d | `entityHits:362` | `Comparator.comparingDouble(...)` mỗi sort |
| L9e | `spendPulseResource:323` | `UUID.randomUUID()` + `new CastId()` mỗi pulse |
| L9f | `GameplayServerHost:57` | `getPlayers().stream().map(...).toList()` mỗi tick |
| L9g | `GameplayServerHost:58` | `List.copyOf(requestCasts.entrySet())` mỗi tick |
| L9h | `GameplayServerHost:59` | `REGISTRY.snapshot()` — `Map.copyOf` mỗi tick |
| L9i | `GameplayServerHost:89` | `new ActionKey(...)` mỗi action |
| L9j | `NeoForgeGameplayWorldAdapter:67` | `new AABB`, `.inflate()`, `new ArrayList`, `ref(entity)` cho mọi entity |
| L9k | `CastStateS2C` | `new CastStateS2C(...)` mỗi lần gửi |

**L9j nặng nhất:** `queryTargets` gọi mỗi tick cho projectile, và cấp phát cho **mọi**
entity trong bounding box (50 entity → 50 `EntityRef` + 50 `AABB.inflate`).

### L10. `GameplayEvent.data` là `Map<String,Object>` — không kiểm kiểu

**Vị trí:** `port/GameplayEvent.java:5`

**Hậu quả:** consumer phải cast; nếu producer đổi key thì **không có lỗi biên dịch**.

### L11. `hitTargets` xử lý không đối xứng giữa các kind

- `advanceChannel:297` — clear mỗi pulse
- `advanceArea:424` — clear mỗi pulse
- `resolveBeam:331` — **không clear**

BEAM chạy một lần (dòng 221-224) nên hiện tại không sai. Nhưng đây là bất đối xứng nguy
hiểm: nếu thêm pulse cho BEAM sau này, nó sẽ không đánh lại được ai.

Ngược lại: `CHANNEL_BEAM` clear mỗi pulse → **`maxTargets` reset mỗi pulse**. Giới hạn 32
target chỉ áp dụng mỗi pulse, không phải mỗi cast. Với beam 40 pulse → tối đa 1280 target.

### L12. `tick()` không chặn gọi trùng

**Vị trí:** `DefaultGameplayEngine.java:118`

```java
if (serverTick < currentTick) return;   // 100 < 100 == false → vẫn chạy
```

**May mắn:** ba nhánh tự bảo vệ — `advanceChannel:291` (`lastChannelTick`),
`advanceArea:421` (`nextPulseTick`), `advanceProjectile:242` (`elapsed <= 0`).

**Nhưng:** `updateCharge:393` và `updateBoundVfx` **không** bảo vệ → chạy hai lần, cấp phát
VFX update hai lần.

### L13. Không có resync cast state

**Vị trí:** `GameplayServerHost.tick():61`

```java
if(tick%20==0) for(...) syncResources(player);   // chỉ resource
```

Cast state chỉ gửi khi có event. Client miss packet → không có cơ chế gửi lại trạng thái
hiện tại. Không có late-join cast sync.

### L14. `Delivery.range` không có tác dụng với AREA

**Vị trí:** `SkillDefinition.Delivery` validate `positive(range)`, nhưng
`advanceArea:419-442` chỉ dùng `effectiveRadius()`, **không** dùng `effectiveRange()`.

**Hậu quả:** người viết skill buộc khai báo `range > 0` cho AREA, nhưng giá trị đó không
có tác dụng gì.

---

## Mức 4 — Thấp

### L15. `ActionKey` không gồm `playerId`

`actionReplay` key là `(requestId, action)`. Kiểm `replay.owner().equals(playerId)` có ở
dòng 90, nhưng nếu hai player trùng `requestId` thì cache của A có thể bị B đọc (và B nhận
`NOT_OWNER` thay vì xử lý bình thường).

### L16. Giá trị ma thuật không có nguồn

- `ResourcePort.maximum()` mặc định `100.0` — trong interface, không comment
- `SkillDefinition.MAX_TARGETS = 32`, `MAX_RANGE = 256.0`, `MAX_RADIUS = 8.0`
- `GameplayServerHost:177` — rate limit `8` action/giây

### L17. `setAccess(false)` hủy cast giữa chừng

**Vị trí:** `GameplayServerHost:77`

Thu hồi quyền skill → hủy cast đang chạy. Nhưng cast đó có thể đang gây damage cho player
khác → damage đã áp, cast `CANCELLED`.

---

## Những gì đã bịt ở tầng adapter

### L18. `receivedServerTick` từ client — **KHÔNG phải lỗ hổng thực tế**

`CastRequest.receivedServerTick` và `DefaultGameplayEngine:41`
(`currentTick = Math.max(currentTick, request.receivedServerTick())`) là lỗ hổng **ở tầng
domain**. Nhưng `GameplayServerHost:98` gọi `engine.observeServerTick(tick)` với `tick` lấy
từ `now()` = `server.overworld().getGameTime()`.

Adapter ghi đè trước khi engine dùng. Trên đường production, lỗ hổng **đã bị bịt**.

Nhưng vẫn còn: `observeServerTick` là `public` (dòng 140). Bất kỳ caller nào khác cũng đẩy
được đồng hồ.

---

## Tổng hợp

| Mức | Số lượng | Công sửa ước tính |
|---|---|---|
| Nghiêm trọng (L1–L3) | 3 | ~60 dòng |
| Cao (L4–L8) | 5 | ~120 dòng |
| Trung bình (L9–L14) | 6 | ~300 dòng |
| Thấp (L15–L17) | 3 | ~40 dòng |
| **Tổng** | **17 mục / 30 chỗ** | **~520 dòng** |

---

## Điều quan trọng nhất không nằm trong danh sách

**Theo bản gốc: 73 test đều xanh và không test nào bắt được 17 mục trên.** Đếm lại
2026-11-09: tài liệu có **18** mục (L1–L18) và project có **75** `@Test`, không phải 73/17.
Con số "xanh" cũng không tái sử dụng được — không có XML kết quả lưu lại. Riêng L1 thì
**đã có** test bắt được (`invulnerabilityFrameDoesNotPermanentlyImmuneTarget`).

Ba loại test thiếu hoàn toàn (theo bản gốc, chưa kiểm lại):

1. **Test đầu vào sai** — tick trùng, tick nhảy cóc, JSON lồng sâu, sequence tiêu nhầm
2. **Test chi phí** — không có test allocation nào
3. **Test tích hợp thật** — bản gốc nói 3 test `VfxCoreIntegrationTest` đang fail, và các
   test khác dùng mock `GameplayCombatPort` luôn trả `applied = true` nên không bao giờ
   chạm L1 (nhưng L1 giờ đã có regression riêng, xem cảnh báo đầu tài liệu)

Viết lại engine mà không thêm ba loại test này sẽ tạo ra 17 vấn đề mới cùng loại.

---

## Thứ tự sửa đề nghị

1. **L2** (inject registry) — mở khóa 3 test integration đang fail
2. **L1** (invulnerability) — bug người chơi cảm nhận được, sửa 10 dòng
3. **Test allocation** — không sửa code, chỉ đo L9
4. **Test biên** — kiểm L3, L4, L12 có tồn tại thật không
5. **L4, L5** (sequence, rate limit) — anti-cheat
6. **L8, L9** (cấp phát) — sau khi có số đo
