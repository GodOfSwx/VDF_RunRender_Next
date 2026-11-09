# Kế hoạch đóng nợ kiến trúc còn lại

Ngày lập: 2026-10-27. Workspace: `D:/VFX-Test/VDF_RunRender_Next`.
Trạng thái: **ĐANG THỰC HIỆN — DeepSeek triển khai các gói hiện tại,
coordinator lên kế hoạch và review; các gói giữ điều kiện đóng riêng bên dưới**.

## 1. Đích đóng và baseline

Kế hoạch tiếp nối [P0–P8](docs/plans/reference/ARCHITECTURE_DEBT_REPAIR_PLAN.md), không làm lại các
gói đã nghiệm thu. Trạng thái source/subset duy trì tại
[CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md); điều hướng tại
[REPO_MAP.md](REPO_MAP.md). Java 21, Minecraft 1.21.1, NeoForge 21.1.244 giữ nguyên.
Kế hoạch này bao trùm `:core` và `:runtime`; module `:gameplay` (luật kỹ năng
thuần Java, thêm sau ngày lập kế hoạch) không nằm trong C0–C9 và có gate riêng
`:gameplay:check`.

- Manifest hiện nhận 19/21 geometry kinds. G6-G distortion và G6-H volume có
  implementation/preview nhưng chưa được nhận trong manifest production.
- P0–P8, spline và G6-A..F đã có kết quả logic theo từng đợt. Không dùng tổng
  test cũ làm kết quả cho thay đổi sắp tới.
- **Năm** exact-zero allocation regression chạy trong `:core:allocationTest` không
  JaCoCo và đã được thực thi lại: particle, cloth legacy, batch expression, cộng
  hai solver V2 thêm 2026-11-09. JVM không hỗ trợ bộ đếm được ghi nhận SKIPPED
  bằng JUnit assumption. Việc thêm V2 đóng lỗ hổng "gate canh đường không ai chạy":
  cloth legacy không có caller production, còn `DynamicXpbdCloth`/
  `BranchingCosseratRod` mới là đường `CoreMeshPlayback`. Nguyên nhân các lần
  680B/72B trước đây vẫn chưa xác định; lượt pass mới không chứng minh đã sửa
  nguyên nhân đó.
- K1 mixed, hiệu năng fluid_drop và allocation backend có điều kiện đóng khác
  nhau. **K3 đa nền tảng đã đóng do người dùng bỏ khỏi phạm vi ngày 2026-10-28**;
  chỉ yêu cầu Windows, không ghi portability PASS. Raw-state capture tiếp tục
  là công việc độc lập theo [kế hoạch bàn giao](docs/plans/RAW_STATE_CAPTURE_IMPLEMENTATION_PLAN.md).
- Người dùng đã cho phép tiếp tục các gói đóng nợ hiện có và chạy probe client
  trên máy rảnh. Các lượt GL, texture reload và K4/JFR đã được giao riêng; dùng
  lại game directory hiện có, giữ options/world/server của người dùng. Mỗi lượt
  kiểm chỉ chứng minh đúng phạm vi của nó; giới hạn visual vẫn phải ghi rõ.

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
| C8 | K3 đa nền tảng — ĐÓNG DO BỎ PHẠM VI | Không còn là gate release | Windows là môi trường hỗ trợ; không claim Linux/ARM64 |
| C9 | Tích hợp, tài liệu và nghiệm thu cuối | Các gói liên quan | Không có khoản mở bị bỏ quên hoặc ghi PASS bằng suy luận |

Làn làm trước: **C0 → C1 → C2**, đồng thời chốt thiết kế C3/C4/C5. Chỉ tối ưu
C6/C7 sau khi phép đo đáng tin. Raw-state capture C1c có kế hoạch riêng; không
cần matrix C8 nữa. Không cam kết thời gian hoặc mức tăng FPS khi chưa đo.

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
test particle exact-zero, `v2/CouplingCollisionRegressionTest` và production hot
path chỉ khi có attribution.

