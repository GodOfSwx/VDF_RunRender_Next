# Thiết kế: Projectile gameplay — authority, tick, commit

Phạm vi: **một chiêu mẫu** — projectile bay thẳng, nổ khi chạm, gây damage một lần cho mỗi
target. Mục đích là chốt được đường đi trước khi viết `HitboxSolver` và schema.

Trạng thái tài liệu: **đề xuất để review, viết trước khi `:gameplay` tồn tại.** Phần
triển khai đã có trong source dưới tên khác (xem bảng đối chiếu §1); các khẳng định về
hành vi hiện tại trong bản gốc có dẫn chứng file:dòng, các khẳng định về hành vi mới đều
ghi rõ là **giả định cần đo** và vẫn giữ nguyên tư cách đó.

---

## 1. Ranh giới trách nhiệm

> **Đối chiếu source 2026-11-09 — đọc trước bảng này.** Tài liệu được viết trước khi
> module `:gameplay` tồn tại, nên tên lớp và module ở đây **không khớp** working tree:
>
> | Tài liệu ghi | Thực tế trong source |
> |---|---|
> | `GameplayEngine` ở **Core**, giữ vị trí projectile | Ở `:gameplay`, và chỉ là **cooldown gate** một kỹ năng (`cast`, `StrikeSpec`) |
> | Trạng thái bay trong `GameplayEngine` | `ProjectileFlight` (`:gameplay`): `travelled`, `origin`, `direction`, `step()` |
> | `hitMask` kiểu `long` bitmask | `int[] hitIds` + `hitCount` trong `ProjectileFlight` (không phải bitmask) |
> | `GameplayQuery` (Core) | Không tồn tại. Interface thật là `ProjectileWorldQuery` (`:gameplay`), impl ở Runtime |
> | `GameplayCommit` (Runtime) | Không tồn tại. Áp damage nằm trong `ProjectileBlast` + `ProjectileAdapter` |
> | "không có `CoreEffectInstance` ở server" | **Đúng** — xác nhận 2026-11-09 |
> | "server mô phỏng gameplay, không mô phỏng VFX" | **Đúng** — 18 file adapter server dưới `src/next/.../gameplay/runtime/` |
>
> Phần còn lại của tài liệu (authority, thứ tự tick, commit một lần) vẫn là thiết kế
> **đề xuất** đúng hướng; đọc nó như spec chứ không phải mô tả code.

| Thành phần | Sở hữu | Không được làm |
|---|---|---|
| `GameplayEngine` (`:gameplay`) | Cooldown/ordering của một kỹ năng; **không** giữ vị trí đạn | Không biết `Entity`, `Level`, `DamageSource` |
| `ProjectileFlight` (`:gameplay`) | Vị trí dẫn xuất, quãng đã đi, `hitIds` | Không đọc world trực tiếp; nhận kết quả qua `ProjectileWorldQuery` |
| `ProjectileWorldQuery` impl (Runtime) | Đọc entity, block, biên chunk đã tải | Không quyết định trúng/trượt |
| `ProjectileBlast` (`:gameplay`) + `ProjectileAdapter` (Runtime) | Tính tập trúng và áp damage một lần cho mỗi target | Không tự tính lại hitbox |
| `ServerVfxPlayback` (Runtime) | Điều phối tick, gửi packet VFX | Không giữ vị trí projectile |

Điểm khác biệt so với các bản trước: **server mô phỏng gameplay, không mô phỏng VFX.**
Không có `CoreEffectInstance` nào được tạo ở server. Luật gameplay là lớp toán thuần
trong `:gameplay`, không có particle, không có mesh, không có renderer.

---

## 2. Ai giữ vị trí projectile

**Đề xuất: luật giữ vị trí, dưới dạng double, không qua `Vec3`.**

Lý do: `Vec3` là kiểu của Minecraft (`net.minecraft.world.phys.Vec3`). Luật gameplay
phải ở `:gameplay` — module không có Minecraft trên classpath — nên không được import nó.

