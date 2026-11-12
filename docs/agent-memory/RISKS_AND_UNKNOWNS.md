# Rủi ro, mâu thuẫn và phần chưa xác minh

Metadata mặc định: [INDEX](INDEX.md#snapshot-và-cách-đọc-bằng-chứng).
“Chưa xác minh” không đồng nghĩa có bug. Các mục này giới hạn điều agent được
kết luận; chúng không đề xuất sửa tính năng trong lượt khảo sát tài liệu.

## RR-RISK-COMPUTE

- **Phạm vi/trạng thái:** Core GPU-particle và Runtime compute; **xác minh từ code**
  cho caller khác nhau, **chưa xác minh** cho acceleration của regular playback.
- **Nguồn:** [CoreGpuParticlePlayback](../../src/core/java/dev/archetype/vfx/core/playback/CoreGpuParticlePlayback.java)
  gọi `GpuParticleSimulator.stepParticle`;
  [GpuParticleSimulator](../../src/core/java/dev/archetype/vfx/core/GpuParticleSimulator.java)
  có `stepWithBackend`/`stepForceCompute` và `ComputeRegistry.stepParticles`;
  [CoreFluidSimulation](../../src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java)
  gọi `ComputeRegistry.stepFluid`.
- **Giới hạn:** khảo sát chưa thiết lập production caller dùng force-backend
  overload của GPU-particle. Không kết luận mọi `GPU_PARTICLE` chạy GPU từ tên.
  Text references `stepWithBackend|stepForceCompute` và
  `ComputeRegistry.stepParticles|stepParticle` được kiểm tra trong `src/`, `tests/`;
  đây không phải LSP graph hoặc bằng chứng runtime dispatch.
- **Giải quyết/kiểm tra lại:** theo production call site cụ thể sau mọi wiring/kernel
  change; chạy correctness với backend/fallback counters và context target.
  Test chạy fallback không chứng minh GPU vật lý.

## RR-RISK-ADMISSION

- **Phạm vi/trạng thái:** definition/resources/render; **xác minh từ code**.
- **Nguồn:** [VdfDefinitionRegistry](../../src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java)
  `launchCapabilities`, `validateInternal`, `prepare`, `apply`;
  [capabilities.json](../../src/next/resources/assets/vdfrunrender/capabilities.json);
  [VolumeSubsetPolicy](../../src/next/java/dev/vdfrunrender/render/VolumeSubsetPolicy.java).
- **Nội dung:** manifest mặc định mở distortion và Volume S1. Volume V2 là
  capability riêng đang tắt. SPLINE_MESH metric repeat/scroll
  hiện bị guard từ chối, khác normalized texture path. Custom/procedural bindings
  phải đi cùng definition qua retention; đừng giữ definition cũ với binding mới sai spec.
- **Marker audit:** pattern `\b(TODO|FIXME|HACK|XXX|WORKAROUND|NOT IMPLEMENTED)\b`
  (case-insensitive) trên Java/Python trong `src/`, `tools/` tìm thấy diagnostic
  “not implemented” ở registry. Search bổ sung `REVISIT|TEMPORARY|UNIMPLEMENTED|TO.DO`
  cũng được thực hiện nhưng có noise từ tên `Into`; không dùng nó để suy absence.
  DNA §42 đã bỏ khẳng định không có marker. Đây là limitation cụ thể, không phải
  proof hoàn thành hay thống kê mọi marker.
- **Giải quyết/kiểm tra lại:** sửa capability, texture mode, mesh build hoặc reload;
  đối chiếu admission + binding + render dispatch và focused fixture cùng một path.

## RR-RISK-PROTOCOL-COMMENT

- **Phạm vi/trạng thái:** network; comment drift **đã sửa, đối chiếu source
  ngày 2026-11-05**. Mục này cập nhật sau snapshot khảo sát trong INDEX.
- **Nguồn:** [VfxPayloads](../../src/next/java/dev/vdfrunrender/network/VfxPayloads.java)
  JavaDoc hiện nói “Protocol 3”; [VfxNetwork](../../src/next/java/dev/vdfrunrender/network/VfxNetwork.java)
  `register` dùng `event.registrar("3").optional()`.
- **Nội dung:** comment trước đây ghi “Version 2” đã được sửa để khớp registrar;
  không đổi wire contract. Đóng lỗi comment không chứng minh tương thích protocol
  hoặc multiplayer; chưa xác định lý do lịch sử của comment drift.
- **Giải quyết/kiểm tra lại:** khi đổi codec/registration; xác minh compatibility
  policy, đối xứng encode/decode và hai client cùng protocol.

## RR-RISK-GAMEPLAY

- **Phạm vi/trạng thái (cập nhật 2026-11-12):** Toàn bộ gameplay engine (`:gameplay`,
  `gameplay/runtime/`, payloads và client skill HUD/Hub) là **tính năng thử nghiệm
  (*experimental prototype*)** — đó là quyết định sản phẩm, không phải nợ kỹ thuật.
  **Đã chạy:** `:gameplay:check` **202 test / 0 fail** (đo 2026-11-11 20:47), gồm cả
  `verifyGameplayBoundary`. Câu cũ ghi “chưa chạy `:gameplay:check`” là **sai** — đã sửa.
  **Vẫn chưa chạy:** client probe cho đường skill HUD/Hub, và chưa có nghiệm thu hai-client
  cho gameplay (chỉ có probe cho VFX playback).
- **Nguồn đã xem:** Toàn bộ 38 file `src/gameplay/java/dev/vdfrunrender/gameplay/`,
  `src/next/java/dev/vdfrunrender/gameplay/runtime/`, `VfxNetwork`,
  `VfxServerEvents`, 5 `*Payloads.java`, `VdfRunRenderClient`, `Skill*`,
  `*ClientInput`, `*HudOverlay`, 4 asset dưới `assets/vdfrunrender/vdf/gameplay/`,
  `docs/plans/WHERE_THINGS_LIVE.md`, `GAMEPLAY_ENGINE_ARCHITECTURE.md`,
  `GAMEPLAY_ENGINE_DEFECTS.md`, `SKILL_HUB_AND_GRAVITY_ORB_PLAN.md`.
- **Nội dung đã xác minh:**
  1. Cả 6 prototype (`Strike`, `Sweep`, `Projectile`, `ChargedOrb`, `GravityOrb`,
     `Laser`) và `SkillHub` 5 slot đều **server-authoritative** (`VfxNetwork`
     protocol `"3"`, tick trong `ServerTickEvent.Post`): client chỉ gửi intent
     `Action`/tên slot/`correlationId`; không gửi target, vị trí, tick, vector
     ngắm hay sát thương; `ServerVfxPlayback.play` (`level.getGameTime() + 2`)
     chỉ trình diễn và không quyết định gameplay. Toàn bộ thông số đang
     hardcode trong Java; chưa có JSON/datapack skill schema, status engine hay
     editor (`GAMEPLAY_ENGINE_ARCHITECTURE.md` là target design;
     `GAMEPLAY_ENGINE_DEFECTS.md` kiểm tra repo ngoài `D:\Gameplay Engine`).
  2. Phân biệt: `dev.vdfrunrender.runtime.ProjectileFlight` /
     `ArcProjectileFlight` / `api.ProjectileRequest` chỉ là VFX profile binder
     (`runrender:straight_projectile`, `runrender:arc_projectile`), không phải
     `:gameplay`.
  3. 3 điểm hở đã quan sát trong source (`2026-11-11`, chưa chạy runtime):
     - `VfxServerEvents` (`logout`, `death`, `dimension`, `respawn`) thiếu
       `GravityOrbRuntime.clearTransient(p)`; `levelUnload` thiếu
       `SweepRuntime.clearTransient(server)` và `GravityOrbRuntime` chưa có
       overload `clearTransient(MinecraftServer)`.
     - `GravityOrbRuntime.interrupt(ServerPlayer)` chưa có caller nào trong
       `src/next/java` và `tests/next/java` (trái với `ChargedOrbRuntime.interrupt`
       tại `orbDamage >= 4.0` và `orbKnockback`).
     - Javadoc `GravityOrbPullTicker` nói bỏ qua tick đầu khi gồng để tránh kéo
       người đứng cạnh nếu hủy ngay, nhưng `tick` -> `applyPull` ->
       `GravityOrbEngine.heldTicks` không chặn `elapsed == 0` và clamp lên
       `minChargeTicks` (`8`).
     - `GravityOrb` không có `KeyMapping` riêng (chỉ mở qua Skill Hub) và
       `GravityOrbHudOverlay` là HUD lạc quan phía client (không có `Status`
       packet như `ChargedOrbPayloads.Status`).
- **Giải quyết/kiểm tra lại:** Khi thay đổi gameplay/skill hoặc đưa tính năng ra
  khỏi trạng thái thử nghiệm: giữ ranh giới `:gameplay` (Java thuần) /
  `gameplay/runtime/` / VFX binding; chạy `.\gradlew.bat :gameplay:check`,
  `powershell.exe -File dev.ps1 test` và client probe tương ứng; xác nhận với
  người dùng trước khi sửa lifecycle/interrupt của `GravityOrb` & `Sweep` hoặc
  mở schema dữ liệu chung.

## RR-RISK-COUPLING

- **Phạm vi/trạng thái:** Core playback. Đã kiểm hành vi hiện tại trên một fixture có
  cloth và fluid.
- **Nguồn đã xem:** `FluidSolidCoupler`, `FluidCouplingSpec`, `SoftBodySpec.couplingGroup`,
  `CoreParticlePlayback` (fluid advance), `PlaybackEngine` (tick order).
- **Nội dung:** `soft_body.coupling_group` và `fluid.coupling.group` đều decode được và
  tồn tại trong spec, nhưng không chỗ nào trong `src/core/.../playback/` đọc chúng.
- **Đã sửa 2026-11-10:** thay vì im lặng, `CoreFluidSimulation` **từ chối** tài liệu có
  `fluid.coupling` ngay lúc dựng, mã `CORE_VALIDATION`, path là id component fluid, thông
  báo nêu cả component solid và group chung. Parser và `FluidSolidCoupler` giữ nguyên —
  vẫn dùng được cho thử nghiệm gọi trực tiếp. `FluidClothCouplingContractTest` có 4 case:
  hai phía decode đúng, control document thật sự không có coupling, playback từ chối kèm
  chẩn đoán nêu tên, và document không coupling vẫn chạy bình thường.
- **Đã thử và thất bại:** nối `FluidSolidCoupler` vào tick (chèn giữa fluid advance và
  `meshes.stepTo`) chạy được — đo 584 lần giải contact, 24 hạt, 976 tam giác —
  nhưng cloth dịch chuyển **đúng 0.0**. Chưa tìm ra nguyên nhân (nghi constraint
  projection hoặc contact state trong `DynamicXpbdCloth.step` ghi đè
  `commitCoupling`). Toàn bộ wiring đã revert; không để lại code chưa chứng minh.
- **Cập nhật 2026-11-10:** `HalfEdgeFluidSurface` và `V2SoftBodyCoupler` đã bị **xoá** cùng
  nhóm 6 class V2 orphan. `FluidSolidCoupler` **vẫn còn** (là API standalone công khai, có
  test riêng). Nghĩa là nếu sau này nối coupling, phải có một `FluidCouplingSurface` mới
  thay cho `HalfEdgeFluidSurface` đã mất — hoặc dựng lại nó từ `HalfEdgeMesh`. Đừng đọc các
  kế hoạch cũ trỏ tới `HalfEdgeFluidSurface` như thể class đó còn.
- **Quyết định hiện tại:** giữ mô phỏng fluid và cloth độc lập trong playback.

## RR-RISK-DIRECT-MEMORY

- **Phạm vi/trạng thái:** Core + Runtime; **đã đo 2026-11-10, không leak được chứng minh**.
  `delta = 0` qua 8 chu kỳ spawn→tick→stop→thả tham chiếu (chi tiết ở mục “Đã đo” bên dưới).
  Rủi ro còn lại **không** phải rò rỉ mà là **giới hạn của phép đo** — xem mục đó.
- **Nguồn đã xem:** `MeshFrameBuffer`, `ComputeBufferLayout`, `DynamicMeshRenderBuffer`,
  `DynamicTubeRenderBuffer`, `QuadricDomeMeshBuffer`, `DistortionGlState`,
  `DistortionRenderPipeline`, `VolumeSliceGlPass`, `PlaybackEngine`, `CoreEffectInstance`.
- **Nội dung:** 12 site `ByteBuffer.allocateDirect`. Không có lời gọi `Cleaner`/`free()`/
  `invokeCleaner`/`Unsafe` **trong source của repo này**, nhưng điều đó **không** có nghĩa là
  không có cơ chế thu hồi: OpenJDK luôn gắn một `jdk.internal.ref.Cleaner` nội bộ cho
  `DirectByteBuffer` (đã kiểm bằng reflection trên JDK 21.0.12: field `cleaner` kiểu
  `jdk.internal.ref.Cleaner` có mặt trên mọi `allocateDirect`). Việc cần xác định là **thời
  điểm** nó chạy, không phải sự tồn tại của nó. Mỗi đường đều là field khởi tạo một lần, không
  phải allocate mỗi frame — vấn đề là số instance sống đồng thời, không phải tần suất.
- **Số đo (2026-11-10, tính từ code — chưa đo bằng profiler):**
  `MeshFrameBuffer.Entry()` mặc định `this(256, 512)`, rồi `ensureCapacity` mới là nơi tính
  dung lượng thật: `reqVertFloats = 256 * FLOATS_PER_VERTEX(8) = 2048`, capacity thành
  `max(0, 2048 + 256) = 2304` float = **9.216 byte**; `reqIndices = 512 * 3 = 1536`, capacity
  thành `max(0, 1536 + 256) = 1792` int = **7.168 byte**. Vậy **16.384 byte/entry ≈ 16 KiB**,
  × 32 entry = **524.288 byte = 512 KiB** cho một `MeshFrameBuffer`.

  Một `VdfInstance` tạo **hai** buffer (`previousMesh`, `currentMesh`) nhưng **chỉ khi
  definition có mesh component** — xem mục "Đã sửa" bên dưới. Nếu có, cặp đó là **1 MiB
  direct**, chưa tính phần tăng dung lượng khi mesh lớn hơn. 1.000 effect *có mesh* ≈ **1 GiB**.

  `PlaybackEngine` **không** giữ buffer nào: `newMeshFrameBuffer()` chỉ là factory trả
  `new MeshFrameBuffer()` (`PlaybackEngine.java:35`). Buffer thuộc về Runtime, nơi giữ cặp
  trước/sau để nội suy. Một phiên bản trước của mục này ghi "engine giữ đúng một cái" và tính
  ra 96 KB — cả hai đều sai: sai chủ sở hữu, và bỏ `FLOATS_PER_VERTEX`, phép `*3` cho index,
  cùng phần `+256` đệm, nên thấp hơn thực tế **10 lần**.

- **Đã sửa (2026-11-10):** effect không có mesh **không còn** cấp cặp buffer.
  `CoreEffectInstance.hasMeshes()` expose `CoreMeshPlayback.hasMeshes()`, và `VdfInstance` gate
  allocation theo đó. Đo trên corpus đang ship: **3/83** asset có `CLOTH`/`ROD`, nên **80 asset**
  trước đây trả 1 MiB không dùng. Sửa kéo theo 4 chỗ `previousMesh.copyFrom` không null-check
  (reset path, `collapseInterpolation`, `updateParameters`, một probe helper) — đều đã guard.
  `MeshBufferAllocationTest` ghim cả hai vế (non-mesh null, mesh vẫn nhận cặp); mutation khôi
  phục cấp phát vô điều kiện làm test đỏ ở `assertNull(previousMesh)`.

- **Đã sửa đợt hai (2026-11-10):** `PlaybackEngine.newMeshFrameBuffer()` gọi constructor
  `MeshFrameBuffer(Definition)` — vốn đã tồn tại từ trước — thay vì constructor không tham số.
  Buffer giờ cấp theo đúng số mesh component: một effect một-cloth nhận **1 entry (16 KiB)**
  thay vì 32 entry (512 KiB), tức cặp buffer còn **32 KiB** thay vì **1 MiB** — tiết kiệm
  **992 KiB/instance**. `MeshFrameBuffer.capacity()` expose phần đã reserve để đo được.
  `MeshBufferAllocationTest` phủ ba dạng: 1 cloth → 1, 1 rod → 1, hai mesh → 2 và cả hai
  publish. Ca hai-mesh là ca làm thay đổi này **an toàn** chứ không chỉ nhỏ hơn: `getOrCreate`
  ném `CORE_MESH_FRAME` khi hết entry, nên buffer thiếu sẽ thành lỗi runtime.

- **Còn dư địa (chưa sửa):** mỗi `Entry` vẫn reserve cố định `(256, 512)` = 16 KiB khi tạo,
  kể cả khi mesh thật nhỏ hơn. Với một entry thì 16 KiB là chấp nhận được; với nhiều entry
  thì `ensureCapacity` chỉ tăng chứ không giảm.

- **Chưa chứng minh leak.** Việc thiếu lời gọi release trong source **không** phải bằng chứng
  rò rỉ, vì `Cleaner` của JDK vẫn tồn tại và GC vẫn kích hoạt nó. Điều chưa biết là **độ trễ**
  giữa lúc instance bị bỏ tham chiếu và lúc native memory được trả lại. Phải đo trước khi kết
  luận — xem mục "Đo bộ nhớ" bên dưới.

- **Đã đo (2026-11-10):** `:core:directMemoryProbe` chạy 8 chu kỳ, mỗi chu kỳ spawn 32 effect
  → tick 20 bước → `stop()` → bỏ hết tham chiếu → `System.gc()` bốn lần kèm chờ để Cleaner
  kịp chạy, rồi đọc `BufferPoolMXBean` của pool `direct`. Kết quả: **giữ lại sau mỗi chu kỳ
  luôn đúng 18.313 byte**, `delta = 0` ở cả profile mesh và particle. Đỉnh trong chu kỳ mesh
  ~1,0–1,3 MB, tức **~38 KiB/effect** — khớp dự đoán 32 KiB/effect (1 entry 16 KiB × 2 buffer)
  cộng phần buffer khác. Nghĩa là **không có leak được chứng minh** cho vòng đời này: direct
  memory được trả lại sau khi effect kết thúc và mất tham chiếu.
- **Giới hạn của phép đo:** chỉ một JVM, một kiểu asset mỗi profile, 32 effect đồng thời, và
  phép đo dựa vào `System.gc()` nên nói về **khả năng thu hồi**, không nói về độ trễ dưới tải
  thật. Muốn kết luận về production phải chạy trong client thật với nhiều loại effect.

- **Giải quyết/kiểm tra lại:** lazy-allocate và sizing theo mesh count đều đã xong. Thứ tự
  đúng là **đo trước**, rồi mới quyết định có cần thêm cơ chế thu hồi tường minh. Không thêm
  `Cleaner` thủ công vào 7 class khi chưa có số đo cho thấy cần — JDK đã có sẵn, và thêm tầng
  quản lý thứ hai là thay đổi vòng đời không có bằng chứng hậu thuẫn.

## RR-RISK-VOLUME-DEPTH-LEAK

- **Phạm vi/trạng thái:** real-client rendering; **ĐÃ SỬA 2026-11-11**. Nguyên nhân nằm ở
  `BufferSource.endBatch()`, không phải ở volume — xem mục “Đã sửa” ở cuối.
- **Nguồn:** `python tools/run-volume-probe.py` trên RTX 3050 Ti, 2026-11-10.
- **Nội dung ban đầu (mô tả đã bị sửa — xem “Đính chính” bên dưới):** case `stack` fail với
  `GL state leaked [depth[test true->false, mask true->true, func 515->515]]`, tức
  `GL_DEPTH_TEST` bị tắt và không bật lại.
- **Đính chính 2026-11-12 — quy kết nhân quả ban đầu SAI.** Bản trước ghi “điều kiện kích
  hoạt là nhiều volume chồng nhau” và gọi `stack` là “case duy nhất có hai volume chồng
  nhau”. Cả hai đều sai:
  - `volume_test/overlap.vdf.json` **đã có hai VOLUME_FIELD chồng nhau ngay trong một
    asset** (`red_field` bán kính 0.95, `cyan_field` 0.75), có từ trước. Không phải tôi
    phát hiện, và `stack` không phải “case duy nhất”.
  - `occlusion_cube` **không** phải volume chồng volume: nó là một volume + một `CUBE` rắn
    đóng vai occluder. Ghép `overlap` + `occlusion_cube` ở spacing 0.8 cho **ba lớp**, và
    chỉ là ba vì `overlap` vốn đã là hai.
  - Nguyên nhân thật **không liên quan số volume**: `BufferSource.endBatch()` của stage
    OPAQUE không restore depth test, nên nó xảy ra với **mọi frame có flush ALPHA**. `stack`
    chỉ là nơi tôi tình cờ nhìn thấy. `single` và `shapes` pass vì scene của chúng không
    dựng nhiều lớp translucent trong cùng stage, không phải vì ít volume hơn.
- **Đã loại trừ (kiểm bằng grep toàn `src/next`):** chỉ có **một** lời gọi
  `_disableDepthTest()` trong toàn bộ production code — `DistortionGlState.java:251`, nhánh
  `else` khi `state.depthTest == false`. Nghĩa là depth test chỉ bị tắt khi ai đó **chụp
  state lúc nó đã tắt**, rồi restore lại đúng giá trị đã chụp. `VolumeSliceGlPass` lưu state
  ở dòng 105 **trước** `try` (113) và khôi phục trong `finally` (196), đúng thứ tự.
  `DistortionRenderPipeline` **bật** depth test ở 1253 và 1271; `VolumeSliceBatch` không
  chạm depth. Probe cũng **bật** depth test trước khi vẽ backdrop
  (`VolumeProductionRenderProbe:207`).
- **Đã khoanh vùng thêm (2026-11-10, bằng `depthEnabled()` đo tại 4 điểm trong probe):**
  `afterBackdrop=true`, `afterSpawn=true`, `beforeRender=true`, **`afterRender=false`**.
  Nghĩa là depth bị tắt **bên trong một lời gọi `backend.render`**, không phải bởi probe
  hay bởi frame trước. `single` và `shapes` giữ `afterRender=true`.
- **Đã kiểm và loại:** `BasicRenderBackend` **không** có lời gọi depth nào (grep
  `depthMask|DepthTest|depthFunc` → 0 kết quả). Toàn bộ `src/` chỉ có **một** nơi tắt
  depth test: `DistortionGlState:251`. `VolumeSliceGlPass.savedGlState` và
  `DistortionRenderPipeline.savedGlState` là **hai field riêng**, mỗi cái dùng đúng một cặp
  save/restore. `VolumeRenderPipeline.render` return sớm khi payload không hợp lệ nên không
  chạm GL ở nhánh đó. Case `stack` **có vẽ thật**: 9.151 pixel đổi, 351 pixel phát màu.
- **Nguyên nhân đã xác định (2026-11-10): lệch cache `GlStateManager`.** Thử nghiệm quyết
  định: sau `backend.render` (depth thật = `false`), gọi `GlStateManager._enableDepthTest()`
  rồi đọc lại `glIsEnabled(GL_DEPTH_TEST)` → **`true`**. Nghĩa là lời gọi enable **có tác
  dụng** khi được phát; vấn đề là ở nhánh `restoreState` (`DistortionGlState:249`) lời gọi
  đó **không phát** vì cache của `GlStateManager` đang nghĩ depth **đã bật** — nó
  short-circuit và bỏ qua `glEnable`. Kết quả: cache nói "bật", GL thật là "tắt".
  Đây là lệch **một chiều** giữa cache và driver, không phải thiếu lời gọi trong source.
- **Hướng sửa đề xuất (chưa làm):** ở chỗ chuyển từ trạng thái "volume đang vẽ với
  `depthMask=false`" sang restore, phải đảm bảo cache bị invalidate trước khi enable — ví dụ
  dùng `GlStateManager._disableDepthTest()` rồi `_enableDepthTest()` khi giá trị đích là
  bật, hoặc gọi thẳng `GL11C.glEnable(GL11C.GL_DEPTH_TEST)` ở đường restore của
  `DistortionGlState` để không phụ thuộc cache. Cách thứ hai sửa được **mọi** caller cùng
  lúc, nhưng đổi ngữ nghĩa `DistortionGlState` từ "theo cache" sang "theo GL thật" — cần
  quyết trước vì nó ảnh hưởng cả đường distortion.
- **Sửa tạm đã thử và đã bỏ:** thêm một `RenderSystem.enableDepthTest()` vào probe làm cả 3
  case pass. Bản vá đó **không được giữ**: nó sửa triệu chứng ở phía probe, khiến probe
  pass trong khi production vẫn rò rỉ. Probe phải đỏ cho tới khi production được sửa.
- **Đã áp dụng B' (2026-11-11) nhưng KHÔNG sửa được lỗi này.** B' thêm lời gọi raw GL song
  song với mỗi setter có cache trong `DistortionGlState.restoreState` (depth test, depth
  mask/func, blend + blendFunc, scissor + box, colorMask, viewport, bindTexture,
  activeTexture). Trace xác nhận B' **có tác dụng**: `R(false)->true` — sau restore, GL
  thật sự đã ở `true`. Nhưng probe vẫn đỏ, nên **nguyên nhân không nằm ở restore**.
- **Dữ kiện quyết định mới (trace `VOLUME-PASS-ENTRY`):** volume pass được vào **3 lần**,
  depth lúc vào là `true`, `true`, **`false`**. Ba lần đó là `single`, `shapes`, `stack`.
  Nghĩa là với case `stack`, depth **đã tắt trước khi `VolumeSliceGlPass.render` bắt đầu**,
  tức bên trong `backend.render` nhưng **trước** nhánh volume — và `saveState` của volume chỉ
  trung thành chụp lại `false` đó rồi khôi phục `false`. Vòng lặp khép kín: không phải
  restore làm hỏng, mà restore **đang làm đúng** với một snapshot đã sai từ trước.
- **Vì sao `stack` khác — đã sửa lại, câu cũ sai:** bản trước viết “đó là case duy nhất có
  hai volume chồng nhau (spacing 0.8)” và suy ra “depth bị tắt ở một nhánh mà chỉ case chồng
  lấn mới đi vào”. Sai. Condition thật là **số lớp translucent được flush trong cùng một
  stage**, không phải số volume. `overlap` vốn đã là hai field chồng nhau; `stack` thêm
  `occlusion_cube` nên thành ba lớp + một cube, và điều đó đẩy nó qua ngưỡng mà
  `single`/`shapes` không chạm — hai case kia đặt asset cách nhau 6 block nên mỗi stage chỉ
  có một lớp. Chi tiết cơ chế ở mục “Đã sửa” (`endBatch` của stage OPAQUE không restore
  depth test).
- **Trạng thái B':** giữ lại. Nó không sửa lỗi này, nhưng nó là điều kiện cần — không có nó
  thì kể cả khi tìm ra chỗ tắt, restore vẫn không đưa driver về đúng. Đã xác nhận không làm
  xấu distortion: probe distortion cho đúng cùng con số như trước (`changedPixels=670,
  foregroundChangedPixels=2`).
- **Vì sao đáng lo:** đây là rò rỉ state **giữa các frame của client thật**, không phải
  trong test cô lập. Nếu depth test bị tắt sau một frame có nhiều volume, mọi thứ vẽ sau
  đó (kể cả terrain và entity của Minecraft) sẽ vẽ chồng không theo depth. Đó là lỗi nhìn
  thấy được, không phải chi tiết nội bộ.
- **Giới hạn của phát hiện:** probe đo state **quanh một lần gọi `backend.render`**, nên nó
  chứng minh state sai sau lần gọi đó. Nó **không** chứng minh state đó còn sai ở frame sau
  trong gameplay thật — cần chạy client bình thường với hai volume chồng nhau và quan sát.
- **Đã sửa 2026-11-11 (commit `eda1b4a`).** Instrument `glIsEnabled` tại 4 điểm quanh
  `backend.render`, rồi tại mỗi stage, rồi hai bên `endBatch`:
  `[FLUSH-PRE] stage=0 depth=true type=rrnext_opaque` → `[FLUSH-POST] depth=false`.
  **Mất depth ở stage OPAQUE, sớm hơn volume một nhịp.** `RenderType.clearRenderState` của
  Minecraft không bật lại depth test — caller phải tự làm, và `BasicRenderBackend` không làm.
  Volume pass sau đó chỉ trung thành chụp `false` rồi khôi phục `false`.
  Sửa: sau vòng flush mỗi stage, restore `enableDepthTest` + `depthMask(true)` qua **cả**
  cache lẫn GL raw. Probe 3/3 case xanh, `depthAfterRender=true` ở cả ba.
- **Bài học:** chẩn đoán “cache lệch là nguyên nhân” (đầu phiên) là **sai** — revert bản sửa
  cache không làm probe xanh. Cache lệch là triệu chứng; nguyên nhân là thiếu restore sau flush.
- **Probe này thêm giá trị gì (và không thêm gì) — ghi rõ để không nhận công sai:**
  - **Không** phát hiện khái niệm overlap. `overlap` đã có từ trước, và tầng GL đã có oracle
    riêng cho nó: `VolumeSliceGlPassTest` khẳng định `"O11 combined overlapping-volume optical
    oracle"` với RGB kỳ vọng `(0.3264, 0.4, 0.5472)` trên nền `(0.2, 0.4, 0.8)` — giá trị đó
    chỉ sinh ra được từ việc trộn `red (1.0, 0.08, 0.2)` + `cyan (0.06, 0.86, 1.0)`.
    `VolumeIntegrationRegressionTest` cũng đã chạy bốn effect trong đó có `overlap` và kiểm
    `visibleRowCount()==5`. `VolumeSliceBatchTest` kiểm node overlap trong slab chung.
  - **Có** thêm một tầng chưa từng có: **client thật, framebuffer 1280×800, ảnh chụp so sánh**.
    Oracle O11 chạy trên texture tổng hợp 64×64 trong unit test GL, không qua
    `VdfRuntimeManager`, không qua `BufferSource`, không đi qua chuỗi flush của Minecraft —
    nên nó **không thể** thấy lỗi `endBatch`. Đó đúng là khoảng trống mà probe lấp.
  - **Hệ quả:** nếu ai đọc mục này và tưởng “overlap chưa từng được kiểm”, họ sẽ kiểm lại
    thứ đã có. Điều chưa từng được kiểm là **đường render thật của client** cho volume.

## RR-RISK-MACH-PIXEL-ORACLE

- **Phạm vi/trạng thái:** real-client rendering; **ĐÃ SỬA 2026-11-11**. Oracle sai, không phải
  renderer — xem mục “Đã sửa” ở cuối.
- **Nguồn:** `python tools/run-distortion-probe.py` trên RTX 3050 Ti / NVIDIA 32.0.16.1714,
  2026-11-10.
- **Nội dung:** case `mach` của distortion probe fail ở oracle pixel. Oracle yêu cầu
  `foregroundChangedPixels == 0` (distortion không được đổi pixel của vật thể tiền cảnh,
  vì nó nằm sau ở depth 12.5), nhưng đo được **2 pixel** đổi trên 26.800 pixel tiền cảnh.
  `ring` và `rift` đều pass sạch (`fgChanged = 0`).
- **Không phải hồi quy do bật admission mặc định.** Các lần chạy **trước** commit `463a9e3`
  (21:05) đã fail cùng case. Chuỗi đo được: 07:13 → `0`, 07:16 → `28`, 22:22 → `2`,
  22:58 → **`2`** (hai lần liên tiếp giống hệt, `changedPixels` cũng trùng `670`).
- **`2` tái hiện được, không phải dao động.** Hai lần chạy cuối cho cùng một con số và cùng
  số pixel đổi, nên đây là trạng thái **xác định** của cấu hình hiện tại, không phải nhiễu.
  Lần `28` và `0` là ngoại lệ — có thể do build khác nhau giữa các lần chạy sáng nay.
- **Vì sao đáng lo:** `0` pixel đã từng xuất hiện, nghĩa là oracle **có thể pass** mà không
  có gì thay đổi — nó không phải một cổng ổn định. Và `2` là biên của ngưỡng trên 26.800
  pixel, nên câu hỏi đúng là "2 pixel này là gì", không phải "làm sao ép về 0".
- **Đã sửa 2026-11-11 (commit `4d1ad98`).** Hai pixel ở `x=680-681, y=311-312`, sát biên
  trái của quad foreground — quad đặt tại `x=0.6..1.2`, chiếu ra `x≈682,8`. Quét vùng lân
  cận cho thấy ở hai hàng đó, dải nền trước màu đỏ đặc **dài thêm 1 pixel** trong ảnh
  after: biên silhouette dịch, không phải sóng vẽ đè lên vật thể.
  Đó là hành vi **đúng**: distortion là phép dịch ảnh trong không gian màn hình, nên ở chỗ
  biên foreground gặp nền, một độ cong dưới pixel sẽ dịch biên. Oracle cũ đòi **0** pixel
  foreground đổi — điều không phép dịch ảnh nào làm được. Các lần cho `0` trước đó không
  phải bằng chứng ngược lại: cùng một phép đo rơi sang phía bên kia của ngưỡng làm tròn.
- **Sửa:** phân loại foreground theo lân cận — pixel có **cả 4** hàng xóm là foreground =
  `interior`; chạm nền = `boundary`. Interior phải **0 tuyệt đối** (đó mới là nghĩa của
  “sóng nằm sau vật thể”); boundary được dịch, chặn ở **16** pixel để sóng lan khắp biên
  vẫn đỏ. Launcher Python phân loại lại từ PNG và đối chiếu từng con số với report Java.
- **Kết quả 6/6 case:** `interiorChanged=0` mọi case; `boundaryChanged=0` trừ `mach` = 2.
  `DistortionProbeImagesTest` có thêm ca 3×3 đỏ trong ảnh 5×5: đổi tâm → interior, đổi góc
  → boundary. Mutation xác nhận (ép mọi pixel thành interior thì test đỏ).

## RR-RISK-FLAKY-ALLOCATION

- **Phạm vi/trạng thái:** Core tests; **ĐÃ SỬA 2026-11-11**.
- **Nguồn:** `V2RodInstanceTest.testV2RodInstanceZeroAllocationDuringSteadyState`.
- **Nội dung:** trong một lần chạy `:core:check` ngày 2026-11-10, test này đỏ với
  `expected: <0> but was: <72>`. Ba lần chạy lại riêng đều PASS. Test đã có warmup đúng
  (3 quiet batch × 2000 bước) nên nguyên nhân nhiều khả năng là JIT deoptimize hoặc
  class-loading xảy ra **giữa** cửa sổ đo, không phải thiếu warmup.
- **Vì sao đáng lo:** một test allocation flaky sẽ đỏ ngẫu nhiên trong CI, và phản xạ tự
  nhiên là bỏ qua nó — lúc đó gate mất giá trị. Nhưng sửa bằng cách nới ngưỡng 0 thành
  "ít hơn N byte" sẽ phá đúng hợp đồng mà test đang bảo vệ.
- **Đã sửa 2026-11-11 (commit `4ab92c5`).** Thay một cửa sổ 2000 bước bằng **8 cửa sổ × 500
  bước**, mỗi cửa sổ phải đúng 0. Hợp đồng không đổi — đây là làm phép đo **mạnh hơn**:
  deopt rơi vào cửa sổ nào thì cửa sổ đó đỏ và **được đặt tên**, thay vì làm hỏng một con số
  duy nhất mà không thấy nguyên nhân.
- **Đo:** 10/10 lần chạy JVM mới đều pass. Mutation 2 chiều đều bắt: allocate **mọi** bước →
  đỏ ở warmup (`quietBatches expected 3, was 0`); allocate **mỗi 3000 bước** → đỏ ở cửa sổ,
  nên allocation thưa không lọt qua khe.
- **Giới hạn:** tần suất gốc quá thấp (1 lần trong khoảng 10 lần chạy) để khẳng định từ 10
  mẫu rằng nó sẽ không bao giờ flake lại. Điều chứng minh được là: nếu deopt xảy ra, nó bị
  bắt và bị đặt tên.

## RR-RISK-REPORTS

- **Phạm vi/trạng thái:** verification/performance; **đã đóng 2026-11-11** — không còn là
  risk mở, mà là một quy tắc thường trực.
- **Nội dung (giữ nguyên, vẫn đúng):** report có thể thuộc source/task/filter khác; mtime
  gần đây không chứng minh suite đầy đủ cho working tree đang phân tích.
  Visual/GPU/shader-pack/network/performance **không** suy ra được từ unit/compile.
- **Vì sao đóng:** điều risk này cảnh báo đã xảy ra đúng như vậy và được sửa trong phiên
  này. Trong lúc 3.299 test + 2 ngưỡng coverage + 2 job CI đều xanh, hai lỗi thị giác vẫn
  tồn tại: probe distortion đỏ vì **tiêu chí sai**, và **không có probe volume nào** nên
  rò rỉ depth trong `BasicRenderBackend` không ai thấy. Nguyên nhân là coi report xanh của
  tầng unit là bằng chứng cho tầng pixel.
- **Quy tắc thay thế (đã thi hành, không chỉ ghi):**
  `powershell.exe -File dev.ps1 probe` là lệnh **duy nhất** trong repo render client thật
  và so ảnh. Mọi thay đổi render phải chạy nó. Trước mọi pass claim: chạy gate/probe trên
  source cuối, đọc exit/result/skip/filter và artifact mới. Xem
  [VERIFICATION_MAP](VERIFICATION_MAP.md); không cite report cũ thay thực thi mới.

## RR-RISK-HISTORY

- **Phạm vi/trạng thái:** tài liệu/solver branches; **đã đóng 2026-11-11** — câu hỏi mở
  mà nó nêu đã được trả lời bằng dữ kiện.
- **Nội dung gốc (vẫn đúng như quy tắc):** quyết định P7/P8 “KEEP”, repair dates, benchmark
  và số liệu trong tài liệu cũ là **historical claims**. Không coi việc tồn tại class/test
  hoặc checkbox là bằng chứng đã nghiệm thu. Legacy/TypeScript consumer chưa audit đầy đủ.
- **Đã trả lời:** mệnh đề “cloth/rod regular bridge có caller, nhưng không mở rộng kết luận
  sang coupled/rift/fracture” giờ **không còn áp dụng** — cả bốn API đó đã bị xoá. Kiểm
  ngày 2026-11-11: `V2CoupledClothRodInstance`, `V2SpatialRiftInstance`,
  `VoronoiFractureEngine`, `V2SoftBodyCoupler` đều **0 file**, và chỉ còn **2 tham chiếu**,
  cả hai nằm trong javadoc lịch sử của `RiftCutRegressionTest` và `V2ClothInstanceTest`
  giải thích test nào đã port từ đâu — cố ý, không phải caller.
  `V2ClothInstance`/`DynamicXpbdCloth` (đường cloth production) vẫn có caller.
  `VoronoiFractureEngine` khôi phục được từ Git (`git cat-file -e HEAD:...` → OK, 674 dòng).
- **Quy tắc giữ lại:** task chạm standalone/legacy API phải tìm caller theo nhiều cách và
  đọc quyết định gốc; khi cần rationale thì đối chiếu history/owner. Không xoá public
  compatibility surface chỉ từ một text search.

## RR-RISK-SURVEY-LIMITS

- **Phạm vi/trạng thái:** toàn repo; **đóng một phần 2026-11-11** — phần đo được thì đã
  đo, phần còn lại là tuyên bố phạm vi trung thực chứ không phải việc cần làm.
- **Đã đo trong phiên (2026-11-11):** số test từng suite (3.299), coverage dòng
  (core 90,2% / ngưỡng 0,80; runtime 67,4% / ngưỡng 0,67), kích thước code (84.914 dòng
  src, test:src 1,25), direct memory qua 8 chu kỳ (`delta=0`), và **hành vi pixel thật**
  qua hai probe client. GL branch/cleanup: `:runtime:testGl` 35/35 trên RTX 3050 Ti.
- **Vẫn chưa chứng minh (giữ nguyên, không nên suy ra):** mọi numerical formula,
  mọi solver option, hot-path allocation ngoài 5 method trong `:core:allocationTest`,
  vật liệu/UV, **cross-platform determinism** (chưa chạy 2 client khác microarchitecture),
  resolved dependency/JAR boundary, release/deployment/rollback.
- **Quy tắc giữ lại:** mở rộng khảo sát theo nhiệm vụ; dùng direct source, semantic tooling
  nếu có, rồi fresh tests/probes. Xem RR-META-TOOLS trước khi dựa vào công cụ được gọi tên
  trong tài liệu. Danh sách “vẫn chưa chứng minh” ở trên **không** phải nợ kỹ thuật cần
  trả — đó là ranh giới của những gì đã kiểm.

## Drift tài liệu đã xử lý — RR-DOC-DRIFT

Phạm vi: DNA/REPO_MAP/FLOWS; trạng thái **xác minh từ code/config và Git**.

| Claim cũ | Nguồn đối chiếu và thay đổi tài liệu |
|---|---|
| DNA ghi `.git` absent / revision UNKNOWN | Git rev-parse/branch/status thành công; sửa identity/metadata, giữ caveat dirty tree. |
| DNA/FLOWS/REPO_MAP nói launcher hardcode JDK | Các launcher multiplayer, multiplayer-wake, wake-render gọi `launcher_common.find_java_21`; sửa hướng dẫn, giữ prerequisites về classes/args/world/graphics. |
| “Complete” inventory và source roots cũ | Đếm/lập lại từ `rg --files src/core/java src/next/java -g '*.java'`; không đọc build/cache làm code. |
| Raw-state và các resource/render gateway mới chưa có trong map | Thêm RawStateWriter, GPU-particle, custom/procedural mesh và preview admission; giữ distinction diagnostic/durable schema. |
| DNA nói không có word markers | Registry có explicit metric-texture rejection; sửa thành limitation được dẫn nguồn. |

Kiểm tra lại bảng này khi các source/contract được nêu thay đổi; không dùng bảng
như danh sách bug đang mở hoặc bản ghi test pass.
