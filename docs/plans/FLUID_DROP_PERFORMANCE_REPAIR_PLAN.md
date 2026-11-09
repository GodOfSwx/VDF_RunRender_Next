# Kế hoạch sửa hiệu năng fluid_drop

## 1. Mục tiêu và phạm vi

Xử lý hiện tượng một instance `vdfrunrender:audit/fluid_drop` trong world gây tụt
hiệu năng mạnh. Giữ 512 hạt, seed 1024, lifetime 10 giây, vật liệu, kích thước,
viscosity, luật vật lý và điều khiển hiện tại. Sửa đường tính toán dùng chung
trong Core; không giảm workload hoặc tăng timestep để tạo kết quả đẹp.

Tài liệu này là kế hoạch thực hiện, chưa phải bằng chứng đã sửa. Các công việc
mesh/tear/matrix trong `CORE_RUNTIME_REPAIR_IMPLEMENTATION_PLAN.md` vẫn có phạm
vi riêng; ngân sách mesh 3 ms không tự áp cho fluid_drop.

> **Tạm hoãn (2026-11-07):** người dùng tạm hoãn toàn bộ tối ưu hiệu năng, gồm fluid
> và K1/K4; kế hoạch này giữ nguyên làm candidate, không chạy benchmark và không
> tuyên bố đạt ngân sách trong phạm vi hiện tại.

Stack hiện hành: Java 21, Minecraft 1.21.1, NeoForge 21.1.244, Gradle/JUnit 5.
Không thêm framework hoặc thư viện profiling mới.

Báo cáo người dùng ngày 2026-11-06: một instance `vdfrunrender:audit/fluid_drop`
làm FPS giảm khoảng 20%. Đây là quan sát tay gần đúng, không có FPS tuyệt đối,
không có phép đo kiểm soát và không rõ stage nào (runtime tick, prepare hay
render) chịu trách nhiệm; không dùng nó làm baseline hay bằng chứng nhân quả.
Các phép đo CPU headless chỉ đo `CoreEffectInstance.advance`, không phải FPS
toàn world.

## 2. Điều đã biết và điều còn phải xác minh

| Nội dung | Bằng chứng hiện có | Giới hạn kết luận |
|---|---|---|
| Core CPU đắt | Baseline gốc đã có ba process, mỗi process 800 tick warmup/600 tick đo asset 512 hạt; aggregate p95 theo tuổi sớm/giữa/cuối khoảng 32.50/30.26/18.77 ms | Đây là bản gốc lịch sử. Ngày 2026-11-06 headless harness hiện hành đo lại F0 đóng băng (prepatch) và candidate hai lane trên cùng workload: candidate nhanh hơn ở sớm/giữa nhưng sớm và giữa vẫn vượt 5 ms; xem mục 3.2 |
| Mesh nước nhẹ hơn | `liquid_surface_mesh_water` 128 hạt: median 1.47–3.21 ms trong cùng harness | Khác cả tham số vật lý và lifetime; chưa gồm dựng surface/render |
| Hotspot nằm trong WCSPH CPU | JFR tập trung ở density, viscosity weights, forces all-pairs | Sampling chỉ xác định hotspot, không chứng minh allocation bằng 0 |
| Nhiều lượt duyệt cặp | 512 hạt, trung bình 10.63 substep/tick ở probe; ba pass cặp/substep | Khoảng 4.17 triệu lượt kiểm tra cặp/tick, không phải 4.17 triệu cặp tương tác hợp lệ |
| GPU hiện không nhận asset này | `Gl43ComputeBackend.supportsFluidSpec`: viscosity phải <= 0; asset có 0.1 | Đây là giới hạn capability có chủ đích, không phải bằng chứng GPU bị lỗi |
| Nhánh hash không được chọn | CPU chọn hash khi n > 256 và cellVolume >= 150; probe đo max khoảng 6.82 | Chưa chứng minh ép hash sẽ nhanh hơn ở cụm hạt dày |
| Tác động trong world | Smoke client thật đã thu runtime tick, AFTER_LEVEL CPU, GPU query và frame interval của đúng một instance; camera/control có reference và proof bytecode | Smoke là kiểm đường đo; chưa có ba session baseline/candidate đạt điều kiện máy và ngân sách |

Diagnostic snapshot ở tuổi 0,5/2/6/9/9,5 giây đã ghi số cặp force hợp lệ lần
lượt 80.222/72.277/32.312/14.961/13.303 trên 130.816 cặp được kiểm. Đây là
snapshot chọn tuổi, không phải tổng per-substep. Vẫn cần đối chiếu whole-path
candidate, staging/fallback và frame budgets trên khoảng đo không tranh tải.
Không kết luận rest_density=1000 là sai nếu chưa kiểm contract/đơn vị và trạng
thái thực. Không đổi tham số này trong đợt tối ưu.

## 3. Hướng kỹ thuật và các lựa chọn

Ưu tiên giảm công việc lặp trong CPU WCSPH, giữ đường CPU sử dụng được khi GPU
không có hoặc không hỗ trợ spec. Không đưa mô phỏng ra khỏi Core.

