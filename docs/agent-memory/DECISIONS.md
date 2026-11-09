# Hợp đồng cần giữ và cơ chế hiện tại

Metadata áp dụng cho mỗi ID: [snapshot/ngày/trạng thái](INDEX.md#snapshot-và-cách-đọc-bằng-chứng).
Đây là những lựa chọn thể hiện trong code và quy tắc hiện hành, không phải lịch
sử lý do thiết kế được tái dựng. Khi không có bằng chứng lý do, ghi **chưa xác định lý do**.

Tên file `DECISIONS.md` được giữ để không đứt liên kết; một cơ chế có mặt trong
source không tự trở thành quyết định thiết kế đã được người dùng chốt.

- **Quy tắc bắt buộc:** lấy từ [AGENTS.md](../../AGENTS.md) hoặc quyết định người
  dùng có nguồn. Không tự nới quy tắc trong lượt refactor.
- **Hợp đồng hành vi:** kết quả quan sát được cần giữ, như replay đúng tuổi,
  không publish reload cũ hoặc không commit kết quả compute chưa hợp lệ.
  Đổi hợp đồng cần làm rõ hành vi mong muốn và cập nhật consumer/test tương ứng.
- **Cơ chế hiện tại:** tên lớp, cách chia helper, staging, epoch hay chỗ đặt
  callback là mô tả implementation; có thể đề xuất thay khi chứng minh giữ hợp đồng.

Các đoạn “Phạm vi/nội dung” mô tả cơ chế để nhận diện hợp đồng, không khóa cấu
trúc lớp. Các đoạn “Ràng buộc” cần đọc cùng nguồn quy tắc/consumer, không coi mọi
chi tiết nằm trong đó là bất biến. Trình tự chi tiết duy trì ở [FLOWS](../../FLOWS.md);
owner/symbol duy trì ở [REPO_MAP](../../REPO_MAP.md).

## RR-ARCH-CORE — Core, Gameplay và Runtime

- **Phạm vi/nội dung:** Core định nghĩa và sở hữu tiến triển mô phỏng; Runtime
  cung cấp input Minecraft, quản lý instance và buffers trình bày, rồi render.
  Core-defined buffer không đồng nghĩa Core sở hữu instance của buffer trong Runtime.
  `:gameplay` là module thứ ba: luật kỹ năng thuần Java (cooldown, thứ tự, bay của đạn,
  toán sát thương), chạy trên JVM thường, không phụ thuộc Core/Runtime/Minecraft.
- **Nguồn:** [core/build.gradle](../../core/build.gradle) `VerifyCoreBoundaryTask`,
  [gameplay/build.gradle](../../gameplay/build.gradle) `VerifyGameplayBoundaryTask`,
  [CoreEffectInstance](../../src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java),
  [PlaybackEngine](../../src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java),
  [VdfInstance](../../src/next/java/dev/vdfrunrender/runtime/VdfInstance.java) `tick`, `prepareRender`;
  [AGENTS.md](../../AGENTS.md) Module boundaries.
- **Ràng buộc:** boundary gate quét production references và runtime artifacts; không đem
  Minecraft/loader/Mojang/LWJGL/JOML/runtime dependency vào Core. `:gameplay` có gate cùng
  dạng, và nó cho phép package của chính module (`dev.vdfrunrender.gameplay`) nhưng từ chối
  mọi sub-package — `dev.vdfrunrender.gameplay.runtime` là tầng adapter Minecraft và bị cấm.
  Lý do giữ độc lập được nêu trong quy tắc; lý do chi tiết của từng lớp chưa xác định.
- **Kiểm tra lại:** đổi package/import/dependency, ownership tick hoặc snapshot bridge.

## RR-LOAD-RESOURCE — Admission và reload có candidate state

- **Phạm vi/nội dung:** JSON đi qua lowering/typed validation rồi runtime capability
  và resource guards. Registry publish immutable snapshot; lỗi replacement có thể
  giữ last-valid definition kèm binding/texture. Resource bị xóa là trường hợp khác.
- **Nguồn:** [VdfLoader](../../src/core/java/dev/archetype/vfx/core/VdfLoader.java) `load`, `bind`;
  [DefinitionLoader](../../src/core/java/dev/archetype/vfx/core/definition/DefinitionLoader.java);
  [VdfDefinitionRegistry](../../src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java)
  `prepare`, `buildProceduralMeshes`, `apply`, `applyCustomMeshSnapshot`, `validateInternal`;
  [capabilities.json](../../src/next/resources/assets/vdfrunrender/capabilities.json).
- **Hợp đồng cần giữ:** không publish candidate đã bị lượt reload mới thay thế;
  last-valid definition và binding phải nhất quán. Không kiểm tra feature
  support bằng capabilities flag riêng lẻ. Definition immutable không biến mọi
  parameter thành structural: đọc `VdfParameterBinding`/`CoreParameterUpdates`.
- **Cơ chế hiện tại:** vị trí procedural build, OBJ bake và kiểm epoch được truy
  vết tại [FLOWS §1](../../FLOWS.md#1-resource-input---usable-definition).
  Lý do chi tiết của chia prepare/apply chưa được tái dựng ngoài contract hiện hữu.
- **Kiểm tra lại:** schema/parameter, template, resource mapping, bake/cache,
  retention, capability hoặc thread/epoch publication thay đổi. FLOWS §1.

## RR-LIFE-STATE — Một graph playback và các mốc lifecycle

- **Phạm vi/nội dung:** `CoreEffectInstance.advance` gọi `PlaybackEngine`;
  engine cài `CorePhaseMachine.Runtime` callbacks để xử lý transition/events và
  chia bước theo biên lifecycle/force/mesh/GPU-particle. Ordinary particles giữ
  analytic/RK4; fluid được schedule theo component. Runtime không được bỏ qua
  toàn bộ integration chỉ vì compute backend khả dụng.
- **Nguồn:** [PlaybackEngine](../../src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java)
  constructor, `advance`; [CorePhaseMachine](../../src/core/java/dev/archetype/vfx/core/playback/CorePhaseMachine.java)
  `advance`; [CoreParticlePlayback](../../src/core/java/dev/archetype/vfx/core/playback/CoreParticlePlayback.java),
  [CoreParticleLifecycle](../../src/core/java/dev/archetype/vfx/core/playback/CoreParticleLifecycle.java),
  [CoreParticleMotion](../../src/core/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java),
  [CoreFluidSimulation](../../src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java).
- **Hợp đồng cần giữ:** không kết thúc instance khi presentation tails còn cần
  hiển thị; không advance tự động thêm cho instance do external clock điều khiển.
  Caller và trình tự hiện tại ở [FLOWS](../../FLOWS.md) §§2–3. Buffers dùng lại khác
  immutable snapshot/checkpoint; không đưa diagnostic export vào hot path.
  Chưa xác định lý do lịch sử của cách chia helper.
- **Kiểm tra lại:** clock, event order, spawn/death/collision, phase visit,
  stop/tail, fixed-step hoặc external-clock contract thay đổi. FLOWS §§2–3, 10.

## RR-SNAP-CONTRACT — Restore, seek và diagnostic là ba bề mặt khác nhau

- **Phạm vi/nội dung:** `CorePlaybackTimeline` journal/checkpoint/seek là Core
  facility, khác network `VfxTimeline`. Restore ràng buộc definition/layout.
  Durable JSON checkpoint schema 10 có executionRevision; raw diagnostic stream
  schema 3 giữ typed/raw bits trên immutable checkpoint.
- **Nguồn:** [CorePlaybackTimeline](../../src/core/java/dev/archetype/vfx/core/CorePlaybackTimeline.java),
  [CoreCheckpointRestore](../../src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointRestore.java)
  `decodeCheckpoint`, `restore`,
  [CoreCheckpointCodec](../../src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointCodec.java)
  `encode`, `parseCheckpointJson` (restore orchestration ở `CoreCheckpointRestore`),
  [PlaybackCheckpoint](../../src/core/java/dev/archetype/vfx/core/playback/PlaybackCheckpoint.java) `writeRawState`,
  [RawStateWriter](../../src/core/java/dev/archetype/vfx/core/playback/RawStateWriter.java),
  [BufferCheckpoint](../../src/core/java/dev/archetype/vfx/core/BufferCheckpoint.java) `capture`, `restoreInto`.
- **Ràng buộc:** thêm state cần xem snapshot/restore/codec/raw writer và replay;
  reflection của `BufferCheckpoint` nằm tại checkpoint boundary, không chứng minh
  mọi state mới tự được hỗ trợ. Lý do chọn format/schema cụ thể chưa xác định.
- **Kiểm tra lại:** mutable state/layout/physics law/definition identity hoặc
  determinism capture đổi. FLOWS §9; raw writer/bundle còn có file untracked ở snapshot này.

## RR-COMP-AUTHORITY — Staging, commit và CPU fallback

- **Phạm vi/nội dung:** Core registry mặc định CPU. Client đăng ký GL backend;
  availability phụ thuộc context/capability. Dispatch dùng staging; chỉ kết quả
  hợp lệ được commit. Fluid còn kiểm tra kết quả trước khi publish về Core store.
- **Nguồn:** [ComputeRegistry](../../src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java)
  `register`, `stepFluid`, `stepParticles`;
  [CoreFluidSimulation](../../src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java) `advance`;
  [Gl43ComputeBackend](../../src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java)
  `init`, `stepFluid`, `close`;
  [VdfRunRenderClient](../../src/next/java/dev/vdfrunrender/client/VdfRunRenderClient.java) setup/shutdown.
- **Ràng buộc:** giữ SSBO layout/barriers/ping-pong/readback/state restoration,
  recovery CPU và render-thread cleanup. Đăng ký backend không chứng minh dispatch
  GPU; tên `GPU_PARTICLE` không chứng minh dùng force-compute overload. CPU fallback
  là recovery, không phải kết quả đo GPU. Lý do từng kernel strategy chưa xác định.
- **Kiểm tra lại:** layout/kernel/commit/availability/thread/cleanup đổi. FLOWS §5;
  [RR-RISK-COMPUTE](RISKS_AND_UNKNOWNS.md#rr-risk-compute).

## RR-RENDER-STATE — Trình bày và vòng đời tài nguyên

- **Phạm vi/nội dung:** NeoForge AFTER_LEVEL callback gọi backend;
  instance chuẩn bị/interpolate buffers, visibility/quality chọn geometry,
  render types và batch flush tạo output. GUI marker chạy `RenderGuiEvent.Post`.
- **Nguồn:** [VdfRunRenderClient](../../src/next/java/dev/vdfrunrender/client/VdfRunRenderClient.java)
  `GameEvents.render`, `gui`, `tick`, `shutdown`;
  [BasicRenderBackend](../../src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java)
  `render`, `renderPrepared`, `resetWorld`, `close`;
  [PlaybackRenderTypes](../../src/next/java/dev/vdfrunrender/render/PlaybackRenderTypes.java),
  [VolumeRenderPipeline](../../src/next/java/dev/vdfrunrender/render/VolumeRenderPipeline.java),
  [DistortionRenderPipeline](../../src/next/java/dev/vdfrunrender/render/DistortionRenderPipeline.java).
- **Ràng buộc:** visual shaders vanilla; simulation compute kernels là bề mặt khác.
  Resource revision, world reset và close là các trigger khác nhau; không gộp
  thành một cleanup hook. Kiểm tra bounds/budget/cache/material/submission cùng nhau.
  Shader-pack compatibility và allocation phải đo riêng; chưa xác định lý do mọi pass.
- **Kiểm tra lại:** render entry, geometry/material, viewport/GL state, cache hoặc
  lifecycle tài nguyên đổi. FLOWS §4; targeted render probes, không chỉ compile.

## RR-NET-REPLAY — Server timeline, client reconstruction

- **Phạm vi/nội dung:** server API owner-thread schedule `gameTime + 2`, giữ
  anchor/audience/timeline. `Start/Stop/Control` là server-to-client protocol `"3"`.
  Client tái dựng Core từ spawn/seed/history, external clock, catch-up có budget,
  ẩn khi chưa bắt kịp; stop tombstones chống late Start hồi sinh scene.
- **Nguồn:** [ServerVfxPlayback](../../src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java)
  `play`, `playMoving`, `playAttached`, `tick`;
  [SyncServerState](../../src/next/java/dev/vdfrunrender/network/SyncServerState.java) `tick`;
  [VfxNetwork](../../src/next/java/dev/vdfrunrender/network/VfxNetwork.java) `register`;
  [VfxPayloads](../../src/next/java/dev/vdfrunrender/network/VfxPayloads.java) codecs;
  [ClientVfxNetwork](../../src/next/java/dev/vdfrunrender/client/ClientVfxNetwork.java),
  [SyncClientScene](../../src/next/java/dev/vdfrunrender/network/SyncClientScene.java).
- **Ràng buộc:** server không truyền particle state qua contract này. Gameplay
  trajectory/collision/damage authority là contract riêng, không được đẩy về client
  vì câu “server không simulate VFX particles”. Equal input/resources/age là tiền đề
  replay; không lấy arrival time làm simulation age. Chưa xác định lý do chọn +2.
- **Kiểm tra lại:** payload fields/codecs/protocol, timing, history/parameters,
  anchors/audience, resource identity hoặc simulation law đổi. FLOWS §§6–7.

## RR-UI-PREVIEW — Browser là caller của runtime

- **Phạm vi/nội dung:** F8 mở screen; controller chọn/play/repeat/placement qua
  manager. Placement đổi có thể tạo instance, replay age rồi thay preview cũ.
  Reload gọi resource-pack reload. Đây là preview cục bộ, không tự thành server scene.
- **Nguồn:** [VdfEffectBrowserScreen](../../src/next/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java),
  [VdfPlaybackBrowserController](../../src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java),
  [VdfPlaybackInteraction](../../src/next/java/dev/vdfrunrender/client/VdfPlaybackInteraction.java),
  [VdfPlaybackMarkerOverlay](../../src/next/java/dev/vdfrunrender/client/VdfPlaybackMarkerOverlay.java),
  [VdfGuiSpriteBatch](../../src/next/java/dev/vdfrunrender/client/VdfGuiSpriteBatch.java).
- **Ràng buộc:** giữ controls/sliders, placement/gizmo/marker coordinates và GUI
  batching đồng bộ. Không suy UI correctness từ routing test. Chưa xác định lý do
  mọi lựa chọn layout; source khảo sát không thiết lập một JSON editor tổng quát.
- **Kiểm tra lại:** screen interaction, layout/hit regions, preview routing hoặc
  replay/reload đổi. FLOWS §8; cần panel/world interaction sau thay đổi hành vi.

## RR-BUILD-GATES — Các gate có phạm vi khác nhau

- **Hợp đồng cần giữ:** chọn kiểm chứng theo claim; không dùng logic test thay
  bằng chứng GL/client hoặc dùng coverage cấu hình làm coverage đã đo.
  Bảng lệnh, task wiring và giới hạn được duy trì tại
  [VERIFICATION_MAP](VERIFICATION_MAP.md#rr-verify-gates--chọn-gate-theo-claim).
- **Nguồn:** [dev.ps1](../../dev.ps1), [core/build.gradle](../../core/build.gradle),
  [gameplay/build.gradle](../../gameplay/build.gradle) (`verifyGameplayBoundary`, `-Xlint:all
  -Werror`), [runtime/build.gradle](../../runtime/build.gradle) sourceSets/test/testGl/benchmark
  (`-Xlint:all` không `-Werror`), [settings.gradle](../../settings.gradle),
  [.github/workflows/build.yml](../../.github/workflows/build.yml). Lý do tách allocation khỏi
  JaCoCo được comment build nêu: instrumentation làm đổi allocation quan sát được.
  `:runtime:testGl` **không** nằm trong `:runtime:check` — chỉ `test` được gọi; xem chú thích
  trong AGENTS.md.
- **Kiểm tra lại:** source set, tags, discovery class, task dependencies hoặc
  coverage/allocation wiring đổi. Lệnh và tiêu chí nằm ở VERIFICATION_MAP.

## RR-USER-PERF-DEFER — Tạm hoãn toàn bộ tối ưu hiệu năng (2026-11-07)

- **Quyết định người dùng (2026-11-07, Asia/Bangkok):** "qua các phần còn lại đi .
  giờ chưa phải là lúc phải tối ưu hiệu năng" — tạm hoãn **toàn bộ** công việc tối ưu
  hiệu năng trong phạm vi hiện tại, gồm cả fluid và các gate K1/K4. Quyết định này thay
  chỉ đạo 2026-11-06 (dồn nỗ lực hiệu năng còn lại vào `audit/fluid_drop`); phần chấp
  nhận thực dụng non-fluid của 2026-11-06 vẫn giữ nguyên hiệu lực.
- **Hệ quả:** ưu tiên chuyển sang tính đúng đắn/lifecycle. Candidate fluid hiện hành
  được giữ nguyên, không revert; không chạy benchmark/JFR/CPU/GPU perf trong phạm vi này.
- **Giới hạn:** đây là tạm hoãn, **không** miễn ngân sách và **không** đổi trạng thái
  gate: K1 chưa được chứng nhận/NOT VERIFIED (không có phép đo mới trong phạm vi này)
  và K4 vẫn NONZERO/unmet, không phải exact-zero PASS; không xóa bằng chứng hiện có và
  không thêm tuyên bố hiệu năng nào. Feature backlog (OBJ UV/material, spline
  wave/morph, dynamic SDF, MaterialV4, distortion/volume) nằm ngoài phạm vi này.

## RR-USER-PERF-ACCEPT — Chấp nhận thực dụng hiệu năng non-fluid (2026-11-06)

- **Quyết định người dùng (2026-11-06, Asia/Bangkok):** sau khi tự thử trong client,
  người dùng chấp nhận hiệu năng thực tế hiện tại cho các nhóm đã thử
  `audit/texture_sparks`, `audit/texture_halo`, `test/mesh_cloth`,
  `test/mesh_whip`, `audit/aero_sphere` (namespace `vdfrunrender`) và yêu cầu dừng
  tối ưu hiệu năng thêm cho các nhóm này trong công việc hiện tại.
  `audit/fluid_drop` là nhóm duy nhất bị từ chối; nỗ lực hiệu năng còn lại tập
  trung vào nó. **Câu "dồn nỗ lực còn lại vào fluid" đã bị thay thế bởi
  RR-USER-PERF-DEFER ngày 2026-11-07** — đừng khởi động lại tối ưu fluid/K1/K4 từ
  mốc cũ này.
- **Hệ quả:** tối ưu hiệu năng của các nhóm non-fluid đã thử bị dừng, không mở thêm
  hạng mục tối ưu cho chúng. K4 vẫn là gate hình thức CHƯA ĐẠT: capture
  frozen-workload mới nhất là NONZERO, không phải exact-zero PASS, nên tối ưu K4
  được hạ ưu tiên chứ không được đổi nhãn thành PASS.
- **Giới hạn:** đây là chấp nhận định tính từ kiểm tra tay, không phải benchmark;
  không có số FPS nào được cung cấp, không claim đã đo định lượng hay đã xác minh
  mọi geometry/shaderpack. Không bao gồm feature backlog/distortion/volume chưa thử
  và không phải bằng chứng đạt K1 stress budget gốc. Không đổi budget/protocol/
  physics/workload; các quy tắc đúng chức năng và ownership còn lại vẫn giữ.