Test collision steady-state dùng 20.000 bước warmup trên cùng fixture rồi đo
nguyên 500 bước reset + step với assertion exact 0. Cửa sổ sau 100 bước đã có
allocation rải rác trong các lượt chẩn đoán; đây là sửa phần chuẩn bị phép đo,
không phải xác nhận đã sửa allocator trong solver/JVM. Nguồn cấp phát gốc của
các lần 680B/72B trước đây vẫn chưa xác định.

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

Producer và verifier đã bổ sung raw samples cho từng run, định danh workload
và gate cả ba run độc lập; median chỉ còn dùng trình bày. Verifier từ chối
bool/NaN/Infinity, sample thiếu, workload/backend lệch và bộ đếm allocation
không khả dụng. Metric allocation được ghi rõ là của `BenchmarkConsumer`,
không phải toàn backend vanilla. Probe dùng pass OPAQUE đúng với asset và ghi
số vertex thực phát trong từng run; verifier từ chối đường submit không phát
đỉnh dù topology báo đủ. Chưa chạy client/performance mới nên K1/K4
vẫn chưa được đóng bằng các regression của verifier.

Các guard kế thừa của probe attraction, trajectory, sphere, fluid surface,
fluid traits và multiplayer wake, cùng invariant stdout của CPU benchmark
launcher, dùng kiểm tra tường minh thay vì bare `assert`. Giữ nguyên điều kiện,
thông báo và `AssertionError`, kể cả việc chỉ tạo thông báo khi thất bại;
`python -O` không được xóa các kiểm tra này. Các test của launcher chỉ dùng
fixture/mock, không được tính thành một lượt chạy client hoặc benchmark thật.

1. Lưu từng run có ID, raw samples/counts, warmup, backend, workload hash và
   boundaries; aggregate chỉ để trình bày. Gate cả ba run độc lập.
2. TDD bằng report fixture: ba run đạt; một run chậm dù median đạt; thiếu run;
   NaN/Infinity/bool; giảm effect/node/triangle; sai backend; sample thiếu.
   Verifier phải fail đúng nguyên nhân, cả Python thường và `-O`.
3. Phân biệt fake `BenchmarkConsumer` và backend vanilla thật; không gắn số
   allocation/submit của consumer giả vào K4. Giữ import an toàn và `--verify-only`.

### C1c. Runner determinism hiện có

Tái sử dụng `tests/core/java/dev/archetype/vfx/core/DeterminismBundleMain.java`.
Runner đã bỏ giới hạn 16 row/hạt và 24 vertex, ghi các trục mesh cùng topology,
đối chiếu stream theo trường và dùng thư mục candidate riêng. Bộ đóng gói tại
`tools/determinism_bundle.py` kiểm schema và SHA-256 artifact; launcher yêu cầu
SHA-256 của cả bundle. `verify` bảo vệ reference kể cả khi output candidate là
hard-link tới file reference.

Phạm vi hiện tại là raw bits của các frame đã xuất kết hợp contract checkpoint
portable: codec checkpoint chuẩn hóa signed zero và có các slot backing-array
không active. Đây **chưa** là full raw-bit authoritative continuation state.
Phần cần triển khai tiếp nằm trong [kế hoạch raw-state capture](docs/plans/RAW_STATE_CAPTURE_IMPLEMENTATION_PLAN.md);
nó độc lập với K3 đa nền tảng đã được người dùng bỏ khỏi phạm vi.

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

**Trạng thái C2 sau lượt rà 2026-11-05 (source + logic gate, chưa đo backend).**
Các đường source dưới đây đã được đối chiếu trực tiếp. Một gap được sửa; phần còn
lại giữ nguyên, không refactor:

- Registry: `prepare` cấp epoch qua `allocateEpochAndInvalidateCache` rồi build
  procedural mesh; `apply` bake CUSTOM_MESH một lần/batch, kiểm epoch dưới
  `reloadLock`, và `applyCustomMeshSnapshot` giữ nguyên cặp definition+binding cũ
  khi một dependency hỏng (kể cả procedural + custom trong cùng definition).
