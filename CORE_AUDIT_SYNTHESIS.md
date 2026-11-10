# Kiểm toán Core và cầu nối Runtime — trạng thái bằng chứng

Tài liệu này phân loại lại 54 đề mục của bản audit trước theo source và các
regression hiện có. **54 đề mục không đồng nghĩa 54 lỗi đã chứng minh.** Các
kết luận “kiểm chứng 100%”, số dòng mã chết, mức P0/P1 và lộ trình sửa hàng loạt
không còn được dùng làm căn cứ thực thi. Đọc source/caller và tái hiện đúng
đường chạy trước khi sửa. Quy tắc dự án nằm trong [AGENTS.md](AGENTS.md).

## Phạm vi và cách đọc

- **Xác nhận source:** công thức, guard hoặc caller hiện có chứng minh nhận định
  hẹp; không tự chứng minh ảnh hưởng hình ảnh, hiệu năng hay nguyên nhân lịch sử.
- **Có regression:** test hiện có kiểm tra hành vi nêu tên. Chỉ báo pass khi đã
  chạy mới và đọc kết quả; test characterization ghim hành vi hiện tại, không
  khẳng định hành vi ấy là contract đúng.
- **Bác bỏ/thu hẹp:** nhận định cũ trái source hoặc suy rộng vượt phạm vi test.
- **Chưa chứng minh:** cần repro, caller hoặc phép đo; không xếp thành lỗi xác nhận.

Số test, coverage và thời gian chạy thuộc kết quả của lần kiểm chứng cụ thể,
không phải hằng số của dự án. Git bắt đầu từ baseline hiện tại; nó không tự
khôi phục lịch sử trước baseline để xác nhận “code gốc”, “chỉ sửa một file”,
một lần revert, hay lý do giữ một implementation.

Tài liệu `docs/audit/CORE_AUDIT_REPORT.md` (audit chỉ-đọc-source ngày 2026-11-08)
đã được **bỏ khỏi cây tài liệu** ngày 2026-11-09: phần lớn mục trong đó đã được
vá sau thời điểm ghi, và §8 của nó dán lại code trùng với bản vá sẵn có. Bản gốc
được giữ ở `.tmp/backups/core-audit-report-20261109/` (đã gitignore) để tra cứu,
không phải nguồn trạng thái. Danh mục đang mở nằm ở trang này.

## Những hành vi có regression bảo trì

[DesignAnomalyInvestigationTest][investigation] có tám test, với phạm vi sau:

| Test | Hành vi thực sự kiểm tra | Giới hạn kết luận |
|---|---|---|
| `nestedNormalizeIsRejectedInsteadOfSilentlyIgnored` | Normalize lồng ném `CORE_EXPR_NORMALIZE_NESTED`; normalize ở gốc cho `(0.6, 0.8, 0)` | Không tái dựng được code trước sửa chỉ từ source hiện tại |
| `invalidGeometryParameterIsRejectedBeforeCommit` | Cube size 200 bị từ chối; frame vẫn đọc được | Test lấy mốc thời gian sau exception nên chưa chứng minh thời gian trước/sau lỗi bất biến; không kiểm Pyramid |
| `snapshotDoesNotMutateAuthoritativeState` | Ba lần snapshot particle ở cùng tuổi cho checkpoint JSON không đổi | Một fixture particle, không phải mọi snapshot/mesh hoặc mọi render pass |
| `tearStrainCurrentlyMeansRelativeStrainNotStretchRatio` | Ngưỡng 1.5: fixture 2.2× không rách, 2.7× rách | Characterization v2, chưa lựa chọn contract mới |
| `rodInverseMassUsesTotalMassPerNodeConvention` | N=4, mass=2: inverseMass node tự do bằng 2; node ghim bằng 0 | Test accessor, chưa đo ảnh hưởng constraint tới hội tụ/cân bằng |
| `publicRestoreRejectsForeignCheckpoint` | JSON cùng definition phục hồi tuổi; JSON definition khác bị từ chối | Không phải fixture fluid WCSPH/PBF 16 hạt |
| `v2ClothNowFailsFastBeyondSubstepBudgetLikeV1` (đổi tên sau G4; tên cũ `v2ClothHasNoSubstepBudgetWhileV1FailsFast`) | v1.step(70) ném `CORE_CLOTH_STEP`; v2.step(70) giờ cũng ném `CORE_MESH_STEP` (trần 4096 do G4 thêm) | 4200 bước theo công thức `ceil(70*60)`; không dùng thời gian cũ làm benchmark |
| `clothSetAnchorResetsVelocityOnlyBeyondTeleportThreshold` | Fixture cloth giữ vận tốc khi dời anchor 2, reset khi dời tiếp tới 12 | Không test đúng điểm bằng ngưỡng, toàn bộ rod hoặc mọi trạng thái cloth |

