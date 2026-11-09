# Kế hoạch xử lý nợ kiến trúc Core–Runtime

> **Vai trò: tài liệu thiết kế/baseline tham chiếu.** Các tiêu chí nghiệm thu
> trong bản này vẫn cần đối chiếu bằng chứng; vị trí “reference” không có nghĩa
> mọi tiêu chí đã hoàn tất. Công việc hiện hành theo
> [kế hoạch C0–C9](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md).

## 1. Mục tiêu và giới hạn

Mục tiêu là làm cho đường nạp effect, contract Core, khả năng Runtime,
planning, bounds, rendering và kiểm chứng nhất quán. Mỗi geometry được nhận
phải có đường thực thi có thể truy vết, giới hạn tài nguyên và cách kiểm đúng.
Sau đó mới giảm chi phí sửa code ở các owner đang chồng trách nhiệm.

Tài liệu này là kế hoạch; trạng thái đã kiểm của từng phần nằm ở §9. Lượt lập
kế hoạch ban đầu chỉ đọc source và kiểm tài liệu; không build, chạy test Java,
client, benchmark hoặc JFR. Theo yêu cầu hiện hành, triển khai mặc định kiểm logic trước;
không tự chạy benchmark để quyết định hoặc nghiệm thu đợt kiến trúc.

Giữ Java 21, Minecraft 1.21.1, NeoForge 21.1.244 và dependencies đang pin.
Không đưa platform dependency vào Core, đổi shader visual sang GLSL riêng,
thay luật vật lý, hạ ngưỡng test, đổi checkpoint/protocol hoặc làm lại UI.
K1 hiệu năng, K3 matrix và port geometry mới là các nhánh riêng, không được
ghi đóng nhờ hoàn thành kế hoạch này.

## 2. Căn cứ chốt lúc lập kế hoạch và thứ tự ưu tiên

Bảng dưới ghi khoảng hở tại thời điểm chốt thiết kế. Trạng thái sau triển
khai P1/P2 ở §9; không dùng mô tả baseline này thay cho capability hiện hành.

| ID | Nợ đã truy từ source | Tác động | Ưu tiên |
|---|---|---|---|
| D1 | Runtime capabilities còn 7 geometry; thiếu 5 loại backend mới vẽ; geometryPlane=false | Normal resource/API validation từ chối geometry mà direct render probe vẽ được | P0, xử lý đầu tiên |
| D2 | RenderBounds chưa có PYRAMID/CONE/ANNULUS/ARC_BLADE/RING_SHELL; rơi vào unknown | Visibility không cull theo bounds, quality thiếu bounds để chọn LOD theo hình hiển thị | P1 |
| D3 | Hợp đồng hỗ trợ phân tán ở capability JSON, registry, backend, quality và bounds | Thêm loại hoặc sửa material dễ bỏ sót một tầng | P1 |
| D4 | Probe dựng VdfInstance trực tiếp; launchers có đường máy riêng; gate chứa hardware timing | Bằng chứng direct render chưa bảo vệ đường người dùng; kiểm logic và kiểm hardware khó tách | P1 |
| D5 | Registry tự cắt đường file; sphere màu/texture có phần topology lặp | Có ứng viên dùng API game/chung math, phải giữ mapping/UV/winding/batching | P2, thay từng ứng viên |
| D6 | Backend/instance điều phối nhiều presentation đặc thù; lifetime cache thuộc nhiều owner | Thêm feature phải đụng dispatch, planning, bounds và cleanup ở nhiều nơi | P2, theo caller cụ thể |
| D7 | Scalar/batch expression và các tầng decode có contract giao nhau | Rủi ro drift opcode/default/error; chưa đủ căn cứ gọi là lỗi kết quả hiện tại | P2, bổ sung contract coverage |
| D8 | Model.java giữ nhiều public nested contracts; legacy/V2 có caller và khả năng khác nhau | Khó điều hướng, nhưng di chuyển/xóa bừa gây vỡ API hoặc mất feature | P3, migration có điều kiện |
| D9 | Manifest TypeScript trỏ archive không có; tài liệu trạng thái có chỗ cũ | Workflow được mô tả có thể không chạy; dễ nhận định sai khả năng hỗ trợ | P2 cho tài liệu/workflow |

D1 truy theo chuỗi:

1. [capabilities.json](../../../src/next/resources/assets/vdfrunrender/capabilities.json)
   hiện chỉ có BILLBOARD, SPHERE, CUBE, DIRECTIONAL_HULL, RIBBON, CLOTH, ROD.
2. [CoreCompiler.analyze](../../../src/core/java/dev/archetype/vfx/core/CoreCompiler.java)
   từ chối kind ngoài geometryKinds và plane ngoài XY khi geometryPlane=false.
3. [VdfDefinitionRegistry.validate](../../../src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java)
   từ chối các capability entry chưa SUPPORTED.
4. [VdfRuntimeManager.createNode](../../../src/next/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java)
   bind rồi validate trước khi tạo instance.
5. [BasicGeometryRenderProbe](../../../tests/client/java/dev/vdfrunrender/render/BasicGeometryRenderProbe.java)
   load trực tiếp bằng FlightDocuments rồi new VdfInstance, không đi qua bước 3–4.

Đây là kết luận từ đường source, chưa phải regression mới đã chạy. P1 phải
tái hiện bằng test gọi public boundary trước khi sửa; không coi probe cũ sai
ở phạm vi render trực tiếp mà nó thực sự kiểm.

### 2.1 Không dùng lại con số “16/21 chưa port”

Model.GeometrySpec hiện có 21 loại. Phân loại theo source ở thời điểm lập kế hoạch
(số liệu P0–P8 giữ nguyên cho mục đích lịch sử; trạng thái hiện tại xem §8):

