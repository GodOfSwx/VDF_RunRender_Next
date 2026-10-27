# Kế hoạch đóng nợ kiến trúc còn lại

Ngày lập: 2026-10-27. Workspace: `D:/VFX-Test/VDF_RunRender_Next`.
Trạng thái: **KẾ HOẠCH — chưa giao triển khai các gói C0–C9**.

## 1. Đích đóng và baseline

Kế hoạch tiếp nối [P0–P8](docs/plans/reference/ARCHITECTURE_DEBT_REPAIR_PLAN.md), không làm lại các
gói đã nghiệm thu. Trạng thái source/subset duy trì tại
[CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md); điều hướng tại
[REPO_MAP.md](REPO_MAP.md). Java 21, Minecraft 1.21.1, NeoForge 21.1.244 giữ nguyên.

- Manifest hiện nhận 19/21 geometry kinds. G6-G distortion và G6-H volume có
  implementation/preview nhưng chưa được nhận trong manifest production.
- P0–P8, spline và G6-A..F đã có kết quả logic theo từng đợt. Không dùng tổng
  test cũ làm kết quả cho thay đổi sắp tới.
- Ba exact-zero allocation regression đã được chuyển sang `:core:allocationTest`
  không JaCoCo. Lượt gần nhất chỉ kiểm cấu hình `--dry-run`; chưa xác định nguyên
  nhân các lần 680B/72B và chưa chạy lại test sau thay đổi cấu hình.
- K1 mixed, hiệu năng fluid_drop, allocation backend và K3 đa môi trường có
  điều kiện đóng khác nhau; không gộp chúng thành một số FPS hoặc một gate.
- Người dùng đã bỏ qua vòng nghiệm thu Minecraft hiện tại. Kế hoạch này không
  tự khởi động lại client, benchmark, GL hay JFR. Các lệnh bên dưới dành cho
  giai đoạn triển khai/kiểm chứng sau; giới hạn visual vẫn phải ghi đúng.

Đích kết thúc: mọi nghĩa vụ kiến trúc của release có owner, contract và kiểm
chứng tương ứng; các lỗi xác nhận được sửa; các khoản chưa có bằng chứng giữ
trạng thái riêng. Một feature bị reject có chủ đích không tự biến thành bug.
Material/UV và các mở rộng subset bên dưới phải có quyết định phạm vi rõ,
không được âm thầm chuyển sang “ngoài scope” rồi báo hết nợ.

## 2. Danh mục và thứ tự

| Gói | Công việc | Phụ thuộc | Đầu ra đóng |
|---|---|---|---|
| C0 | Khóa danh mục và contract release | Không | Mọi khoản còn mở có loại, owner và tiêu chí đóng |
| C1 | Sửa kiến trúc phép đo/runner; truy allocation | C0 | Verifier không nhận báo cáo giả; phép đo không lẫn coverage; attribution hoặc giới hạn rõ |
| C2 | Khép ownership, reload và điều phối renderer | C0, C1 | Resource/state có vòng đời rõ; không stale, giữ reference hoặc double-work sai |
| C3 | Quyết định và hoàn tất release G6-G/H | C2 | Capability/guard/normal loading khớp contract từng subset |
| C4 | Material/UV và các khoảng thiếu geometry | C0, C2; theo từng nhánh | Mỗi mục được triển khai hoặc có disposition được chấp nhận, không chỉ đổi cờ |
| C5 | Solver/API/checkpoint governance | C0 | Giữ/migrate rõ theo consumer, không còn contract giả định |
| C6 | K1 mixed workload | C1, C2; sau thay đổi liên quan C4/C5 | Cả ba run đạt ngân sách cũ và correctness không giảm |
| C7 | Hiệu năng fluid_drop | C1; sau thay đổi fluid liên quan C5 | CPU/world budgets riêng đạt, không đổi asset/vật lý |
| C8 | K3 determinism Windows/Linux/ARM64 | Runner C1; production cuối C2–C7 | Cùng bundle, full state/hash khớp trên matrix thật |
| C9 | Tích hợp, tài liệu và nghiệm thu cuối | Các gói liên quan | Không có khoản mở bị bỏ quên hoặc ghi PASS bằng suy luận |