- **Đã sửa:** registry sở hữu `proceduralMeshCache` nhưng trước đó không có hook
  đóng, nên worker/queue/payload của cache sống qua client shutdown. Nay registry
  implement `AutoCloseable`, `close()` idempotent chuyển tiếp cho cache; đường
  `GameShuttingDownEvent` gọi nó trong `finally` sau các cleanup renderer/compute
  hiện có, và **không** gọi khi đổi world. Cleanup dùng chung một thân hàm nhận
  registry owner; production truyền `INSTANCE`, còn test lifecycle truyền một
  registry mới để chạy đúng thân cleanup mà không đóng singleton dùng chung trong
  JVM test. Regression headless kiểm cache closed/future canceled/worker barrier/
  post-close reject/repeated close. Việc handler được gọi headless **không** chứng
  minh Minecraft thật đã giao event; phép kiểm client bổ sung bên dưới xác nhận
  riêng event delivery và trạng thái cache đóng.
- `ProceduralMeshCache`: executor nội bộ 2 worker + queue có biên 16, dedup
  in-flight theo key, quyền publish theo token/epoch, `close()` hủy task và chặn
  ghi sau đóng; LRU chỉ áp cho entry không pin. Không viết lại cache.
- `VdfInstance`: giữ CUSTOM_MESH payload bằng tham chiếu mạnh theo geometry (không
  pin cache) và pin một lần cho mỗi cache key procedural duy nhất lúc tạo;
  `stop()` unpin đúng một lần và lặp lại là no-op.
- `BasicRenderBackend`: material/fluid surface dùng `WeakHashMap`, revision
  snapshot xóa material/fluid/texture cache và dựng lại dome cache; `resetWorld`
  và `close` tách vai trò; `close` tháo các provider khỏi `RenderQuality`/visibility.

Đã chạy lại logic gate ngày 2026-11-05 (`dev.ps1 test` rồi ép chạy lại
`:core:check :runtime:test :runtime:jar`) trên source cuối; exit 0. Lượt đó
**chưa** có module `:gameplay`, nên nó không bao phủ luật kỹ năng; từ 2026-11-09
`dev.ps1 test`/`testgl` chạy thêm `:gameplay:check`. Kết quả chi
tiết chỉ nằm trong báo cáo bàn giao, không phải hằng số của tài liệu. Gate này chỉ
chứng minh logic chạy được, **không** đóng C2/K4 và không chứng minh event
Minecraft thật đã chạy.

Kiểm chứng bổ sung ngày 2026-11-05: `dev.ps1 testgl` đạt trong các fixture GL
được discovery chọn; `TextureRenderProbe` (`:runtime:runClient -PtextureProbe`,
override tạm dùng lại `run-world-probe`) đã kiểm PNG, reuse RenderType trước
reload và invalidation sau reload trên client thật ở màn hình tiêu đề. Phạm vi
là `audit/texture_sparks`, `audit/texture_smoke`, `audit/texture_halo`; fixture
thiếu hoặc có lỗi vẫn làm probe fail, kể cả khi còn last-valid. Các lỗi definition
ngoài bộ fixture được ghi riêng trong report, không tuyên bố toàn registry sạch
lỗi. Capability production không đổi; asset preview bị từ chối vẫn được báo.

Phép đo K4 nay có mode `vdfrunrender.dynamicMeshProbe.backendAllocationOnly`
trong `DynamicMeshRenderProbe` hiện có. Mode này đo lời gọi thật
`BasicRenderBackend.render` (visibility, quality, profiler và flush bật), trên
snapshot mô phỏng đã chuẩn bị và giữ cố định; setup/tick/growth, clear FBO,
readback và ghi report nằm ngoài cửa sổ đo. Bộ cảnh gồm control rỗng, textured
particles, cloth/rod và aerodynamic air-tunnel; không đại diện mọi wake/geometry.
JFR chẩn đoán riêng đã ghi stack cấp phát trong lời gọi render. Đã sửa thống kê
visibility thành snapshot bất biến chỉ tạo khi được hỏi, thêm bridge telemetry
scalar; thay collection RenderType tạo node mỗi pass bằng bảng băm/danh sách
tái sử dụng giữ thứ tự và equality; bỏ iterator trong các vòng lặp effects đã
được profile. Regression headless đo selection + telemetry sau warmup, không
bao nhánh frustum tạo AABB; giữ oracle snapshot, frustum/pending và độc lập instance.
Lượt client sau sửa chạy trên source production cuối của gói K4, control rỗng đạt exact-zero nhưng
các cảnh có geometry vẫn cấp phát, nên **K4 vẫn mở**. Số đỉnh và bytes ảnh probe
giữ nguyên trong các fixture đã kiểm; không suy rộng thành shader-pack/FPS PASS.
Không trừ control, nới ngưỡng hay miễn trừ allocation vanilla. Report/raw samples
nằm trong `runtime/build/reports/dynamic-mesh-probe/`; sidecar phân biệt source
của từng lượt, baseline trước sửa và recording JFR chẩn đoán với lượt đo không JFR.