| Nhóm | Loại | Trạng thái cần giữ rõ |
|---|---|---|
| 7 loại đã được Runtime khai báo | BILLBOARD, SPHERE, CUBE, DIRECTIONAL_HULL, RIBBON, CLOTH, ROD | Có điều kiện theo material/emitter/topology; không phải mọi tổ hợp đều dùng được |
| 6 loại có emission path mới và đã được nghiệm thu logic (P0–P2 + G4) | PYRAMID, CONE, ANNULUS, ARC_BLADE, RING_SHELL (2026-10-24), SPLINE_MESH subset (G4, 2026-10-25 — wave/morph/texture/adaptive+dynamic bị reject rõ theo scope) | Nghiệm thu hình ảnh plane/spline chưa chạy |
| 8 loại chưa có đường Runtime tổng quát được khai báo | METABALL_MESH, SDF_MESH, PARTICLE_FIELD, DISTORTION_WAVE, CUSTOM_MESH, VOLUME_FIELD, ELECTRIC_ARC_FIELD, GPU_PARTICLE | Backlog tích hợp riêng; Core có type/math không đồng nghĩa Runtime đã hỗ trợ. (6/8 đã port G6-A..F 2026-10-26; còn DISTORTION_WAVE, VOLUME_FIELD) |

GPU_PARTICLE geometry khác optional compute backend đang dùng để tăng tốc
simulation. ELECTRIC_ARC_FIELD khác ARC_BLADE vừa sửa. Không gộp các tên gần
nhau thành một feature hoặc xóa API Core chỉ vì Runtime chưa có caller.

Sau P1: target đã khai báo 12 geometry kinds; năm loại mới được nhận trong
phạm vi material/emitter hợp lệ, annulus/arc/shell ở XY. Flag geometryPlane
vẫn false, chín loại backlog chưa được mở. (Số liệu P1 giữ nguyên như lúc
chốt; trạng thái hiện tại 19/21 kinds — xem cập nhật 2026-10-26 tại §8.)

## 3. Kiến trúc đích

```text
Authored JSON / Quick / templates
  -> Core loader + typed Definition + CoreCompiler capability analysis
  -> Runtime support validation (geometry × emitter × material × plane)
  -> VdfRuntimeManager / normal API admission
  -> Core tick owns authoritative simulation
  -> reusable presentation frames + evaluated ComponentSample
  -> Runtime presentation rules: route / detail / cost / conservative bounds
  -> vanilla geometry submission
```

- Core tiếp tục giữ math, solver, parameter semantics, lifecycle và checkpoint.
- Runtime giữ platform input, attachments, collisions adapter, render type,
  resource ID, interpolation và submission; server không simulate particles.
- Thêm một contract Runtime nhỏ, dự kiến `RuntimeGeometrySupport`, để nhận
  diện subset và tổ hợp hợp lệ. Đây là policy của backend hiện hành, không
  phải plugin registry hoặc một renderer engine mới.
- `capabilities.json` vẫn là contract target trung lập cho CoreCompiler.
  Test đối chiếu contract Runtime với JSON; Core không import policy Runtime.
  Chưa tạo code generation hai chiều hay thêm một nguồn capability thứ ba.
- `BasicGeometryTopology` tiếp tục là owner detail/count cho các loại basic.
  Không gom công thức bounds và emission vào cùng oracle khiến test tự chứng minh.
- Resolve route khi load/bind/prepare hoặc setup binding; dùng primitive,
  reference ổn định và scratch/buffer có owner. Không tạo descriptor/key/lambda
  hoặc collection theo vertex/frame để có kiến trúc “đẹp” hơn.
- Chỉ giới thiệu helper/interface khi có caller thực và giảm số nơi phải sửa.
  Giữ các renderer đặc thù cho wake/fluid/dynamic mesh nếu contract của chúng khác.

## 4. Lộ trình theo cổng

Ưu tiên thực thi: **P0 → P1 → P2**, rồi P3–P7 theo dependency bên dưới, P8
đóng từng nhóm khi có kết quả. Không dùng một spike tùy chọn để chặn fix P1/P2.

| Cổng | Phụ thuộc bắt buộc |
|---|---|
| P1 | P0 |
| P2 | P1 |
| P3, P5 | P0 và boundary đã chốt; có thể chuẩn bị song song |
| P4 | P1 để kiểm mapping qua contract load đã sửa |
| P6 | P1/P2 cho Runtime, P5 cho Core; từng pilot có thể làm riêng |
| P7 | P0/P5; không phụ thuộc tách public type ở P6 |
| P8 | Kết quả thực tế của từng gói; tổng kết sau các gói bắt buộc |

Không sửa đồng thời cùng file và không chạy hai Gradle cùng một workspace.

### P0 — Chốt baseline, caller và ranh giới compatibility

Owner: coordinator + Core/Runtime specialist, QA kiểm bản đồ.

1. Kiểm lại ma trận 21 loại và mọi entry point: resource reload, playDefinition,
   play theo resource ID, template/Quick, parameter rebind và direct probe.
2. Ghi owner, accepted material/emitter/plane, dynamic channels, count/detail,
   bounds, cache lifetime và negative path cho 12 loại có đường Runtime.
3. Đối chiếu asset đang dùng với capability; phân biệt lỗi hiện tại, giới hạn
   có chủ đích, maintainability debt và câu hỏi chưa có bằng chứng.
4. Giữ bản/hash các file sẽ đổi trong vùng làm việc tạm; workspace không có
   .git nên không yêu cầu commit/worktree hoặc reset checkout.
5. Ghim identity đầu vào, seed, time, parameter defaults, public JSON/IR,
   checkpoint revision và protocol hiện hành. Không nâng version chỉ vì chuyển file.

**Qua cổng:** có caller map đủ đi từ đầu vào người dùng tới submit và danh
sách invariant. Không đưa các bug vật lý đã sửa vào backlog mới từ tài liệu cũ.

### P1 — Đóng khoảng hở capability và đường nạp người dùng

Owner Runtime; Core specialist chỉ sửa analyzer nếu có thiếu sót thật.

File chính: capabilities.json, VdfDefinitionRegistry.java,
VdfRuntimeManager.java; thêm RuntimeGeometrySupport.java nếu policy extraction
đủ nhỏ. Test mới dự kiến `RuntimeGeometrySupportTest` trong runtime package.

TDD:

1. Dùng fixture tối thiểu cho cả 5 geometry; gọi registry validate/parse và
   manager playDefinition. Seed 499, lifetime hữu hạn, không cần GL/world thật.
   Trước sửa phải đỏ vì UNSUPPORTED, không phải vì id/resource fixture sai.
   Ghim path/emitter/material vốn được hỗ trợ để cô lập nguyên nhân; kiểm
   thêm resource lookup/play theo ID qua public path, không chỉ load string.
   Characterize 7 loại cũ theo các dòng positive/negative trong ma trận P0
   trước khi di chuyển rule, không chỉ test 5 loại mới.