## Contract còn khác nhau trong source

### Tear strain — ĐÃ ĐÓNG bằng quy ước biên giới (2026-10-23, G1-CONTRACT)

[SoftBodySpec][soft] công bố stretch ratio; chuyển đổi `ratio - 1` sang
relative strain diễn ra **đúng một lần tại biên giới playback**
([CoreMeshPlayback][mesh-playback] cho cloth, `V2RodInstance.initFromSpec`
cho rod). [XpbdClothSolver][cloth-v1] vẫn là route legacy so `length/rest`
với ngưỡng — hai route giữ semantics riêng, không còn "cùng 1.5 nghĩa là
hai ngưỡng" trong cùng một đường đi. Regression: CoreMeshPlaybackTest
(authored 1.5 rách tại 1.51× rest). Đối chiếu [DNA.md](DNA.md) C2.

### Khối lượng rod — ĐÃ ĐÓNG (đối chiếu 2026-10-24)

[XpbdRodSolver][rod-v1] trước đây trả inverse mass `nodes/mass` ở accessor
nhưng constraint dùng `1/mass`. Sửa đã chốt: [distanceConstraint][rod-v1]
hiện gọi `inverseMass(a)/(b)` (`XpbdRodSolver.java:65`) — một convention
duy nhất, không còn hai số để lựa chọn. Phân biệt nhánh legacy với solver
[BranchingCosseratRod][rod-v2] vẫn giữ như khuyến nghị đọc.

### Force fields

Đọc riêng [particle decoder][component-decoder], [geometry parser][geometry-parser],
[ClothSpec][cloth-spec] và [RodSpec][rod-spec]. Khi bỏ `radius`, cả hai decoder
particle dùng 8, còn cloth/rod dùng 64; các parser cùng nhận các type ATTRACT,
REPEL, WIND và những type khác. Sự khác nhau về default được xác nhận trong
source, nhưng chưa quyết định default sản phẩm nào là đúng. Kiểm tra cùng type,
cùng input trước khi so kết quả solver. [FORCE_FIELDS.md](docs/guides/FORCE_FIELDS.md) hướng
dẫn radial fields của particle. Chưa tự chọn 8, 16 hoặc 64 làm default chung.

## Những kết luận cũ phải rút lại hoặc thu hẹp

| Nhận định cũ | Trạng thái theo source hiện tại |
|---|---|
| Normalize lồng vẫn bị bỏ qua âm thầm | Bác bỏ cho code hiện tại: compiler từ chối rõ ràng bằng `CORE_EXPR_NORMALIZE_NESTED` |
| Scratch static dùng chung giữa instance | Bác bỏ: [PlaybackEngine][engine] dùng các mảng scratch `private final` của từng instance |
| Public checkpoint alias mảng live | Bác bỏ cho đường công khai: `checkpoint()` dùng `new PlaybackCheckpoint(this,true)`; `false` thuộc staging riêng khi decode JSON, xem [restore][restore] |
| Coupler bỏ quên toàn bộ vận tốc rod | Bác bỏ cách kết luận từ riêng nhánh else: `CoupledCollisionWorkspace` (source snapshot before its removal) giải va chạm rồi copy cả vị trí và vận tốc tuyến tính về rod; muốn kết luận về vận tốc góc phải có repro riêng |
| `1000.0f` nhân vận tốc fluid | Bác bỏ: [FluidComputeLayout][fluid-layout] ghi giá trị này vào thành phần density; velocity được pack riêng |
| CPU fallback và SPH dùng hai EOS tuyến tính/Tait khác nhau | Bác bỏ: [SphFluidSolver][sph] và đường WCSPH full-spec của [CPU backend][cpu] đều dùng áp suất tuyến tính, khác biệt float/double hoặc solver vẫn cần kiểm tra riêng |
| `catch(Throwable)` trả true giả để bỏ qua lỗi compute | Bác bỏ mô tả đó: [ComputeRegistry][registry] bắt `RuntimeException`/`LinkageError`, dùng staging và gọi CPU fallback; không có bằng chứng mọi failure bị báo success giả |
| Không có state fluid vì không tìm được tên “fluid” | Rút lại: [codec][codec] lưu `particleForceX/Y/Z/Vx/Vy/Vz`; test round-trip cần so cả state tiếp tục ở cùng tuổi |
| Extended math không có opcode | Không giữ kết luận thiếu chỉ từ tên: đối chiếu [ScalarProgram][scalar] và [ExpressionMachine][machine] theo từng phép toán |
| Core V2 chưa nối vào Runtime | Lỗi thời: có [CoreMeshPlayback][mesh-playback] → [MeshFrameBuffer][mesh-frame] → [VdfInstance][runtime-instance] → [DynamicMeshRenderer][mesh-renderer] |
| Có solver hoặc compute registry nghĩa là tính năng GPU/render đầy đủ | Không đúng: GL cloth `stepCloth` hiện trả false; GL full-spec fluid chỉ nhận WCSPH không viscosity/surface tension. Fallback không phải GPU success |
| Cấm custom visual GLSL đồng nghĩa không thể render SDF | Không suy ra được: trích mesh CPU rồi submit vanilla triangles là hướng khác; [FluidSurfacePresentation][fluid-presentation] là consumer mesh fluid có thật, không phải renderer SDF tổng quát |
| GpuParticleSimulator là kernel GPU thừa | Không đúng về bản chất: đây là implementation Java có các đường boids/curl/vortex/surface flow; cần lần caller theo feature trước khi gắn nhãn unused |