Làn làm trước: **C0 → C1 → C2**, đồng thời chốt thiết kế C3/C4/C5. Chỉ tối ưu
C6/C7 sau khi phép đo đáng tin. Chuẩn bị runner C8 sớm; đóng matrix sau patch
production cuối. Không cam kết thời gian hoàn thành hoặc mức tăng FPS khi chưa đo.

## 3. C0 — Khóa phạm vi, tránh tạo backlog vô hạn

Owner: coordinator + QA; scope tài liệu này, audit và các bảng contract hiện có.

1. Với từng khoản ghi: trigger/consumer, source, loại BUG/STRUCTURE/FEATURE/
   EVIDENCE, trạng thái, owner, dependency và điều kiện đóng. Chỉ ghi bug khi có
   đường lỗi cụ thể; không lấy “file dài”, grep TODO hoặc tên class làm bằng chứng.
2. Chốt contract release theo ma trận geometry × material × emitter × plane ×
   lifecycle. Kind-level 19/21 không có nghĩa mọi field của schema đã được nhận.
3. Dùng lại ma trận P7 và các test hiện có. Giữ hai sphere representations,
   public Model façade, TypeScript manifests và legacy routes theo disposition
   đã có; không mở migration chỉ để giảm số dòng.
4. Không thêm abstraction `RuntimeGeometrySupport` theo tên trong bản thiết kế
   cũ: hiện policy phần lớn nằm ở `VdfDefinitionRegistry.validateInternal`,
   riêng volume ở `VolumeSubsetPolicy`. Chỉ tách helper nếu có caller/logic lặp thật.

Đóng C0 khi không còn khoản “còn mở” không biết thuộc gói nào. Kiểm tài liệu và
source references; không cần launch hoặc tạo test Java cho bảng inventory.

## 4. C1 — Làm phép kiểm đáng tin trước khi sửa hiệu năng

### C1a. Allocation 680B/72B

Scope: `core/build.gradle`, `ClothDynamicsTest`, `BatchExpressionExtendedTest`,
test particle exact-zero và production hot path chỉ khi có attribution.

1. Kiểm ba method thực sự chạy trong `allocationTest`, không chạy trùng dưới
   JaCoCo. Giữ assertion exact 0; JVM không hỗ trợ tracking phải báo không khả
   dụng/skipped rõ, không gọi early-return là bằng chứng 0 byte.
2. Chạy focused không coverage khi được giao bước kiểm. Nếu tái xuất, giữ run
   đầu lỗi và chia cửa sổ `solver.step` / `meshBuffer.update` hoặc evaluator
   cache-hit để tìm stack/iteration; logging/JFR dùng run chẩn đoán riêng.
3. Đối chiếu artifact cũ theo source/JDK/agent flags trước khi tái sử dụng.
   Isolated pass, full rerun pass hoặc tách JaCoCo không chứng minh nguyên nhân.
4. Chỉ sửa allocation đã truy được; không nâng threshold, lấy median cho assertion
   exact-zero, xóa test hoặc giảm workload. Test regression phải bắt đường cấp phát.

Đóng lỗi khi có nguyên nhân + regression + lượt đo sạch đúng workload. Nếu
không tái hiện được, trạng thái là “chưa tái hiện, chưa xác định”, không “đã sửa”.

### C1b. Mixed-workload verifier

Scope: `DynamicMeshRenderProbe.java`, `tools/run-dynamic-mesh-probe.py` và
unit tests verifier mới dưới `tools/tests/`.

Source hiện lưu median của ba p95 vào `solveMsP95`/publish/submit, còn verifier
chỉ gate aggregate đó. Numeric validation còn nhận bool theo Python numeric
types. Đây là các khoảng hở cần sửa trước khi dùng report đóng K1.

1. Lưu từng run có ID, raw samples/counts, warmup, backend, workload hash và
   boundaries; aggregate chỉ để trình bày. Gate cả ba run độc lập.
2. TDD bằng report fixture: ba run đạt; một run chậm dù median đạt; thiếu run;
   NaN/Infinity/bool; giảm effect/node/triangle; sai backend; sample thiếu.
   Verifier phải fail đúng nguyên nhân, cả Python thường và `-O`.
3. Phân biệt fake `BenchmarkConsumer` và backend vanilla thật; không gắn số
   allocation/submit của consumer giả vào K4. Giữ import an toàn và `--verify-only`.

### C1c. Runner determinism hiện có