2. Thêm annulus/arc/shell XY/XZ/YZ, OPAQUE/ALPHA/ADDITIVE màu không texture;
   kiểm điều kiện riêng của từng loại thay vì bật toàn bộ material.
3. Negative: PNG trên 5 loại mới vẫn bị từ chối, WORLD_LIT/dissolve/V4 ngoài
   subset vẫn từ chối, particle emitter không hợp lệ vẫn từ chối. Giữ ALPHA
   dynamic mesh bị từ chối; không đổi contract CLOTH/ROD trong đợt này.
4. Cập nhật capability đúng 5 loại đã có implementation. Chỉ bật geometryPlane
   sau khi test đủ ba plane của mọi loại chịu flag này và giữ các guard khác.
5. Đưa quy tắc tổ hợp đang rải ở validator về policy Runtime theo từng nhóm,
   giữ diagnostic/path/component id; không chỉ sửa JSON để mọi thứ lọt qua.
6. Giữ CoreCompiler generic: test target thiếu capability vẫn reject đúng.
7. Khi dùng fixture probe lại sau này, nạp qua validator/manager trước khi render;
   direct-instance utility còn dùng được cho unit nhưng phải ghi đúng phạm vi.

**Qua cổng:** 5 loại đi qua normal loading/play path; mọi negative vẫn bị
chặn, và mỗi capability khai báo có ít nhất một test public entry point.
Chưa claim visual/network/zero-heap từ test này.

### P2 — Khép contract geometry: cost, bounds, LOD và emission

Owner render integrator; phụ thuộc P1. Scope chính: RenderBounds.java,
RenderQuality.java, RenderVisibility.java, BasicGeometryTopology.java,
BasicGeometryRenderer.java; không viết lại các renderer khác.

1. Viết enclosure test độc lập dự kiến `BasicGeometryBoundsTest`: ghi nhận
   actual submitted vertices rồi kiểm chúng nằm trong bounds tại cùng sample.
   Không lấy chính helper bounds để tạo expected vertex.
   Recording consumer nhận tọa độ camera-relative/view; test dùng view identity
   và đổi bounds/vertex về cùng hệ tọa độ, kể cả camera ở world position lớn.
2. Bổ sung conservative local bounds cho 5 loại:

   | Loại | Half extents trước basis/scale |
   |---|---|
   | Pyramid | baseSize/2, height/2, baseSize/2 |
   | Cone | radius, height/2, radius |
   | Annulus | max(abs(inner),abs(outer)) trên hai trục plane; axial 0 |
   | Arc | abs(R)+abs(W)/2 trên plane; abs(thickness)/2 axial; conservative cho sweep/taper |
   | Shell | abs(R)+abs(W)/2 radial; TORUS abs(H)/2 axial, DOME abs(H) axial |

   Áp abs scale và trị tuyệt đối của basis theo box transform hiện có;
   placement/attachment/rotation đúng một lần. Tái sử dụng helper Core khi nó
   cung cấp đúng local contract; không đem dependency Runtime vào Core.
3. Test fraction 0/0.5/1, tuổi 0.25/0.5/1, scale âm/không đều/0, rotation,
   world position lớn, planes, arc một đầu taper và dome có/không cap.
   R/W lấy từ sample; H/thickness/taper hiện là trường geometry, không tự
   biến thành channel động mới. Zero evaluated size hợp lệ không sinh NaN.
   Dùng cả program R/W ở min/max hợp lệ và giá trị trung gian; không chỉ
   đổi tuổi trên fixture mà dimensions luôn hằng.
4. Bounds hợp lệ không còn unknown cho 5 loại này. Với shape chưa biết vẫn
   giữ conservative fallback, không dùng unknown để cull sai thành rỗng.
5. TDD visibility near/far và frustum: không cull hình còn giao frustum;
   quality được đổi LOD ở xa nhưng cost phải bằng actual emission. Arc/shell
   giữ topology authored hai chiều cho tới khi có thiết kế LOD riêng.
6. Áp budget pressure: reject nguyên component khi không đủ, không reserve
   thiếu hoặc chỉ phát một phần; wire có count riêng, không tiêu budget khi reject.
7. Cached/fallback emission cùng count và local float bits, checkpoint Core
   không đổi bởi prepare, bounds, quality hoặc render sampling.
8. Có ít nhất một test nối trọn CPU route: tạo qua manager.playDefinition
   (bind + validate), manager.tick, prepare/sample, quality và recording submit,
   rồi expiry/cleanup. Sửa hoặc bổ sung BasicGeometryIntegrationRegressionTest
   để không chỉ new VdfInstance trực tiếp. Các unit hình học trực tiếp vẫn giữ
   oracle riêng; route CPU này chưa chứng minh render pass Minecraft/client.

**Qua cổng:** mỗi geometry được nhận có coverage enclosure + admission + cost
qua public preparation/submission path. Không suy ra FPS tăng từ bounds đầy đủ.

### P3 — Kiến trúc kiểm chứng và launcher dùng chung

Owner tools + QA; scope tools/, Gradle test configuration và dev.ps1.

1. Phân loại từng test theo hành vi thực: CPU logic, GL correctness, allocation
   và performance timing. `FluidGpuBenchmarkTest` đang trộn nhiều loại; không
   đánh dấu loại bỏ cả class khiến fault-injection/fallback mất coverage.
   Các ca CPU fallback/fault-injection correctness phải còn trong logic gate;
   ca cần GL thật có task correctness riêng, không bị gọi nhầm là benchmark.
2. Thêm đường logic-only rõ ràng, dự kiến `:runtime:logicTest` và action
   `dev.ps1 logic` sau khi sửa ValidateSet. Đây là task mới phải triển khai,
   chưa dùng lệnh này như một lệnh hiện có. Core boundary/check thích hợp
   vẫn chạy; không ghép timing/GL benchmark vào tác vụ logic.
   Áp cùng audit cho Core: harness opt-in như BatchEvaluatorBenchmark có main
   riêng phải tiếp tục không được gọi từ logic gate.
 3. Đã thực hiện theo hướng đổi semantics có cập nhật caller: `dev.ps1 test`
    giờ là logic gate (loại JUnit tag "gl"), `dev.ps1 testgl` là hardware/GL
    gate. AGENTS.md verification table đã đồng bộ; testGl chạy cùng bộ logic
    cộng GL — không gate nào xanh bằng cách im lặng bỏ test.