## Phân loại lại đủ 54 đề mục

Mã I/III/IV theo nhóm và số thứ tự cũ; D1–D12 là nhóm thiết kế cũ. Bảng giữ
khả năng truy lại đề mục, không giữ các mức độ nghiêm trọng chưa được chứng minh.

### I — 14 đề mục solver

| ID | Đề mục | Kết luận hiện hành |
|---|---|---|
| I1 | Tear strain, plasticity v1/v2 | ĐÃ ĐÓNG (2026-10-23): authored stretch ratio chuyển relative đúng một lần tại biên playback; hai route giữ semantics riêng có chủ đích |
| I2 | Rod inverse mass | ĐÃ ĐÓNG: distanceConstraint gọi inverseMass() thống nhất (XpbdRodSolver.java:65); một convention |
| I3 | Trần substep v2 | ĐÃ ĐÓNG (đối chiếu 2026-10-24): cả hai route V2 có guard fail-fast tương đương — `DynamicXpbdCloth.step` ném `CORE_MESH_STEP` khi vượt `MAX_SUBSTEPS=4096` (:688-691), `BranchingCosseratRod` ném `CORE_ROD_V2_STEP` (:408). Regression hiện hành `v2ClothNowFailsFastBeyondSubstepBudgetLikeV1` ghim cả hai code |
| I4 | setAnchor reset | Chính sách teleport có thật; chưa chứng minh đó là lỗi thay vì chủ đích |
| I5 | Vận tốc rod trong coupling | Nhận định bỏ quên toàn bộ bị bác bỏ bởi workspace; phần góc cần repro |
| I6 | shearCompliance | ĐÃ CÓ consumer + regression định lượng (đối chiếu 2026-10-24): `DynamicXpbdCloth` giải shear qua cờ topology `constraintIsShear`/`edgeIsShear` (shearAlpha áp cho quad diagonal :845); `ClothShearComplianceRegressionTest` kiểm bằng ngưỡng số — rigid (shear=0) kéo về rest 5e-3, hai mức shear cho đáp ứng khác nhau >0.02, đáp ứng cắt độc lập stretchCompliance (0.05). Phạm vi đã phủ: fixture 3×3, một bước, slide ngang hàng dưới; chưa phủ: hướng cắt khác, nhiều bước/tăng dần compliance |
| I7 | Coupler sửa mảng solver | Có truy cập state nội bộ; giả định solver chạy đa luồng và hỏng Verlet chưa được chứng minh |
| I8 | Ba EOS fluid xung đột | Mô tả tuyến tính/Tait sai; PBF và WCSPH là hai lựa chọn solver, không mặc định phải cho cùng quỹ đạo |
| I9 | Clamp/compliance ngưỡng 1000 | Chưa có repro độc lập xác nhận công thức và bước nhảy đã nêu; không sửa từ trích dẫn cũ |
| I10 | Counter profiling chết | Counter công khai không được UI đọc chưa đủ kết luận mã chết; chi phí cần đo |
| I11 | Getter dựng normal | Phân biệt publish/cache với tích phân; cần lần caller và đo rebuild trước kết luận |
| I12 | Workspace tạo XpbdClothSolver legacy | Sai tên implementation: workspace hiện dùng DynamicXpbdCloth với proxy collision mesh; không tự suy ra gấp đôi toàn bộ solver |
| I13 | Ma sát tính hai lần | Cần chứng minh hai nhánh cùng áp dụng trên cùng contact/time; chưa có repro |
| I14 | sliceWithRift trùng lặp và layout split buffer 512 | Giữ riêng nghi vấn trùng implementation/layout giữa hai solver; kích thước buffer không tự chứng minh overflow/crash, cần đầu vào và đường ghi vượt giới hạn |

### II — 12 đề mục thiết kế