Trạng thái tối thiểu (cột phải = tên thực trong source nếu đã có):

```
long   effectId
long   spawnTick            // tick server lúc bắt đầu
double originX, originY, originZ
double dirX, dirY, dirZ     // đã normalize lúc spawn
double speed                // blocks per tick, từ parameter
double travelDistance       // đã đi được, dùng để suy ra vị trí
double maxDistance          // tầm bay, từ parameter
double radius               // bán kính hitbox
int[]  hitIds / int hitCount  // thay cho "long hitMask": ProjectileFlight lưu id dạng int
```

Vị trí tại tick là **dẫn xuất**, không lưu riêng:

```
pos = origin + dir * travelDistance
```

Lợi ích: không tích luỹ sai số. Nếu cộng dồn `pos += dir * speed` mỗi tick, sai số
floating point tích luỹ và **hai client có thể thấy vị trí khác nhau sau 200 tick** —
nhưng vì chỉ server quyết định, điều này không ảnh hưởng gameplay. Nó chỉ ảnh hưởng
VFX. Ghi nhận đây là điểm cần đo, không phải điểm đã giải quyết.

---

## 3. Ai tick

**Đề xuất gốc:** `ServerVfxPlayback.tick()` mở rộng, gọi `GameplayEngine.step()` trước khi gửi packet.

**Đã làm khác:** không mở rộng `ServerVfxPlayback`; mỗi kỹ năng có `*Runtime` riêng, tất cả
được gọi từ `VfxServerEvents.tick(ServerTickEvent.Post)` cùng với `ServerVfxPlayback.tick(server)`.

Hạ tầng đã có: `VfxServerEvents` đăng ký `ServerTickEvent.Post` → `ServerVfxPlayback.tick(server)`
rồi `SweepRuntime`, `ProjectileRuntime`, `LaserRuntime`, `ChargedOrbRuntime`, `GravityOrbRuntime`.

Thứ tự trong một tick (đề xuất; cột tên thực đã có trong source):

```
1. VfxServerEvents.tick(server)          // ServerTickEvent.Post, hook hiện có
2.   ServerVfxPlayback.tick(server)      // VFX timeline
3.   ProjectileRuntime.tick(server)      // thay cho "GameplayEngine.step" trong bản đề xuất
4.     ProjectileVolley.tick(...)        // duyệt từng đạn
5.       ProjectileFlight.step(...)      // travelDistance += speed; dẫn xuất vị trí
6.       if travelled >= range → ProjectileRetirement
7.       ProjectileBlast.apply(...)      // query world + áp damage, một lần mỗi target
8.         lọc target đã có trong hitIds  // thay cho "hitMask"
9.   SweepRuntime / LaserRuntime / ChargedOrbRuntime / GravityOrbRuntime tick cùng hook
10.  client chỉ nhận Start/Stop/Control của VFX, không nhận vị trí đạn
```

**Điểm phải chốt:** bước 3 dùng world snapshot ở **đầu** tick hay **cuối** tick?
Hiện `ServerTickEvent.Post` chạy sau khi entity đã move, nên snapshot là trạng thái
cuối tick. Đề xuất giữ vậy và ghi rõ trong hợp đồng: "hitbox kiểm tra vị trí entity
sau khi entity move trong cùng tick".

**Điểm phải đo:** `ServerTickEvent.Post` chạy ở server thread. Nếu có 50 projectile,
đây là 50 lần query world mỗi tick. Chưa có số đo — không được gọi là "rẻ".

---

## 4. Ai cung cấp collision

**Đề xuất gốc: interface mới `GameplayWorldQuery` trong Core, implementation trong Runtime.**

**Đã làm khác (2026-11-09):** interface thật là `ProjectileWorldQuery` trong `:gameplay`
(một method `query(from…, to…, ProjectileCandidates out)`), impl do `ProjectileAdapter`
trong `src/next/java/dev/vdfrunrender/gameplay/runtime/` cung cấp. Nó trả về trong **một**
lần quét: contact block gần nhất, contact entity gần nhất và biên chunk chưa tải. Không có
`GameplayWorldQuery`, `TargetFilter` hay `TargetSink`.