4. Tách launch/verify/report: verifier import hoặc --verify-only không được
   spawn process. Dùng exception kiểm điều kiện, không dựa bare assert dưới -O.
5. Tách runner chung dự kiến `tools/probe_client.py`: JDK explicit option →
   JAVA_HOME → PATH hợp lệ; kiểm version 21 và prerequisite launch artifacts.
   Root/temp từ project/config; không mặc định đường F:/D: của một máy.
6. Dùng command argv, không shell-built string; Windows background ẩn; timeout
   chỉ đóng process thuộc lần chạy. World/user/output/config được truyền rõ.
   Giữ runner riêng cho hai-client nếu lifecycle khác single-client.
7. Metadata report có source/input identity, mode, JDK/backend và explicit
   skipped/fallback/NOT RUN; output theo run riêng, không xóa bằng chứng cũ
   khi chưa chủ đích. Chuyển dần wrapper, giữ CLI/output compatibility cần thiết.
8. Unittest runner bằng subprocess giả: missing JDK/artifact, timeout, exit
   nonzero, missing/stale report, parse lỗi, path có space, -O và verify-only
   không launch. Không dùng các unittest này làm claim client đã hoạt động.

**Qua cổng:** có đường kiểm logic không benchmark được đặt tên đúng; các probe
đã chuyển không phụ thuộc đường máy, lỗi runner/verify được kiểm bằng unit.
Client correctness và performance vẫn là hai loại bằng chứng riêng.

### P4 — Tận dụng API game/thư viện theo parity

Owner Runtime; kế thừa phạm vi G7 trong kế hoạch Core–Runtime cũ.

1. Ưu tiên mapping resource: kiểm API `FileToIdConverter` của phiên bản game
   đang pin, thay substring của registry và ghép effectFile của FlightDocuments
   bằng cùng converter/config `vdf` + `.vdf.json` nếu parity đầy đủ.
2. TDD namespace khác mặc định, thư mục lồng, extension, id ↔ file round-trip,
   resource thiếu/lỗi, template/impact references, reload và last-valid retention.
   Không gộp mapping với thay đổi ownership reload/texture cache.
3. Sphere: audit BasicMeshes/TexturedSphereMesh. Chỉ chia sẻ phép lấy tọa độ
   nếu giữ exact geometry contract, UV seam/pole duplicate, cull/mirror handling,
   count và cache. Có thể giữ hai representation và cache vì layout khác nhau.
4. Không tự thay ImageIO bằng NativeImage: đây đều là API thư viện, đổi native
   lifetime/headless behavior không tự tạo lợi ích. Giữ VdfGuiSpriteBatch nếu
   vanilla nine-slice làm mất batching; hand pose chưa có public drop-in.

**Qua cổng bắt buộc:** resource mapping parity. Các spike sphere/UI/image chỉ
giữ khi chứng minh lợi ích cấu trúc và parity; không cần benchmark để biện hộ
cho một thay thế chưa rõ ích lợi, có thể giữ implementation hiện hành.

### P5 — Core contract và parity scalar/batch

Owner Core; không chạm net/platform, renderer hoặc solver equations.

1. Dùng cấu trúc decoder hiện có; không dựng lại parser từ đầu. Map authored
   JSON → Quick lowering → typed Definition → bind → executable JSON/IR →
   runtime execution; mỗi dữ liệu có owner/default/range/error rõ.
2. Ghim các contract đã sửa: tear ratio chuyển relative đúng một lần, mass/N,
   topology shear flag, work budget, executionRevision và named force policies.
   ForceFieldDecoder.PARTICLE radius 8 và MESH radius 64 là policy đã có chủ
   đích; không gộp chúng vì tài liệu audit cũ gọi là khác biệt.
3. Audit opcode coverage của ExpressionMachine/ExpressionBatches và điều kiện
   ScalarProgram.isBatchCompatible. Giữ scalar fallback có chủ đích.
4. Bổ sung differential tests cho opcode còn thiếu: cùng inputs/program/time/
   seed, batch sizes 1/2/3/4 và quanh block boundary; nhánh điều kiện, domain
   hợp lệ, góc/endpoints, phần tử cuối. Expected độc lập cho math nhạy cảm;
   exact bits khi contract yêu cầu, tolerance theo đại lượng khi đã chốt.
5. Rebind theo chuỗi value-only rồi structural, partial update và no-op:
   không mất giá trị trước đó, không mutate Definition gốc, không giữ variant
   quá cache bound, time program và checkpoint identity giữ contract.
6. Chỉ refactor helper parser/default/opcode sau khi có ca drift hoặc dependency
   trùng cụ thể; không gom scalar/batch thành một interpreter chậm hơn chỉ để
   giảm dòng. Không đổi Math/StrictMath nhằm đạt “đồng nhất” chưa được đo/kiểm.

**Qua cổng:** map contract rõ và phần parity thiếu có test; runtime/API public
và physics không đổi. K3 đa nền tảng vẫn mở theo bằng chứng riêng.

### P6 — Tách trách nhiệm có mục tiêu ở backend và Model

Owner Runtime cho backend, Core cho Model; hai phần triển khai tuần tự theo
dependency và chỉ sau P1/P2/P5.

1. Với backend, chọn một presentation family có caller thực phải sửa nhiều
   chỗ. Tách preparation/submission/cache lifetime vào helper nhỏ dùng buffer
   hiện có; BasicRenderBackend giữ điều phối pass, render state và flush.
   BasicGeometryRenderer đang tồn tại là điểm bắt đầu, không tạo lớp thay nó.
2. Giữ selection → quality → submit → flush, blend order, attachment transform,
   vanilla shader, texture routing và profiler boundary. Không thêm function
   objects hoặc map lookup theo vertex; capacity growth/setup ghi riêng.
