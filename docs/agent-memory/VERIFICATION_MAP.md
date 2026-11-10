# Bản đồ phạm vi ảnh hưởng và kiểm chứng

Metadata cho các ID dưới đây: [INDEX](INDEX.md#snapshot-và-cách-đọc-bằng-chứng).
**Xác minh từ code/config** về task wiring và vị trí test; **chưa xác minh bằng
chạy** về ứng dụng. Lượt khảo sát không chạy test/build/benchmark/Minecraft/probe.
Đọc body/fixture và guards trước khi coi test phù hợp với thay đổi.

## RR-VERIFY-GATES — Chọn gate theo claim

Nguồn: [dev.ps1](../../dev.ps1), [core/build.gradle](../../core/build.gradle),
[runtime/build.gradle](../../runtime/build.gradle), [AGENTS.md](../../AGENTS.md).
Kiểm tra lại khi task dependencies/source sets/JUnit tags hoặc launchers thay đổi.
Chạy từ root, bằng JDK 21 và dependencies offline đã chuẩn bị.

| Gate / lệnh | Cần nhìn thấy; giới hạn |
|---|---|
| `powershell.exe -File dev.ps1 test` | Core check + gameplay check + Runtime logic tests (loại `gl`, `benchmark`) + runtime JAR; exit, failures và artifact. Không chứng minh GL/visual. |
| `.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1` | Core unit, boundary, coverage verification/report và allocation task. Threshold cấu hình không phải coverage đã đo. |
| `.\gradlew.bat :gameplay:check --offline --no-daemon --console=plain --max-workers=1` | Gameplay-rule JUnit thuần JVM (cooldown, ordering, projectile flight, targets) + `:gameplay:verifyGameplayBoundary` (source reference và runtime classpath). |
| `.\gradlew.bat :core:allocationTest --offline --no-daemon --console=plain --max-workers=1` | Exact-zero allocation assertions, JaCoCo tắt. Xem warmup/fixture; không mở rộng thành mọi workload không cấp phát. |
| `powershell.exe -File dev.ps1 testgl` | Logic/Core/gameplay gate + `:runtime:testGl` + JAR; GL-tagged correctness, benchmark bị loại. Kiểm tra discovery catalog, context/skips/fallback; cần GPU target cho claim phần cứng. |
| `powershell.exe -File dev.ps1 build` | `:runtime:jar`, exit và JAR; không phải toàn bộ test gate. |
| `powershell.exe -File dev.ps1 benchmark` | Explicit Runtime timing tasks; chỉ chạy khi task hiệu năng cho phép. Không chạy trong lượt khảo sát này. |
| `.\gradlew.bat :core:fluidDropBenchmark --offline --no-daemon --console=plain --max-workers=1` | Benchmark Core JVM riêng, chỉ khi task hiệu năng yêu cầu; xem scene/baseline/sample/backend. Không chạy trong lượt này. |

`dev.ps1` cấu hình temp paths và gọi Gradle offline. Nó không thay thế việc xác
nhận executable thật sự là JDK 21. Trạng thái default Java của phiên khảo sát chưa
xác nhận; đừng suy build được chỉ vì tìm thấy executable.

## RR-VERIFY-IMPACT — Thay ở đâu, mở gì, kiểm gì

Mọi Java/runtime behavior change cần project logic gate bên trên, rồi thêm
kiểm chứng hành vi tương ứng. Các test dưới là source landmarks, không phải
complete selection hoặc pass results. Tìm filename qua REPO_MAP/`rg --files`.

| Phạm vi đổi / flow | Mở source và consumer | Test/assertion source để đọc | Thực thi bổ sung khi làm thay đổi |
|---|---|---|---|
| Definition/schema/parameters, LOAD | `Model`, `VdfLoader`, `DefinitionLoader`, `VdfParameterBinding`, `VdfParameterResolver`, `CoreParameterUpdates`, registry/caps | `ParameterRebindContractTest`, `DynamicParameterTest`, `GameplayVdfAuthoringTest`, `TextureDefinitionTest` | Core suite; reload/client nếu đổi admission hoặc resource behavior; network parity nếu đổi replay inputs. |
| Particle lifecycle, TICK | `CorePhaseMachine`, engine callbacks, `CoreParticlePlayback`, `CoreParticleLifecycle`, motion/store/pool/events; runtime collision bridge và tails | `LifecycleAndContractTest`, `ParticleSimulationTest`, `ParticleTrailTest`, `FluidConsistencyRegressionTest` | Core check/allocation cho hot path, project gate; multiplayer parity khi đổi deterministic progression; world/burst probe khi đổi presentation/tails. |
| Checkpoint/state/seek, CHECKPOINT | `CoreCheckpointRestore`, `PlaybackCheckpoint`, codec, `BufferCheckpoint`, `CorePlaybackTimeline`, `RawStateWriter`; bundle runner | `CorePlaybackTimelineTest`, `CheckpointDeltaTest`, `RawStateWriterTest`, `DeterminismBundleTest` | Restore/continue/seek cases và raw capture family; cross-machine bundle runs riêng nếu claim determinism đa môi trường. |
| CLOTH/ROD mesh, MESH | `CoreMeshPlayback`, V2 cloth/rod, `MeshFrameBuffer`, `VdfInstance`, `DynamicMeshRenderer`, bounds/budgets | `CoreMeshPlaybackTest`, `MeshFrameBufferTest`, `DynamicMeshIntegrationTest`, tear/phase-visit regressions | Project gate, client dynamic-mesh/tear probe phù hợp; launcher/probe CPU mode không là compute proof. |
| Fluid/compute, COMPUTE | Core fluid/layout/registry/CPU + GL backend kernels/SSBO/commit; client init/reset/shutdown | `CoreFluidSimulationTest`, `ComputeRecoveryRegressionTest`, `ComputeBoundaryAndBarrierTest`, `FluidComputePingPongTest`, `ComputePlaybackWiringTest` | Project gate, GL correctness khi đổi adapter; fault/fallback/rollback và real backend counters; multiplayer/fluid visual khi path bị ảnh hưởng. |
| Render/geometry/textures, RENDER | `BasicRenderBackend`, `RenderBounds`, `RenderVisibility`, `RenderQuality`, render types/material/texture/flipbook, specialized renderer | `RenderVisibilityTest`, `GeometryPlaneCapabilityTest`, `TexturedSolidGlTest`, `SplineTextureRendererTest`, shape pipeline tests | Logic + target GL gate khi đổi GL path; selected real-client captures/interaction. Shader-pack claim cần đúng pack/environment. |
| Custom/procedural reload, LOAD→RENDER | registry prepare/build/apply, `CustomMeshBaker`, `CustomMeshResources`, `ProceduralMeshCache`, custom/procedural renderers | `CustomMeshProductionFlowTest`, `CustomMeshPipelineTest`, `ProceduralMeshIntegrationTest`, `ProceduralMeshCacheTest` | Reload valid/invalid/removed/overlapping candidate cases; client OBJ bake thật vì fixture bake callback không chứng minh ObjLoader. |
| Distortion/volume, RENDER | shipped caps/guards, `DistortionRenderPipeline`/`DistortionGlState`, `VolumeRenderPipeline`/`VolumeSliceBatch`/`VolumeSliceGlPass`, quality/bounds | `DistortionDefaultAdmissionTest`, `VolumeDefaultAdmissionTest`, distortion production-pass tests, `VolumeIntegrationRegressionTest`, `VolumeSliceGlPassTest` | Target GL và probe/client captures; xác nhận admission mặc định và state restoration. |
| Payload/timeline/replay, NETWORK | `VfxPayloads.Start/Stop/Control`, cùng các record `EffectSpawn` và `VfxTimeline`, server API/state, network registrar, client adapter/scene | `MultiplayerTest`, `MultiplayerControlTest`, `WakeServerRetentionContractTest` | Hai-client parity; wake controls/paused late-join/retention nếu liên quan; không chỉ codec roundtrip. |
| UI/preview/markers, UI | screen/controller, interaction/layout/surface/placement, gizmo projection/marker overlay, sprite batch | `BrowserPlaybackRoutingTest`, `RuntimeBridgeTest` | Panel/world real interaction: sliders, controls, hit regions, gizmos/markers, repeat/reload; routing unit không chứng minh giao diện. |
| Source set/dependency/package | settings/module builds (`core`, `gameplay`, `runtime`), runtime `coreBundle`/`gameplayBundle`/`unpackCore`, Core boundary | build/task definitions; inspect actual JAR/classpath | Core boundary + project gate/JAR; fresh resolved dependency analysis nếu đổi artifact graph. `:gameplay` chưa có boundary task tự động. |

## RR-VERIFY-PROBES — Launcher và điều kiện sau khảo sát

| Lệnh / nguồn | Kiểm tra đầu ra và prerequisites |
|---|---|
| `.\gradlew.bat :runtime:runClient -PworldProbe --offline --no-daemon --console=plain --max-workers=1` | Chọn world/panel/burst flag tương ứng; đọc subscriber trong `tests/client/java` và termination/output thực tế. `dev.ps1 run` chỉ launch. |
| `python tools/run-multiplayer-probe.py` | Đọc `validate_checkpoints` và `validate_client_success`; threshold áp dụng common ticks và từng seed nhóm fluid/water/oil/slime/whip/cloth hiện có. Script/source là chuẩn, không rút thành một số chung. Reports dưới `runtime/build/reports/multiplayer-probe`. |
| `python tools/run-multiplayer-wake-probe.py` | Fresh host/guest controls, equal-age catch-up/late joins và tails; reports `runtime/build/reports/multiplayer-wake-probe`. |
| `python tools/run-wake-render-probe.py` | Fresh captures + telemetry, `runtime/build/reports/wake-render-probe`. |
| `python tools/run-dynamic-mesh-probe.py` / `python tools/run-distortion-probe.py` | Đọc launcher và subscriber được chọn trước; biết CPU override, scene/preview capability và verifier nào đang được dùng. Không coi captures cũ là current evidence. |

Ba launcher multiplayer/wake nói trên dùng
[launcher_common.py](../../tools/launcher_common.py) `find_java_21` (validate major 21).
Cần prepared main/probe classes/resources/embedded Core, ModDev
`clientRunClasspath.txt`, `clientRunVmArgs.txt`, `clientRunProgramArgs.txt`, world
và desktop graphics phù hợp. Scripts có thể tạo/ghi/xóa report và launch process;
đừng import/chạy như một read-only source inspection. Không chạy chúng trong lượt này.

## RR-VERIFY-MAP-EXERCISE — Kiểm tra khả năng dùng bản đồ

Ngày/snapshot như INDEX; trạng thái **xác minh từ code**, không thực thi ứng dụng.
Mỗi câu bắt đầu ở map/flow rồi đối chiếu lại declaration và caller:

| Câu hỏi thực tế | Đường map → source đã đối chiếu | Thiếu sót phát hiện và phần đã bổ sung |
|---|---|---|
| Sửa particle lifecycle cần xem đâu? | REPO_MAP particle/phase rows → FLOWS §3 → engine Runtime callbacks, `CorePhaseMachine.advance`, `CoreParticlePlayback`, lifecycle/motion/pool/store → checkpoint/timeline, runtime tails | Chỉ đọc class tên Lifecycle sẽ bỏ coordinator và checkpoint/raw capture. Đã thêm RR-LIFE-STATE, RR-SNAP-CONTRACT và bảng impact. |
| Thêm field payload có thể ảnh hưởng đâu? | REPO_MAP network → FLOWS §§6–7 → record/validation + codec read/write → server producer/state snapshot → client factory/replay → protocol registrar, tests/probes | Map trước chưa cảnh báo JavaDoc version 2 khác registrar 3; đã ghi RR-RISK-PROTOCOL-COMMENT. Nếu field thuộc gameplay, contract authority vẫn chưa xác minh. |
| Đổi render backend cần kiểm gì? | REPO_MAP render/compute → FLOWS §§4–5 → AFTER_LEVEL caller, `renderPrepared`, bounds/quality/material/batch/cache → reset/close và GL commit/fallback | Chưa đủ chỉ world render: thêm GL gate/selected capture, resource revision/reset/close distinction, custom/procedural, distortion/volume và compute ownership. |
| Reload OBJ/SDF hỏng hoặc chồng nhau đi đâu? | FLOWS §1 → registry `prepare`/`buildProceduralMeshes`, `apply`, `applyCustomMeshSnapshot`; cache epoch và bake callback | Draft trace ban đầu dễ gộp hai bước. Đối chiếu body xác nhận procedural build ở prepare, OBJ bake ở apply; map đã tách và nêu candidate/last-valid coupling. |

Những bài tra cứu này xác nhận các đường nguồn được nêu; chúng không chứng minh
hành vi đã pass hoặc tính đầy đủ của mọi nhánh. Cập nhật bài tương ứng khi owner,
entry, codec, state hoặc test route đổi.

## RR-VERIFY-CHANGE-COST — Khảo sát chi phí thay đổi kiến trúc

Đây là hướng dẫn cho nhiệm vụ khảo sát tiếp theo, **chưa phải kết quả đánh giá**.
Chọn một thay đổi cụ thể trước; không mặc định nhiều file nghĩa là kiến trúc kém.

| Câu hỏi khảo sát | Đường bắt đầu | Bằng chứng cần thu thập |
|---|---|---|
| Thêm một geometry ảnh hưởng những hợp đồng nào? | REPO_MAP render/schema → FLOWS §§1, 4 | Các nơi cần đổi ở decode/admission, bounds, quality, submit; phân biệt đăng ký cơ học với logic phải viết trùng; xác định test đi xuyên đường production. |
| Thêm một field replay có bao nhiêu biểu diễn phải giữ đồng bộ? | REPO_MAP network → FLOWS §§6–7 | Producer → codec → retained state → consumer/late join; ai ghi, ai giữ bản sao, phiên bản nào tương thích và test nào bắt thiếu field. |
| Reload thất bại giữa chừng có làm lệch definition và binding không? | FLOWS §1 → registry/cache | Mốc sở hữu candidate, publication, release; failure path trước/sau commit; fixture ép thứ tự reload và chứng minh state cuối. |

Với mỗi khảo sát, bàn giao ngắn gọn:

1. Hành vi muốn thay và hợp đồng phải giữ, dẫn ID trong DECISIONS.
2. Danh sách file/symbol dự kiến phải sửa **kèm lý do từng nơi**, các bên ghi/đọc
   cùng state, thread/clock và vòng đời liên quan. Đánh dấu phạm vi mới là dự kiến.
3. Một failure scenario cụ thể và oracle kiểm đúng quan hệ đó. Tách test đã chạy
   khỏi test mới đề xuất; không suy rủi ro thành bug đã xác nhận.
4. So sánh giữ cấu trúc với một phương án đổi ranh giới: phần phối hợp giảm được,
   chi phí migration, compatibility và cách rollback. Nêu dữ kiện còn thiếu.

Chỉ đề xuất refactor khi có quan hệ phụ thuộc hoặc hành vi gây chi phí cụ thể;
không dùng số dòng, số file hay tỷ lệ coverage làm kết luận thiết kế. Khảo sát
không tự cấp quyền thay hợp đồng hoặc triển khai tính năng. Ghi phát hiện vào mục
hiện có phù hợp; không tạo thêm báo cáo tổng quan trùng nội dung.