1. Đo riêng all-pairs hiện tại, spatial hash hiện có và phương án lưu cặp lân
   cận theo từng substep. Dùng lại `SpatialHashGrid`, `FluidComputeLayout` và
   scratch SOA hiện hữu; kiểm tra `SphFluidSolver` trước khi thêm helper mới.
2. Với WCSPH, vị trí giữ nguyên giữa density/viscosity/forces trong cùng một
   substep. Có thể xây danh sách cặp và lưu hình học dùng chung một lần, rồi
   tái sử dụng qua các pass. Density phải hoàn tất trước viscosity; viscosity
   limiter phải hoàn tất trước force. Không gộp sai các dependency này.
3. Cặp phải duy nhất, i < j, theo thứ tự xác định. Ưu tiên giữ thứ tự cộng và
   biểu thức số học cũ để kết quả bitwise khớp. Không gọi SIMD/parallel/fast-math
   là tối ưu tương đương nếu chưa kiểm tác động đến kết quả.
   Cache phải giữ predicate riêng: density nhận r² < h² kể cả trùng vị trí;
   viscosity/forces còn yêu cầu r² > 1e-8; surface normals có cutoff riêng
   r² >= 1e-12 và q > 0. Không dùng một filter force chung làm mất density.
4. Cụm dày có thể vẫn cần O(N²) tương tác. Hash không đảm bảo O(N) trong trường
   hợp này. Chọn nhánh từ phép đo đại diện, không thay ngưỡng 150 bằng một con
   số khác chỉ để fluid_drop pass. Nếu cần selector mới, chi phí chọn nhánh
   cũng phải được tính trong benchmark và thứ tự quyết định phải deterministic.
5. Cache hình học chỉ hợp lệ trong substep hiện hành. Sau integrate phải xây
   lại; sau restore, đổi spec, birth/death, capacity hoặc đổi instance cũng
   phải vô hiệu hóa đúng. Không dùng cache WCSPH cho PBF sau projection làm
   đổi vị trí nếu chưa có thiết kế và regression riêng.
6. Cache dùng mảng primitive có giới hạn. Mức thiết kế ban đầu: tối đa 8 MiB
   scratch bổ sung cho cache của backend CPU hiện tại; chốt layout/bytes ở G1.
   Chốt số byte/entry và tổng arrays, kể cả mảng cũ+mới khi growth; 512 hạt
   có tối đa 130.816 cặp không thứ tự. Ưu tiên chuẩn bị storage ngoài loop đo.
   Không cấp O(capacity²) không giới hạn. Khi đầy phải chạy đường exact không
   cache, không cắt hàng xóm, bỏ hạt hoặc dùng dữ liệu từng phần. Đường overflow
   phải không allocate: phát hiện trước pass dùng cache, bỏ cache chưa đủ và
   thực hiện trọn substep bằng nhánh uncached; không commit nửa chừng.
7. Hoãn mở rộng GPU viscosity khỏi đường sửa chính. Nếu CPU chưa đạt đích,
   tiếp tục profile và cập nhật thiết kế; không tuyên bố hoàn tất nhờ chỉ máy
   có GPU nhanh. Mọi mở rộng GPU cần kế hoạch parity/fallback/barrier riêng.

### 3.1 Điều chỉnh sau thử nghiệm: gather lực theo hạt, một barrier

Candidate hai pha (tính lực mỗi cặp một lần, lưu cache O(N²), rồi reduction
theo hạt) cho raw-bit parity và allocation bằng 0, nhưng profile nhanh vẫn ở
khoảng 12–14 ms, cao hơn ngân sách Core 5 ms. JFR cho thấy cả chuẩn bị cặp lẫn
reduction đều chiếm đáng kể CPU ở caller và worker. Candidate này bị loại vì
không đạt mục tiêu và giữ một cache cặp lớn. Hoisting, reciprocal có guard,
lọc trục sớm và tile hình học/sqrt cũng chưa cho gain đủ để giữ; không đổi
phép chia hay công thức trong lượt thử tiếp theo.

- Chỉ chạy đường gather trong shortcut WCSPH đã chứng minh density luôn ở sàn,
  viscosity limiter luôn bằng 1 và surface tension bằng 0; giữ ngưỡng 256–1024
  hạt, tối đa ba worker cộng caller. Với hạt đích `p`, duyệt các chỉ số thấp
  hơn tăng dần, tính lực theo đúng hướng cặp gốc `(i,p)` rồi trừ vào tổng `p`;
  sau đó duyệt chỉ số cao hơn tăng dần, tính `(p,j)` rồi cộng. Giữ nguyên từng
  biểu thức float, epsilon và thứ tự cập nhật. Mỗi cặp được tính lại cho hai
  đầu mút; đây là đánh đổi có chủ ý để bỏ lượt ghi/đọc cache cặp và barrier
  thứ hai. Chỉ giữ nếu benchmark xác nhận gain đủ lớn.
- Scratch kết quả gồm ba mảng float cố định 1024 phần tử, tổng payload 12.288
  byte, cộng metadata/thread state bị chặn dưới 20 KiB. Không còn row-offset,
  lực từng cặp hay mảng accepted. N nhỏ, N quá cap, worker count bằng 0 hoặc
  validation thất bại dùng scalar path nguyên bản. Native stack của worker là
  chi phí riêng, không tính vào payload Java này.