Tái sử dụng `core/src/test/java/dev/archetype/vfx/core/DeterminismBundleMain.java`.
Không viết runner mới vì tưởng source chưa có. Hiện serialization giới hạn
16 row/hạt và 24 vertex, mesh chủ yếu ghi Y; `verify` dựng lại stream vào thư
mục tham chiếu và chỉ báo digest khác. Đây chưa phải full-state comparator.

1. Inventory authoritative continuation fields theo từng solver/checkpoint;
   ghi toàn bộ active state cần replay, topology, RNG/counters, time/phase và
   schema/execution revision. Không serialize capacity/scratch chỉ vì có field.
2. Tách reference read-only và output của candidate. So full ordered stream;
   báo first difference gồm case/tick/component/field/raw bits, không chỉ hash.
3. Negative tests: đổi hạt thứ 17, vertex thứ 25, trục X/Z, velocity/topology/
   RNG mà observable ngay hiện tại chưa đổi; sai artifact hash; file thiếu/corrupt.
   Reference không được sửa khi verify pass hoặc fail.
4. Đóng gói đúng Core + runner + Gson + fixtures, SHA-256 + metadata. Launcher/
   comparator mới là deliverable cần xây, không mô tả một Gradle task chưa có.

## 5. C2 — Ownership và điều phối sau các đợt port

Owner: Runtime integrator; Core engineer chỉ nhận phần simulation/math.
Scope trọng tâm: `BasicRenderBackend`, `VdfInstance`, `RenderQuality`,
`RenderBounds`, `VdfDefinitionRegistry`, `ProceduralMeshCache` và adapter renderer.

1. Rà lifecycle table cho create/prepare/tick/render/reload/reset/stop/expiry/
   close. Đặc biệt: per-row scratch, payload pin, weak-key không có strong cycle,
   bounded cache + count-only entries, worker cancellation/publication epoch.
2. Giữ registry là owner admission + atomic publication. Chỉ tách binding/bake
   helper nếu giảm trách nhiệm thật; last-valid phải giữ cả definition+mọi binding,
   không ghép definition cũ với mesh mới. Không đưa GL bake sang background tùy tiện.
3. Giữ backend là owner pass order: ordinary flush → volume → distortion.
   Prepared inputs/count/bounds/quality/submission phải dùng cùng frame; không
   deform hai lần, không stale payload khi invalid/cull, không reserve khác emit.
4. Chỉ bổ sung regression cho gap chưa được bảo vệ: hai backend độc lập, reload
   chồng A/B, một dependency fail, shape đổi/parameter đổi, skip draw rồi restore,
   close/fault giữa pass. Tận dụng test hiện có, không viết lại toàn bộ suite.
5. Audit box/capture/temporary array/collection growth trong hot path; phân biệt
   setup/growth/diagnostics và steady-state. Đo backend thật cho K4, giữ phần cấp
   phát vanilla được attribution riêng; 64B/pass fixture distortion cũ không
   được tự mở rộng thành số chung hay coi là 0 byte toàn pass.

Gate K4 gốc vẫn là exact 0 Java heap byte cho toàn measured backend call path,
kể cả allocation vanilla bên trong lời gọi. Attribution một phần sang Mojang
chưa đóng gate này. Đánh giá cách dùng lại resource/binding/API trước; không thêm
custom visual shader để tránh allocation. Nếu còn allocation bắt buộc, giữ phần
đó mở và trình giới hạn/đề xuất contract riêng, không tự nâng ngưỡng.

Không có lỗi/gap chứng minh thì giữ implementation hiện hành. Không bắt buộc
chia nhỏ file, đổi public API hay xây registry/plugin framework mới để đóng C2.

## 6. C3 — Đóng khoảng cách preview và release của G6-G/H

Đề xuất contract release: distortion Direction B hiện hành + volume S1; giữ
các biến thể chưa hỗ trợ bị reject. Đây là đề xuất cần chốt trước khi đổi manifest,
không phải quyết định bật cờ trong lượt lập kế hoạch.

1. G6-G: kind `DISTORTION_WAVE` và `distortionVectorBuffer=true` đi cùng nhau.
   Ring dùng plane/radii; RIFT dùng solver spec/path; MACH hướng theo velocity.
   Giữ precedence đã chốt, không tạo guard mới chỉ vì field chung không dùng
   trong một solver. Không đổi protocol hoặc durable checkpoint cho render-only path.