Kiểm chứng C2 bổ sung dùng mode `backendIsolationOnly` của cùng probe, một FBO
và hai backend đồng thời sống. Fixture spline có control point theo tham số;
chuỗi A → B → A → đóng B → A giữ ảnh/count/reservation của A. B có thêm effect
ở xa bị cull; snapshot A ngay sau B, trước khi A vẽ lại, giữ counter/budget của
A. Receipt cũng kiểm FBO/viewport sau khi đóng scope. Setup fixture dùng chung
với preflight headless; không dùng một bản dựng scene riêng để tự chứng minh.
Listener `GameShuttingDownEvent` ở LOWEST chỉ quan sát: cache mở trước yêu cầu
stop, nhận event một lần và thấy cache đóng sau cleanup production. Receipt
terminal mới là điều kiện đạt, không phải exit 0 riêng lẻ. Phạm vi này đã được
kiểm trên client thật; không suy ra mọi cleanup/fault hoặc mọi geometry đều đạt.
Artifact tại `runtime/build/reports/dynamic-mesh-probe/c2-isolation/`.

Reload ngoài texture đã được kiểm thêm trong mode `customReloadOnly` của
`TextureRenderProbe` hiện có, qua ResourceManager → registry → manager →
pinned payload → backend thật. Fixture chỉ dùng CUSTOM_MESH màu đã hỗ trợ:
OBJ/MTL hợp lệ A → MTL hỏng nhưng OBJ vẫn qua preflight → bản C hợp lệ có
geometry mới. Lượt lỗi giữ cùng identity của cả definition và binding A;
instance tạo sau lỗi vẫn dùng A. Khi recovery xuất bản cặp mới, instance A
đang sống vẫn giữ payload, tuổi và ảnh cũ. Reservation khớp số đỉnh thực của
từng capture. Đây không phải triển khai OBJ UV/material.

Probe khôi phục lựa chọn pack bằng một reload bất đồng bộ trước khi gỡ pack
do nó tạo; host kiểm receipt mới, run ID, exit code và options/server/save
inventory sau khi client thoát. Đã kiểm trên client thật ở màn hình tiêu đề,
không mở world. Lỗi registry công bố là thông báo loader đã bọc; nguyên nhân
MTL được đối chiếu riêng bằng bytes/hash resource đang phục vụ và phép thay
đổi có kiểm soát, không claim đã giữ được exception cause đầy đủ. Receipt,
ảnh và provenance tại `runtime/build/reports/texture-probe/custom-reload/`.
Headless test có kiểm junction thật; ca file-symlink cần quyền tạo link vẫn
chưa thực thi trên máy này, không tính là PASS.

Đường lỗi render đã kiểm thêm bằng mode `backendFaultOnly` trong
`DynamicMeshRenderProbe`: một subclass BufferSource vanilla ném đúng exception
đã định sau khi một quad hoàn chỉnh được ghi, trước lần lấy buffer tiếp theo.
Cảnh lỗi khác vị trí cảnh baseline. Repro trên client thật cho thấy quad cũ
lọt vào ảnh recovery dù số đỉnh mới và reservation vẫn khớp; vì vậy chỉ kiểm
counter hoặc map builder rỗng sau recovery không đủ.

`BasicRenderBackend` nay kết thúc riêng các RenderType mà pass lỗi đã chạm
tới, giữ nguyên exception gốc và đính lỗi cleanup phụ nếu có; `finally` xoá
metadata pass và reference tới BufferSource. Cùng probe, fixture và source
kiểm thử đã cho ảnh recovery khớp baseline sau sửa, backend thứ hai không đổi.
Đây là xử lý phục hồi frame kế tiếp, không rollback những stage đã vẽ.
FBO/viewport được kiểm sau khi scope capture đóng và thuộc trách nhiệm fixture,
không được tính thành bằng chứng backend tự sở hữu các state đó.