3. Mọi cache có owner, key, trần/budget policy và clear/reload/reset/close;
   kiểm world switch, resource revision, failed setup và instance stop không
   giữ payload cũ hoặc xóa tài nguyên đang dùng bởi frame hiện tại.
4. Model.java có public nested records đã được import rộng. Mặc định giữ
   tên/type/constructor/JSON contract; không tách public records thành type
   khác rồi tạo bản sao cạnh tranh hoặc giả lập alias bằng wrapper.
5. Chỉ thí điểm tách một nhóm validation/math helper ít coupling; tái dùng
   cách đã có ở SdfModelSupport/CurveSampling. Public Model vẫn là façade
   contract. Nếu muốn chuyển public type thật, đó là migration API riêng,
   cần caller inventory và compatibility plan trước khi mở phạm vi.
6. Characterization test trước refactor: geometry output/count/order, error
   codes, JSON/IR/definition identity, snapshot/restore continuation. Tên file
   ngắn hơn hoặc fewer lines không phải tiêu chí nghiệm thu.

**Qua cổng:** owner rõ hơn, một thay đổi feature không còn phải sao chép cùng
rule ở nhiều nơi, không sinh API song song và không regression quan sát được.
Nếu pilot không chứng minh lợi ích, giữ façade và dừng phần tách type.

### P7 — Quản trị legacy/V2 theo feature/caller

Owner Core + QA; chỉ consolidate khi đã có đường thay thế đủ contract.

1. Lập ma trận solver: caller, supported fields, constraints, mass/pin,
   collision, topology/tear, checkpoint snapshots, coupling và render bridge.
2. Phân biệt production, public standalone API và test-only usage. Production
   CoreMeshPlayback → V2ClothInstance/V2RodInstance; V2CoupledClothRodInstance
   dùng V2SoftBodyCoupler. RibbonPointBuffer có new XpbdRodSolver nhưng chưa
   tìm thấy main-source caller tạo RibbonPointBuffer; FluidSolidCoupler.rod
   và constructor XpbdClothSolver được tìm thấy ở test. Không gọi các route
   này là production-active; cũng không xóa public API khi chưa kiểm consumer
   ngoài repository và compatibility đã công bố.
3. Test khác biệt hợp lệ: torsion/Cosserat so với branching/dynamic topology,
   tear boundary, pinned mass, restore rồi continuation và coupling.
4. Mỗi feature có owner lựa chọn rõ; document lý do tồn tại của từng route.
   Không ép một interface solver chung nếu nó che trường unsupported hoặc
   buộc allocate/copy snapshot ở hot path.
5. Chỉ migrate một caller khi route thay thế đạt semantics cần thiết; giữ
   API cũ theo compatibility contract. Xóa implementation chỉ sau khi đã
   giải quyết public API/caller và test đầy đủ; thiếu Runtime caller chưa đủ.

**Qua cổng:** không còn mơ hồ route nào chịu trách nhiệm feature nào. Hai
implementation có lý do rõ và được kiểm vẫn là kết quả chấp nhận được;
không bắt buộc hợp nhất/xóa package v2 để đóng phần governance.

### P8 — Tài liệu, workflow và bàn giao

1. Cập nhật DNA.md/FLOWS.md/REPO_MAP.md ngay tại owner: accepted path, matrix,
   cache lifecycle, task logic/full gate, giới hạn texture và direct probe.
2. Đối chiếu CORE_AUDIT_SYNTHESIS và các plan cũ; đánh dấu các nhận định đã
   bị source mới thay thế. Không chép count/test totals của phiên khác.
3. core/package.json và tsconfig.json hiện trỏ archive/typescript vắng mặt.
   Inventory consumer trước khi quyết định: nếu vẫn cần npm public surface,
   lên migration/khôi phục input riêng; nếu không có consumer và được bỏ
   workflow này, retire scripts/manifests cùng references. Không viết lại
   TypeScript hoặc xóa compatibility surface chỉ để dọn thư mục.
4. QA đọc actual changed files và fresh results; chuyển lỗi cụ thể lại owner,
   sửa và chạy lại đúng nhóm liên quan. Không thêm historical/status tree mới.

**Qua cổng:** docs phản ánh source và loại bằng chứng; mỗi item có quyết định
hoặc điều kiện còn thiếu cụ thể, không để “đã hoàn tất tất cả” che nhánh mở.

## 5. Phân công và thứ tự bàn giao

| Gói thay đổi | Owner edit chính | Handoff bắt buộc |
|---|---|---|
| P0/P1 | Runtime capability/registry/API | QA xác nhận public load path và negative matrix |
| P2 | Render bounds/quality/topology | QA đối chiếu recording vertices, culling và count |
| P3 | Tools + Gradle/dev.ps1 | QA verifier/runner unit, bảo toàn nghĩa gate |
| P4 | Resource integration | QA namespace/reload/retention parity |
| P5 | Core decoders/expression/contracts | QA deterministic oracle và adapter compatibility |
| P6 | Core hoặc Runtime theo từng pilot | Không hai owner sửa Model/backend cùng lúc; review từng pilot |
| P7 | Core physics API ownership | QA feature/caller matrix trước migration |
| P8 | Coordinator docs | Reference/content validation và evidence audit |

Mỗi gói là một change có thể review/hoàn tác độc lập; không gộp capability,
physics, protocol và restructuring trong một diff. Bắt đầu thực thi bằng
P0–P2, chưa song song mở thêm geometry mới hoặc tách toàn bộ Model.

## 6. Kiểm chứng và bằng chứng được phép kết luận

### Lượt hiện tại: chỉ lập kế hoạch

Kiểm file/source reference và consistency của tài liệu. Không chạy các lệnh
Java/client dưới đây cho một thay đổi Markdown.

### Khi triển khai từng gói

- Behavior fix: regression đỏ vì assertion đúng nguyên nhân → sửa → xanh →
  nhóm liên quan → QA. Compile error/fixture sai không tính red.
- Pure restructuring: characterization ở boundary trước rồi giữ kết quả
  qua refactor; không tạo test chỉ đếm class, grep source hoặc soi field private.
- Seed cố định 499 cho Runtime geometry fixtures; Core seed theo contract
  test tương ứng. Vertex/count/admission/checkpoint exact; float coordinates
  dùng tolerance 1e-5 × max(1, dimension) nếu phù hợp contract đã chốt.