Đây là điểm anh đã chỉ đúng: interface phải thuộc hợp đồng thuần, Runtime cung cấp impl.
Mẫu cũ là `ParticleCollisionQuery` — nằm ở `runtime`, nên **không dùng lại trực
tiếp được** cho luật gameplay thuần.

```java
// src/gameplay/java/dev/vdfrunrender/gameplay/ProjectileWorldQuery.java
public interface ProjectileWorldQuery {
    void query(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
               ProjectileCandidates out);
}
```

Đặc tính đã chốt trong source: cùng một instance được tái sử dụng mỗi tick, engine gọi
`clear()` trước mỗi lần query, implementation không được giữ tham chiếu tới holder.

**Câu hỏi chưa có câu trả lời:** "thứ tự phải ổn định" nghĩa là gì? Nếu impl trả về
`ArrayList` theo thứ tự entity id, ổn định. Nếu trả về từ `HashMap`, không. Hợp đồng phải
ghi rõ, và phải có test. Đây chính là điểm 4 anh nói — chưa giải quyết.

---

## 5. Target đã trúng: biểu diễn thế nào

**Hai câu hỏi khác nhau, không được gộp:**

| Việc cần làm | Câu hỏi thực sự |
|---|---|
| Gắn VFX vào entity | "Entity đang tìm thấy có đúng là entity được chỉ định lúc đầu không?" |
| Ngăn sát thương lặp | "Theo luật kỹ năng, mục tiêu này đã nhận sát thương chưa?" |

`EffectSpawn.Anchor` (server) giữ cả `entityId` và `entityUuid` và so cả hai
(`ServerVfxPlayback:75-76`), nhưng đó là **kiểm tra tham chiếu còn hiệu lực**, không phải
**luật ghi nhớ mục tiêu** của gameplay. Hai chức năng có thể dùng chung dữ liệu và vẫn so
sánh theo mục đích khác nhau. Việc anchor dùng dual-ID **không** quyết định gameplay phải
dùng dual-ID — và ngược lại.

### Cách "tìm entity" (dùng cho VFX attach và cho query hiện tại)

Dùng tham chiếu phù hợp với việc gắn; có thể gồm cả hai ID. Điều kiện ở
`ServerVfxPlayback:75-76` kết hợp nhiều trường hợp và **không được đọc thành "UUID không
tìm thấy nghĩa là entity đã chết"**:

- `level == null` → dimension không còn khả dụng
- `entity == null` → không tìm thấy theo UUID
- `!entity.isAlive()` → đã chết
- `entity.getId() != anchor.entityId()` → **tham chiếu không còn khớp đầy đủ** (không tự nó
  chứng minh UUID bị tái sử dụng)

Tất cả các trường hợp trên chỉ nói: **không thể tiếp tục dùng anchor này**.

### Cách "nhớ đã đánh" — LUẬT ĐÃ CHỐT cho cầu năng lượng mẫu

**Luật:** mỗi lần tung chỉ gây sát thương **một lần cho mỗi UUID mục tiêu**, kể cả mục tiêu
chết rồi hồi sinh. Lần tung mới được đánh lại.

Phạm vi (ba điều kiện, không được nới rộng):

1. **UUID dùng cho danh sách "đã nhận sát thương"** — không dùng cho việc tìm hay xác nhận
   entity hiện tại. Việc tìm entity vẫn có thể cần dữ liệu khác (xem mục trên).
2. **Danh sách thuộc từng lần tung** — không dùng chung theo loại kỹ năng, không dùng chung
   theo người chơi.
3. **Luật này dành riêng cho cầu năng lượng mẫu.** Kỹ năng gây sát thương theo nhịp (beam,
   vùng lửa tồn tại lâu) **cần luật riêng**, chưa thiết kế.