2. G6-H: thêm kind `VOLUME_FIELD` nếu chọn phát hành S1; giữ `volumeFieldV2=false`.
   `VolumeSubsetPolicy` vẫn chặn scattering/anisotropy/warp/curl hoặc shape/material
   ngoài S1. Không dùng cờ V2 để quảng bá renderer S1.
3. Test-first normal loading registry → manager → actual prepared state →
   quality → submission; target capability-off độc lập vẫn reject. Preview flags
   kết hợp không làm mở feature khác. Chỉ đổi manifest sau các kiểm liên quan xanh.
4. Giữ giới hạn tài nguyên, GL state restoration, reset/resize/close và allocation
   attribution. Client visual hiện được bỏ qua; ghi NOT VERIFIED, không đổi thành
   PASS và không tự yêu cầu tạo world/server/game-directory mới.

Nếu chưa chốt release: gói giữ trạng thái “chưa quyết định promotion”, không
gọi implementation còn thiếu. Không dùng việc người dùng miễn test làm quyền bật cờ.

## 7. C4 — Material/UV và feature parity còn thiếu

Đây là phạm vi lớn, phải xử lý từng hàng; không hứa một patch phủ hết schema.
Owner: Runtime/render + Core math khi cần. Mỗi hàng cần quyết định nhận tập field
cụ thể, oracle, budget và guard còn lại trước implementation.

| Nhánh | Khoảng thiếu có source | Thứ tự và điều kiện đóng |
|---|---|---|
| C4.1 Basic UV/material | CUBE, DIRECTIONAL_HULL và các basic mesh mới chưa có đường textured tương ứng | Inventory từng kind; định nghĩa UV seam/winding, dùng shader vanilla textured, PNG/reload/negative-scale, count/bounds parity; giữ sphere representation riêng |
| C4.2 Spline texture | Renderer hiện màu; repeat/scroll bị chặn | Payload UV + metric distance/caps, scroll theo Core age, không evaluator Runtime thứ hai; giải count/bounds/cache và allocation trước mở guard |
| C4.3 Custom OBJ UV/material | Payload hiện chỉ giữ positions; MTL appearance chưa đi tới submit | Giữ UV/material-group theo immutable payload, texture resource binding/last-valid nguyên cặp; reuse public loader, không viết OBJ parser mới vì tiện |
| C4.4 Spline wave/morph | Wave và section_morph reject; adaptive+dynamic cũng bị chặn | Wave trước, morph sau; Core-evaluated progress, normal/frame/bounds thật, topology/budget; adaptive+dynamic chỉ mở khi có contract sampling mới |
| C4.5 SDF mở rộng/animation | `StaticSdfMeshAdapter` nhận static subset | Bổ sung operator có oracle trước; animation cần thiết kế update frequency, work cap, publication/backpressure/pin/bounds riêng; không rebuild nặng mỗi render callback |
| C4.6 V4/lighting/smoke/dissolve/volume V2 | `materialV4`/`uvScroll` và nhiều field còn bị chặn; flipbook chỉ là exception hẹp | Inventory đúng field/consumer; đánh giá khả thi vanilla; chọn từng contract trước khi triển khai, không bật coarse flag để nhận tất cả |

Các hạn chế OBJ (tri/quad, usemtl, vertex budget), cloth/rod ALPHA, GPU particle
Subset 1 và volume S1 phải nằm trong ma trận C0. Chỉ mở rộng khi đã chốt semantics;
giới hạn cố ý không được gỡ bằng cách âm thầm bỏ field. Mục nào giữ là giới hạn
release cần ghi disposition được chấp nhận; mục nào tiếp tục hẹn triển khai vẫn
là feature backlog, không được xóa khỏi tổng kết “hết nợ”.

PARTICLE_FIELD, ELECTRIC_ARC_FIELD, METABALL_MESH cùng các path màu của SDF/volume
cũng đang bị guard PNG từ chối. C0 phải ghi từng kind là color-only có chủ đích
hoặc đưa vào nhánh UV được chọn; không mặc định chúng đã nằm trong C4.1 hay đã
có texture chỉ vì geometry kind được nhận. Bộ Material/UV không đóng nếu còn
ô support chưa có owner/disposition.

Oracle tối thiểu cho mỗi nhánh được chọn: literal mesh/UV tính tay; reserved ==
submitted fill/wire; transform world lớn + signed scale; parameter/time/restore
parity; reject target-off; cache invalidation/reload lỗi và hai instance độc lập.