- Dùng case negative để chứng minh guard thật: bỏ kind/plane capability,
  count sai, under-reserve, report thành công giả, snapshot revision sai.
- Zero-heap hoặc tốc độ chỉ là claim sau phép đo thích hợp được cho chạy;
  code không new trong vòng lặp và cached/fallback raw-bit chưa phải phép đo.

Các test hiện có làm điểm bắt đầu, không tự chứng minh coverage đầy đủ:

| Phạm vi | Test/source kiểm tiếp |
|---|---|
| Capability/resource/template | RuntimeBridgeTest, SharedFlightTest, VisualInheritanceTest; thêm RuntimeGeometrySupportTest |
| Basic geometry | BasicGeometryContractTest, BasicGeometryIntegrationRegressionTest, ParametricBasicMeshTest, RenderQualityTest; thêm BasicGeometryBoundsTest |
| Core contract | DynamicParameterTest, ParameterExpressionTest, ForceFieldPolicyRegressionTest, ForceFieldParameterBindingTest, LifecycleAndContractTest |
| VM | core/expression/BatchExpressionExtendedTest; bổ sung opcode còn thiếu |
| Replay | playback/CheckpointExecutionRevisionTest và mesh lifecycle/restore tests liên quan |
| Verifier | tools/tests/test_basic_geometry_probe.py; thêm unit cho runner chung |

Lệnh hiện có, chỉ chọn test đúng phạm vi sau khi file đã tồn tại:

```powershell
# Runtime logic tập trung, không mở client; JDK/temp theo dev.ps1.
.\gradlew.bat :runtime:test --tests dev.vdfrunrender.render.BasicGeometryContractTest --tests dev.vdfrunrender.render.BasicGeometryIntegrationRegressionTest --tests dev.vdfrunrender.render.RenderQualityTest :runtime:jar --offline --no-daemon --console=plain --max-workers=1

# Core correctness/boundary khi có sửa Core.
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1

# Verifier logic; không spawn Minecraft.
python -m unittest discover -s tools/tests -p test_basic_geometry_probe.py
```

P3 đã tách gate: `powershell.exe -File dev.ps1 test` hiện là logic gate
(loại JUnit tag "gl" — không GL/timing); `powershell.exe -File dev.ps1 testgl`
thêm hardware/GL gate trên máy target. Kiểm logic có thể chạy `dev.ps1 test`
an toàn dưới ràng buộc không benchmark.

Real client chỉ là đợt nghiệm thu correctness riêng khi được mở phạm vi:
probe phải đi qua normal load, kiểm visibility/count/state và chụp hình
đúng plane. Thay đổi network/API semantics cần hai-client và paused late join;
nếu schema/protocol giữ nguyên, không tự mở scope multiplayer cho prose hoặc
helper mapping. Không benchmark, không đưa timing vào tiêu chí đóng kiến trúc.

## 7. Khi phát hiện hướng tốt hơn trong lúc sửa

1. Giữ baseline, fixture và candidate đang xanh; mô tả tradeoff mới cùng các
   caller/invariant bị ảnh hưởng trước khi đổi cách làm.
2. So giải pháp ở độ đúng, ownership, API compatibility, lifetime/budget và
   số nơi phải sửa cho một feature. Không chọn theo số dòng giảm hoặc test xanh.
3. Nếu tốt hơn trong cùng contract, cập nhật plan tại cổng đang làm rồi tiếp
   tục; không đòi phê duyệt lại cho đổi helper nội bộ đã thuộc scope.
4. Nếu cần đổi physics/schema/protocol, public type compatibility hoặc shader
   contract, tách quyết định cụ thể và bằng chứng để người dùng chọn; tiếp tục
   phần độc lập. Không lén đổi contract trong refactor.
5. Không đổi oracle sang output candidate, tăng tolerance hoặc bật capability
   cho feature chưa có đường thực thi. Spike không có lợi ích rõ có thể bị bỏ;
   đó là kết luận thiết kế hợp lệ, không phải lý do merge code thừa.

## 8. Điều kiện đóng

- P1/P2: 12 loại có implementation không lệch giữa khai báo, normal loading,
  accepted combinations, planning, bounds và emission.
- P3/P4/P5: kiểm logic có đường dùng rõ; launcher/resource mapping và Core
  contract có owner/parity, không phụ thuộc thói quen một máy.
- P6/P7: pilot cấu trúc và solver governance có quyết định có căn cứ; public
  API, JSON/IR/checkpoint/physics giữ contract. Không bắt buộc đổi mọi tên/file.
- P8: tài liệu và references khớp; kết quả chưa kiểm phải ghi riêng. Không
  công bố toàn hệ thống, shader-pack compatibility hoặc allocation/FPS từ unit.
- Khi lập kế hoạch, 9 geometry chưa port là backlog riêng; từng gói cần thiết kế
  đủ loader/mesh/material/bounds/budget/cache/tests trước khi bật capability.
  Cập nhật sau G6-A..F: đã port và nghiệm thu LOGIC thêm
  SPLINE_MESH (G4), CUSTOM_MESH (G6-A), PARTICLE_FIELD (G6-B),
  ELECTRIC_ARC_FIELD (G6-C), GPU_PARTICLE Subset 1 (G6-D), METABALL_MESH
  (G6-E) và SDF_MESH (G6-F) — capability production hiện 19/21 kinds.
  Đối chiếu 2026-10-27: DISTORTION_WAVE (G6-G) và VOLUME_FIELD S1 (G6-H)
  đã có code, kiểm chứng logic/GL theo phạm vi riêng và preview development;
  chưa được bật trong manifest production. Vòng nghiệm thu trong Minecraft
  được người dùng bỏ qua, không tính là visual PASS. Material/UV tổng quát,
  K1 và K3 vẫn là các nhánh riêng.

Ưu tiên thực thi đầu tiên: **P0 → P1 → P2**. Đây là gói đóng khoảng cách từ
“renderer vẽ được” tới “người dùng nạp, phát và quản lý được geometry”.

## 9. Trạng thái nghiệm thu phần đã triển khai

### P1 — phạm vi XY