#### Biểu diễn

Không cần lớp bọc `TargetRef`: chỉ lưu UUID, nên dùng trực tiếp dạng phẳng.

- **Đề xuất:** `long[] hitUuids`, 2 slot cho mỗi target (`getMostSignificantBits`,
  `getLeastSignificantBits`). So sánh primitive, không tạo object, sort được để checkpoint
  ổn định.
- `UUID[]` cũng đúng về ngữ nghĩa nhưng mỗi phần tử là object và phép so đi qua `equals`.
- `HashSet<UUID>` **không dùng được** ở hot path: tra cứu O(1) nhưng cấp phát khi thêm, vi
  phạm zero-allocation steady state.
- Với số target mỗi lần tung nhỏ, tìm tuyến tính 2×N phép so `long` là đủ và rẻ hơn hash.

`java.util.UUID` **được phép** trong Core: danh sách cấm ở `core/build.gradle:14-16` chỉ gồm
các package nền tảng (`net/minecraft`, `net/neoforged`, `net/minecraftforge`, `net/fabricmc`,
`dev/vdfrunrender`, `org/lwjgl`, `org/joml`, `com/mojang`).

#### Năm kiểm tra bắt buộc

| # | Kiểm tra | Tầng kiểm |
|---|---|---|
| 1 | Cùng UUID trong cùng lần tung → không nhận sát thương lần hai | Core unit test |
| 2 | Cùng UUID, entity ID thay đổi → vẫn không nhận lại | Core unit test |
| 3 | UUID khác → được xét sát thương riêng | Core unit test |
| 4 | Lần tung mới → cùng UUID được nhận sát thương lại | Core unit test, hai instance |
| 5 | Cùng sự kiện va chạm bị xử lý lại → không trừ máu thêm | **Tầng commit/Minecraft** |

Kiểm tra 2 tự đúng vì danh sách không lưu entity ID, nhưng vẫn phải có test để ghim hành vi.

**Kiểm tra 5 không cùng loại với 1–4.** Bốn cái đầu là luật gameplay (ai đã bị đánh); cái
thứ năm là idempotency của tầng commit (một sự kiện không được áp hai lần). Chúng có thể
đúng hoặc sai độc lập:

- Danh sách UUID đúng + commit chạy hai lần → vẫn trừ máu hai lần.
- Danh sách UUID sai + commit idempotent → không trừ hai lần, nhưng cũng không đánh được
  người thứ hai.

Nếu gộp chung một test, một lỗi sẽ che lỗi kia. Kiểm tra 5 cần `EventIdentity` riêng
(`projectileId`, `spawnTick`, `tickOfHit`, `targetUuid`) và chỉ kiểm được khi có tầng commit
thật — unit test Core chỉ chứng minh "cùng EventId không sinh hai event", không chứng minh
"HP không bị trừ hai lần".

### Kích thước: chưa có số đo

Không dùng ước lượng byte để biện luận giữa các phương án. Kích thước trường dữ liệu không
phải kích thước bộ nhớ của mảng chứa object. Nếu cần con số thật, phải đo bằng
`Instrumentation`/JOL **sau khi cài đặt**, và ghi rõ điều kiện đo.

---

## 6. Commit damage: một lần, có danh tính

Đây là điểm anh nói đúng nhất: **checkpoint không hoàn tác HP.**

Đề xuất hợp đồng commit:

```
EventIdentity = (effectId, spawnTick, tickOfHit, targetUuid)
```

`targetUuid` (không phải network id) vì mục đích của danh tính ở đây là **phân biệt mục
tiêu theo luật đã chốt ở mục 5**, không phải xác nhận entity còn sống. `spawnTick` trong
khoá để hai lần tung có cùng `effectId` (nếu có pooling) vẫn phân biệt được.

CommitPoint (đề xuất gốc): GameplayEngine.step() trả về danh sách event, ServerVfxPlayback áp từng event vào Minecraft NGAY trong cùng tick.