## 8. C5 — Solver, public API và snapshot

Owner Core + QA; dựa ma trận solver duy trì trong REPO_MAP, không đếm grep gộp class.

1. Giữ production V2, ribbon history và standalone legacy/coupled theo contract
   thật. Không ép interface chung hoặc xóa public route do chưa có caller repo.
2. Rà snapshot authoritative, ownership mảng và configuration/colliders cho
   API đang được dùng. Chỉ thay public snapshot mutability bằng compatibility
   plan; không clone mảng mỗi tick để giải immutability.
3. Đề xuất cho pair-snapshot: giữ A (không thêm API) tới khi có production
   consumer. Ghi quyết định giữ route này như governance; không gọi thiếu API là bug.
4. Nếu chọn B: transient PairSnapshot thật immutable, chốt config/collider
   ownership, lưu coupler topology + active + lastDir, validate-all-before-write
   và hành vi lỗi giữa commit. Oracle save tại k → restore → N bước so k+N,
   gồm degenerate direction; không tự thêm durable codec/network contract.

Đóng C5 khi mỗi route có consumer/owner/semantics/decision rõ. Nếu yêu cầu thêm
pair API được giữ mở thì tiếp tục liệt kê là feature pending, không báo đã triển khai.

## 9. C6/C7 — Hiệu năng có ngân sách và correctness khóa trước

### C6. K1 mixed cloth/rod