| ID | Đề mục | Kết luận hiện hành |
|---|---|---|
| D1 | Song song v1/v2 | Có hai thế hệ implementation; động cơ “giữ để pass test” là UNKNOWN |
| D2 | GL cloth stub | Xác nhận `stepCloth` trả false ở runtime GL backend; CPU fallback vẫn là contract hợp lệ |
| D3 | Đảo 19 lớp/~6300 dòng chết | Rút số liệu tổng hợp chưa tái lập; Core caller, CLI và feature chưa port phải được tính riêng |
| D4 | Capability tắt để né lỗi | Cờ là hợp đồng runtime đích; động cơ né driver/SSBO không có bằng chứng |
| D5 | Model lớn | Quan sát cấu trúc, không tự là lỗi correctness hoặc căn cứ tách public API hàng loạt |
| D6 | Chuỗi ternary compiler | Cần đo/đọc nhánh thực, không giữ số 44 như metric hiện hành |
| D7 | Decoder dài | Quan sát maintainability; không tự suy ra schema engine mới là bản sửa cần thiết |
| D8 | Snapshot làm thời gian chạy nhanh | Không được chứng minh; regression chỉ xác nhận một fixture particle không đổi checkpoint |
| D9 | Cube/Pyramid staging | Cube public update bị chặn qua rebind; Pyramid chưa được tám test kiểm tra |
| D10 | Catch compute báo true giả | Mô tả catch và return sai; xem staging/CPU fallback thực tế |
| D11 | String parameters | Không có benchmark hoặc repro typo; không xếp thành defect đã chứng minh |
| D12 | JaCoCo chỉ chọn 6 lớp | Sai: build có ngưỡng LINE 80% toàn project cộng rule cho 6 lớp; không suy động cơ làm đẹp gate |

### III — 14 đề mục playback/lifecycle

| ID | Đề mục | Kết luận hiện hành |
|---|---|---|
| III1 | Snapshot error status | Cần repro đúng overload/exception; chưa kết luận từ số dòng cũ |
| III2 | Snapshot nhân trail mỗi pass | Một fixture có checkpoint bất biến; các trail dùng chỉ số sample/time; chưa chứng minh nhân bản mỗi pass |
| III3 | advanceParticleSimulation quên mesh | API particle không tự có nghĩa advance toàn graph; mesh được hook vào phase integration trong PlaybackEngine |
| III4 | Checkpoint alias mảng | Public checkpoint copy arrays; staging false không phải buffer live của caller |
| III5 | Cube/Pyramid validation | Trùng D9; không đếm thành lỗi hành vi thứ hai |
| III6 | Sáu private wrapper chết | Chưa tái lập số lượng/call graph; không xóa theo số dòng cũ |
| III7 | computeForceIntegrationActive vô dụng | API deprecated là compatibility no-op theo thiết kế; không bật lại blanket integration bypass |
| III8 | SCRATCH static cross-talk | Bác bỏ: không có mảng static được báo cáo |
| III9 | Vòng package gây lỗi | Cần dependency cycle cụ thể và hệ quả; không suy từ wildcard imports |
| III10 | Snapshot allocation vi phạm tick | API immutable snapshot chủ động allocate; đường buffer tái sử dụng và caller hot path phải được đo riêng |
| III11 | Checkpoint copy/zero fallback | Cần kiểm schema migration/validation hiện hành; chưa có lỗi độc lập |
| III12 | Nhiều epsilon làm lệch đồng hồ | Khác dung sai theo đại lượng không tự là lỗi; cần invariant/time-boundary repro |
| III13 | dt/1000 nhân vận tốc | Nhận định nhân vận tốc bị bác bỏ; density và velocity là kênh khác nhau |
| III14 | Restore không kiểm version | Memory checkpoint và JSON là hai contract; có definition/layout guards, chưa có repro public overflow |

### IV — 14 đề mục model/definition/expression

| ID | Đề mục | Kết luận hiện hành |
|---|---|---|
| IV1 | Normalize lồng bị bỏ qua | Code hiện tại reject rõ; có regression cho root/nested |
| IV2 | Force fields radius 8/64 | Default particle 8, cloth/rod 64 có thật; chưa chọn giá trị chung hay chứng minh mọi field cần cùng default |
| IV3 | Reparse parameters gây frame drop | Rebind có parse/serialize; chưa đo frame drop, không phải thao tác animation mỗi frame |
| IV4 | CustomMesh thiếu layout | Bác bỏ: InstanceLayoutContract có nhánh CustomMeshGeometry |
| IV5 | Extended math thiếu opcode | Không giữ kết luận chung; đối chiếu opcode/executor cụ thể |
| IV6 | Model God Object | Trùng D5, là quan sát maintainability |
| IV7 | Ba biểu diễn Definition gây drift | Nhiều representation có thật; cần key/default lệch cụ thể để chứng minh bug |
| IV8 | Parse executableJson 12 lần | Chưa tái lập số lượng theo một lời gọi; cần trace/measurement |
| IV9 | Fold/runtime math lệch | Cần biểu thức, input và tolerance cụ thể; chưa có repro |
| IV10 | Batch VM fallback | Fallback có thể là contract đúng; chưa có lỗi kết quả hoặc số đo chi phí |
| IV11 | Nhiều radius range | Các radius có ý nghĩa vật lý khác nhau; không tự thống nhất domain |
| IV12 | Aerodynamics copy-paste 10 lần | Chưa tái lập số lượng/lỗi; không dùng làm lý do thay schema ngoài phạm vi |
| IV13 | Một epsilon thay mọi hằng | Rút đề xuất; thời gian/khoảng cách/normalization cần dung sai theo đại lượng |
| IV14 | Authoring mutate JSON caller | Helper có ghi JSON, nhưng cần lần public parser/copy ownership để chứng minh mutate object caller thực |