Receipt client và host cuối cùng cùng đạt, với run ID/freshness/exit code,
hash ảnh/source/class và dữ liệu người dùng được đối chiếu riêng. Artifact tại
`runtime/build/reports/dynamic-mesh-probe/backend-fault/`: các lượt trước giữ
nguyên verdict, kể cả host từ chối do lỗi launcher; `host-confirm/` là lượt
xác nhận tự động cuối. Phạm vi chỉ là lỗi `getBuffer` sau quad hoàn chỉnh;
chưa chứng minh phục hồi lỗi vertex thiếu thuộc tính hoặc lỗi shader/draw.
Source backend đã đổi sau phép đo K4 cũ, nên số đo đó không chứng minh
allocation của phiên bản backend hiện tại và K4 vẫn mở.

Còn mở: truy và loại allocation trên backend thật để đạt exact-zero (gồm
allocation vanilla bên trong call path), các loại reload/fault ngoài fixture
texture và CUSTOM_MESH màu nêu trên, GL/fault và các tổ hợp hai backend ngoài
fixture spline đã chạy, cùng
nghiệm thu trong world/shader-pack/performance. Không mở rộng kết quả probe
thành các cam kết đó; report/capture sinh ra thuộc riêng lượt chạy.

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
   attribution. Volume preview dùng lưới LOD có ngân sách và tối đa 16 component;
   vượt capacity giữ batch hợp lệ theo khóa ổn định. Kiểm lại cảnh nhiều volume
   trong world hiện có trước khi chốt promotion; không đổi GL offscreen PASS thành
   world visual/FPS PASS và không tạo world/server/game-directory mới.

Nếu chưa chốt release: gói giữ trạng thái “chưa quyết định promotion”, không
gọi implementation còn thiếu. Không dùng việc người dùng miễn test làm quyền bật cờ.

## 7. C4 — Material/UV và feature parity còn thiếu

Đây là phạm vi lớn, phải xử lý từng hàng; không hứa một patch phủ hết schema.
Owner: Runtime/render + Core math khi cần. Mỗi hàng cần quyết định nhận tập field
cụ thể, oracle, budget và guard còn lại trước implementation.