Theo [kế hoạch K1, §15](docs/plans/CORE_RUNTIME_REPAIR_IMPLEMENTATION_PLAN.md#closure-plan).
Giữ 10 cloth 17×17 + 20 rod 24 nodes/radial 8, assets/order/seeds/iterations/
compliance/collision/pins/lifecycle/geometry. Boundary là toàn bộ
`core().advance(0.025)` của 30 effects; mốc khoảng 14ms trong kế hoạch K1 là
baseline của cửa sổ này, không phải riêng solve constraints. Khóa
máy/JDK/power/backend/counts và không có workload CPU cạnh tranh khi đo.

- C1 sửa report trước. 300 warmup, ba run × 500 tick; submit 1000 mẫu/run theo
  harness khóa. Profile tìm hotspot ở run riêng, đo đóng gate không có profiler.
- Mỗi patch tối đa 1–2 hotspot được profile chứng minh; thử invariant/cache/
  lookup/broadphase tương đương trước. Invalidate sau tear/pin/reconfigure/restore.
- Trước sửa, regression rest/stretch/shear/mass/collision/CCD/tear/continuation
  ở đường bị tác động. Giữ raw-state parity/thứ tự số học; đổi thuật toán phải có
  accuracy reference độc lập và đánh giá execution revision/protocol.
- Cả ba run phải đạt advance p95 ≤3ms, publish ≤1ms, submit ≤2ms theo boundary
  cũ, giữ raw p50/p95/max và sample count từng run. Submit ≤2ms là metric cũ
  của `BenchmarkConsumer`; backend vanilla thật phải có phép đo K4 riêng ở C2.
  Không giảm effects/nodes/iterations, đổi timestep, dùng GPU thay CPU hoặc đổi
  target để pass. Chưa đạt thì K1 tiếp tục FAIL.

### C7. fluid_drop

Theo [kế hoạch fluid_drop](docs/plans/FLUID_DROP_PERFORMANCE_REPAIR_PLAN.md), dùng lại CPU
harness/launcher/verifier hiện có. Giữ asset 512 hạt, seed 1024, lifetime 10s,
dt 0.05, viscosity/gravity/limiter và cảnh/world/settings/camera đã khóa.

- Core CPU: ba process độc lập không tranh tải; từng nhóm tuổi sớm/giữa/cuối
  đều phải đạt p95 ≤5ms và tiêu chí median nhanh ≥4× baseline đo lại cùng
  harness. Không dùng pooled p95 che nhóm tuổi chậm. Giữ số mẫu tối thiểu mỗi
  band theo kế hoạch/harness đã khóa.
- Runtime tick ≤6ms, gồm prepare/snapshot thuộc tick; VFX CPU/GPU render mỗi
  phần p95 ≤1ms. Ba client session, mỗi session ≥1000 frame hợp lệ và đủ mẫu
  mỗi nhóm tuổi khi 512 hạt còn sống; camera path/counts giữ cố định. Đây là
  bước kiểm phần cứng tương lai, chưa được chạy hoặc tự mở lại trong lượt này.
- Frame có control cùng world đạt p95 ≤10ms mới xét scene có effect ≤16.67ms;
  control không đạt thì frame metric NOT VERIFIED. Không suy FPS từ CPU stage.
- Workload fluid khác không chậm quá max(10% baseline, 0.2ms); exact-zero cho
  vùng steady-state được đo. Giữ cache/scratch/fallback exact theo kế hoạch gốc.
- Đo riêng từng nhóm tuổi/live count và actual backend. Cụm dày có thể O(N²),
  không đổi threshold/hash hoặc dùng candidate cũ chỉ vì đã có code thử nghiệm.
- JFR/profile tách khỏi run timing nghiệm thu; giữ raw before/after từng run.
- Correctness/replay/birth/death/checkpoint phải đạt; network khi simulation
  thay đổi dùng gate multiplayer tương ứng. Không đồng nhất K1 3ms với C7 5ms.

Đóng C6/C7 bằng raw before/after trên cùng profile và QA; thay code hay kết quả
unit xanh riêng không đóng hiệu năng. Các lượt đo phần cứng hiện chưa được chạy.

## 10. C8 — Đóng K3 trên môi trường thật

Owner Core/replay + tools; tiếp nối runner C1c. Chuẩn bị bundle trên máy này
được; matrix cần Windows x86_64, Linux x86_64 và Linux ARM64 thực sự.

1. Dùng cùng artifact SHA-256, fixtures, input facts và ruleset CPU; pin JDK
   vendor/patch/build tương ứng từng kiến trúc. Không build lại mỗi máy rồi so.
2. Dataset có particles/expression/forces, cloth/rod/shear/tear, WCSPH/PBF đủ
   16 hạt seed 47001, seeds 0/1/424242 và seeds biên hợp lệ; off-grid activation,
   partition theo contract, phase self-loop/on-off-on, parameter controls,
   pause/seek/checkpoint/late join. Freeze collision/attachment/world facts ở input.
3. Mỗi môi trường chạy hai lần; so trong máy rồi toàn matrix full canonical
   stream. State/hash bit-exact; khi lệch chỉ ra field/tick và giữ report gốc.
   Serialization theo inventory C1c: toàn bộ authoritative continuation state,
   time/phase/RNG/counters/topology/schema/revision; float/double là raw bits,
   thứ tự cố định và đầy đủ active counts, không dùng phần trích mẫu.
4. Không tự đổi Math/StrictMath hoặc tolerance để làm hash khớp. Muốn đổi
   numerical contract cần accuracy/performance review và revision rõ.

Thiếu máy Linux/ARM64: chỉ đóng phần runner/bundle, K3 vẫn NOT VERIFIED.
Không tự mua cloud/đăng ký CI hoặc dùng CPU emulator làm bằng chứng phần cứng.

## 11. C9 — Tích hợp và điều kiện tuyên bố hoàn tất

1. Dùng gate logic cho thay đổi Java/runtime; đọc actual tasks/results, kể cả
   allocation task riêng. Chỉ chạy lại các focused tests/gate bị ảnh hưởng sau
   sửa, không chạy full suite sau từng comment hoặc Markdown edit.
2. GL tests chỉ chạy targeted khi pass/state/shader đổi; không dùng full testgl
   kéo benchmark không liên quan. Kiểm client hiện được bỏ qua; không tự mở
   Minecraft. Nếu sau này nhận kiểm client, dùng thư mục run/world/server sẵn,
   fixtures trong normal assets; không thêm game directories/run configs rải rác.
   C0 phải đối chiếu riêng các nghĩa vụ bằng chứng: plane/spline visual, OBJ/MTL
   loader và reload thật, K2 tear/topology/control/cleanup, cùng G/H trong world.
   Artifact cũ chỉ được dùng trong đúng phạm vi/build đã kiểm. Mục chưa có bằng
   chứng hoặc đang được miễn giữ NOT VERIFIED; không bị bỏ khỏi danh mục.
3. Network gate chỉ bắt buộc khi ảnh hưởng authoritative lifecycle/seed/time/
   protocol. G/H render-only promotion không tự tạo yêu cầu sửa server packets.
4. Đồng bộ audit/DNA/FLOWS/REPO_MAP và release contract; giữ một nguồn chi tiết
   cho mỗi bảng. Không đưa log tạm vào maintained docs, không tạo lịch sử status mới.
5. Báo riêng: IMPLEMENTED, VERIFIED LOGIC, VERIFIED GL, PERFORMANCE PASS/FAIL,
   NOT VERIFIED, hoặc INTENTIONAL DECISION. Waiver không chuyển metric chưa đo
   thành PASS. Khoản còn pending phải xuất hiện trong tổng kết cuối.

Chỉ nói **đã hết nợ trong phạm vi release đã chốt** khi C0–C9 có disposition
và chứng cứ phù hợp; mọi BUG/STRUCTURE và performance target nhận làm đã đạt.
Nếu K1/C7 còn FAIL, K3 thiếu máy hoặc feature nhận triển khai vẫn bỏ dở thì phải
ghi còn mở. Không được đóng kế hoạch bằng cách đổi tên khoản nợ.

## 12. Giao việc Luna và lệnh kiểm chứng dự kiến

Chỉ dùng `gpt-6-luna` với reasoning `xhigh` theo yêu cầu người dùng. Tối đa ba
worker và coordinator; giao non-overlapping scopes, không chạy hai Gradle hoặc
benchmark/client tranh tải trong cùng workspace. Git hiện có baseline cục bộ;
chỉ dùng worktree khi cần cô lập thay đổi cụ thể, không bắt buộc cho patch nhỏ.

| Đợt | Luna A | Luna B | Luna C / QA | Coordinator |
|---|---|---|---|---|
| 1 | C1b probe/verifier + tests Python | C1c runner/comparator + tests Core; sau đó C1a Core regression nếu cần | C1a audit/diagnostic plan read-only, review patch của A/B | C0, khóa baseline và lịch chạy kiểm |
| 2 | C2 Runtime resource/ownership gap đã xác nhận | C5 Core snapshot/solver gap đã xác nhận | Review và kiểm độc lập | Chốt C3/C4, bàn giao file chung tuần tự |
| 3 | C3 hoặc một nhánh C4 Runtime | Nhánh C4 Core độc lập | Regression, guard và resource review | Tích hợp registry/backend/quality/bounds/capabilities |
| 4 | Nhận vai Core/performance cho C6 mixed | Core/fluid C7, chỉ đo khi A ngừng đo | Attribution/accuracy review | Điều phối timing sạch, giữ raw results |
| 5 | C8 bundle/matrix | Sửa defect từ matrix | C9 QA docs/gate | Báo trạng thái đóng thực tế |

Đợt 1 có thể chuẩn bị song song; build/test chạy tuần tự. Mỗi handoff phải có
file đổi, contract/oracle, command+exit thật, giới hạn chưa kiểm và lỗi mới ngoài
scope. Không nhận báo cáo “count ổn” làm bằng chứng template không rebuild;
dùng observable/counter đúng claim, mutation check khi oracle cần chứng minh.

Vai chuyên môn được giao lại theo đợt; người implement không tự nghiệm thu
patch của mình. `core/build.gradle` hiện đã tách test, C1a mặc định chỉ kiểm
cấu hình này; sửa build chung nếu phát hiện lỗi phải giao một owner riêng và
bàn giao tuần tự, không để Luna B/C cùng chỉnh.

Lệnh đã tồn tại, chỉ dùng ở bước triển khai tương ứng; direct Gradle cần JDK21
và môi trường temp/cache hợp lệ theo `dev.ps1`:

```powershell
# C1a: task exact-zero riêng, không JaCoCo
.\gradlew.bat :core:allocationTest --rerun-tasks --offline --no-daemon --console=plain --max-workers=1
# Gate Java/runtime sau patch hành vi
powershell.exe -File dev.ps1 test
# C1b: gán $reportDirectory tới report sẵn; không launch client
python tools/run-dynamic-mesh-probe.py --verify-only "$reportDirectory"
# C7: các unittest verifier/harness hiện có
python -m unittest discover -s tools/tests -p 'test_fluid_drop*.py'
```

Lệnh test C1b mới, packaging/comparator K3 và targeted GL filters phải được ghi
theo tên deliverable thực khi tạo xong; không giả định CLI/task chưa tồn tại.
Lượt lập kế hoạch này chỉ đọc source và kiểm tài liệu, không chạy các lệnh trên.