- Mỗi generation chia hạt thành các range rời nhau. Worker chỉ đọc snapshot
  mảng đầu vào và ghi ba result slot của hạt mình; caller cũng tính một range.
  Một monitor generation/completion tạo happens-before, không tạo task/future/
  latch mỗi bước. Chỉ sau khi caller và toàn bộ worker hoàn tất thành công,
  caller mới chép kết quả vào gia tốc authoritative; integrate/commit vẫn ở
  caller. Lỗi runtime phải drain/join rồi fallback toàn bước, không commit một
  phần. Lỗi fatal được phát lại sau drain; interrupt flag được giữ. Team lỗi
  bị tắt tới close để tránh vòng respawn.
- Worker daemon sống lại sau close/restart nhưng không tăng theo số instance;
  backend đóng pool ở shutdown thật. Kiểm tra restart, fatal error, interruption,
  thread cleanup và allocation 0 ở caller lẫn worker sau warmup.
- Regression raw-bit so sánh với scalar oracle cho 1–3 worker, 255/256/257/512/
  1024/1025 hạt, điểm theo cả ba trục, đúng/trước cutoff, coincident và signed
  zero; replay full authored asset 512 hạt giữa CPU trực tiếp và backend GPU
  khả dụng nhưng trả `false`, so checkpoint/frame ở 0,5/2/6/9,5 giây và xác
  nhận fallback metrics. Profile ngắn 12 lượt trong lúc máy có tải nền
  cho p95 median khoảng 12,4 ms ở gather và 13,3 ms ở bản hai pha đã lưu; gather
  có một outlier 22,9 ms. Cả hai vẫn vượt mục tiêu 5 ms, và số đo này chỉ để
  định hướng vì CPU đang tranh tải. Không nới ngân sách 5 ms, đổi asset,
  substeps hay vật lý để làm candidate pass.

### 3.2 Trạng thái đo hiện hành: hai lane trong gather (headless, 2026-11-06)

Lượt thử hiện hành chỉ đổi cách sắp xếp hai vòng lặp cặp trong
`FluidParticleForceGatherPool.gatherParticle` thành hai lane độc lập, giữ nguyên
thứ tự cộng trừ và mọi biểu thức float; không đổi vật lý, workload, worker hay
bộ nhớ cặp. Nó không phải bản hai pha O(N²) đã bị loại ở trên và cũng không thay
thế kết luận lịch sử đó.

Đo bằng `tools/run-fluid-drop-cpu-benchmark.py` hiện có, ba tiến trình JVM độc lập
cho mỗi phía (800 tick warmup/600 tick đo, 512 hạt, không profiler, không JFR),
trên cùng workload. Cột F0 dưới đây là **lần chạy đối chứng cùng giờ dùng lại
đúng lớp prepatch đã đóng băng**, không phải median của lần chạy gốc 19:44. Số là
median của ba p50/p95 theo từng run, không phải percentile gộp mẫu:

| Nhóm tuổi | F0 đối chứng p50 → candidate p50 | F0 đối chứng p95 → candidate p95 | Diễn giải |
|---|---|---|---|
| sớm 0,25–2 s | 6,3299 → 5,8071 ms (~8,3% thấp hơn) | 6,7779 → 6,4541 ms | vẫn > 5 ms |
| giữa 2–6 s | 5,5166 → 5,0730 ms (~8,0% thấp hơn) | 6,5098 → 5,9783 ms | vẫn > 5 ms |
| cuối 6–9,5 s | 3,2845 → 3,2395 ms | 4,3665 → 4,3289 ms | gain nhỏ/không thuyết phục |

p95 từng run của candidate: sớm 6,1646–6,7232 ms; giữa 5,9602–6,1000 ms; cuối
3,9844–4,3458 ms. Đối chứng cùng giờ không cho thấy hồi quy hệ thống rõ ở nhóm
cuối; đây không phải bằng chứng nhân quả về nguyên nhân. Trạng thái age-band
0,5/2/6/9/9,5 giây khớp bit với F0, và `advanceAllocatedBytes` bằng 0 chỉ trong
các nhóm tuổi được chỉ định. Ngoài các nhóm tuổi đó, mọi run F0 gốc/đối chứng ghi
6624 byte và mọi run candidate ghi 7232 byte (+608) tại đúng một tick spawn được
đo (lifecycle 2, tick 0, tuổi 0,05 s, ngoài mọi nhóm tuổi); nguyên nhân chưa được
khoanh định (không kết luận classloading/JIT/setup), nên không có tuyên bố zero
cho toàn lifecycle.

Giới hạn: đây là CPU headless của `CoreEffectInstance.advance`, không phải FPS
trong world và không chứng minh đã hồi phục tụt FPS người dùng thấy. Sớm và giữa
vẫn FAIL ngân sách 5 ms, nên fluid_drop chưa đóng. Tiêu chí 4× hình thức so với
baseline gốc lịch sử không được tái chứng nhận bởi phép so sánh current-vs-current
này; chạy candidate bằng harness mà không truyền baseline gốc sẽ ghi
`overallGateStatus = INCOMPLETE` và exit 1, đúng như thiết kế — không đổi nhãn
thành PASS và không miễn trừ cổng. Chẩn đoán JFR riêng chỉ định vị hotspot, không
phải bằng chứng thời gian. Kiểm tra thực tế trong world vẫn để mở: launcher hiện
sao chép `gameDirectory`/world, chưa có lần chạy world nào được xác minh cho bản
vá này, và lần thử thực dụng sau này nên dùng run/world sẵn có của người dùng.