| Nhánh | Khoảng thiếu có source | Thứ tự và điều kiện đóng |
|---|---|---|
| C4.1 Basic UV/material | CUBE, PYRAMID, CONE, ANNULUS, ARC_BLADE và DIRECTIONAL_HULL có đường PNG component: FULLBRIGHT, OPAQUE/ALPHA/ADDITIVE. CUBE lặp ảnh trên sáu mặt; PYRAMID dùng UV phẳng X/Z liên tục trên năm mặt; CONE dùng chiếu đĩa X/Z liên tục cho thân và đáy; ANNULUS dùng UV phẳng full-disk quanh outer radius theo mặt phẳng đã khai báo (XY=(x,y), XZ=(x,z), YZ=(y,z)) với lỗ giữa là hình học thật; ARC_BLADE dùng một phép chiếu phẳng liên tục trên cả ba mặt phẳng (XY=(x,y), XZ=(x,-z), YZ=(y,z)) chuẩn hoá quanh bao ngoài r+w/2, giữ nguyên cung một phần, độ dày, taper, vách và hai nắp như hình học thật — vách/nắp lặp lại màu biên đã chiếu theo chiều dày chứ không unwrap độc lập, nên liên tục nhưng không phải unwrap đầy đủ từng mặt. Cả ANNULUS và ARC_BLADE là bề mặt hai phía NO_CULL (flat và thick), không nhân đôi đỉnh mặt sau. Chiếu phẳng/đĩa bỏ góc ảnh vuông và không bảo đảm không méo. Không mở particle/atlas/UV scroll; UV CONE/PYRAMID/ANNULUS/ARC_BLADE/RING_SHELL có oracle pixel GL offscreen với shader vanilla và PNG thật, còn chờ kiểm lại hình ảnh trong world. RING_SHELL nay cũng có đường PNG component cho DOME (hở và closed_bottom) và TORUS, đủ ba mặt phẳng XY=(x,y), XZ=(x,axial,-y), YZ=(axial,x,y): dùng chung một phép chiếu phẳng chuẩn hoá quanh bao ngoài r+w/2 với ARC_BLADE, lặp màu ảnh theo chiều cao trục nên mặt cong/đáy lặp lại màu đã chiếu chứ không unwrap đầy đủ; topology DOME/TORUS cố định (kể cả vành đáy) giữ nguyên lỗ giữa và vòng 360, bề mặt hai phía NO_CULL không nhân đôi mặt sau. Basic PNG subset đã có đường implementation cho các kind trên nhưng chưa kiểm lại hình ảnh trong world, shaderpack và FPS, và các nghĩa vụ material/preview khác vẫn chưa xác minh | Giữ regression UV/winding, PNG/reload, signed-scale và count/bounds parity cho CUBE/pyramid/cone/annulus/arc/hull/RING_SHELL; giữ UV cạnh chung của CONE/PYRAMID/ANNULUS và UV trùng nhau tại đỉnh hình học trùng của ARC_BLADE/RING_SHELL, dùng detail LOD đã reserve/topology authored cố định và kích thước runtime. Giữ sphere representation riêng, không mở rộng sang world/shaderpack/FPS hay material/preview khác |
| C4.2 Spline texture | Renderer hiện màu; repeat/scroll bị chặn | Đã xong phần PNG chuẩn hoá legacy (FULLBRIGHT, OPAQUE/ALPHA/ADDITIVE): body U chạy 0..1 và wrap ở cạnh nối (seam giữ U=1, không về 0), V lấy từ centerline Core đã sample 0..1; nắp dùng chart phẳng riêng nửa-UV quanh tâm và chuẩn hoá theo biên section tĩnh ở hai đầu, không chung chart với thân. Producer vẫn là Core (`SplineMeshTemplate.writeNormalizedTextureUvsInto`), Runtime chỉ áp inset nửa texel theo kích thước ảnh thật lúc submit — không có evaluator Runtime thứ hai. Đã có phạm vi proof cho width/depth/twist, prepare theo control point, ownership row và budget/restore/checkpoint. Ảnh cần mép U tileable để giấu seam wrap; nắp là chart độc lập; chưa có metric texel density và không hứa unwrap đầy đủ. Còn REJECTED/pending package riêng: `texture_repeat_length`/`texture_scroll_speed`, MaterialV4/uvScroll, wave/morph. Chưa xác minh world/shaderpack/FPS/client reload; toàn bộ C4.2 chưa đóng |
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

**Phạm vi C4 của lượt đóng nợ hiện tại (2026-11-05).** Người dùng chỉ chọn sửa
tính đúng của material/UV thuộc các feature Next **đã tồn tại**; lượt này không mở
feature mới. Vì vậy C4.1/C4.2 vẫn chỉ ở mức đường implementation + unit test
hiện có: chưa có thay đổi hành vi nào được chứng minh là lỗi và sửa trong lượt
này, và các oracle world/shaderpack/FPS/client-reload vẫn NOT VERIFIED. C4.3
(OBJ material/UV), C4.4 (spline wave/morph/metric UV), C4.5 (animated SDF) và
C4.6 (Material V4/uvScroll/volume V2) nằm **ngoài phạm vi được chọn** — giữ
nguyên trạng thái feature backlog như bảng trên, không đóng, không promotion.
Cùng lý do, C3 (distortion/volume G6-G/H) giữ preview-only: không đổi manifest,
capability, protocol hay checkpoint cho các path này.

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

## 10. C8 — K3 đa nền tảng: đã đóng do bỏ phạm vi

Quyết định người dùng ngày 2026-10-28: chỉ cần Windows; bỏ yêu cầu kiểm
Windows/Linux/ARM64 và không tạo một matrix thay thế. Đây là **CLOSED — SCOPE
REMOVED**, không phải bằng chứng determinism đa CPU/OS đã PASS.

