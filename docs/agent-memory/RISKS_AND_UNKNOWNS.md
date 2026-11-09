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
- **Nội dung:** source render path có thể tồn tại trong khi shipped admission chưa
  bật; distortion/volume có launch preview flags. SPLINE_MESH metric repeat/scroll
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

- **Phạm vi/trạng thái:** server API/network; **chưa xác minh** gameplay authority.
- **Nguồn đã xem:** `ServerVfxPlayback`, `EffectSpawn`, `VfxPayloads`,
  `SyncServerState` và `SyncClientScene` theo FLOWS §§6–7.
- **Nội dung:** đã truy vết timeline/audience và client VFX reconstruction;
  chưa khảo sát một server gameplay simulation cho projectile/collision/damage.
  Không biến điều này thành khẳng định cả repo không có gameplay hoặc server
  “không mô phỏng gì”. Design plans không tự là implementation.
- **Giải quyết/kiểm tra lại:** khi task thêm gameplay field, trước tiên xác định
  ai quyết định vị trí/va chạm/sát thương và payload mang state/input nào;
  theo server caller và consumer, xác nhận hành vi với người dùng khi contract còn mở.

## RR-RISK-COUPLING

- **Phạm vi/trạng thái:** Core playback; **chưa xác minh** — không có test canh.
- **Nguồn đã xem:** `FluidSolidCoupler`, `FluidCouplingSpec`, `SoftBodySpec.couplingGroup`,
  `HalfEdgeFluidSurface`, `CoreParticlePlayback` (fluid advance), `PlaybackEngine` (tick order).
- **Nội dung:** `soft_body.coupling_group` và `fluid.coupling.group` đều decode được và
  tồn tại trong spec, nhưng không chỗ nào trong `src/core/.../playback/` đọc chúng. Một
  definition khai báo cặp group khớp nhau vẫn mô phỏng hai vật thể độc lập, không có
  chẩn đoán. `FluidClothCouplingContractTest` **không** khóa hành vi này: case
  `playbackDoesNotConsumeTheAuthoredCoupling` kết thúc bằng `assertTrue(true)`.
- **Đã thử và thất bại:** nối `FluidSolidCoupler` vào tick (chèn giữa fluid advance và
  `meshes.stepTo`) chạy được — đo 584 lần giải contact, 24 hạt, 976 tam giác —
  nhưng cloth dịch chuyển **đúng 0.0**. Chưa tìm ra nguyên nhân (nghi constraint
  projection hoặc contact state trong `DynamicXpbdCloth.step` ghi đè
  `commitCoupling`). Toàn bộ wiring đã revert; không để lại code chưa chứng minh.
- **Giải quyết/kiểm tra lại:** cần scenario phân biệt được coupled vs uncoupled bằng
  vị trí cloth đo được, rồi mới nối lại. Bất kỳ thay đổi nào vào
  `DynamicXpbdCloth.step()` ảnh hưởng **mọi** cloth V2, nên cần quyết định của người
  dùng trước.

## RR-RISK-DIRECT-MEMORY

- **Phạm vi/trạng thái:** Core + Runtime; **rủi ro thật, chưa xử lý** — không có test canh.
- **Nguồn đã xem:** `MeshFrameBuffer`, `ComputeBufferLayout`, `DynamicMeshRenderBuffer`,
  `DynamicTubeRenderBuffer`, `QuadricDomeMeshBuffer`, `DistortionGlState`,
  `DistortionRenderPipeline`, `VolumeSliceGlPass`, `PlaybackEngine`, `CoreEffectInstance`.
- **Nội dung:** 12 site `ByteBuffer.allocateDirect`, **0** cơ chế release (`Cleaner`, `free()`,
  `invokeCleaner`, `Unsafe` — tìm cả bốn cách, không có kết quả). Direct buffer không được
  JVM heap quản lý nên chỉ thu khi finalizer của `DirectByteBuffer` chạy, mà điều đó không
  được đảm bảo. Mỗi đường thì đều là field khởi tạo một lần, không phải allocate mỗi frame —
  vấn đề là số instance, không phải tần suất.
