# Đặc tính chất lỏng — cụm giọt 3D

> **Vai trò: tài liệu thiết kế/baseline tham chiếu.** Các tiêu chí nghiệm thu
> trong bản này vẫn cần đối chiếu bằng chứng; vị trí “reference” không có nghĩa
> mọi tiêu chí đã hoàn tất. Công việc hiện hành theo
> [kế hoạch C0–C9](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md).

> **Cách dùng tài liệu:** các nhận định “chưa triển khai” bên dưới mô tả
> thời điểm lập kế hoạch. Source hiện đã có sphere fluid, ba asset liquid,
> contact adapter và cả fluid surface mesh. Hướng dẫn hiện hành là
> [FLUID_TRAITS.md](../../guides/FLUID_TRAITS.md). Không tạo lại các lớp/asset có sẵn hoặc
> vô hiệu `fluid.surface` chỉ để khớp phạm vi cũ; đọc implementation và chạy
> kiểm chứng tương ứng trước khi xác định phần việc còn thiếu.

## Đầu ra cần đạt

Kế hoạch thực thi cho Anti. Người dùng đã chọn **cụm giọt 3D trước**, dùng renderer hiện có. Lượt lập kế hoạch ban đầu chỉ tạo tài liệu này; trạng thái source hiện hành được phân biệt ở chú thích đầu file.

Tạo ba effect nước loãng, dầu sệt và slime sệt: phun cụm giọt cầu nhỏ, rơi dưới trọng lực, khác nhau về chuyển động tương đối giữa giọt, có phản ứng khi chạm mặt rắn và mờ dần trước khi hết lifetime. Hai mốc bàn giao:

- **A — giọt và đặc tính:** sphere hợp lệ, ba cấu hình phân biệt được bằng trạng thái mô phỏng; preview bay/rơi hoạt động.
- **B — tiếp xúc và nghiệm thu:** tiếp xúc mặt rắn, bằng chứng hình ảnh/lifecycle/multiplayer và báo cáo allocation của các đường liên quan. Chỉ chốt trọn kế hoạch khi B cũng đạt.

Đây là ba kiểu VFX có hệ số tương đối. Slime đợt này là cụm sệt có lực kết dính; chưa có mô hình đàn hồi, kéo dây hoặc giữ hình dạng.

## 1. Điểm xuất phát khi lập kế hoạch