CommitPoint (trong source hiện tại): `ProjectileBlast.apply` áp damage ngay trong lượt
`ProjectileRuntime.tick`, và `ProjectileFlight` giữ `hitIds` để mỗi target chỉ trúng một
lần. Không có hàng đợi event, không có `EventIdentity` record — khoá chống trùng là
`(targetId, lần bay)` nằm trong chính chuyến bay.
             Sau khi áp xong, đánh dấu eventId đã commit.

Quy tắc bắt buộc:

1. **Mỗi event có id duy nhất.** Nếu server crash sau khi áp HP nhưng trước khi lưu
   "đã commit", lần restart có thể áp lại. Cần idempotency key.
2. **Không áp damage trong replay.** Client replay VFX không bao giờ gọi commit.
3. **Late join không phát lại.** Người vào sau nhận trạng thái hiện tại của effect
   (còn bay hay đã nổ), không nhận lịch sử damage.

Điểm chưa giải quyết: idempotency key lưu ở đâu? Nếu trong checkpoint của effect, thì
restore effect sẽ restore cả "đã commit" — đúng. Nhưng nếu HP đã bị hoàn tác bởi
`/kill` rồi respawn, key cũ vẫn còn. Cần chốt phạm vi.

---

## 7. Client nhận gì

Theo điểm 2 anh chỉ: **không bắt buộc gửi damage list trong packet VFX.**

Đề xuất packet mang:

```
effectId, spawnTick, origin, direction, speed, maxDistance, radius, seed
+ lastHitEvent: (tickNumber, hitX, hitY, hitZ, normalX, normalY, normalZ, eventId)
```

Client dùng `seed` + tham số để replay VFX. `lastHitEvent` cho phép client đặt hiệu ứng
va chạm đúng chỗ. Client **không** nhận damage number, không nhận danh tính nạn nhân.

Nếu sau này cần hiển thị damage number, đó là packet riêng — không nhét vào VFX payload.

---

## 8. Những gì chưa chứng minh

Ghi rõ để không ai trích dẫn như sự thật:

| Khẳng định | Trạng thái |
|---|---|
| "Server không simulate" | **Sai ở phạm vi gameplay.** Server phải cập nhật vị trí projectile mỗi tick |
| "Deterministic tuyệt đối" | **Chưa chứng minh.** Cần chốt thứ tự target, quy tắc biên, tick alignment |
| "Rẻ" | **Chưa đo.** 50 projectile × 1 query/tick chưa có số |
| "Không đụng network" | **Sai.** Packet phải mang thêm hit event |
| "Core không có target" | **Sai.** `CoreEffectInstance:277` có `updateMovingTarget` |
| "Analytic nên chính xác" | **Chưa chứng minh.** Analytic vẫn có double, vẫn có sai số |

---

## 9. Bước tiếp theo đề xuất

> Các bước 2–5 dưới đây **đã được triển khai** theo cách khác tên: `ProjectileWorldQuery`
> thay `GameplayWorldQuery`, `ProjectileFlight`/`ProjectileBlast`/`ProjectileVolley` thay
> `GameplayEngine` cho projectile, và `ProjectileIntegrationTest`/`ProjectileFlightTest`
> đã chạy trên JVM thuần. Việc còn mở là schema dữ liệu (bước 6) và đo hiệu năng ở mật
> độ cao (bước 5).

1. Chốt §3 (tick order) và §5 (target identity) — hai điểm chặn mọi thứ khác
2. ~~Viết `GameplayWorldQuery`~~ → đã có `ProjectileWorldQuery`
3. ~~Viết engine projectile chưa damage~~ → đã có `ProjectileFlight` + `ProjectileBlast`
4. ~~Test hai engine cùng input~~ → đã có trong `tests/gameplay`
5. Đo: 50 projectile, 200 tick, thời gian step — **chưa có số đo lưu lại**
6. Sau đó mới bàn schema `gameplay` mở rộng thế nào — vẫn mở