- **Số đo (2026-11-10):** `MeshFrameBuffer.Entry()` mặc định `this(256, 512)`, mỗi entry
  `256*4 + 512*4 = 3072` byte; 32 entry mặc định = **98.304 byte ≈ 96 KB** direct cho mỗi
  `MeshFrameBuffer`. `PlaybackEngine` giữ đúng một cái, và `CoreEffectInstance` tạo engine
  mỗi instance. 1.000 effect instance ≈ **93,8 MB** direct; 10.000 ≈ **937,5 MB**.
- **Giải quyết/kiểm tra lại:** cần `Cleaner` (hoặc `MemoryUtil.memFree` nếu chấp nhận LWJGL
  trong Core — hiện Core không được phép) gắn vào vòng đời instance, hoặc tái dùng một
  `MeshFrameBuffer` cho nhiều engine. Cả hai đổi contract vòng đời của 7 class, nên cần quyết
  định trước. Đo lại bằng cách đếm `new MeshFrameBuffer(` trong `src/` (hiện 1) và đọc
  `Entry()` để lấy hằng số.

## RR-RISK-REPORTS

- **Phạm vi/trạng thái:** verification/performance; **chưa xác minh** tình trạng
  test/coverage/visual/network/allocation hiện tại. **Xác minh bằng chạy** chỉ cho
  việc file report có sẵn khi đọc metadata ngày 2026-11-04.
- **Nguồn:** `core/build/test-results/{test,allocationTest}`,
  `runtime/build/test-results/{test,testGl}` và
  `{core,runtime}/build/reports/jacoco/test/jacocoTestReport.xml` tồn tại khi kiểm kê.
  Không nhập số test, tỷ lệ coverage hoặc kết quả từ các XML đó vào bộ nhớ.
- **Nội dung:** report có thể thuộc source/task/filter khác; file mtime gần đây
  cũng không chứng minh suite đầy đủ cho working tree đang phân tích.
  Visual/GPU/shader-pack/network/performance không được suy ra từ unit/compile.
- **Giải quyết/kiểm tra lại:** trước mọi pass claim, chạy gate/probe phù hợp trên
  source cuối, xem exit/result, skip/fallback/filter và artifact mới. Dùng
  [VERIFICATION_MAP](VERIFICATION_MAP.md), không cite report cũ thay thực thi mới.

## RR-RISK-HISTORY

- **Phạm vi/trạng thái:** tài liệu/solver branches; **chưa xác minh** lý do lịch sử.
- **Nguồn:** DNA §§9, 15, 40, 54–55; REPO_MAP core/v2 route matrix;
  `docs/plans/`, `CORE_AUDIT_SYNTHESIS.md`, `source-provenance.json`.
- **Nội dung:** các quyết định P7/P8 “KEEP”, repair dates, benchmark và số liệu
  trong tài liệu cũ là historical claims. Lượt này giữ lại nội dung đó, không coi
  việc tồn tại class/test hoặc checkbox là proof đã nghiệm thu. Cloth/rod regular
  bridge có caller; không mở rộng kết luận sang coupled/rift/fracture API chỉ vì
  cùng package. Legacy/TypeScript consumer absence chưa được tái audit đầy đủ.
- **Giải quyết/kiểm tra lại:** task chạm standalone/legacy API cần tìm caller theo
  nhiều cách và đọc quyết định gốc; khi cần rationale phải đối chiếu history/owner.
  Không xóa public compatibility surface chỉ từ một text search.

## RR-RISK-SURVEY-LIMITS

- **Phạm vi/trạng thái:** toàn repo; **chưa xác minh** ngoài gateways đã chọn.
- **Nguồn đã xem:** build, entry/owner/caller và focused tests trong REPO_MAP/FLOWS.
- **Nội dung:** chưa chứng minh mọi numerical formula, solver option, hot-path
  allocation, GL branch/cleanup, vật liệu/UV hoặc cross-platform determinism.
  Chưa xác minh resolved dependency/JAR boundary, release/deployment/rollback.
  Chưa xác nhận agent khác đã đọc bộ nhớ hoặc có server-memory retrieval.
- **Giải quyết/kiểm tra lại:** mở rộng khảo sát theo nhiệm vụ; dùng direct source,
  semantic tooling nếu phiên sau có, rồi fresh tests/probes. Xem RR-META-TOOLS
  trước khi dựa vào công cụ được gọi tên trong tài liệu.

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