## Tích hợp Core–Runtime hiện có

Runtime compile against Core và nhúng `dev/archetype/vfx/core/**` qua
`coreBundle`/`unpackCore` trong [runtime/build.gradle](runtime/build.gradle).
Core mesh owner tạo cloth/rod V2, snapshot vào buffer trung lập; Runtime giữ hai
mesh frame rồi submit triangles bằng shader vanilla. [Manifest production][capabilities]
hiện công bố 21 geometry kinds — 7 gốc (BILLBOARD,
SPHERE, CUBE, DIRECTIONAL_HULL, RIBBON, CLOTH, ROD) + 5 basic port (PYRAMID, CONE,
ANNULUS, ARC_BLADE, RING_SHELL, 2026-10-24) + SPLINE_MESH (G4, 2026-10-25) +
CUSTOM_MESH (G6-A) + PARTICLE_FIELD (G6-B) + ELECTRIC_ARC_FIELD (G6-C) +
GPU_PARTICLE (G6-D, Subset 1) + METABALL_MESH (G6-E) + SDF_MESH (G6-F) +
DISTORTION_WAVE (G6-G) + VOLUME_FIELD (G6-H).
`DISTORTION_WAVE` và `VOLUME_FIELD` **đã có** trong manifest kể từ 2026-11-10, cùng
`distortionVectorBuffer=true`, nên normal admission nhận cả hai geometry kind.
`volumeFieldV2` vẫn `false`: đó là feature flag riêng của đường volume V2, không phải
điều kiện để `VOLUME_FIELD` được admit. Trước 2026-11-10 hai kind này vắng khỏi manifest
và normal admission từ chối chúng; câu đó giờ đã cũ.
Đây là trạng thái capability, không phải bằng chứng hai đường source còn ở giai đoạn
thiết kế: G6-G có logic đã được nghiệm thu ngoài client và opt-in dev preview; G6-H
đã có đường source được nối qua Core/Runtime nhưng chưa qua nghiệm thu Minecraft.
Các basic port có
`geometryPlane=true` (2026-10-24): normal admission (registry → manager →
quality → submission) nhận cả XY/XZ/YZ cho annulus/arc/shell, có regression
qua đường thật (`GeometryPlaneCapabilityTest`) và guard riêng cho target
`geometryPlane=false` vẫn reject đúng diagnostic. Nghiệm thu HÌNH ẢNH plane
chưa chạy — không suy từ logic test. Material dynamic mesh nhận
OPAQUE/ADDITIVE và từ chối ALPHA.

SPLINE_MESH (G4 nghiệm thu logic 2026-10-25) là SUBSET có giới hạn: renderer
nhận control points tĩnh lẫn động (uniform), mọi section shape,
width/depth/twist qua programs (ripple là cấu hình số tĩnh), adaptive
sampling tĩnh, caps, seed; reject rõ 4 nhóm chưa port — wave displacement,
section_morph, texture metric, adaptive+d dynamic control points — với
diagnostic từng field, và trần 65.536 vertex màu/component gồm caps (policy
Runtime). Đường dữ liệu đọc sample Core đã evaluate (splineControlPoints +
presentation channels); template cache LRU theo geometry; frame state sở hữu
theo component-row; count provider truyền tham số (không ThreadLocal). Số liệu
logic gate của lượt G4 (2026-10-25, `:core:check` + `:runtime:test`
--rerun-tasks) là **lịch sử**: Core 1.507 test + Runtime 816 test, 0 lỗi/skip,
exit 0, 18/18 task thực thi. Không tái lập được từ working tree hiện tại và
không được trích như trạng thái hiện hành — tree hiện có thêm module `:gameplay`
và số test đã khác (đọc XML `build/test-results` mới nhất thay vì con số này).
KHÔNG claim zero-allocation cho đường spline (chỉ verified quality planning
với provider bound trên scene không spline = 0B; spline-path chưa đo riêng).
Client visual chưa kiểm.