## 4. Bản đồ file và trách nhiệm

| Phần | File hiện có cần đọc/sửa theo bằng chứng | Trách nhiệm |
|---|---|---|
| CPU solver | `src/core/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java` | Core: pass cặp, scratch, selector, giữ WCSPH/PBF và legacy overload |
| Tái sử dụng dữ liệu | `src/core/java/dev/archetype/vfx/core/SpatialHashGrid.java`, `SphFluidSolver.java`, `compute/FluidComputeLayout.java` | Core: reuse hoặc helper nhỏ nếu thật sự cần; không gộp hai solver trong một refactor lớn |
| Clock/playback | `src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java` | Core: kiểm dt/substep/history; chỉ sửa nếu có repro riêng |
| Backend bridge | `src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java` | Core: kiểm staging, fallback và authoritative commit; không sửa API nếu chưa cần |
| Runtime | `src/next/java/dev/vdfrunrender/runtime/VdfInstance.java`, `render/BasicRenderBackend.java`, `diagnostics/VfxProfiler.java` | Runtime: đo tick/prepare/render; chỉ sửa hotspot đã xác minh |
| GPU capability | `src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java` | Runtime: giữ reject spec không hỗ trợ và state restoration |
| Fixtures | `src/next/resources/assets/vdfrunrender/vdf/audit/fluid_drop.vdf.json`, `liquid_surface_mesh_water.vdf.json`, `liquid_water.vdf.json` | Giữ asset gốc làm workload; test variant phải đặt tên riêng |
| Tests/probes | Các test fluid/compute hiện có; `tests/client/java/.../FluidTraitsRenderProbe.java`, `tools/run-fluid-traits-probe.py`, `tools/tests/` | QA/tools: mở rộng đúng scope; giữ các kiểm visual/lifecycle hiện hữu |

Không chia hai người cùng sửa CPU backend. Thứ tự bàn giao: coordinator chốt
harness/contract → Core triển khai từng candidate → Runtime tích hợp probe →
QA đọc diff, chạy kiểm tra và phản biện → owner sửa lỗi → coordinator tổng hợp.
QA review thiết kế trước production và review lại code/bằng chứng khi hoàn tất.

Artifact đã có trong triển khai; sự tồn tại của runner không đồng nghĩa các
performance gate đã đạt:

- `benchmarks/core/java/dev/archetype/vfx/core/FluidDropCpuBenchmark.java` và task
  Gradle `:core:fluidDropBenchmark`: chạy whole playback asset, không chỉ kernel.
- `src/core/java/dev/archetype/vfx/core/compute/FluidParticleForceGatherPool.java`
  cùng `FluidParticleForceGatherPoolTest`, `WcsphFastPathParityTest`,
  `FluidWcsphIntegrationAllocationTest` và `playback/FluidDropAssetReplayTest`:
  reference/parity, worker lifecycle, overflow, allocation và replay asset thật.
- `tools/run-fluid-drop-cpu-benchmark.py` và
  `tools/tests/test_fluid_drop_cpu_benchmark.py`: chạy/kiểm ba tiến trình CPU,
  đối chiếu state hash, allocation, ngân sách và tốc độ tương đối.
- `tests/client/java/dev/vdfrunrender/render/FluidDropPerformanceProbe.java`
  và `tools/run-fluid-drop-performance-probe.py`: world/frame timing riêng,
  dùng lại launch/render helpers hiện có thay vì copy toàn bộ launcher.
- `tools/tests/test_fluid_drop_performance_probe.py`: kiểm verifier trước khi
  dùng report để đóng gate.
- CPU reports ở `core/build/reports/fluid-drop-performance/<run-id>/`; client
  reports ở `runtime/build/reports/fluid-drop-performance/<run-id>/`. Mỗi run
  có manifest, sample data và summary; screenshot/JFR tách khỏi loop đo.

Nếu mở rộng mode hiện có đạt cùng yêu cầu với ít mã hơn thì dùng mode đó và
cập nhật tên artifact trong kế hoạch, không tạo hai harness trùng chức năng.

## 5. G0 — Khóa đầu vào và baseline có thể tái chạy

1. Ghi hash source/classes/Core bundle/JAR/assets, JDK build/flags, OS/CPU/GPU,
   driver, power mode, backend thực dùng, seed, dt và chế độ profiler. Xác nhận
   class đang chạy khớp source; không dùng bundle cũ trong client.
2. Lưu bản gốc các file sẽ sửa, tách baseline/candidate bằng run ID. Không ghi
   đè report baseline và không yêu cầu Git nếu workspace là source snapshot.
3. Chuẩn hóa harness ngoài JUnit timing assertions: warmup ít nhất 300 tick
   qua nhiều lifecycle, đo 3 process độc lập × ít nhất 500 tick có hạt sống.
   Mỗi process baseline và candidate dùng cùng cấu hình và lịch tuổi mô phỏng.