Không có task matrix tự chạy trong module build hoặc `dev.ps1` cần gỡ. Giữ
runner, bundle và regression hiện có vì còn dùng cho kiểm state/replay trên
Windows. Không xóa công cụ hay dữ liệu người dùng chỉ vì bỏ gate K3.

Raw-state capture là việc độc lập đã được giao lập kế hoạch tại
[RAW_STATE_CAPTURE_IMPLEMENTATION_PLAN.md](docs/plans/RAW_STATE_CAPTURE_IMPLEMENTATION_PLAN.md).
Nó không tái mở nghĩa vụ Linux/ARM64; các giới hạn raw capture hiện tại vẫn
phải được ghi rõ tới khi thực sự triển khai.

## 11. C9 — Tích hợp và điều kiện tuyên bố hoàn tất

1. Dùng gate logic cho thay đổi Java/runtime; đọc actual tasks/results, kể cả
   allocation task riêng. Chỉ chạy lại các focused tests/gate bị ảnh hưởng sau
   sửa, không chạy full suite sau từng comment hoặc Markdown edit.
2. Chạy GL correctness tests targeted khi pass/state/shader đổi; full testgl
   gate loại timing benchmark riêng. Kiểm client theo gói đã được người dùng
   cho phép, dùng thư mục run/world/server sẵn và fixtures trong normal assets;
   không thêm game directories/run configs rải rác.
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
Nếu K1/C7 còn FAIL hoặc feature nhận triển khai vẫn bỏ dở thì phải
ghi còn mở. Không được đóng kế hoạch bằng cách đổi tên khoản nợ.

## 12. Giao việc Luna và lệnh kiểm chứng dự kiến

Chỉ dùng `gpt-6-luna` hoặc `gpt-6.1-terra` với reasoning `xhigh` theo yêu cầu
người dùng. Tối đa ba
worker và coordinator; giao non-overlapping scopes, không chạy hai Gradle hoặc
benchmark/client tranh tải trong cùng workspace. Git hiện có baseline cục bộ;
chỉ dùng worktree khi cần cô lập thay đổi cụ thể, không bắt buộc cho patch nhỏ.

| Đợt | Luna A | Luna B | Luna C / QA | Coordinator |
|---|---|---|---|---|
| 1 | C1b probe/verifier + tests Python | C1c runner/comparator + tests Core; sau đó C1a Core regression nếu cần | C1a audit/diagnostic plan read-only, review patch của A/B | C0, khóa baseline và lịch chạy kiểm |
| 2 | C2 Runtime resource/ownership gap đã xác nhận | C5 Core snapshot/solver gap đã xác nhận | Review và kiểm độc lập | Chốt C3/C4, bàn giao file chung tuần tự |
| 3 | C3 hoặc một nhánh C4 Runtime | Nhánh C4 Core độc lập | Regression, guard và resource review | Tích hợp registry/backend/quality/bounds/capabilities |
| 4 | Nhận vai Core/performance cho C6 mixed | Core/fluid C7, chỉ đo khi A ngừng đo | Attribution/accuracy review | Điều phối timing sạch, giữ raw results |
| 5 | Raw-state capture theo kế hoạch riêng | Sửa defect capture/continuation | C9 QA docs/gate | K3 không còn chặn release |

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
# Regression verifier/comparator, không mở client
python -m unittest discover -s tools/tests -p 'test_dynamic_mesh_probe.py'
python -O -m unittest discover -s tools/tests -p 'test_dynamic_mesh_probe.py'
python -m unittest discover -s tools/tests -p 'test_determinism_bundle.py'
# Toàn bộ verifier/harness unit tests, bao gồm các probe kế thừa
python -m unittest discover -s tools/tests
python -O -m unittest discover -s tools/tests
# C1c: packaging/launcher hiện có; --help mô tả các input artifact cần pin
python tools/determinism_bundle.py pack --help
python tools/determinism_bundle.py run --help
# C7: các unittest verifier/harness hiện có
python -m unittest discover -s tools/tests -p 'test_fluid_drop*.py'
```

Các lệnh C1b/C1c trên đã có implementation. Packaging và runner cần artifact
cùng build; smoke Windows không chứng minh portability ngoài Windows. Targeted GL
filters chỉ bổ sung theo deliverable thực, không giả định task chưa tồn tại.