Các gói G6 nghiệm thu LOGIC (không claim visual/FPS/zero-alloc đã đo):
- **G6-A CUSTOM_MESH** (2026-10-26): preflight OBJ thật (ObjTokenizer) +
  binding per-definition với last-valid retention (assertSame cả definition
  lẫn mesh), bake batch một-lần-mỗi-apply qua factory inject, restore adapter
  đồng bộ snapshot; ranh giới: ObjLoader/MTL client thật chưa kiểm (headless
  fixture-only), client visual chưa kiểm.
- **G6-B PARTICLE_FIELD** (2026-10-26): sampler SplitMix64 + 9 tổ hợp
  shape×trajectory giải tích; quality stride LOD (1/2/4) + reserved==submitted
  qua bridge production; bounds meander-drift + corner padding qua
  TransformAssembler chung; restore bit-identical.
- **G6-C ELECTRIC_ARC_FIELD** (2026-10-26): generator 3 phân phối +
  surface-follow an toàn (basis trực chuẩn + chiếu hồi quy), dual-pass
  Core/Glow 8 đỉnh/quad-slot, Junction Pinning LOD; guard OPAQUE + trần
  65.536 tại stride 1.
- **G6-D GPU_PARTICLE Subset 1** (2026-10-26): exclusion rule vs
  particle_simulation; render snapshot theo tick (không theo getter), restore
  sync cả hai pool; quality mask riêng key emitter×particle với DENSITY cull
  per-particle; GPU tail Core-owned (hết lifetime đúng giờ); bounds max
  authored-key trong dải tuổi nội suy (narrow peak mutation đỏ→xanh);
  fraction/opacity tách qua bridge sampleAndSubmit.
- **G6-E METABALL_MESH / G6-F SDF_MESH** (Anti, nghiệm thu theo gói riêng):
  banner đã update trong capability; chi tiết bằng chứng theo handoff tương ứng.
- **G6-G DISTORTION_WAVE**: logic và opt-in dev preview đã có coverage; manifest
  production vẫn tắt `distortionVectorBuffer` và không liệt kê geometry kind, nên
  normal admission còn UNSUPPORTED. Không suy từ capability tắt rằng cần mở lại
  thiết kế distortion. Preview dùng `-PdistortionPreview` trên client development.
- **G6-H VOLUME_FIELD S1**: Core cung cấp [VolumeSupport], [VolumeDensity] và
  [VolumeOptics]. Runtime nối [VolumeSubsetPolicy], [VolumeSliceInput],
  [VolumeSliceBatch], [VolumeSlicePayload], [VolumeRenderPipeline] và
  [VolumeSliceGlPass] với quality, bounds, registry và [BasicRenderBackend]. Batch
  dựng common U/V/Z lattice có LOD theo ngân sách, cộng `sigma`/`j` của các row
  rồi tích phân mỗi node/slab một lần. Đường runtime giới hạn 16 component,
  16.384 lượt density dự kiến và 32.768 đỉnh phát; giữ các row có khóa
  `(instanceSequence, componentId)` nhỏ nhất nếu vượt capacity, không xóa cả batch.
  Anchor của từng support được giữ khi vừa ngân sách; các support nhỏ vẫn có thể
  bị lấy mẫu thưa khi toàn cảnh vượt ngân sách anchor. Các guard dữ liệu/camera
  không hợp lệ vẫn từ chối batch. Pipeline tái dùng CPU storage; GL pass tải cả
  hai tập thuộc tính một lần mỗi batch, rồi vẽ theo offset của từng lớp. GL pass
  cùng staging resources thuộc backend và được tạo khi cần. Submit dùng
  vanilla `position_color` với float Color: far-to-near, attenuation (`alpha=1-T`)
  rồi emission (RGB kẹp LDR). Manifest vẫn tắt `volumeFieldV2` và không liệt kê
  `VOLUME_FIELD`, nên normal admission còn UNSUPPORTED. Preview dùng
  `-PvolumePreview` trên client development. Nghiệm thu trong world Minecraft
  còn mở, gồm cảnh nhiều volume và chi phí frame thực tế. Không suy kết quả unit
  hoặc GL offscreen thành visual PASS, zero-allocation hay FPS trong world.

Đây là đường source có thật, không phải xác nhận đã hoàn tất mọi tiêu chí trong
[kế hoạch mesh](docs/plans/reference/DYNAMIC_MESH_VANILLA_IMPLEMENTATION_PLAN.md). Coupled/rift/fracture,
SDF tổng quát, shader pack, multiplayer và tốc độ không được suy ra từ bridge
này. Xem [FLOWS.md](FLOWS.md) và [REPO_MAP.md](REPO_MAP.md).

## Cách xác nhận và việc còn mở

Chạy từ root với JDK21, cache offline và temp theo `dev.ps1`:

```powershell
.\gradlew.bat :core:check --rerun-tasks --offline --no-daemon --console=plain --max-workers=1
```