4. Asset lifetime 10 giây không đủ cho 500 tick liên tục: tạo instance mới
   ngoài vùng đo, lấy mẫu các tuổi sớm/giữa/cuối (.25–2, 2–6, 6–9.5 giây).
   Không kéo dài lifetime hoặc tính tick đã hết hạt. Mesh đối chứng dùng cửa
   sổ còn sống của chính asset; không lấy thời gian sau khi mesh hết lifetime.
5. Ghi từng run: p50/p95/max, số mẫu, tuổi, live count, substep count, dt đã
   xử lý, backend/fallback, pair checks/accepted pairs và memory footprint.
   Báo p50/p95 theo từng nhóm tuổi bên cạnh số gộp; G1 áp cho cả nhóm tuổi,
   không chỉ số gộp bị chi phối bởi khoảng thời gian nhẹ nhất.
   Counter/JFR chạy pass chẩn đoán riêng, không trộn với timing nghiệm thu.
6. Đo tách `CoreEffectInstance.advance(0.05)`, snapshot, Runtime tick, render
   CPU và GPU elapsed; không cộng các stage lồng nhau. Không chạy benchmark
   cùng Gradle nặng, JFR hoặc nhiều client benchmark.
   Ghi tải nền trước phiên; kết quả khi game hoặc job nặng khác đang tranh
   CPU/GPU chỉ dùng chẩn đoán, phải đo lại trước khi nghiệm thu.

**Đạt G0:** baseline dài đủ mẫu, workload không nhẹ đi và có thể tái chạy cả
trước/sau. Các số 30 mẫu ban đầu chỉ dùng để định hướng điều tra.

## 6. G1 — Khóa contract và ngân sách

Ngân sách đề xuất cho đúng máy baseline, cùng JDK/power mode/workload; đây là
đích phải đạt, không phải tốc độ đã chứng minh:

| Metric | Điều kiện đóng |
|---|---|
| Core advance, fluid_drop 512 | p95 <= 5 ms/tick 0.05 giây ở cả 3 run; median nhanh ít nhất 4× baseline đo lại cùng harness |
| Runtime tick một instance | p95 <= 6 ms, bao gồm prepare/snapshot thuộc tick |
| Render riêng effect | VFX pass CPU render p95 <= 1 ms và VFX pass GPU elapsed p95 <= 1 ms; báo thêm control cùng world khi effect đã stop |
| Frame toàn client | Với control cùng world, cùng camera path, VFX đã stop và p95 <= 10 ms: cảnh có fluid_drop p95 <= 16.67 ms; đo uncapped, VSync off, báo riêng frame có tick và frame chỉ render |
| Tác dụng phụ | Workload fluid hiện có không chậm hơn quá max(10% baseline, 0.2 ms) ở p95 trên cùng profile |
| Allocation | Exact 0 Java heap byte trong steady-state của vùng tick/compute được đo sau warmup; render đo riêng đúng boundary |
| Correctness | Reference/oracle, replay, lifecycle và required real probes đều đạt |

Control không đạt điều kiện nền thì frame gate là NOT VERIFIED, không tự
chuyển thành PASS. Máy khác profile chỉ nhận correctness/telemetry cho đến khi
có baseline tương ứng. Ngân sách được khóa trước tối ưu; không nâng ngưỡng hoặc
giảm sample/workload sau khi thấy candidate fail. Chốt memory budget, ownership,
cache invalidation và overload nào bị tác động trước G3.

Contract mặc định: kết quả CPU cùng input/lịch bước giữ bitwise như baseline.
Thay đổi timestep, thứ tự cộng, viscosity limiter, gravity hoặc thông số asset
là đổi semantics, không được âm thầm đưa vào tối ưu. Nếu thay đổi số học thật
sự cần thiết, tách thiết kế/fixture/tolerance và đánh giá execution revision,
checkpoint, protocol; chưa chốt tương thích thì không đóng G1/G6.

## 7. G2 — Bảo vệ hành vi và tạo phép đo thất bại đúng nguyên nhân

Đọc và tận dụng `FluidNeighborBenchmarkTest`, `SpatialHashGridTest`,
`ComputePairwiseInteractionTest`, `FluidConsistencyRegressionTest`,
`CoreFluidSimulationTest`, `FluidReplayDeterminismRegressionTest`,
`ComputeRecoveryRegressionTest`, `FluidRenderAllocationTest` trước khi thêm test.
Benchmark hiện có không thay thế workload playback asset 512 hạt này.

- Oracle nhỏ độc lập: 1/2/3 hạt với kết quả density/force có thể tính tay;
  viscosity tắt/bật và trường hợp limiter thực sự kích hoạt. Không copy nguyên
  method production rồi coi đó là oracle độc lập.
- Parity với reference CPU gốc: 0/1/2/64/128/256/257/512 hạt; dense, sparse,
  clustered, cell boundary âm/dương; khoảng cách bằng/gần h, trùng vị trí,
  gần ngưỡng r²; density/pressure/position/velocity đều được kiểm.
- Chứng minh mỗi cặp chỉ một lần và thứ tự ổn định qua kết quả quan sát được
  hoặc test helper package-private có mục đích rõ; không reflection private
  fields, không test bằng grep source.