- capabilities.json có đủ 12 kinds; CoreCompiler và các material/emitter
  guards giữ nguyên. RuntimeGeometrySupportTest hiện có 28 test (đếm lại 2026-11-09;
bản trước ghi 26 ở dòng này, mâu thuẫn với 28 ở dòng 556).
- P2 bổ sung route nối registry parse với resource ID, manager playDefinition,
  visibility, quality và production geometry emitters cho cả năm loại mới,
  ba blend màu và các render fraction. Đây là CPU recording path, không phải
  test public singleton lookup bằng manager.play(resourceId) hay client pass.
- geometryPlane=false còn giữ; test direct Core ở XZ/YZ không làm P1 plane
  gate hoàn tất. Không ghi toàn bộ P1 đa plane đã đóng.

### P2 — logic đạt

- RenderBounds có oriented conservative bounds cho PYRAMID/CONE và
  plane-aware bounds cho ANNULUS/ARC_BLADE/RING_SHELL; dùng sampled geomParam0/1,
  static height/thickness khi tương ứng, scale và attachment basis đúng một lần.
- Unknown fallback của shape chưa hỗ trợ được giữ. Arc/shell vẫn dùng topology
  authored; không sửa RenderQuality/RenderVisibility hoặc emission để ép test.
- Red trước sửa: 11 test, 6 assertion fail ở unknown bounds và hệ quả
  culling/LOD/submission. Final: 12 suite liên quan thực chạy 133 test,
  không failure/error/skip; Gradle exit 0 và Runtime JAR được dựng lại.
- Hai suite mới: BasicGeometryBoundsTest 4 test (nhiều fixtures/plane/time),
  BasicGeometryPipelineTest 8 test. Có enclosure từ emitted vertices, attachment,
  scale âm/0, camera-relative world lớn, dynamic dimensions và annulus co về
  bán kính 0; near/far/frustum, count/reservation, wire/fallback, expiry và
  checkpoint unchanged. QA đọc code không còn lỗi chặn; test-isolation issue
  wire mode đã được sửa và có mặt trong lượt final.
- Không chạy full project gate chứa hardware timing, Minecraft client,
  benchmark, JFR hoặc phép đo heap. Không claim visual pass, FPS hoặc exact-zero
  allocation cho thay đổi P2 này. Core/schema/checkpoint/protocol không đổi.

P3 đã hoàn tất (2026-10-24): gate tách logic (tag "gl") / hardware
(`dev.ps1 testgl`), launcher chuẩn hóa qua `tools/launcher_common.py`
(checked discovery, exit-code + absolute path, regression mutation-proof),
verifier `--verify-only` + `require()` an toàn dưới `python -O`, docs đồng bộ
(AGENTS/DNA/FLOWS/REPO_MAP). P4 đã xử lý theo phạm vi
resource mapping bắt buộc và quyết định giữ các nhánh tùy chọn như dưới đây.
P5 đã hoàn tất (Core 1.501 / Runtime 779 test thời điểm đó, không lỗi/skip).
P6 đã hoàn tất (DomeMeshCache + ResourceIdentifiers pilot, Runtime 782 test,
cache sentinel-proven sau review; một flaky allocation 680B một lần — chưa
xác định nguyên nhân, theo dõi nếu tái xuất). P7 đã hoàn tất bằng quyết định
kiến trúc (ma trận governance bản 3.1 — bản duy trì tại [REPO_MAP.md](../../../REPO_MAP.md)
core/v2 section: production playback /
standalone V2 coupled / legacy API phân biệt; giữ toàn bộ route, không
migrate/xóa; 2 gap test đề xuất riêng, 1 contract-chưa-tồn-tại pair-snapshot
cần quyết định thiết kế). P8 đã hoàn tất (2026-10-24): ma trận P7 đồng bộ
vào DNA/FLOWS/REPO_MAP (mỗi file một vai trò nguồn chính); CORE_AUDIT_SYNTHESIS
đối chiếu — tear strain I1 ĐÓNG, capabilities cập nhật 12 kinds; TypeScript
manifest inventory xong với quyết định GIỮ làm compatibility surface (không
consumer trong repo, consumer ngoài chưa kiểm); link/command check 0 broken.
P1 plane capability đã bật cho XY/XZ/YZ; nghiệm thu client vẫn còn mở,
không gộp với kết quả logic. Hai gap test P7 đã có regression được gia cố:
plane kiểm đổi trục/dấu từng vertex và enclosure; ribbon+rod dùng CAMERA/PNG
hợp lệ với đối chứng bỏ rod; tear-pin kiểm trạng thái duplicate cả ba trục và
bảo toàn mass bắt buộc ở cả hai đầu tự do. Lượt kiểm tra focused mới chạy
GeometryPlaneCapabilityTest 7 + RuntimeGeometrySupportTest 28 +
ClothPinnedTearBoundaryTest 2 = 37 test, không lỗi/skip. Đây là kết quả focused,
không phải một lượt full gate mới. Quyết định pair-snapshot còn mở.

### P4 — resource mapping parity đạt

- Đã kiểm API từ source Minecraft 1.21.1 đang pin: constructor nhận prefix
  và extension; `idToFile`, `fileToId` và `listMatchingResources` khớp chính xác
  việc ghép/cắt chuỗi và lọc resource cũ.
- `FlightDocuments.EFFECT_FILES` giữ một
  `FileToIdConverter("vdf", ".vdf.json")` dùng chung. Registry scan và inverse
  mapping dùng converter này; public `FlightDocuments.effectFile` giữ signature
  và delegate sang `idToFile`, bảo toàn caller impact và NetworkParameters.
- Không đổi template tree `vfx_templates/<path>.json`, parse/validation,
  reload/error/apply, revision, last-valid definition hoặc texture ownership.
- VdfResourceMappingTest có 4 characterization test: literal ID/file mapping,
  namespace/đường lồng/suffix lặp, template và namespaced impact lookup,
  public reload lọc đúng file, lỗi đọc/parse/id/PNG, retention cùng definition
  instance và texture metadata, revision 1/2/3, resource deletion.
  Suite xanh 4/4 trên mã cũ, rồi xanh 4/4 sau refactor; đây là refactor giữ
  hành vi, không gán nhãn một lỗi production chưa tồn tại để tạo bước đỏ.