Đọc kết quả `test`, `allocationTest`, boundary và JaCoCo riêng. Tám test điều tra
không thay cho toàn suite. Fixture fluid phải so public checkpoint round-trip
và bước tiếp tục cho từng solver; không dùng grep tên field làm bằng chứng.
`FluidConsistencyRegressionTest.testCheckpointRestoreFluidDeterminism` hiện có
capacity 16 nhưng burst 2, chỉ dùng WCSPH; không gọi đó là test 16 hạt cho cả
WCSPH/PBF. Phải phân biệt checkpoint JSON bằng nhau với snapshot bit-identical:
`CoreFluidSimulation.sample` nội suy history tạm, còn sau restore có thể đọc state
đã lưu trực tiếp, nên phép toán double ở endpoint có thể khác do làm tròn.
Không chép số 207 suite/1408 test hay coverage của một phiên khác thành số hiện tại.

Từ 2026-11-09, `dev.ps1 test`/`testgl` còn chạy `:gameplay:check` cho module
`:gameplay` (luật kỹ năng thuần Java). Gate Core một mình **không** bao phủ module
này, và `:gameplay` chưa có boundary task tự động tương tự `:core:verifyCoreBoundary`.
Một lượt chỉ chạy `:core:check` không được trình bày như gate project đầy đủ.

**Năm** regression exact-zero chạy trong `:core:allocationTest` không có JaCoCo:
particle, cloth legacy, batch expression, và — từ 2026-11-09 — **hai solver V2**
(`DynamicXpbdCloth`, `BranchingCosseratRod`). `:core:test` loại đúng năm method
này, còn `:core:check` vẫn phụ thuộc cả hai task. Việc thêm V2 quan trọng vì
V2 là đường production thật (`CoreMeshPlayback` → `V2ClothInstance`/`V2RodInstance`),
trong khi cloth legacy chỉ còn là API công khai không có caller production: trước
đó gate exact-zero chỉ canh đường không ai chạy. Lượt thêm V2 phát hiện **warmup
10 frame là không đủ** — cửa sổ đo bắt được 168–216 byte cấp phát do mảng capacity
lazy, tức test đang đo growth chứ không đo steady state; nâng warmup lên 10.000
bước (bằng cloth legacy) và mở rộng cửa sổ đo lên 2.000 bước thì xanh. Đã kiểm
độ nhạy bằng mutation: chèn `MUTATION_SINK = new int[4]` (allocation thoát khỏi
hot path, không bị scalar replacement) làm gate đỏ với 64000 byte; hoàn nguyên
thì xanh lại. Khi JVM không hỗ trợ theo dõi allocation, các method báo **SKIPPED**
qua `Assumptions`, không trả về sớm im lặng. Nguyên nhân các lần allocation
680B/72B trước đây vẫn chưa xác định; cần kết quả đo mới để kết luận về chúng.

Trạng thái từng contract từng được liệt kê "còn mở" (đối chiếu 2026-10-24):

- **Tear strain — ĐÃ ĐÓNG**: authored stretch ratio chuyển relative đúng một
  lần tại biên playback (`CoreMeshPlayback.toRelativeTearStrain`); hai route
  giữ semantics riêng có chủ đích (xem mục Tear strain phía trên).
- **Quy ước mass constraint rod — ĐÃ ĐÓNG**: `distanceConstraint` gọi
  `inverseMass(a)/(b)` thống nhất (`XpbdRodSolver.java:65`); một convention
  (xem mục Khối lượng rod + I2).
- **Semantics/default force field — ĐÃ CHỐT có chủ đích**: hai policy được
  đặt tên (`ForceFieldDecoder.Policy.PARTICLE` radius 8.0 / `MESH` radius
  64.0, seed domain riêng từng policy); đây là policy thiết kế, không phải
  việc "chưa quyết giá trị chung".
- **Chính sách substep — ĐÃ CÓ guard fail-fast**: `CORE_MESH_STEP`
  (`DynamicXpbdCloth.java:690`) và `CORE_ROD_V2_STEP`
  (`BranchingCosseratRod.java:408`) chặn vượt budget 4096 ở cả hai route V2.