- Full-spec WCSPH và legacy overload đều giữ contract. PBF, viscosity/surface
  tension và spec hỗn hợp phải có regression nếu dùng chung scratch/helper.
- Overflow cache: kết quả bằng reference, không missing neighbors, không
  double-force, không partial commit; capacity/spec/instance thay đổi liên tiếp
  không dùng dữ liệu cũ. Đo riêng setup/growth với steady state đã prewarm.
- Playback actual asset seed 1024: hai instance độc lập, checkpoint/restore
  tại ít nhất 0.5/2/6 giây, continuation cùng lịch dt; pause/resume/step/stop,
  natural expiry và nhiều emitter không trộn state. Không yêu cầu các lịch
  dt khác nhau phải bitwise nếu contract hiện tại không bảo đảm điều đó.
- Substep khoảng 10/11 do biên số thực được ghi và bảo vệ trong đợt này. Nếu
  muốn sửa clock, phải có repro và test riêng; không giảm substep để đạt speed.
- Verifier performance dùng Python unittest: vượt ngưỡng/NaN/thiếu metric,
  sai backend, thiếu mẫu, live count giảm, age sai, old report, skip GPU bị
  giả PASS đều phải thất bại hoặc trả NOT VERIFIED chính xác.

Test bảo vệ refactor có thể xanh ở baseline. Test hành vi mới/bug thật phải
đỏ vì đúng assertion trước khi sửa; compiler/environment fail không tính RED.
Baseline performance gate phải ghi FAIL trung thực trước tối ưu. Không đặt
ngưỡng thời gian máy đích vào JUnit platform-independent.

## 8. G3 — Thử nghiệm có kiểm soát rồi chọn implementation

1. Đo histogram hàng xóm và phân rã ba pass trên đúng fixture; kiểm density/
   pressure và nhánh fallback, không suy luận từ tên fluid hoặc appearance.
2. Thử lần lượt trên bản cô lập: A = CPU gốc; B = tái sử dụng cặp/hình học
   WCSPH; C = hash hiện có ở vùng nó có lợi. Không sửa nhiều yếu tố một lần.
3. Mỗi candidate chạy parity trước, rồi microbenchmark, rồi whole advance.
   Tính cả xây/sort danh sách, copy buffers, invalidation và overflow fallback.
   Cải thiện kernel mà whole advance không giảm thì chưa đạt mục tiêu.
4. Bỏ candidate sai số, allocation, memory hoặc regression. Nếu B tốn cache
   hơn lợi ích, thử duyệt tiled/blocked hoặc lưu ít trường hơn; đo lại trước
   khi đưa vào production. Không cần viết scheduler/cache tổng quát cho mọi
   solver chỉ để tối ưu một WCSPH path.
   Có thể xét rút gọn pass khi chứng minh được bound toán học khiến kết quả
   pass luôn là hằng số/không kích hoạt limiter. Phải là điều kiện tổng quát,
   có bound số thực bảo thủ và oracle tại hai phía ngưỡng; không hardcode id,
   seed hoặc số hạt của asset, không suy từ vài frame pressure bằng 0.
5. Chọn cách đơn giản nhất đạt G1 trên dense và không phá sparse/small N.
   Trình QA so tradeoff CPU/memory/bitwise. Nếu chưa cách nào đạt, giữ việc
   performance mở và quay lại profile; không chuyển sang giảm particle count.

**Đạt G3:** có candidate thắng whole-path benchmark với parity đã chứng minh,
không chỉ một đoạn solver nhanh hơn trong fixture nhân tạo.

## 9. G4 — Triển khai Core và kiểm memory/lifecycle

- Tích hợp candidate theo từng commit logic hoặc bản backup/diff tương đương.
  Chạy focused tests sau mỗi thay đổi; refactor chỉ khi chúng đang xanh.
- Giữ `synchronized`/ownership scratch hiện tại cho đến khi có thiết kế thread
  safety riêng. Không đưa async simulation hoặc thay đổi client/server owner.
- Cache là derived state, không đưa vào checkpoint nếu có thể rebuild từ state
  authoritative. Restore không phụ thuộc cache của lần chạy trước.
- Giữ validate toàn bộ kết quả trước commit, giữ history/interpolation và
  fallback khi backend fail. Không bỏ validation để tiết kiệm CPU.
- Đo exact allocation với ThreadMXBean sau warmup cả dense/sparse/overflow,
  nhiều instance xen kẽ và CPU explicit/GPU reject. Counter unavailable báo rõ.
  Native/direct/GPU memory theo dõi riêng; heap 0 không chứng minh không leak.

**Đạt G4:** Core correctness và memory gate đạt; snapshot replay vẫn khớp.

## 10. G5 — Client thật, render và fallback

1. Tận dụng launcher/probe fluid hiện có; thêm mode performance một instance
   hoặc probe nhỏ riêng nếu tái sử dụng làm hỏng coverage cũ. Chuẩn bị classes,
   resources, Core bundle, launch args và probe-world; ghi renderer thực tế.