- Logic gate `powershell.exe -File dev.ps1 test` cuối exit 0: Runtime test
  thực chạy 771 test, không failure/error/skip; FluidGpuBenchmarkTest không có
  trong XML. JAR được dựng lại và Core boundary chạy; Core test/allocation/
  coverage còn UP-TO-DATE, không claim đã rerun các suite đó.
- QA đọc actual diff và test không có lỗi chặn. Không chạy client, benchmark,
  JFR, hardware/GL gate hoặc đo heap/FPS cho P4.

Quyết định cho các ứng viên tùy chọn P4:

- Giữ sphere màu và textured sphere riêng: phần seam/pole exactness, UV và
  cull/mirror có contract khác nhau. Chưa có lợi ích cấu trúc đủ rõ để gộp.
- Giữ ImageIO: đã là API thư viện; không đổi native lifetime bằng NativeImage
  chỉ để giảm code. Giữ GUI batching và hand-pose adapter theo giới hạn API
  đã ghi trong §P4; không mở thêm shader/mixin hoặc refactor UI.

P4 bắt buộc đã đạt. P5 được triển khai tiếp theo với phạm vi dưới đây.

### P5 — Core contract và parity scalar/batch

- Đường dữ liệu được đối chiếu từ `VdfLoader` → `DefinitionLoader` →
  `VdfParameterBinding` / `VdfAuthoringPreparation` (Quick/gameplay/path lowering,
  defaults/ranges/mutability, parameter resolution) → typed decoders → Definition.
  `CoreCompiler.toIrJson` dùng executable view; playback dùng compiled programs,
  active slots và checkpoints. FLOWS ghi riêng authored-form JSON/effective
  defaults/executable JSON và owner của từng bước.
- Audit đủ 29 opcode: batch hỗ trợ 25; SMOOTHSTEP, POW, MOD, PROCEDURAL giữ
  scalar fallback. `ExpressionParityContractTest` có matrix tường minh và oracle
  toán học, counts 0/1/2/3/4/63/64/65/127/128/129, offset 3, sentinel trước/sau,
  nhánh uniform/divergent và lazy evaluation. Không đặt thêm contract cho thứ tự
  lỗi giữa nhiều lane cùng sai hoặc rollback output khi batch ném exception.
- Test đỏ chứng minh geometry parameter trong expression lồng bị đóng thành
  hằng số: radius program nhận slot 2 nhưng trả 1.05 thay vì 2.05 tại time 0.5.
  Resolver nay nhận diện root chính xác theo kind/field sau lowering: 22 kênh
  scalar và spline control-point vector. Raw ring height, particle-tier base size,
  SDF radius và topology/count vẫn load-bound; STRUCTURAL vẫn reject live change.
- Binder chỉ recompile khi giá trị load-bound sau clamp thực sự đổi. Trước sửa,
  một key không đổi vẫn kích hoạt reload, ghi lại authored defaults của các
  runtime-only key và làm checkpoint hợp lệ bị `CORE_CHECKPOINT_DEFINITION`.
  Regression ghim no-op identity, partial value → field → value, cache LRU 64,
  source immutability, restore/continuation và reject sai definition identity.
  Không sửa/nới validation checkpoint để né lỗi này.
- Khi chuyển Cube/Pyramid về đúng runtime programs, kiểm miền phải nằm trước
  commit: size/base/height giữ miền decoder [0.000001,100]. Regression kiểm giá trị
  ngoài miền, hai biên hợp lệ và rollback nguyên checkpoint. Arc/shell tests
  kiểm frame đã evaluate và immutable Definition thay vì đòi numeric defaults đổi.
- Giữ nguyên các contract vật lý: tear authored ratio → relative một lần tại
  adapter, XPBD mass/N, shear topology flag, trần 4096 substeps, schema 10 /
  execution revision 1 và policy force PARTICLE radius 8 / MESH radius 64.
  Không đổi solver, Math/StrictMath, public API hay protocol. K3 đa máy vẫn mở.

Nghiệm thu P5 đã đạt: cổng logic `dev.ps1 test` exit 0 sau sửa validator và
cập nhật characterization. Core thực chạy 1501 test, Runtime thực chạy 779 test,
không failure/error/skip; hai suite mới tổng 14 test. Core allocation, boundary,
coverage verification và Runtime JAR đều chạy thành công. Benchmark GL không
có trong runtime XML; không chạy client, benchmark, JFR hoặc hardware/GL gate.
QA đọc actual source/test/docs không còn lỗi chặn trong phạm vi P5.

Miền [0.000001,100] nêu trên thuộc load/cập nhật tham số Cube/Pyramid. Kiểm tra
giá trị temporal khi presentation vẫn giữ contract riêng hiện hành (0,100];
P5 không đổi miền sample theo thời gian. P6, P7, P8 đã hoàn tất (xem phần
tổng kết trên). P1 plane capability và hai gap test P7 đã đạt kiểm chứng
logic; còn mở theo phạm vi riêng: nghiệm thu client plane (probe + visual
khi được phép chạy), quyết định coupled-pair snapshot contract và K3
cross-platform. K1 và Material/UV vẫn là backlog riêng tại §8.
DISTORTION_WAVE và VOLUME_FIELD đã có implementation cùng đường preview
development; manifest production vẫn tắt hai kind này (đối chiếu 2026-10-27).
Người dùng chọn bỏ qua vòng nghiệm thu Minecraft để tiếp tục công việc;
không ghi nhận visual PASS hoặc tự bật capability từ quyết định đó.
Chi tiết trạng thái và giới hạn xem CORE_AUDIT_SYNTHESIS.md.

## 10. Kế hoạch đóng các nhánh còn lại sau P0–P8

[ARCHITECTURE_DEBT_CLOSURE_PLAN.md](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md) là lộ trình
C0–C9 lập ngày 2026-10-27 cho allocation/phép đo, lifecycle/ownership, release
G6-G/H, Material/UV/subsets, solver/API, K1 mixed, fluid_drop và K3 đa môi trường.
P0–P8 giữ trạng thái đã hoàn tất theo phạm vi ban đầu; kế hoạch tiếp nối ghi rõ
nghĩa vụ còn mở, dependency và bằng chứng đóng. Đây là kế hoạch, chưa phải lệnh
triển khai hoặc kết quả nghiệm thu các gói mới.