| Phần | Đã có | Điểm cần xử lý |
|---|---|---|
| [SphFluidSpec](../../../src/core/java/dev/archetype/vfx/core/SphFluidSpec.java) | 14 trường, closed schema; viscosity, surface_tension, WCSPH/PBF | Tái sử dụng cấu hình, không tạo LiquidSpec hay hệ cohesion song song |
| [VdfComponentDecoder](../../../src/core/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java) | Đọc `emission.particle_simulation.fluid` | Giữ đây là vị trí authoring chuẩn của V1 |
| [CoreFluidSimulation](../../../src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java) | Mỗi component có spec/layout riêng; Core tích phân và commit trạng thái | Không chuyển ownership sang Runtime; accessor fluid đầu tiên của VdfInstance chỉ là diagnostics |
| [CPU backend](../../../src/core/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java) | WCSPH và PBF đều dùng viscosity và surface tension | Không viết lại solver để thêm những đặc tính đã hoạt động |
| [GL backend](../../../src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | Full-spec GL chỉ nhận WCSPH với viscosity=0 và surface_tension=0 | Ba mẫu có các lực này sẽ dùng CPU; không gọi đó là GPU fluid đã được kiểm chứng |
| [BasicRenderBackend](../../../src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java) | `renderParticles` đã có nhánh SphereGeometry | Validator chưa mở cho sphere fluid thông thường |
| [VdfDefinitionRegistry](../../../src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | Particle hiện dùng static billboard, hoặc energy inflow sphere có điều kiện | Thêm điều kiện riêng, có giới hạn cho fluid sphere; giữ nguyên điều kiện energy |
| [ParticleFeatures](../../../src/next/java/dev/vdfrunrender/runtime/ParticleFeatures.java) | Sweep, bounce/slide, sự kiện collision và child effect | Bán kính sweep hiện dùng size×.5; cần đúng bán kính sphere mới. Adapter hiện có allocation cần đo riêng |
| [FluidSurfaceMesh](../../../src/core/java/dev/archetype/vfx/core/FluidSurfaceMesh.java) | Có thuật toán và unit test | **Đã nối** (2026-11-09): `FluidSurfacePresentation` dựng `new FluidSurfaceMesh(capacity, spec)` và `BasicRenderBackend` giữ `Map<VdfInstance, FluidSurfaceSet>`; dòng cũ "chưa nối vào production renderer" chỉ đúng tại thời điểm lập kế hoạch |
| [FluidSolidCoupler](../../../src/core/java/dev/archetype/vfx/core/FluidSolidCoupler.java) | Có thuật toán/test cloth/rod coupling | Chưa có production consumer; không mô tả thành tính năng đang chạy |

`fluid_drop` đang đóng vai fixture lifecycle/multiplayer 512 billboard particles, rest_density=1000. Ví dụ geometry-level `fluid_droplet` dùng bộ số khác. **Giữ nguyên hai fixture đó**, tạo bộ mẫu mới có cùng nền số học để so sánh.

## 2. Quyết định phạm vi và cấu hình

### Một nơi khai báo mỗi đặc tính

| Ý nghĩa cho tác giả | Vị trí JSON hiện có | Quy tắc V1 |
|---|---|---|
| Độ sệt | `emission.particle_simulation.fluid.viscosity` | Hữu hạn [0,100]; khác drag không khí |
| Kết dính giữa giọt | `...fluid.surface_tension` | Hữu hạn [0,100]; không thêm key `cohesion` |
| Độ đàn hồi khi chạm | `...particle_simulation.collision_response.restitution` | [0,1], có tác dụng với mode phù hợp |
| Trượt/ma sát khi chạm | `...collision_response.friction` | [0,1], kiểm tra bằng fixture tiếp xúc |
| Kích thước giọt nhìn thấy | `geometries[].radius` × particle size | Bán kính render khác bán kính smoothing của solver |
| Độ trong và tan | Material + `opacity_over_life` | Giọt phải mờ trước khi chết, không còn geometry sau lifetime |
| Mật độ tương tác | `smoothing_radius`, `particle_mass`, `rest_density`, `stiffness` | Giữ cùng nền giữa ba mẫu; chỉ chỉnh khi có lý do và test |

Các trường fluid là số tĩnh, áp dụng khi phát effect. Reload client bằng F3+T rồi phát lại; khi sửa source resource ở development phải cập nhật `:runtime:processResources`. Không thêm slider/live binding vào lượt này.

**Trọng lực V1 giữ hành vi hiện có:** đường Core fluid dùng world-down −9.81. `motion.acceleration`, `motion.drag` và force fields không điều khiển tích phân fluid hiện tại; không giới thiệu chúng thành nút chỉnh fluid. Không thêm `gravity_scale` trong lượt cụm giọt này. Nếu làm sau, phải xử lý cả full-spec CPU/GL và đường geometry-level, cùng default compatibility.

Ba preset giọt rời dùng làm baseline không khai `fluid.surface` hoặc `fluid.coupling`. Đây là phạm vi của ba asset, không phải yêu cầu loại bỏ capability hiện có: phải giữ đường `fluid.surface` đã được nối vào renderer và mô tả trong `../../guides/FLUID_TRAITS.md`. Những cấu hình chưa có consumer, như coupling trong đường sphere-fluid hiện tại, vẫn phải được kiểm tra riêng. Không sửa khí động học, protocol, shader visual hoặc thuật toán SPH/PBF chỉ để hoàn thiện ba mẫu này.

### Điều kiện sphere fluid được mở

Thêm predicate rõ ràng trong validator, tách với điều kiện OrbEnergy hiện có:

- Có `emission.particle_simulation.fluid`; geometry SPHERE với radius dương, hữu hạn, cố định.
- Facets tối đa 8; capacity tối đa 128 mỗi component trong đường sphere mới. Dùng miền facets tối thiểu đang hợp lệ của SphereGeometry, không tự bịa một miền khác.
- Component scale unit, không parent hoặc geometry/scale drivers trong V1; vận tốc, kích thước particle và placement vẫn qua đường hiện có.
- Material không texture, không flipbook; ALPHA hoặc OPAQUE. Trail/sub-emitter chưa mở cho đường sphere mới.
- Giữ ba preset baseline ở chế độ giọt rời, đồng thời bảo toàn validation/presentation của `fluid.surface` đã có. Tiếp tục báo lỗi rõ cho `fluid.coupling` khi đường sphere fluid chưa có consumer; không gộp surface vào nhóm chưa hỗ trợ.
- Giữ nguyên static billboard fluid, ordinary particle, giới hạn energy inflow và các asset cũ.

Nếu cần helper dùng chung giữa validator/renderer/contact, đặt trong Runtime, không để Core biết OrbEnergy hay Minecraft. Không mở toàn bộ sphere particle chỉ bằng cách bỏ một lệnh `throw`.

## 3. Các bước thực hiện và handoff

### Bước 0 — khóa baseline và test đỏ

**QA + Runtime, chưa sửa production:**

1. Đọc lại source/test nêu trên và xác nhận Anti là writer duy nhất. Workspace là source snapshot, không yêu cầu Git/worktree.
2. Thêm `FluidDropletAssetsTest` và fixture tối thiểu sphere fluid: load bằng VdfLoader rồi validate bằng VdfDefinitionRegistry. Ghi nhận test đỏ do validator chưa cho phép sphere fluid; không dùng thiếu asset hoặc lỗi compile làm bằng chứng đỏ.
3. Khóa các ca cũ: billboard fluid vẫn hợp lệ; energy inflow vẫn hợp lệ; ordinary sphere particle chưa được mở; sphere vượt budget/texture/driver hoặc chức năng chưa hỗ trợ phải bị từ chối.
4. Lưu baseline đo của đường fluid CPU và collision trước thay đổi vào `runtime/build/reports/fluid-traits-probe/before`. Đây là output chạy, không tạo báo cáo lịch sử trong docs.

### Bước 1 — cho phép và vẽ giọt 3D

**Runtime/render integrator:**

- Sửa [VdfDefinitionRegistry](../../../src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) theo predicate trên.
- Tái sử dụng sphere branch trong [BasicRenderBackend](../../../src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java). Chỉ sửa renderer khi test chỉ ra chỗ thiếu; không thêm custom GLSL hoặc một renderer fluid thứ hai.
- Rà [RenderQuality](../../../src/next/java/dev/vdfrunrender/render/RenderQuality.java), [RenderBounds](../../../src/next/java/dev/vdfrunrender/render/RenderBounds.java), material pass và wire mode: count theo geometry thật, bounds chứa toàn bộ vertex được submit, không giữ chi phí sau death/opacity=0.
- Thêm `FluidDropletRenderTest`: sphere có extent trên cả XYZ, dùng đúng radius×size, alpha/color đúng, output nằm trong bounds, cost đủ cho output ở quality thực tế.
- Test quality thay đổi không đổi Core hash, số giọt mô phỏng hoặc timeline; chỉ thay admission/facets của render.
- Giữ các panel, slider hiện có, gizmo/marker, pause/step/scrub và render stages.

### Bước 2 — ba asset trên cùng nền mô phỏng

**Runtime/assets; sau bước 1:**

Tạo dưới `src/next/resources/assets/vdfrunrender/vdf/audit/`:

- `liquid_water.vdf.json` — id `vdfrunrender:audit/liquid_water`.
- `liquid_oil.vdf.json` — id `vdfrunrender:audit/liquid_oil`.
- `liquid_slime.vdf.json` — id `vdfrunrender:audit/liquid_slime`.

Nền khởi đầu để hiệu chỉnh: WCSPH, `simulation_space: "WORLD"`, cùng effect seed và motion seed=47001, cùng burst 64 giọt, capacity=128, cùng spawn volume/velocity/lifetime, radius khoảng .06–.10, facets=8. Bắt đầu bằng burst để khóa so sánh; không thêm emission liên tục trước khi mẫu đã ổn định.

Giữ cùng smoothing radius/mass/rest density/stiffness/max step. Có thể khởi đầu từ `.45 / .02 / 2 / 4 / .005` của ví dụ Core; đây là seed thiết kế, **chưa phải bộ thông số đã nghiệm thu**.

Hướng thử viscosity water/oil/slime: `.05 / .5 / 2.0`; surface_tension `.02 / .08 / .2`. Anti phải đo để chốt. Không coi thứ tự hệ số là bằng chứng thứ tự hình ảnh: phải chọn fixture tương tác gần nhau, trong support radius, và đo chuyển động.

Hai chế độ so sánh:

1. **Đặc tính:** cùng màu/alpha/size/camera; mỗi test biến đúng một hệ số. Khác biệt phải xuất hiện trong vị trí/vận tốc, không chỉ ảnh màu.
2. **Showcase:** sau khi đạt chế độ 1 mới dùng tint nước/dầu/slime. Ghi lại resolved spec và backend thực dùng.

Đầu ra mốc A: cả ba phát được bằng browser và `/vdf play vdfrunrender:audit/liquid_water` (tương tự oil/slime); giọt có hình học cầu và khác biệt mô phỏng được chứng minh. Không thêm command tree riêng khi lệnh play đang đủ.

### Bước 3 — tiếp xúc mặt rắn và phân tán giọt

**Runtime/contact + QA; sau khi mốc A đạt:**

- Dùng collision_response hiện có. Thử BOUNCE với restitution thấp cho giọt văng, SLIDE để kiểm tra trượt; chọn mode theo hành vi thật, không hứa mọi hệ số tác động trong mọi mode.
- Trong đường sphere mới, bán kính query/contact phải theo `abs(size * sphere.radius())`, có clamp an toàn nhất quán. Rà vị trí tâm sau hit/support để giọt không xuyên hoặc nổi cách mặt đất. Test adapter nhận radius và test sàn thực tế; sửa mỗi radius mà không kiểm tra tâm hit là chưa đủ.
- Sửa cả sweep ban đầu và nhánh SLIDE support, hiện đều dùng size×.5. Block adapter đang clip đường tâm còn radius phục vụ query entity/broad phase; không tuyên bố đã có swept-sphere CCD cho mọi mép block chỉ nhờ đổi radius.
- Chốt contract điểm hit cho đường sphere mới: block trả điểm trên mặt, còn entity query đã inflate AABB theo radius và trả điểm tâm. Phân biệt hai loại bằng metadata bổ sung trên Hit hoặc API nội bộ có kiểu rõ; giữ constructor/callers cũ tương thích. Với block, tâm gửi Core = surface point + normal×(effectiveRadius + bias nhỏ); với entity không cộng radius lần nữa. Không áp quy tắc mới vào billboard cũ.
- Quy tắc chuẩn hóa trên áp dụng cho cả hit đầu và SLIDE support hit: đổi support point sang điểm tâm trước khi so khoảng cách với projected center và trước khi gửi planePoint cho Core.constrainParticleContact. Core chiếu tâm lên planePoint, nên truyền raw block surface point sẽ làm giọt chìm trở lại.
- Với fixture mặt phẳng, tính lại thời điểm chạm của tâm theo offset bán kính trên đoạn sweep, không chỉ đẩy vị trí tại thời điểm center ray xuyên mặt. SLIDE support query phải kiểm tra quanh mặt tiếp xúc (tâm trừ normal×radius), không dùng khoảng dò .01/.02 quanh tâm đã nâng lên. Test sàn và vách cho cả bounce/slide, radius khác .5 và size khác 1; assert tâm không nằm trong mặt rắn. Các mép/góc phức tạp vẫn là giới hạn của clip adapter, không nâng thành cam kết CCD tổng quát.
- Giữ hành vi collision billboard và energy cũ. Core vẫn nhận contact facts và sở hữu response/state; Runtime không tích phân thêm một lần.
- Contact hiện được xử lý sau bước solver của tick; báo hit đưa state về thời điểm tiếp xúc và vô hiệu history fluid cũ. Thêm ca hit giữa tick rồi tick kế tiếp: không dùng history trước hit, không phát sinh bước nhảy/velocity nổ; ghi rõ độ chính xác được đo, không mặc định đã có bounce chính xác theo sub-tick.
- Đo độ xuyên/snap quanh hit ở nhiều tốc độ và bước tick (.01/.05), phân biệt trước phát hiện hit với state đã commit contact. Offset cuối không đủ chứng minh tiếp xúc sớm đúng bán kính; fixture sàn/vách phải phát hiện lỗi này và ghi giới hạn còn lại, không khẳng định không xuyên ở mọi thời điểm.
- Va chạm cơ bản dùng các giọt hiện có. Child splash, vòng sóng, vũng nước và bắn thêm số giọt không nằm trong V1; đừng tự bật `on_collision` hàng loạt làm bùng effect count.
- Thêm test newborn contact, nhiều giọt, bounce/slide, leaving support, finite state, pause/resume sau hit, Stop và natural manager removal; assert manager.failureCount=0 để lỗi bị nuốt không giả thành completion.
- Kiểm tra hiệu ứng chỉ chạm solid blocks/entities theo adapter hiện có; không tuyên bố tương tác với Minecraft water, thay block hoặc mô phỏng chất lỏng của server.

**Điểm kiểm soát allocation bắt buộc:** ParticleFeatures đang tạo Identity/Vec3; Minecraft adapter tạo query/contact data. Đo đường no-hit và hit riêng, phân biệt setup với tick ổn định. Đường mới không được thêm allocation theo giọt/frame. Nếu đường tái sử dụng chưa đạt chuẩn allocation dự án, khoanh sửa ở contact adapter/identity handling cần thiết và kiểm tra hồi quy; không tuyên bố zero-alloc chỉ từ phép đo renderer. Bàn giao A riêng được, nhưng B còn lỗi allocation phải ghi chưa đạt và xử lý tiếp trước khi chốt toàn bộ.

### Bước 4 — probe hình ảnh và parity thực

**QA/probe; sau assets và contact ổn định:**

Tạo `tests/client/java/dev/vdfrunrender/render/FluidTraitsRenderProbe.java`, `tools/run-fluid-traits-probe.py` và `tools/tests/test_fluid_traits_probe.py`. Launcher theo chuẩn script hiện có: client thật chạy nền, đọc prerequisites trước chạy, kết thúc có timeout, output mới, không ghi đè baseline.

Probe phải có:

- Cùng seed/count/scene/camera và fixed-step schedule cho ba mẫu; mặc định CPU để so sánh traits nhất quán. Kiểm tra PBF sensitivity ở unit test, không đổi solver giữa ba ảnh chính.
- Ảnh side/front hoặc hai góc khác nhau để thấy volume 3D, cùng tuổi tại các mốc trước hit, ngay sau hit, đang tan, sau death. Tìm surface thật có support; không dựng frame va chạm giả bằng chỉnh vị trí giọt sau mô phỏng.
- Tách test không va chạm để đo viscosity/tension với test solid contact. Host/guest không bắt buộc hash terrain contact nếu world facts khác nhau.
- Xuất resolved fluid spec, count sống, centroid, relative velocity variance, dispersion, actual vertex count, alpha range, emitted bounds và reserved cost. Không suy ra emitted vertex chỉ từ capacity/facets.
- Capture camera/age/seed/backend vào metadata; ảnh cùng màu phục vụ đối chiếu traits. So state khác nhau trong fixture hợp lệ; ảnh khác màu không đủ chứng minh viscosity.
- Sau expiry/Stop: manager không còn instance, particle count/vertex/cost=0, bounds rỗng. Pause giữ tuổi/state, resume tiếp tục được.
- Allocation: capability/readings hợp lệ, warmup, repeated tick riêng, render/bounds/cost riêng, contact riêng. Báo số đo và workload, không đặt tuyên bố thời gian cố định chưa đo.
- Python negative tests: thiếu ảnh, ảnh/control bị copy, sai spec, thiếu telemetry thực, output vượt budget/bounds, NaN, deadline/removal giả, backend fallback bị giấu đều phải fail đúng lý do.

Kiểm tra multiplayer bằng [launcher hiện có](../../../tools/run-multiplayer-probe.py): giữ >=10 shared ticks và >=10 fluid checkpoints cũ. Mở rộng probe cho cả ba asset mới ở scene không collision để chứng minh truyền đúng asset/spec, same-age state, pause/resume và Stop/expiry. Không coi fixture `fluid_drop` cũ đủ chứng minh ba mẫu mới. Giữ Start/Stop/Control, server schedule +2 ticks, audience và late join; server không simulate.

### Bước 5 — hướng dẫn và QA độc lập

Tạo `../../guides/FLUID_TRAITS.md`: một effect JSON đầy đủ đã load/validate, bảng các key thực sự dùng, ba mẫu, lệnh preview, F3+T, lifetime và giới hạn. Nêu rõ viscosity khác drag, surface_tension là kết dính VFX, radius giọt khác smoothing radius, gravity hiện cố định, CPU fallback và slime chưa đàn hồi.

Thêm một link hướng dẫn vào REPO_MAP.md. Không sửa guide khí động học hoặc tạo lịch sử/status docs. QA đọc actual files/diff, chạy verifier độc lập, phân biệt source facts / unit tests / client captures / multiplayer / allocation.

## 4. Ma trận kiểm chứng

| Kiểm tra | Lệnh/công việc | Chứng minh |
|---|---|---|
| Core fluid hồi quy | `:core:test --rerun --tests '*CoreFluidSimulationTest' --tests '*FluidConsistencyRegressionTest'` qua Gradle wrapper offline/JDK21 | Viscosity/tension WCSPH/PBF, checkpoint, per-component ownership và local/world gravity còn đúng |
| Runtime tập trung | `:runtime:test --rerun --tests '*Fluid*' --tests '*ParticleFeaturesTest' --tests '*ParticleFeatureRenderTest' --tests '*Gl43ComputeBackendVerificationTest'` | Validator mới, sphere output/cost/bounds, collision/lifecycle và CPU fallback |
| Cổng dự án | `powershell.exe -File dev.ps1 test` | Core boundary/check, runtime tests và JAR |
| Python verifier mới | `python -m unittest discover -s tools/tests` | Không nhận bằng chứng giả/thiếu |
| Client liquid mới | `python tools/run-fluid-traits-probe.py` — script cần tạo ở bước 4 | Capture/state/geometry/contact/lifecycle thật |
| Multiplayer | `python tools/run-multiplayer-probe.py` | Fixture cũ + ba asset mới, same-age replay/spec/control |
| Allocation | Warmed measurement trong test/probe mới | Số đo đúng từng đường; không suy rộng từ renderer sang toàn engine |

Các task Gradle tập trung chạy từ root với `--offline --no-daemon --console=plain --max-workers=1`, JDK21 và temp theo dev.ps1. Test filters nêu trên gồm cả class cần bổ sung; nếu không tìm thấy test thì chưa có bằng chứng. Không chạy hai Gradle/build/client writer đồng thời trong cùng thư mục.

Chỉ kiểm tra tài liệu và đường dẫn khi bàn giao plan này; các lệnh/client ở bảng là nghĩa vụ của lượt **thực thi**, chưa phải kết quả đã chạy của kế hoạch.

## 5. Tiêu chí chốt

1. Nước/dầu/slime có ba asset hợp lệ, sphere 3D trong budget; các asset/energy/billboard cũ vẫn chạy.
2. Mỗi hệ số công bố đều có consumer và regression test. Same-color comparison chứng minh viscosity/tension thay đổi state; không tạo cấu hình chết.
3. Đúng bán kính và tâm tiếp xúc, finite state, pause/resume/Stop/natural removal; không có hiệu ứng sống nhờ cache renderer.
4. Core còn pure, fluid vẫn per-component, ordinary particles giữ analytic/RK4, seed/checkpoint/timeline không phụ thuộc LOD.
5. Có client captures và two-client report mới; counters và geometry đo thực, allocation ghi đúng đường. Test xanh không thay cho hình ảnh hoặc đo hiệu năng.
6. Hướng dẫn có ví dụ đầy đủ được loader/runtime validator nhận; limitation/trọng lực/fallback được nói rõ.

Handoff: **Bước 0 → 1 → 2 (mốc A) → 3 → 4 → 5 (mốc B)**. Chỉ một writer sửa production tại một thời điểm; QA có thể đọc song song. Nếu số đo đòi thêm thuật toán hoặc thay protocol, dừng phần mở rộng đó ở artifact có bằng chứng và làm rõ phạm vi, không tự biến lượt giọt 3D thành một solver mới.