2. Cùng probe-world/view: VFX stopped → một fluid_drop → stopped lặp lại,
   resolution/world settings/time/weather cố định. Main performance view
   phải giữ cụm 512 hạt trong khung hình: dùng camera path theo tuổi được
   ghi từ reference, áp cùng path cho baseline/candidate/control. Asset rơi
   xuyên qua world không được ra khỏi camera rồi vô tình làm benchmark nhẹ.
   View camera đứng yên và xa/out-of-view là diagnostic riêng, không đóng
   main render gate. Ghi camera transform/distance theo sample/age.
   Capture trước/trong/sau riêng ngoài loop đo để kiểm visible và cleanup.
3. Đo Runtime manager tick thực và frame qua integration thông thường, không
   chỉ vòng gọi solver/offscreen render dồn trong một event rồi gọi là FPS.
   CPU submit/flush không đại diện GPU elapsed; dùng query tách riêng nếu cần.
4. 3 session độc lập, mỗi session >= 1.000 frame hợp lệ và đủ tick samples
   theo G0. Lặp cùng seed qua nhiều lifecycle, mỗi lúc chỉ một instance; chỉ
   tính main samples trong các nhóm tuổi .25–2/2–6/6–9.5 giây với 512 hạt
   sống. Báo quantiles và counts từng nhóm tuổi, không lấy post-expiry để đủ
   1.000 mẫu. Render-only fixed-state là phép đo bổ sung. Loại loading/setup/
   reset khỏi metric có ghi rõ; lifecycle end/cleanup được kiểm pass riêng.
   Main timing dùng uncapped/VSync off, ghi FPS cap và presentation mode.
   Profile theo cấu hình người dùng là pass bổ sung và ghi setting riêng.
5. Thêm storage mẫu giới hạn trong probe: `VfxProfiler` chỉ giữ 240 mẫu CPU,
   `GpuFrameTimer` hiện chỉ cho mẫu GPU mới nhất/count, chưa đủ p95 nghiệm thu.
   Dùng arrays/ring preallocate, timestamp-query ring, đọc kết quả khi available;
   không chờ query bằng glFinish/readback blocking trong main frame loop.
   Ghi missing/dropped queries, query capacity và sample-to-frame association;
   phải đủ mẫu hợp lệ từng nhóm tuổi, thiếu thì NOT VERIFIED. Tách ba metric:
   CPU VFX stages, GPU elapsed của VFX pass, và full frame intervals. Không
   coi thời gian GPU VFX pass là toàn bộ GPU frame.
6. Khóa RenderQuality/adaptation ở profile nghiệm thu để workload so sánh
   không đổi; ghi qualityScale, LOD/admission, authored/live/submitted counts.
   Main view phải xác nhận 512 hạt đều được submit và capture thấy effect.
   Chạy thêm adaptation production mặc định, báo mọi giảm chất lượng/admission;
   không dùng việc tự giảm hạt để đóng performance gate 512 hạt.
7. GPU enabled/disabled phải giữ viscosity và state. Chế độ GPU reject phải
   báo actual CPU fallback, không nhận nhãn GPU PASS. Đo staging cost trước
   khi quyết định thêm capability preflight; không làm rộng compute API chỉ
   vì thấy có copy nhỏ trong source.
8. Kiểm pause/resume/step/stop/scrub nếu hiện hỗ trợ, gizmo và authoring panel;
   giữ vanilla visual shaders. Nếu render là hotspot thứ hai, thêm regression
   riêng rồi mới sửa; không tự thay pipeline hoặc giảm opacity/size/geometry.
9. Launcher cần local-world loopback và GL context thật. Nếu sandbox chặn,
   chạy qua cơ chế escalation được phép; nếu môi trường vẫn không có thì
   gate ghi NOT VERIFIED, không dùng headless test thay kết quả client.

**Đạt G5:** đúng asset còn sống, đủ 512 hạt, runtime/render/frame gate đạt trên
profile đã khóa và visual/lifecycle không hồi quy.

## 11. G6 — Replay, multiplayer và tích hợp cuối

1. Chạy toàn bộ project gate; đọc exit code, failed/skipped tests và artifacts.
   Không dùng tổng test cũ hoặc một task UP-TO-DATE làm bằng chứng thay đổi mới.
2. Chạy multiplayer sau build cuối: tối thiểu 10 shared ticks và 10 fluid
   checkpoints theo gate hiện có; bổ sung đúng asset seed 1024 với đủ 512 hạt,
   late join đang chạy/đang pause, host/guest cùng tuổi, expiry/stop không ghost.
   Giữ server scheduling và protocol nếu semantics không đổi.
3. CPU explicit và GPU-enabled-but-rejected phải replay tương đương trên máy
   hiện có. Không claim bitwise đa CPU/OS nếu chưa có matrix thực; không cần
   giải quyết toàn bộ matrix khác trong đợt performance cục bộ này.
4. Chạy lại timing sạch 3 process/session sau production cuối, không chạy JFR
   cùng lúc. So source hash, workload, counts, backend và metric trước/sau.
5. QA độc lập kiểm diff và replay/oracle/performance/allocation/client/network
   artifacts; lỗi phát hiện quay về owner, sửa và rerun gate bị ảnh hưởng.