Vẫn còn mở thực sự: quyết định coupled-pair snapshot (contract chưa tồn
tại — là quyết định feature, không phải bug); nghiệm thu hình ảnh plane;
K1 và các nhánh theo bảng điều phối kế hoạch bàn giao. K3 đa nền tảng đã đóng
do người dùng bỏ khỏi phạm vi ngày 2026-10-28; chỉ yêu cầu Windows, không ghi
portability PASS. Raw-state capture tiếp tục theo
[kế hoạch độc lập](docs/plans/RAW_STATE_CAPTURE_IMPLEMENTATION_PLAN.md). (Cách migration
asset khi đổi range tear chỉ phát sinh NẾU range đổi — hiện tear đã đóng
một conversion tại biên và không có đề đổi range nào đang mở.) Không âm
thầm clamp/drop simulation steps hoặc thêm một epsilon chung để làm test
xanh. Benchmark sampler SDF là phạm vi riêng: cần
sampler thực, workload/capacity và phép đo; số 4096 vertex/8192 triangle là admission
limit của mesh buffer, không chứng minh sampler/renderer đã đạt hiệu năng.
Với layout hiện tại, payload tối đa một component là
`4096 * 8 * 4 + 8192 * 3 * 4 = 224 KiB` cho vertex/index. Đây không phải trần
bộ nhớ của một pose/instance: `MeshFrameBuffer.Entry.ensureCapacity` còn reserve
padding và tăng dung lượng, Runtime giữ previous/current, solver và scratch có
storage riêng. Không báo 224 KiB là footprint đã đo của toàn bộ cầu nối.

Ý định “16/21 geometry chưa port có chủ đích” và tổng “19 lớp/~6300 dòng chờ
port” chưa được chứng minh bằng snapshot này. Capability cho biết subset được
chấp nhận hiện tại; nó không chứng minh lý do lịch sử hoặc cho phép xóa những
API chưa có caller Runtime. Nhãn experimental/đợi port cần căn cứ riêng.
(Manifest hiện tại công bố 19/21 kinds. Hai kind còn lại có trạng thái khác nhau:
G6-G đã có logic/preview nhưng bị capability production tắt; G6-H đã có đường
source tích hợp nhưng vẫn bị capability tắt và chờ nghiệm thu Minecraft. Không
đánh đồng UNSUPPORTED với “chưa có implementation”.)

[investigation]: tests/core/java/dev/archetype/vfx/core/DesignAnomalyInvestigationTest.java
[soft]: src/core/java/dev/archetype/vfx/core/SoftBodySpec.java
[cloth-v1]: src/core/java/dev/archetype/vfx/core/XpbdClothSolver.java
[cloth-v2]: src/core/java/dev/archetype/vfx/core/v2/physics/DynamicXpbdCloth.java
[rod-v1]: src/core/java/dev/archetype/vfx/core/XpbdRodSolver.java
[rod-v2]: src/core/java/dev/archetype/vfx/core/v2/physics/BranchingCosseratRod.java
[cloth-spec]: src/core/java/dev/archetype/vfx/core/ClothSpec.java
[rod-spec]: src/core/java/dev/archetype/vfx/core/RodSpec.java
[component-decoder]: src/core/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java
[geometry-parser]: src/core/java/dev/archetype/vfx/core/definition/ParticleGeometryParser.java
[engine]: src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java
[VolumeSupport]: src/core/java/dev/archetype/vfx/core/VolumeSupport.java
[VolumeDensity]: src/core/java/dev/archetype/vfx/core/VolumeDensity.java
[VolumeOptics]: src/core/java/dev/archetype/vfx/core/VolumeOptics.java
[VolumeSubsetPolicy]: src/next/java/dev/vdfrunrender/render/VolumeSubsetPolicy.java
[VolumeSliceInput]: src/next/java/dev/vdfrunrender/render/VolumeSliceInput.java
[VolumeSliceBatch]: src/next/java/dev/vdfrunrender/render/VolumeSliceBatch.java
[VolumeSlicePayload]: src/next/java/dev/vdfrunrender/render/VolumeSlicePayload.java
[VolumeRenderPipeline]: src/next/java/dev/vdfrunrender/render/VolumeRenderPipeline.java
[VolumeSliceGlPass]: src/next/java/dev/vdfrunrender/render/VolumeSliceGlPass.java
[BasicRenderBackend]: src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java
[capabilities]: src/next/resources/assets/vdfrunrender/capabilities.json
[restore]: src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointRestore.java
[fluid-layout]: src/core/java/dev/archetype/vfx/core/compute/FluidComputeLayout.java
[sph]: src/core/java/dev/archetype/vfx/core/SphFluidSolver.java
[cpu]: src/core/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java
[registry]: src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java
[codec]: src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointCodec.java
[scalar]: src/core/java/dev/archetype/vfx/core/ScalarProgram.java
[machine]: src/core/java/dev/archetype/vfx/core/expression/ExpressionMachine.java
[mesh-playback]: src/core/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java
[mesh-frame]: src/core/java/dev/archetype/vfx/core/MeshFrameBuffer.java
[runtime-instance]: src/next/java/dev/vdfrunrender/runtime/VdfInstance.java
[mesh-renderer]: src/next/java/dev/vdfrunrender/render/DynamicMeshRenderer.java
[fluid-presentation]: src/next/java/dev/vdfrunrender/render/FluidSurfacePresentation.java