6. Cập nhật mô tả triển khai trong DNA/FLOWS/REPO_MAP chỉ ở nơi behavior thực
   thay đổi. Không đưa log tạm vào tài liệu duy trì; report máy đọc đặt dưới
   build/reports, runner/tests giữ trong source. Không tạo thêm status history.

## 12. Lệnh kiểm chứng

Các lệnh hiện có; direct wrapper cần JDK 21 và dependencies cached:

```powershell
.\gradlew.bat :core:test --tests 'dev.archetype.vfx.core.compute.*' --tests 'dev.archetype.vfx.core.playback.*Fluid*' --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1
powershell.exe -File dev.ps1 test
python -m unittest discover -s tools/tests -p 'test_fluid*probe.py'
python tools/run-fluid-traits-probe.py
python tools/run-fluid-surface-probe.py
python tools/run-multiplayer-probe.py
```

Runner CPU và world đã có. Ví dụ dưới đây cần thay các biến bằng đường dẫn
đầu vào đã lưu và thư mục output mới; launcher từ chối ghi đè bằng chứng:

```powershell
python -m unittest discover -s tools/tests -p 'test_fluid_drop*.py'
python tools/run-fluid-drop-cpu-benchmark.py --mode baseline --core-classes $baselineClasses --output-dir $cpuBaselineOutput
python tools/run-fluid-drop-cpu-benchmark.py --mode candidate --compare-baseline $cpuBaselineAggregate --output-dir $cpuCandidateOutput
python tools/run-fluid-drop-performance-probe.py --variant baseline --sessions 1 --core-classes $baselineClasses --world-template $frozenWorld --settings-template $frozenOptions --output-root $smokeOutput
python tools/run-fluid-drop-performance-probe.py --variant baseline --sessions 3 --core-classes $baselineClasses --world-template $frozenWorld --settings-template $frozenOptions --reference-path $cameraReference --output-root $worldBaselineOutput
python tools/run-fluid-drop-performance-probe.py --variant candidate --sessions 3 --reference-core-classes $baselineClasses --world-template $frozenWorld --settings-template $frozenOptions --reference-path $cameraReference --output-root $worldCandidateOutput
```

CPU dùng authored seed 1024 và instance seed 0; bốn lifecycle warmup (800 tick)
và ba lifecycle đo (600 tick), tách setup/ngoài cửa sổ tuổi khỏi steady state.
Một world smoke ghi reference camera nhưng cố ý trả mã 2 vì chưa đủ ba session.
`measurementComplete` chỉ xác nhận dữ liệu đủ và hợp lệ; phải đọc riêng
`performanceStatus`, gate failures và aggregate trước khi kết luận đạt.
World template/options phải được đóng băng ngoài thư mục các probe dùng chung,
không mở trực tiếp template bằng client khác. Reference kiểm SHA world/Core;
world đã bị probe khác lưu lại cần tạo reference mới, không sửa SHA trong report.

Fluid surface probe bắt buộc nếu code/helper dùng chung bị thay đổi, tối thiểu
phải kiểm mesh nước đối chứng. Các launcher phải đọc prerequisites trước khi
chạy; test Python không thay thế một client rendering thật. Theo lựa chọn của
người dùng, khi game khác vẫn chạy thì tiếp tục sửa/kiểm logic; nghiệm thu tốc
độ ba tiến trình CPU và ba cặp session world chờ khoảng đo không tranh tải.

## 13. Khi phát hiện hướng tốt hơn

Thực hiện trong từng gate, không chờ cuối đợt:

1. Ghi hypothesis và bằng chứng mới, phần contract bị ảnh hưởng.
2. Lưu candidate hiện có và giữ baseline/test/oracle, tạo experiment tách biệt.
3. So correctness trước, rồi whole-path timing, allocation/memory và độ phức
   tạp. Mọi chi phí setup/cache/rebuild thật đều phải nằm đúng vùng đo.
4. Nếu tốt hơn và giữ contract: cập nhật mục thiết kế/file/verification trong
   chính kế hoạch này, tiếp tục triển khai trong scope đã được giao.
5. Nếu đòi đổi luật vật lý, checkpoint/network compatibility, thêm shader hay
   làm giảm chất lượng/số hạt: nêu tradeoff cụ thể để chốt yêu cầu trước phần
   phụ thuộc. Không lén đổi tolerance hoặc đóng bug chỉ vì chạy được.

## 14. Checklist hoàn tất

- [ ] G0: baseline dài đủ mẫu và manifest có thể tái chạy.
- [ ] G1: contract, memory và performance budgets khóa trước tối ưu.
- [ ] G2: oracle/parity/replay/verifier có coverage đúng lỗi và expected fail.
- [ ] G3: lựa chọn implementation có so sánh whole-path thực tế.
- [ ] G4: Core parity, fallback, bounded memory và exact allocation đạt.
- [ ] G5: một instance world đạt tick/render/frame budgets, visual không đổi.
- [ ] G6: project gate, multiplayer sau build cuối và QA độc lập đạt.

Chỉ nói đã sửa xong khi cả bảy cổng cần thiết đạt. Báo cáo cuối phải có số
trước/sau từng run, hardware/backend, scope phép đo, counts và mọi check chưa
chạy. Không dùng GPU benchmark của workload khác để đóng fluid_drop.
