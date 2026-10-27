# Kế hoạch sửa tận gốc Core và tích hợp Runtime

**Phần thực thi tiếp theo:** [Mục 15 — đóng bốn hạng mục còn lại](#closure-plan).
Các mục G0–G8 bên dưới giữ thiết kế gốc; Mục 15 dùng implementation sau các vòng
sửa và là căn cứ ưu tiên cho đợt tiếp theo. Đây là kế hoạch, chưa phải xác nhận
bốn hạng mục đã hoàn tất.

Đây là kế hoạch thực thi theo yêu cầu rà soát và sửa chữa của người dùng. Tài liệu
này chưa phải báo cáo đã sửa code. Căn cứ là implementation, các regression hiện
có và [sổ phân loại bằng chứng](../../CORE_AUDIT_SYNTHESIS.md), không phải điểm chất
lượng hoặc danh sách “54 lỗi” của báo cáo cũ.

Mục tiêu là thống nhất contract vật lý, làm rõ quyền sở hữu state/timeline,
bảo vệ replay và tương thích dữ liệu, rồi mới giảm phần tự viết trùng có lợi.
Không gộp toàn bộ solver, thay kiến trúc hai module hoặc viết lại renderer chỉ
để đơn giản hóa tên lớp hay làm test xanh.

## 1. Phạm vi, ràng buộc và kết quả cần đạt

- Core sở hữu công thức, solver, lifecycle xác định, checkpoint và snapshot tái
  sử dụng; Runtime sở hữu Minecraft, world sampling, attachment, render, UI và
  network. Giữ kiểm tra `:core:verifyCoreBoundary` trong `:core:check`.
- Giữ shader render vanilla, render stage/UI hiện hành, browser, slider,
  pause/resume/step/seek, gizmo và marker. Optional compute tiếp tục có capability
  check, CPU fallback, state commit, barrier, khôi phục GL state và cleanup.
- Giữ Core tích phân fluid theo component và ordinary particle theo analytic/RK4;
  không thêm bypass GPU toàn cục vào `VdfInstance.tick`.
- Server tiếp tục chỉ điều phối; giữ Start/Stop/Control, anchor, audience và lịch
  `level.getGameTime() + 2`, trừ khi có thay đổi contract được chứng minh cần thiết.
- Không cấp phát heap trong steady-state tick/render. Tách setup, tăng capacity,
  checkpoint theo yêu cầu và diagnostics khỏi khoảng đo steady state.
- Không xóa thời gian mô phỏng, bỏ control, đổi asset cũ âm thầm, nới tolerance,
  bỏ assertion hoặc dùng fallback để biến một kiểm chứng chưa đạt thành pass.
- Mỗi sửa hành vi có regression phát hiện đúng lỗi trước khi sửa; QA xem diff
  và bằng chứng thực chạy độc lập. Test xanh không tự chứng minh hình ảnh,
  multiplayer, GPU hay tính xác định trên máy khác.

Kết quả cuối: cùng một tham số có nghĩa rõ ràng từ JSON tới solver; checkpoint
không tiếp tục dưới luật vật lý không tương thích; mesh chạy đúng phase và thời
gian; lỗi/giới hạn được phát hiện trước khi làm hỏng state; phần tái sử dụng có
parity và lợi ích đo được. Quy tắc áp dụng: [AGENTS.md](../../AGENTS.md),
[TDD](../../.agents/skills/test-driven-development/SKILL.md),
[quality](../../.agents/skills/runrender-quality/SKILL.md) và
[verification](../../.agents/skills/verification-before-completion/SKILL.md).

## 2. Những gì đã biết và những gì phải kiểm chứng

| Hạng mục | Bằng chứng hiện tại | Cách xử lý trong kế hoạch |
|---|---|---|
| `tear_strain` | Spec/V1 dùng stretch ratio; V2 cloth/rod dùng relative strain | Sửa contract tại biên và có migration; không chỉ đổi một phép so sánh |
| Mass rod legacy | Accessor dùng `nodes/mass`, distance constraint dùng `1/mass` | Chốt phân bố mass và kiểm nghiệm correction/coupling; không áp lỗi này cho rod V2 |
| Shear V2 cloth | `shearCompliance` được truyền vào nhưng không được solver đọc | Fixture vật liệu độc lập rồi chọn constraint; chưa gọi đây là lỗi hình ảnh đã đo |
| Work budget | Direct V2 step không có trần tương ứng V1; playback có vòng catch-up | Tách sync API và timeline; đo/có repro trước khi thiết kế scheduler mới |
| Force fields | Bốn điểm parse khác radius, miền seed và alias | Một decoder có policy rõ; giữ ý nghĩa asset cũ qua normalization |
| Mesh bridge | Có lifecycle, phaseVisits, fixed step, snapshot và checkpoint | Kiểm thử public path; phase/rebind/restore còn là nghi vấn cần repro |
| Determinism | Có replay/test cùng môi trường; chưa có bằng chứng đủ cho nhiều CPU/OS | Định nghĩa profile, kiểm kê math/lịch/input rồi kiểm chứng matrix |
| Teleport reset | Cloth reset vị trí/vận tốc khi anchor dịch quá ngưỡng | Giữ mặc định, bổ sung test biên; chỉ thêm policy nếu caller thực sự cần |
| Reuse | Có ứng viên file-ID, sphere; PNG/GUI/hand có khác biệt ownership/batching | Refactor riêng, chỉ giữ nếu parity/lợi ích đạt |

Một chi tiết quan trọng: [CoreMeshPlayback](../../core/src/main/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java)
tạo `V2ClothInstance` cho `ClothGeometry` kể cả `ClothSpec.v2=false`. Đường
`RodGeometry` và ribbon rod có quy tắc riêng. Tên package/flag không đủ để suy
ra solver được chạy. G0 phải lập bản đồ caller trước mọi thay đổi V1/V2.

Các nhận định “checkpoint thiếu fluid state”, “mọi snapshot làm đổi state”,
“GPU simulator chỉ là CPU”, “teleport reset chắc chắn là bug” không được dùng
làm đầu bài sửa nếu không có repro mới qua API thực tế.

## 3. Thứ tự thực thi và bàn giao

| Gói | Ưu tiên thực hiện | Phụ thuộc | Chủ trì và đầu ra để bàn giao |
|---|---|---|---|
| G0 — Baseline và caller | Đầu tiên | Không | Coordinator + QA: fixtures, entrypoint map, baseline và rủi ro đã tái hiện |
| G1 — Contract và tương thích | Chặn mọi đổi nghĩa | G0 | Core + API/network: chính sách asset/ruleset/checkpoint, test migration |
| G2 — Lifecycle cầu nối | Trước khi đánh giá vật lý qua Next | G0, G1 nếu đổi timeline | Core playback + Runtime: activation, phase, state, snapshot/rebind đúng |
| G3 — Tear, mass, shear | Sửa chính | G1; G2 cho kiểm chứng đầu-cuối | Core specialist: từng sửa độc lập và oracle vật lý |
| G4 — Step/work budget | Sửa chính | G0, G1; phối hợp G2 | Core playback: fail-fast an toàn; catch-up hữu hạn nếu cần |
| G5 — Force-field parsing | Sửa chính | G1 | Core definition: typed decoder, policy context và asset parity |
| G6 — Determinism/replay | Chốt trước tích hợp cuối | G1–G5 đối với phần bị ảnh hưởng | Core + protocol + QA: profile, fixtures, math và environment matrix |
| G7 — Tái sử dụng chọn lọc | Sau khi hành vi ổn định | Baseline của đường được refactor | Runtime specialist: file-ID trước; các spike còn lại có điều kiện |
| G8 — Tích hợp và đóng việc | Cuối mỗi đợt và toàn phạm vi | Các gói được đưa vào đợt phát hành | QA: project gate, probes, allocation, tài liệu khớp implementation |

Mỗi gói chia thành patch có thể review và phục hồi độc lập. Không chờ xong mọi
refactor mới sửa lỗi vật lý. G7 tùy chọn không chặn đóng G1–G6. Khi có nhiều
người/agent, tách scope file; các thay đổi dùng chung `CoreMeshPlayback`, spec
hoặc codec thực hiện tuần tự với một owner. Không chạy nhiều Gradle/client
probe đồng thời làm sai phép đo hoặc tranh tài nguyên.

## 4. G0 — Dựng baseline có thể so sánh

1. Đọc dependency pin trong `gradle.properties`, module build và wrapper; ghi
   Java thực dùng, OS/CPU/GPU/driver khi liên quan, backend, asset/definition,
   seed và lệnh chạy. Không dùng tổng số test hay thời gian cũ làm chuẩn pass.
2. Lưu bản gốc các file sẽ sửa và hash source/resources vào vùng tạm của đợt
   thực thi. Workspace có thể không có `.git`; không yêu cầu Git/worktree.
3. Lần theo JSON → compiler/spec → instance → solver → checkpoint → Runtime
   consumer. Bao phủ cloth `v2=false/true`, rod geometry, ribbon rod, ordinary
   particle, fluid WCSPH/PBF và CPU/compute thực sự được chọn.
   Đối chiếu từng đề mục trong audit: sửa trong đợt này, kiểm chứng thêm, giữ có
   chủ đích hoặc ngoài scope; không biến số đề mục audit thành số patch bắt buộc.
4. Chọn fixtures nhỏ, literal và seed cố định, thí dụ `47001` cho fixture fluid.
   Giữ fixture lỗi, fixture hợp lệ không đổi và asset thực đang dùng. Kiểm kê
   `tear_strain`, `plastic_yield`, force field thiếu radius/seed, live parameter
   và checkpoint cũ trước khi tự động sửa dữ liệu.
5. Chạy project gate để phân biệt lỗi tồn tại trước với regression mới. Với
   đường cần thay hình học/hiệu năng, thu baseline probe trước khi sửa. Lưu
   output trước khi launcher ghi đè; ghép log, ảnh và telemetry cùng một run ID.

**Qua cổng G0:** biết chính xác đường chạy nào có lỗi đã tái hiện, đường nào chỉ
có rủi ro; có baseline phù hợp. Môi trường thiếu probe được ghi thiếu, không
chặn việc viết regression Core độc lập và không được tính là probe pass.

## 5. G1 — Chốt contract, normalization và tương thích

**Scope file:** `core/src/main/java/dev/archetype/vfx/core/Model.java`, `VdfLoader.java`,
`CoreCompiler.java`, `definition/DefinitionLoader.java`, `definition/VdfDefinitionDecoder.java`,
`playback/CoreCheckpointCodec.java`, `playback/CoreCheckpointRestore.java` theo nơi
contract thực sự được đọc/ghi. Phía Runtime: `network/VfxPayloads.java`,
`network/VfxNetwork.java`, `client/ClientVfxNetwork.java`, `api/ServerVfxPlayback.java`
dưới `runtime/src/main/java/dev/vdfrunrender/` nếu cần truyền/kiểm profile.
Không sửa mọi file trong danh sách chỉ vì đã liệt kê; chốt dependency trước.

### 5.1 Phương án ưu tiên

| Contract | Hướng đích | Điều kiện cần giải quyết |
|---|---|---|
| Tear authored | Stretch ratio `length/rest`; 0 tắt; ngưỡng chỉ vượt khi `>` | Giữ nghĩa asset cũ theo ruleset, chuyển ratio → relative tại adapter nếu low-level API vẫn dùng strain |
| Mass rod | Ưu tiên nodal mass bằng `mass/N` cho cả N node, gồm node neo; inverse mass hiệu dụng của node neo bằng 0 | Khớp accessor/Cosserat hiện có; xác nhận bằng fixture, neo nhận phản lực ngoài hệ; không tự phân phối lại mass khi ghim |
| Shear | Tham số shear thật sự điều khiển đáp ứng cắt độc lập | Chọn constraint phù hợp topology, không đổi tên field rồi coi đã hỗ trợ |
| Force fields | Cùng kiểu/range/alias/error policy; default là policy có tên theo context | Particle hiện 8, cloth/rod hiện 64; không chọn một số toàn cục và làm đổi asset im lặng |
| Direct step | Hữu hạn, validate trước mutation; lỗi rõ nếu vượt giới hạn | Max work có căn cứ từ cap hiện có và workload, không clamp bỏ `dt` |
| Replay | Timeline và inputs có profile rõ; hash chỉ so trong miền guarantee | CPU authoritative và optional compute cần phân biệt; không giả định bitwise CPU/GPU |

Đặt normalization tại compile/setup boundary và đưa solver về biểu diễn nội bộ
nhất quán. Ưu tiên lớp chuyển đổi dữ liệu tập trung thay vì rải nhánh legacy
trong vòng lặp solver. Không tự chuyển `plasticYield` chỉ vì nằm chung
`SoftBodySpec`; phải kiểm kê riêng đơn vị và caller.

Ví dụ migration tear: asset cũ đã chạy theo relative threshold 1.8 có ngưỡng
ratio hiệu dụng 2.8; asset mới muốn ratio 1.8 phải truyền relative 0.8 nếu dùng
low-level solver relative. Với 0 disables phải giữ 0, không cộng/trừ thành một
ngưỡng kích hoạt. Cần test đơn vị và đầu-cuối cho cả hai trường hợp. Không tự
áp ví dụ này cho những route cũ vốn đã so ratio hoặc cho `plasticYield`.

### 5.2 Asset, checkpoint và network

1. Tách **profile diễn giải asset** khỏi **revision luật thực thi** và phiên bản
   JSON/codec. Đây là metadata mới, chưa tồn tại. Profileless JSON được resolve
   theo nghĩa của route hiện hành tại G0: tear V1 ratio, tear V2 relative,
   radius/seed/alias theo từng parser cũ. Không suy route chỉ từ flag `v2`.
   Asset canonical dùng profile explicit. Lưu profile đã resolve trong model/
   compiled representation để serialize/rebind không mất nghĩa; G1 chốt tên
   field, vị trí schema và danh sách caller cần chuyển trước khi sửa công thức.
   Revision thực thi riêng nhận diện luật mass/shear/math/timeline thực tế;
   bảo toàn cách đọc tham số cũ không đồng nghĩa giữ mọi bug vật lý cũ.
2. Asset do dự án quản lý được chuyển sang contract chuẩn một cách tường minh:
   kiểm kê → bản xem trước before/after → validate → replay/visual parity trong
   phạm vi được giữ. Asset bên ngoài không tự ghi lại khi reload.
3. Kiểm tra khả năng biểu diễn hành vi cũ bằng normalization. Nếu không thể
   giữ continuation chính xác, từ chối checkpoint không tương thích trước khi
   mutate state, có diagnostic và đường restart/migration rõ. Chỉ giữ adapter
   legacy có phạm vi khi cần tương thích; không duy trì hai engine toàn phần
   vô thời hạn chỉ để che khác biệt công thức.
   Test relative threshold cũ 100: ratio tương đương 101, vượt max authored 100
   hiện tại. Giữ nghĩa bằng legacy normalization trực tiếp sang biểu diễn nội
   bộ khi đọc; không ghi lại thành canonical 101 qua schema cũ và không clamp
   thành 100. Migration sang canonical phải có range hợp lệ được thiết kế hoặc
   báo không thể chuyển tự động. Áp tương tự các giá trị biên sau conversion.
4. [CoreCheckpointCodec](../../core/src/main/java/dev/archetype/vfx/core/playback/CoreCheckpointCodec.java)
   hiện ghi schema 9 và đọc 1–9. Chỉ tăng schema nếu layout/representation cần
   đổi; thay công thức cần ruleset identity ngay cả khi layout không đổi. Mọi
   fixture cũ phải có kết quả rõ: restore hợp lệ, migration được hỗ trợ hoặc
   reject có lý do. Không hứa mọi schema cũ đều tiếp tục được mọi physics mới.
   Fingerprint mới bao gồm definition đã resolve, profile diễn giải và revision
   thực thi; checkpoint phải lưu/kiểm identity đó trước commit. Với checkpoint
   cũ không có revision: chỉ cho continuation nếu có mapping phiên bản nguồn
   đáng tin và đường tương thích đã test; không suy từ schema 9/fingerprint JSON
   rằng luật khớp. Nếu không xác định được, reject rõ và cho restart từ asset.
5. [VfxNetwork](../../runtime/src/main/java/dev/vdfrunrender/network/VfxNetwork.java)
   hiện dùng registrar `"2"`. Thiết kế phát hiện client khác definition/ruleset
   trước replay chung; lựa chọn handshake/profile hoặc version bump theo thay
   đổi wire thực tế. Giữ payload và lịch server khi không cần đổi. Protocol 2
   tự nó không chứng minh hai client dùng cùng luật vật lý.
   Deliverable G1 phải xác định nơi truyền/so definition + resolved profile +
   execution revision trước Start/replay, và diagnostic khi không khớp. Client
   không có capability cần thiết không được tiếp tục effect dưới luật khác;
   giữ chính sách kết nối optional hiện hành ở phần không liên quan. Không
   fallback sang physics khác chỉ để client cũ vẫn hiện một effect có hash lệch.

Bảng resolve legacy tối thiểu phải được ghim bằng test theo caller thực tế:

| Đường vào hiện tại | Consumer thực tế | Nghĩa threshold cũ / acceptance |
|---|---|---|
| Direct `XpbdClothSolver(ClothSpec)` | Cloth solver legacy | Ratio; không cộng 1 khi migration |
| Direct `DynamicXpbdCloth.tearStrain` / `BranchingCosseratRod.tearStrain` | Low-level V2 | Relative; API trực tiếp không tự trở thành authored JSON ratio |
| Profileless `ClothGeometry`, `v2=false` | `CoreMeshPlayback` → `V2ClothInstance` | Raw threshold cũ là relative khi tearing bật; test riêng, không coi là V1 |
| Profileless `ClothGeometry`, `v2=true` | Cùng bridge V2 | Raw threshold cũ là relative khi tearing bật; cùng quy tắc với hàng trên |
| Profileless `RodGeometry`, `v2=true` | `V2RodInstance` → `BranchingCosseratRod` | Raw threshold cũ là relative khi tearing bật |
| `RodGeometry`, `v2=false` | Validation của `Model.RodGeometry` | Hiện bị reject; không thêm fallback solver để làm cấu hình này chạy |
| Ribbon có rod qua Core `RibbonPointBuffer` | `XpbdRodSolver` legacy | Không có consumer tear trong solver này; không tự diễn giải thành tear hoạt động |
| Ribbon có rod qua Next resource admission | `VdfDefinitionRegistry` | Hiện bị reject; kiểm tra rejection, không tính test Core thành hỗ trợ Next |

Với từng JSON path hợp lệ: test profileless input → resolved interpretation →
playback outcome; test serialization/rebind không đổi profile đã resolve.
Fixture canonical phải chứng minh conversion khác legacy tại cùng con số authored.
Với path chưa hỗ trợ: giữ rejection/diagnostic, không tạo thêm feature port trong
đợt sửa này. Bảng này cũng là căn cứ chọn probe, thay cho suy luận từ chữ V1/V2.

**Regression trước sửa:** resolve asset cũ/mới; fingerprint phân biệt luật
khác; restore mismatch không đổi time/state; fixtures codec cũ; client mismatch
được xử lý rõ nếu bổ sung negotiation. G1 bàn giao bảng contract và migration
cụ thể để G2–G6 triển khai, không để quyết định nghĩa tham số rơi vào từng test.

## 6. G2 — Kiểm chứng và sửa cầu nối Core → Next

**File chính:** `core/src/main/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java`,
caller `PlaybackEngine`, `V2ClothInstance`, `V2RodInstance`, và
`runtime/src/main/java/dev/vdfrunrender/runtime/VdfInstance.java` khi cần nối state.
Test bảo vệ hiện có: [CoreMeshPlaybackTest](../../core/src/test/java/dev/archetype/vfx/core/playback/CoreMeshPlaybackTest.java),
[CorePlaybackTimelineTest](../../core/src/test/java/dev/archetype/vfx/core/CorePlaybackTimelineTest.java),
[DynamicMeshIntegrationTest](../../runtime/src/test/java/dev/vdfrunrender/render/DynamicMeshIntegrationTest.java).

1. Viết fixture public API với activation lệch lưới, ví dụ 0.013 s; đúng/trước/
   sau lifetime; component không thuộc phase đang chạy; phase lặp lại; component
   liên tục active khi đổi phase. Kiểm tra thời điểm bắt đầu, reset và phaseVisit.
2. So timeline 0.05 s với 5 × 0.01 s trên cùng event sequence và sampling rule.
   Xác định rõ fractional remainder: không tích phân thời gian trước activation,
   không đi quá target, không bỏ remainder. Không đòi hash bằng nhau nếu fixture
   cố tình đưa world input khác thời điểm; trước tiên chuẩn hóa lịch input.
3. Pause/resume, single step, seek trước/sau activation/tear, checkpoint giữa
   phase và sau reactivation phải tái hiện cùng state theo contract đã chọn.
4. Gọi snapshot nhiều lần, render hai lượt, không render, hoặc đổi tần suất
   snapshot phải cho cùng authoritative checkpoint ở cùng tuổi. Phân biệt
   presentation cache/revision được publish với mutation của physics.
5. Kiểm tra parameter update: tham số nào live, tham số nào cần rebuild, tham số
   nào bị reject. Failed update/restore phải giữ nguyên state và thời gian;
   validate/stage toàn bộ trước commit, không vá bằng catch rồi reset effect.
6. Kiểm tra mapping spec: pin/collider, topology, transform và trường được nhận
   phải được tiêu thụ đúng hoặc reject rõ; không âm thầm accept rồi bỏ qua.
7. Runtime nhận revision/topology mới sau tear/rebuild, không đọc buffer cũ;
   interpolation không nối nhầm hai topology. Giữ buffer ownership/capacity và
   UI controls khi thay cách publish.
8. Anchor/teleport: test dịch chuyển ngay dưới, đúng và trên ngưỡng hiện có;
   kiểm tra vị trí/vận tốc, checkpoint và caller attachment. Giữ reset mặc định
   nếu đó là contract đúng. Nếu caller cần giữ chuyển động khi teleport, thêm
   policy explicit tại boundary sau repro, không bỏ reset cho mọi đường cloth/rod.

Chỉ thay production khi regression chứng minh sai contract. Hướng sửa nằm ở
owner activation/timeline/state commit; không dùng getter/render để bù một bước
mô phỏng bị thiếu. Qua G2 khi Core regression và runtime geometry/lifecycle test
đạt; hình ảnh/lifecycle thực tế còn phải qua G8 nếu có thay đổi tương ứng.

## 7. G3 — Sửa contract và đáp ứng vật lý

### G3a. Tear: cùng ngưỡng, cùng ý nghĩa

**File:** [SoftBodySpec](../../core/src/main/java/dev/archetype/vfx/core/SoftBodySpec.java),
[DynamicXpbdCloth](../../core/src/main/java/dev/archetype/vfx/core/v2/physics/DynamicXpbdCloth.java),
[BranchingCosseratRod](../../core/src/main/java/dev/archetype/vfx/core/v2/physics/BranchingCosseratRod.java),
adapter `CoreMeshPlayback`/`V2RodInstance`; đối chiếu `XpbdClothSolver`.

- Tách hai tầng TDD: direct solver V2 relative dùng threshold 0.5 với stretch
  ratio 1.49/1.50/1.51; JSON→Playback canonical dùng authored threshold ratio
  1.5 với cùng biến dạng. Hai mức đầu không tear, mức trên tear. Quan sát
  topology outcome, không dùng private field làm bằng chứng mapping.
- Chốt stage đánh giá: cloth hiện kiểm rupture trong predict và finishSubstep
  (trước/sau constraint), rod trong predict. Fixture kiểm soát force/stiffness
  để ratio tại stage được test đúng như dự kiến. Nếu muốn thống nhất stage,
  coi đó là đổi behavior riêng, có oracle và migration impact; không áp giả
  định “đều kiểm sau constraint” cho cả hai solver.
- Thêm 0 disables, cận range, invalid value, nhiều tear, pin/boundary, checkpoint
  trước/sau tear và asset→playback cho cloth cả hai flag, rod/ribbon phù hợp.
- Dùng topology/constraint observable, không chỉ assert field gán đúng. Giữ test
  characterization cũ dưới ruleset cũ hoặc thay bằng fixture migration có ý
  nghĩa; không xóa bằng chứng khác biệt chỉ để test mới xanh.
- Chuyển đơn vị đúng một lần tại biên đã chọn, lưu đúng phần state cần tiếp tục.
  Kiểm tra lifetime bộ đệm và geometry revision sau tear.

**Đạt:** tác giả dùng một định nghĩa ratio rõ ràng; asset cũ có đường tương thích
đã kiểm chứng hoặc diagnostic; cloth/rod không còn âm thầm khác nghĩa tham số.

Nếu sửa ảnh hưởng topology hiển thị, mở rộng fixture của
`runtime/src/probe/java/dev/vdfrunrender/render/DynamicMeshRenderProbe.java` và
`tools/run-dynamic-mesh-probe.py` để thực sự đi qua ngưỡng tear, capture trước/
sau và kiểm revision/geometry/expiry. Scene fixed-grid hiện có không tự chứng
minh visual tear đúng; giữ các count của scene không tear và thêm case riêng.

### G3b. Rod legacy: thống nhất mass xuyên constraint và coupling

**File:** [XpbdRodSolver](../../core/src/main/java/dev/archetype/vfx/core/XpbdRodSolver.java),
[FluidSolidCoupler](../../core/src/main/java/dev/archetype/vfx/core/FluidSolidCoupler.java),
`RodSpec` và test rod/coupling hiện có. Không gộp thay đổi rod V2 nếu không có lỗi riêng.

- Xác nhận invariant mass node neo/phần động theo đề xuất G1. Kiểm tra N=2/3/4, nhiều mass,
  pin/unpin nếu API hỗ trợ, free fall và phản lực neo. Bảo toàn momentum chỉ
  áp dụng cho hệ kín; fixture có neo phải tính external impulse.
- Oracle XPBD độc lập cho một constraint: `alpha = compliance / h²`,
  `C = L - L0`, độ hiệu chỉnh endpoint tỷ lệ `w / (w0 + w1 + alpha)` khi lambda
  đầu bằng 0. Tính tay fixture fixed/free và free/free; kiểm tra cả compliance
  bằng 0 và khác 0, nhiều dt/iteration. Không dùng accessor đang sửa để tính
  expected weight.
- Kiểm tra impulse fluid↔rod dùng cùng phân bố mass, không chỉ accessor trả đúng.
  Phân biệt hội tụ, cân bằng và đáp ứng động; không mặc định lỗi chỉ ảnh hưởng hội tụ.
- Một nguồn inverse mass dùng xuyên integration/constraint/coupling. Nếu cần
  chuyển compliance để giữ asset cũ, chứng minh cả lambda/continuation và
  coupling; không suy ra tương thích chỉ từ một correction giống nhau.

**Đạt:** mass là contract vật lý nhất quán; kiểm tra độc lập bắt được trọng số
sai trước sửa; các route legacy đang có caller giữ behavior đúng sau migration.

### G3c. Cloth shear: triển khai hoặc từ chối rõ trường chưa hỗ trợ

**File:** `DynamicXpbdCloth`, `ClothSpec`, `CoreMeshPlayback`; test
`core/src/test/java/dev/archetype/vfx/core/v2/DynamicXpbdClothTest.java` và các
regression topology/collision/cloth hiện có.

1. Fixture patch 2×2/3×3, affine shear và stretch riêng; rest state không có
   lực dư. Đo góc/biến dạng cắt, kiểm soát stretch/bend/pin, so hai mức shear
   compliance. Expected dựa trên cấu hình hình học/constraint reference độc lập.
2. Prototype nhỏ hai lựa chọn: phân loại diagonal/shear edge, hoặc constraint
   shear/angle riêng. So đẳng hướng, phụ thuộc triangulation/kích thước lưới,
   coupling với stretch/bend, ổn định và chi phí. Chọn theo fixture, không theo
   số dòng mã ít nhất. Nếu chưa thể hỗ trợ đúng, reject cấu hình yêu cầu shear
   độc lập và nêu giới hạn; chưa được đóng mục tiêu hỗ trợ shear.
3. Với mô hình chọn: xử rest data, lambda reset, dt/compliance scaling, rebuild
   sau tear/duplicate vertex, pins, collisions và checkpoint. Tiền cấp phát
   constraint/scratch; không tạo object từng iteration.

**Đạt:** shearCompliance thay đổi đúng đáp ứng cắt theo oracle và không phá
stretch/bend/topology; có phép đo workload đại diện trước/sau.

## 8. G4 — Giới hạn công việc mà vẫn giữ thời gian mô phỏng

**File:** `DynamicXpbdCloth.step`, `BranchingCosseratRod.step`, đối chiếu
`XpbdClothSolver`, `GpuParticleSimulator`, `CoreFluidSimulation`; timeline owner
ở `CoreMeshPlayback` và playback caller nếu cần sửa catch-up.

1. Direct synchronous API: validate finite/range và tính required substeps bằng
   phép tính không overflow trước mutation. Budget vượt trần phải ném lỗi có
   mã/ngữ cảnh; không loop hàng tỷ lần, cast overflow hay chia bước thành 0.
   Test đúng max, max+1, zero, negative, NaN, infinity và finite cực lớn.
2. Phân biệt trần guard an toàn với ngân sách mỗi frame. Playback hiện gọi solver
   bước 1/60 nhưng có vòng catch-up riêng; đo seek/late join/dt lớn trước khi
   kết luận tick bình thường bị treo. Nếu fail-fast + caller policy hiện có đủ
   contract, không tự thêm scheduler bất đồng bộ cho mọi hệ.
3. Nếu cần budgeted catch-up: owner giữ target time và debt, xử batch có giới
   hạn, expose incomplete/ready rõ cho Runtime. Render state đã commit gần nhất;
   không báo đã tới target khi còn debt. Không dùng FPS/camera/LOD để đổi physics.
4. Cùng event lattice/input order, batch size khác nhau phải hội tụ cùng state
   tại cùng mốc hoàn thành. Control giữa backlog không được bỏ; pause/seek,
   checkpoint khi pending và late join có policy kiểm thử rõ.
5. Fluid có các cách chọn stable step khác nhau; chỉ thống nhất khi contract
   tương đương. Không thay adaptive/CFL bằng hằng 1/60 cho tiện kiểm thử; không
   khẳng định mọi đường fluid đã có cùng safeguard chỉ vì cùng số 8192.

**Đạt:** lời gọi bất thường kết thúc hữu hạn với state an toàn; catch-up giữ
đủ elapsed time và event sequence; diagnostics phân biệt hoàn tất/chưa hoàn tất.

## 9. G5 — Một đường decode force field với policy tương thích

**File:** `core/src/main/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java`,
`definition/ParticleGeometryParser.java`,
[ClothSpec](../../core/src/main/java/dev/archetype/vfx/core/ClothSpec.java),
[RodSpec](../../core/src/main/java/dev/archetype/vfx/core/RodSpec.java), `ParticleForceField`.
Helper typed decoder dự kiến là file mới; tên/vị trí chốt theo dependency Core.

- Trước refactor, test cùng fixtures qua đủ bốn entrypoint: mọi loại field,
  thiếu/explicit radius, direction alias, seed 0/2³¹−1/2³¹/2³²−1/ngoài miền,
  invalid range/type, unknown key và vị trí diagnostic.
- Chọn một miền seed canonical và semantics signed/unsigned rõ; conversion
  không mất bit. Asset cũ resolve theo policy cũ; asset canonical dùng policy
  được công bố. Không giảm miền seed cloth/rod chỉ để khớp particle parser.
- Gom parse/validation và mapping enum vào helper chung, truyền context/default
  policy tường minh. Giữ lỗi chỉ đúng field/path, không biến invalid input thành
  default. Unknown keys theo schema policy đã chốt, không vô tình đổi toàn parser.
- Nếu thống nhất default mới, migration ghi giá trị explicit tương đương cho
  asset đang quản lý; so trajectory/force đầu-cuối, không chỉ so record bằng nhau.
- Bổ sung parameter binding/rebind và replay với field stochastic; giữ seed,
  thứ tự lấy mẫu và checkpoint continuation.

**Đạt:** không còn bốn bản parser tự trôi contract; khác biệt context còn lại
là policy được đặt tên, có test và tài liệu, không phải số 8/64 rải trong source.

## 10. G6 — Determinism và checkpoint có phạm vi bảo đảm rõ

**File:** `CoreParticlePlayback`, `CoreParticleMotion`,
[ExpressionMachine](../../core/src/main/java/dev/archetype/vfx/core/expression/ExpressionMachine.java),
[ExpressionCompiler](../../core/src/main/java/dev/archetype/vfx/core/ExpressionCompiler.java),
solver liên quan, codec/restore và Runtime network/API khi profile truyền qua biên.

1. Công bố miền bảo đảm: cùng definition/ruleset, seed, input stream, timeline,
   backend và floating-point profile. Hash exact dùng trong miền đó; CPU/GPU
   hoặc khác profile dùng tiêu chí riêng có căn cứ, không tùy tiện nới epsilon.
2. Kiểm kê callsite math có ảnh hưởng authoritative state/branch/seed: spawn
   sphere, noise/force, motion, expressions và constant folding. Java 21 có
   strict FP cho toán tử; điều đó chưa làm mọi hàm transcendental `Math` bitwise
   portable. Không thay toàn bộ `Math.*` chỉ vì grep không có `StrictMath`.
3. Ưu tiên `StrictMath` cho tập transcendental authoritative cần guarantee;
   compiler folding và VM cùng semantics. Render-only/interpolation math có
   policy riêng. Đo chi phí và cập nhật ruleset identity nếu kết quả đổi bit.
4. Kiểm tra thứ tự iteration/reduction, RNG consumption, timestep partition,
   unordered collections và world facts được sample. Hai client ở cùng seed
   nhưng collision inputs khác nhau không phải cùng bài toán determinism.
5. Dùng independent instances, literal fixtures/expected hashes có nguồn gốc
   rõ; liên tục so state trước/sau checkpoint với nhiều mốc, pause/seek/late
   join và tear. Fluid dùng đủ 16 hạt thực WCSPH lẫn PBF khi kiểm tra fixture này;
   không coi capacity 16 là bằng chứng đã spawn 16 hạt. Phân biệt exact JSON/
   authoritative state với sai số snapshot do biểu diễn thời điểm.
6. Matrix đích: Java 21 được hỗ trợ trên Windows/Linux x86_64; thêm ARM64 nếu
   môi trường có. Ghi exact JDK build/CPU/backend. Chạy cùng fixtures trên các
   môi trường đó trước khi tuyên bố cross-platform. Thiếu máy/CI được ghi là
   chưa xác minh; StrictMath riêng lẻ chưa đóng được mục này.

**Đạt:** replay guarantee có miền kiểm chứng cụ thể; checkpoint không trộn
luật vật lý; chỉ tuyên bố portability cho matrix đã chạy. API semantics phải
đúng ngay cả khi matrix bổ sung chưa sẵn sàng.

## 11. G7 — Tận dụng game/thư viện mà giữ behavior

| Ứng viên | File/scope | Hướng thực hiện và cổng giữ lại |
|---|---|---|
| File → resource ID | [VdfDefinitionRegistry](../../runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java), [FlightDocuments](../../runtime/src/main/java/dev/vdfrunrender/runtime/FlightDocuments.java) | Ưu tiên dùng `FileToIdConverter("vdf", ".vdf.json")`; test namespace, path lồng, extension, reload/error và last-valid retention/composition; chỉ thay mapping |
| Sphere geometry chung | [BasicMeshes](../../runtime/src/main/java/dev/vdfrunrender/render/BasicMeshes.java), [TexturedSphereMesh](../../runtime/src/main/java/dev/vdfrunrender/render/TexturedSphereMesh.java) | Chia sẻ tính toán topology nếu giảm trùng thật; giữ UV seam/pole duplicates, winding, normal, cull, bounds, counts và cache riêng |
| PNG inspection | [TextureResources](../../runtime/src/main/java/dev/vdfrunrender/runtime/TextureResources.java) | `ImageIO` hiện là API thư viện, không phải decoder tự viết; thử `NativeImage` chỉ khi lợi ích đủ bù native ownership/close/headless/error behavior |
| GUI nine-slice | [VdfGuiSpriteBatch](../../runtime/src/main/java/dev/vdfrunrender/client/VdfGuiSpriteBatch.java) | Giữ batching; vanilla blit có thể submit từng quad. Chỉ thay nếu captures, kích thước nhỏ/border/tile và số submit/allocation đạt parity |
| Hand pose | [PlayerHandPose](../../runtime/src/main/java/dev/vdfrunrender/client/PlayerHandPose.java) | Logic vanilla liên quan có phần private; chưa có public drop-in. Giữ isolation khỏi visible renderer và item extensions; không tự thêm mixin/access transformer chỉ để bớt code |

Mỗi thử nghiệm có baseline, expected parity, giới hạn
thời gian/công sức và quyết định giữ/bỏ; không gộp trong diff vật lý.

Không thay Core math bằng Minecraft/JOML vì vi phạm boundary. Không thay sphere
CCD bằng raycast tâm vì mất bán kính. Khi dùng codec game phải giữ giới hạn
payload hiện có, không tự mở rộng `readUtf(256)` lên giới hạn API mặc định.
Tách `Model.java`, đổi tên `GpuParticleSimulator`, gộp package `v2/` chỉ là gói
có điều kiện sau khi caller/API migration chứng minh lợi ích; độ dài/tên lớp
không tự chứng minh lỗi hay code chết.

## 12. G8 — Kiểm chứng tích hợp và tiêu chí đóng việc

### 12.1 Quy trình TDD bắt buộc cho mỗi thay đổi hành vi

1. Nêu lỗi production mà test phải bắt và đáp án độc lập. Cố định seed, input,
   thời gian và tolerance theo đại lượng, không theo output hiện tại.
2. Chạy test trước sửa; ghi assertion thất bại đúng nguyên nhân. Compile error,
   fixture sai hoặc thiếu native environment không phải red có giá trị.
3. Sửa tại owner, chạy test chuyển green, refactor khi green; review thay đổi
   dấu, ngưỡng, commit/lambda hoặc tick để xem test có bắt được lỗi quay lại.
4. Chạy nhóm liên quan, project gate và probe cần thiết. Không thêm assertion
   grep source/private fields để giả làm coverage hành vi.
5. QA đọc diff và raw results, phân biệt PASS/FAIL/UNAVAILABLE/NOT RUN; vấn đề
   phát hiện trả lại specialist sửa và kiểm lại đúng phần bị ảnh hưởng.

### 12.2 Lệnh và bằng chứng

Chạy từ project root với JDK 21/cached dependencies. `dev.ps1` hỗ trợ cấu hình
JDK/temp. Lệnh wrapper trực tiếp cần môi trường Java phù hợp. Focused test dùng
FQCN thực tế; dùng `--rerun-tasks` khi cần chứng minh red/green mới.

```powershell
# Ví dụ focused regression đang tồn tại; thay bằng lớp vừa sửa.
.\gradlew.bat :core:test --tests 'dev.archetype.vfx.core.playback.CoreMeshPlaybackTest' --offline --no-daemon --console=plain --max-workers=1

# Boundary + test/coverage theo cấu hình hiện có.
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1

# Cổng Java/runtime cho mỗi đợt sửa behavior.
powershell.exe -File dev.ps1 test

# Probe theo phạm vi thay đổi; đọc launcher trước khi dùng.
python tools/run-dynamic-mesh-probe.py
python tools/run-multiplayer-probe.py
python tools/run-multiplayer-wake-probe.py
python tools/run-wake-render-probe.py
python tools/run-fluid-traits-probe.py
python tools/run-fluid-surface-probe.py
python tools/run-browser-playback-probe.py
```

| Phạm vi đổi | Bằng chứng cần | Điều chưa được suy ra từ đó |
|---|---|---|
| Công thức/parser/Core lifecycle | Focused red/green, suite liên quan, Core check, project gate | Hình ảnh/GPU/cross-platform |
| Cloth/rod mesh bridge/topology | Core + Runtime integration, dynamic mesh probe và captures | Multiplayer parity nếu chưa chạy hai client |
| Replay/timeline/seed/ruleset/shared simulation | Hai-client multiplayer; control và paused late join; hash/checkpoint theo từng effect | Chỉ tổng shared tick không đủ cho từng mesh/fluid case |
| Wake lifecycle/network/control | Multiplayer wake probe | Wake render nếu thiếu captures |
| Force/fluid path thực sự đổi | Fluid traits/surface probe tương ứng, regression CPU/compute nếu chạm backend | CPU fallback không chứng minh GPU dispatch |
| Browser/UI/batching/seek | Browser/panel probe tương ứng, captures và tương tác control | Launch client thành công chưa là probe pass |
| Allocation/performance | Warmup, workload cố định, sample window/thread/backend, đo before/after | Coverage hoặc source không chứng minh zero allocation |
| Math portability | Cùng fixtures/profile trên matrix môi trường | Hai client cùng máy không chứng minh nhiều CPU/OS |

Đọc launcher trước khi chạy: hiện có đường JDK/temp riêng của máy, cần main/probe
classes/resources/Core bundle, ModDev launch args, probe world và graphics session.
Chuẩn bị task theo `:runtime:tasks --all`, không đoán tên. Chạy client nền theo
launcher; không lấy launch success thay kết quả. Thu đủ ảnh/JSON/log mới và kiểm
tra fallback/error/exit code. Một số launcher ghi đè report, phải giữ baseline.

Multiplayer: ít nhất 10 shared ticks và 10 fluid checkpoints theo quy tắc dự án;
đồng thời kiểm tra từng case fluid/whip/cloth mà verifier hiện yêu cầu, cùng
control/paused late join. Không dùng fluid parity để suy ra mesh parity.

Dynamic mesh: giữ kiểm tra geometry/cull/wire/pause/expiry, scene đơn và mixed.
Verifier hiện in mục tiêu `solveMsP95 <= 3 ms` nhưng chưa assert ngưỡng đó; nếu
dùng làm acceptance phải sửa verifier và thêm negative fixture vượt budget
thực sự trả fail. Target solve/publish/submit cần gắn hardware/workload; không
hứa mọi máy đạt số ms chưa đo. Thay đổi verifier là gói tools có test input/
output/exit status, không chỉ sửa chuỗi báo cáo.

Allocation: tiền cấp phát fixture, warmup, đo tick/solve/publish/submit riêng;
đưa snapshot JSON/log/assert ra ngoài vòng đo. Counter không được hỗ trợ phải
báo unavailable, không early-return rồi mô tả zero bytes. Tách CPU/GPU, setup/
capacity growth/steady state; ghi p50/p95/max và sample count cho thời gian,
không suy FPS từ một stage. Theo dõi dung lượng reserve và topology growth,
không gọi payload size là tổng memory mỗi instance.

### 12.3 Điều kiện hoàn tất

- Lỗi xác nhận trong scope có regression độc lập và root fix; nghi vấn còn lại
  được tái hiện rồi sửa, hoặc có kết luận không cần sửa kèm phạm vi bằng chứng.
- Contract và compatibility G1 được thực hiện, không còn TODO quyết định nghĩa
  tham số nằm trong solver; migration/reject paths đã kiểm chứng.
- Các check bắt buộc cho behavior đổi đã chạy mới; không có fail bị bỏ qua hoặc
  fallback bị gắn nhãn hardware pass. Check môi trường chưa có được ghi rõ và
  mục tiêu liên quan tiếp tục ở trạng thái chưa xác minh.
- QA xem actual diff, geometry/network/compute/UI constraints và allocation
  thích hợp; không đóng toàn kế hoạch khi mới xong unit tests.
- Cập nhật [DNA.md](../../DNA.md), [FLOWS.md](../../FLOWS.md), [REPO_MAP.md](../../REPO_MAP.md),
  audit và guide liên quan theo implementation cuối; không ghi test count,
  suite duration hay log tạm thành hằng số trong tài liệu bảo trì.

## 13. Quy tắc đổi hướng khi phát hiện phương án tốt hơn

1. Dừng mở rộng patch đang dựa trên giả thuyết bị bác bỏ; giữ repro và baseline.
   Ghi ngay trong mục liên quan của kế hoạch: phát hiện, contract bị ảnh hưởng,
   phương án hiện tại, phương án thay thế và bằng chứng cần phân xử.
2. Làm prototype nhỏ có thể bỏ, không hòa vào production trước khi có so sánh.
   Tiêu chí theo thứ tự: correctness/invariant → tương thích/replay → ownership
   và khả năng kiểm thử → allocation/hiệu năng đo được → chi phí bảo trì.
3. Chọn root cause chung nếu nó giải thích nhiều triệu chứng; không nhân bản
   workaround theo từng test/renderer/caller. Tuy nhiên, không nâng scope thành
   viết lại toàn engine khi một boundary normalization giải quyết đủ contract.
4. Technical review độc lập trước khi đổi hướng ảnh hưởng nhiều module. Các
   lựa chọn kỹ thuật thường lệ tự thực hiện trong phạm vi đã giao; chỉ đưa ra
   người dùng quyết định khi thay đổi đáng kể behavior sản phẩm, contract công
   khai hoặc mức tương thích đã hứa. Khi đó trình phương án review được, tác
   động asset và bằng chứng cụ thể, không dừng chỉ để xin phép “nghiên cứu tiếp”.
5. Cập nhật dependency, tests, migration và probes trong chính kế hoạch này.
   Bỏ prototype thua, chạy lại checks bị tác động; không giữ hai hướng dang dở
   hoặc sửa test để hợp thức hóa lựa chọn mới.

## 14. Giới hạn của đợt sửa

Đã tính tới parser→solver→Runtime, asset cũ, checkpoint, phase/control/late join,
floating point, optional compute, topology/buffer lifetime, allocation, render/UI
và thư viện game có thể tận dụng. Các mục này có cổng kiểm chứng riêng ở trên.

Chưa có đủ bằng chứng để chọn sẵn constraint shear tối ưu, ngân sách catch-up
cho mọi workload, tính phù hợp của quy ước mass neo đề xuất, hiệu quả NativeImage/
GUI/hand refactor hoặc guarantee nhiều CPU/OS. Chúng được giải bằng fixture,
prototype và phép đo ở đúng gói, không bằng giả định.

Ngoài phạm vi mặc định: port toàn bộ geometry chưa tích hợp, solver vật liệu mới,
renderer/shader mới, rewrite UI, thay network authority, gộp toàn V1/V2 hoặc tách
Model hàng loạt. Nếu phát hiện lỗi khác, tái hiện và phân loại trước khi thêm
scope. Không đặt lịch hoàn thành hay cam kết tăng FPS khi chưa đo baseline và
chưa biết khả năng môi trường thực thi.

<a id="closure-plan"></a>

## 15. Kế hoạch đóng bốn hạng mục còn lại

### 15.1 Mục tiêu và thứ tự triển khai

Không mở lại các lỗi correctness đã đóng chỉ để đổi cấu trúc code. Đợt này
tập trung đúng bốn đầu việc dưới đây; G7 tái sử dụng/refactor vẫn là tùy chọn.

| Mã | Việc cần đóng | Điều kiện đóng bắt buộc |
|---|---|---|
| K1 | Hiệu năng scene hỗn hợp | Giữ nguyên workload chuẩn CPU; metric advance hiện hành p95 ≤3 ms, publish ≤1 ms; không đánh đổi vật lý để giảm thời gian |
| K2 | Tear trong client thật | Fixture thực sự đi qua ngưỡng rách; topology, hình ảnh, control, checkpoint và cleanup đúng qua Core→Runtime→vanilla render |
| K3 | Determinism đa CPU/OS | Cùng bundle/input/ruleset CPU cho state/hash khớp trên matrix tối thiểu Windows x86_64, Linux x86_64 và Linux ARM64 |
| K4 | Allocation render backend | Có phép đo steady-state tách khỏi capture/PNG; tổng Java allocation của measured backend call path đạt 0 byte; tách rõ native/driver và mọi claim hẹp hơn |

Thứ tự: **H0 baseline → H1 chuẩn hóa phép đo → K4 → K1 → K2 → K3 → H2 tích hợp**.
Chuẩn bị runner K3 có thể làm sớm; lần chạy matrix dùng để đóng việc phải sau
thay đổi production cuối cùng. K4 đi trước K1 để profiling không lẫn allocation
của công cụ chụp ảnh; K2 đi trước matrix cuối để dataset có cả tear/topology.
Không chạy đồng thời benchmark, Gradle nặng và các client probe.

Owner: Runtime/probe specialist phụ trách H1/K4/K2; Core/performance specialist
phụ trách K1; Core/replay + tools phụ trách K3; QA xác nhận H0/H2 và từng cổng.
Thay đổi chung ở `CoreMeshPlayback`, solver, codec và runner phải bàn giao tuần
tự. Nếu tối ưu đụng rendering, protocol hoặc luật vật lý, specialist tương ứng
review trước khi đưa vào đợt tích hợp.

### 15.2 H0 — Khóa baseline và hợp đồng đo

1. Giữ bản gốc source/assets sẽ sửa và report hiện có trước khi launcher ghi
   đè. Ghi manifest máy đọc được gồm hash source/assets/JAR/Core bundle, JDK
   vendor/build/flags, OS/CPU/GPU/driver, backend thực dùng và run ID.
2. Dùng hai asset workload hiện hữu:
   [mesh_cloth](../../runtime/src/main/resources/assets/vdfrunrender/vdf/test/mesh_cloth.vdf.json)
   và [mesh_whip](../../runtime/src/main/resources/assets/vdfrunrender/vdf/test/mesh_whip.vdf.json).
   Giữ 10 cloth 17×17 và 20 rod 24 node/radial 8, seed/order, iterations,
   compliance, collision, pin, lifecycle và số geometry. Không đổi LOD/culling
   hoặc dùng effect đã hết lifetime để làm benchmark nhẹ hơn.
3. Baseline mixed hiện có khoảng 14 ms là toàn bộ
   `core().advance(0.025)` của 30 effect, chưa phải thời gian solver thuần.
   Metric đích K1 vẫn là vùng đo này. Thêm breakdown để tìm nguyên nhân, không
   đổi tên/vùng đo rồi so số mới với 14 ms cũ.
4. Giữ tối thiểu warmup 300 advance/frame, 3 run × 500 advance và 1.000 submit
   samples/run theo harness hiện có. Ghi từng run, không chỉ median của ba p95;
   cả ba run hợp lệ phải đạt ngân sách. Report p50/p95/max, sample count,
   simulation age, active counts và số bước thực đã xử lý.
5. Khóa cấu hình máy đo CPU: power mode, nguồn điện, JVM/heap và tải nền được
   ghi nhận. Không yêu cầu 3 ms cho mọi máy. Thay máy baseline phải đo lại bản
   gốc lẫn candidate bằng cùng harness; không đem số hai máy so trực tiếp.

**Đầu ra H0:** baseline có thể tái chạy và so sánh; các metric có đơn vị, scope,
backend, workload và máy cụ thể. Chưa có profile thì chưa chọn thủ phạm.

### 15.3 H1 — Chuẩn hóa harness và verifier trước khi tối ưu

**File hiện có:**
[DynamicMeshRenderProbe](../../runtime/src/probe/java/dev/vdfrunrender/render/DynamicMeshRenderProbe.java),
[run-dynamic-mesh-probe.py](../../tools/run-dynamic-mesh-probe.py),
[SceneRenderProbe](../../runtime/src/probe/java/dev/vdfrunrender/render/SceneRenderProbe.java),
[WakeClientRenderProbe](../../runtime/src/probe/java/dev/vdfrunrender/render/WakeClientRenderProbe.java).

- Tách kết quả correctness, CPU performance, allocation và GPU measurement.
  `success` của cảnh render không được tự suy thành đạt solve budget.
- Phân biệt submit vào `BenchmarkConsumer` với submit/flush thật. Giữ metric
  cũ để so before/after, bổ sung tên trường chỉ rõ consumer và real/fake path.
  Không dùng submit vài microsecond của consumer để tuyên bố GPU rất nhanh.
- Cho Python verifier thực sự fail khi solve/publish/submit vượt budget của
  profile máy/workload đích; trả exit khác 0 cho missing/NaN/invalid metric.
  Máy ngoài profile phải báo performance NOT VERIFIED, không performance PASS.
- TDD verifier bằng input JSON hợp lệ/thiếu trường, đúng ngưỡng/vượt ngưỡng,
  backend sai, count giảm, run chưa đủ và giả `success=true` nhưng budget sai.
  Dùng `unittest` chuẩn Python hoặc harness tools hiện có; không cần framework mới.
- Thêm test chứng minh vùng đo không chứa tạo target, capture, readback PNG,
  ghi file, report/map construction, `profiler.snapshot()` hoặc formatting.
  Test kiểm hành vi/side effect; không kiểm bằng grep chuỗi source.
- Nếu cần chế độ chỉ thu telemetry khi chưa đạt budget, report và exit/status
  phải ghi rõ chưa pass. Không dùng chế độ này làm bằng chứng đóng K1.

**Đạt H1:** một report vượt 3 ms không còn được thông báo là performance pass;
metric mới không làm mất baseline tương đương với harness cũ.

### 15.4 K4 — Đo và xử allocation của backend đúng scope

Hiện `SceneRenderProbe.render` tạo `TextureTarget`, camera/matrices, chụp ảnh,
lấy pixel và ghi PNG trong mỗi lần gọi. Do đó số byte của vòng backend capture
không thể dùng để kết luận hot path renderer cấp phát bao nhiêu.

1. Tách một render session tái sử dụng: tạo FBO/target, camera, matrices, danh
   sách effect, shader/material/texture cache và buffers trong setup. Đường
   `renderFrame` chỉ prepare/submit/flush như production; capture/readback/write
   là thao tác riêng gọi sau khoảng đo. Cleanup trên render thread, cả khi lỗi.
   Ưu tiên helper trong probe, không thêm API production chỉ để phục vụ test.
2. Đo riêng: geometry CPU, backend với consumer kiểm soát, backend với vanilla
   buffer/GL thật, và end-to-end tick+render nếu muốn đưa ra claim tương ứng.
   Không bỏ `flush/endBatch`, visibility hay profiler production đang bật để
   đạt zero. Ghi rõ chế độ debug overlay/diagnostic nào được bật.
   Loại `glFinish`/readback riêng của capture khỏi loop đo CPU heap; không
   loại bỏ synchronization mà production thực sự cần. Ảnh và GL-error checks
   chạy ở pass riêng để việc đo không che lỗi render/state restoration.
3. Đo nhóm cảnh đại diện: wake, cloth+rod mixed, particle/billboard với texture;
   idle/empty làm control. Bao gồm warmed steady state và đợt capacity growth/
   transition riêng. Giữ số effect, geometry và submitted vertices không giảm.
4. Warmup tối thiểu 300 frame, tăng khi JIT/cache còn chưa ổn định; đo 3 run ×
   1.000 frame bằng `ThreadMXBean` trên render thread. Chuẩn bị sample arrays
   trước; log/JSON/assert/report thực hiện ngoài loop. Counter không hỗ trợ
   hoặc trả âm là UNAVAILABLE, không được gắn 0 byte.
5. Nếu có allocation: dùng JFR allocation stacks hoặc attribution có kiểm soát
   để xác định lớp/method/phase. JFR sampling tìm nguồn; counter chính xác mới
   chứng minh zero. Không lấy tổng có capture rồi trừ một control tùy ý để
   tuyên bố phần còn lại bằng 0.
6. Sửa nguồn cấp phát thuộc RunRender: temporary vectors, boxing, varargs,
   capturing lambda, growing collections, defensive copy hoặc cache thiếu.
   Reuse chỉ khi ownership an toàn; không chia sẻ scratch cho consumer giữ
   reference. Chạy regression tái hiện lỗi trước mỗi sửa behavior/lifetime.
7. Allocation bắt buộc của vanilla/driver/wrapper phải được định vị và đo riêng.
   Nếu còn, chỉ được đóng claim hẹp “RunRender hot path 0 byte”; claim toàn
   backend zero vẫn mở. Không gán nguồn cho Minecraft chỉ vì chưa tìm ra stack.
   `ThreadMXBean` đo tổng theo thread, không tự phân biệt owner. Khi tổng >0,
   JFR sampling không đủ chứng minh riêng RunRender =0. Claim hẹp cần phép đo
   exact theo boundary hoặc attribution exact có test bằng allocation biết trước;
   không có bằng chứng này thì cả claim hẹp vẫn chưa xác minh. Chỉ đóng gate
   zero của measured backend call path khi exact total counter bằng 0.
8. Theo dõi FBO/texture/buffer/direct memory khi lặp setup→render→close, ví dụ
   20 cycle; kiểm resource count trở về baseline sau cleanup. Heap counter 0
   không chứng minh không rò native/GPU resource.

**Đầu ra K4:** report tách setup/growth/steady state/capture, bytes tổng và
bytes/frame theo từng path, attribution cho mọi phần còn cấp phát. Gate zero
giữ exact 0, không đổi sang epsilon hoặc ngân sách vài byte cho dễ pass.

### 15.5 K1 — Tối ưu đường chậm tới ngân sách 3 ms

**File cần truy vết trước khi chọn sửa:**
[CoreMeshPlayback](../../core/src/main/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java),
[DynamicXpbdCloth](../../core/src/main/java/dev/archetype/vfx/core/v2/physics/DynamicXpbdCloth.java),
[BranchingCosseratRod](../../core/src/main/java/dev/archetype/vfx/core/v2/physics/BranchingCosseratRod.java),
[V2ClothInstance](../../core/src/main/java/dev/archetype/vfx/core/v2/V2ClothInstance.java),
[V2RodInstance](../../core/src/main/java/dev/archetype/vfx/core/v2/V2RodInstance.java),
`PlaybackEngine` và caller trong Runtime khi profile chỉ vào đó.

1. Thu CPU profile/JFR của đúng mixed workload; tách một run profile để tìm
   stack và các run không profile để chốt thời gian. Sử dụng các counter
   predict/constraints/collisions hiện có khi đúng scope; đo thêm timeline,
   rebuild, checkpoint/copy và publish. Kiểm inclusive time, không cộng các
   p95 hoặc stage lồng nhau thành tổng.
2. Kiểm instrumentation overhead: số lần `System.nanoTime`, profiling luôn
   bật trong inner loops, counter/diagnostic và GL sync. So controlled run để
   biết chi phí; nếu cần giảm instrumentation production, giữ đường bật để
   chẩn đoán và dùng cùng cấu hình before/after.
3. Chọn tối đa 1–2 hotspot có tỷ trọng lớn mỗi patch. Các hướng chỉ là giả
   thuyết cho tới khi có profile: precompute invariant/denominator theo dt,
   cache topology/adjacency hợp lệ, bỏ repeated lookup/copy, broadphase có
   cùng tập collision candidates, fast path khi không có collider/force.
   Invalidation phải bao phủ tear, parameter update, pin và restore.
4. Test-first với oracle/fixture thực ở hotspot: rest state, stretch/shear,
   mass, collision/CCD, pin, tear và checkpoint continuation tương ứng.
   Performance refactor ưu tiên giữ cùng authoritative state/hash và thứ tự
   xử lý. Nếu đổi thuật toán làm khác bit/luật, phải đánh giá accuracy bằng
   reference độc lập và xử execution revision/protocol trước khi chấp nhận.
5. Mỗi candidate: test → đo cùng workload → so per-run metric và counts →
   giữ hoặc bỏ. Không giảm iterations, số node/effect, collision coverage,
   simulation rate hoặc chia debt sang frame sau rồi gọi là nhanh hơn.
   Không chuyển probe CPU sang GPU để đạt ngân sách CPU.
6. Chạy lại mixed cùng single scene; giữ publish ≤1 ms và submit metric hiện
   hành ≤2 ms. Bổ sung real backend measurement K4 để tránh tối ưu một fake
   consumer nhưng làm đường render thật chậm đi.
7. Nếu vẫn >3 ms: giữ trạng thái FAIL, quay lại hotspot kế tiếp hoặc prototype
   kiến trúc có phạm vi. Không tự đổi target, số sample hoặc chọn run tốt nhất.
   Muốn thay mục tiêu sản phẩm phải trình evidence, giới hạn và phương án cụ
   thể cho người dùng; đó là thay scope, không phải đóng kế hoạch ban đầu.

**Đạt K1:** cả ba run hợp lệ của workload chuẩn đạt p95 advance ≤3 ms trên máy
baseline đã ghi, không regression correctness/allocation/geometry; verifier
fail được candidate vượt ngưỡng. Không cam kết mức tăng FPS từ một stage.

### 15.6 K2 — Fixture tear thực qua client và renderer

**Scope:** mở rộng `DynamicMeshRenderProbe`/launcher hiện có, thêm asset probe
tách biệt dưới `runtime/src/main/resources/assets/vdfrunrender/vdf/test/` và
regression Core/Runtime. Tên các asset/test mới là deliverable, chưa tồn tại.

1. Thiết kế fixture cloth có pin/anchor motion hoặc force xác định tạo stretch
   đi qua authored ratio 1.5; lực, seed, dt và sample times cố định. Không gọi
   `tearEdge` trực tiếp hoặc gán solver threshold riêng để giả lập API authored.
   Ghi ratio thực tại đúng stage kiểm rupture, không suy từ vị trí sau constraint.
2. Dựng control không tear, 0 disables và các case trước/sau ngưỡng. Ở Core có
   fixture kiểm cả biên đúng ngưỡng qua 1.49/1.50/1.51; không bắt client tự
   nhiên phải đạt floating-point equality chính xác. Ở client cần telemetry strain,
   event và topology chứng minh đã thật sự vượt ngưỡng. Không dùng tolerance
   hình ảnh để thay điều kiện vật lý `>`.
   Phân biệt rõ: authored threshold cố định 1.5 phải convert đúng một lần
   thành threshold nội bộ 0.5; stretch ratio quan sát 1.49/1.50/1.51 tương ứng
   relative strain 0.49/0.50/0.51. Chỉ mức cuối rách. Test public JSON→playback
   phải bảo vệ adapter; test low-level V2 riêng giữ semantics relative, không
   đặt raw 1.5 vào solver rồi gọi đó là kiểm chứng authored contract.
3. Chụp before/after, wireframe và frame nội suy quanh lúc đổi topology. Kiểm
   topology revision/count hợp lệ, index không trỏ ra ngoài active vertices,
   bounds chứa hình, pin đúng, không nối vertex cũ/mới thành spike/NaN, không
   stale buffer. Kiểm số vertex theo fixture, không mặc định cứ tăng là đúng.
4. Pause ngay trước/sau tear phải giữ state; resume/step chỉ tiến đúng thời
   gian. Checkpoint trước tear và sau tear rồi restore/seek phải cho cùng
   continuation/topology tại cùng tuổi; dùng schema/revision hiện hành.
   Thêm negative case schema cũ, thiếu/sai `executionRevision`: reject trước
   commit và state/time/topology sau lỗi phải bằng trước lỗi. Không đổi fixture
   hoặc bỏ revision gate để checkpoint test pass.
5. Đưa rod rupture qua cùng gate nếu scope thay đổi ảnh hưởng rod: kiểm active
   segment/cap/index/bounds phù hợp, không áp tiêu chí “vertex tăng” của cloth
   cho rod. Giữ control instance không rách và scene cố định hiện có.
6. Stop/expiry, đổi phase và chạy lại effect không giữ geometry/manager slot/
   GL resource từ lần trước. Đo transition/capacity growth riêng khỏi steady
   state; không che allocation trong lúc tear bằng claim 0 cho đoạn ổn định.
7. Verifier phải reject no-op tear, thiếu capture, topology unchanged dù đã
   vượt ngưỡng, pause bị trôi, invalid indices và stale rendered frame. Có
   negative fixtures máy đọc được; kiểm ảnh để xác nhận đúng hiện tượng.

**Đạt K2:** các case thực chạy trong client, có capture + telemetry đồng bộ và
verifier fail đúng lỗi. Core unit pass hay ảnh cloth vẫn nguyên không đủ đóng.
Nếu sửa shared simulation, thêm case tear vào hai-client probe và so ít nhất
10 checkpoint chung ở cả trước và sau tear, cùng paused late join sau tear.

### 15.7 K3 — Gói kiểm chứng determinism đa môi trường

**Scope dự kiến:** runner Java thuần trong source set/test-tool phù hợp của
Core, fixtures literal và launcher/compare tool dưới `tools/`; mở rộng các
regression replay/math hiện có. Không kéo Minecraft/JOML/LWJGL vào Core.

1. Chuẩn bị bundle chạy bằng Java 21, gồm runner, đúng Core build, Gson và
   fixtures/input facts; kèm SHA-256 và lệnh Windows/Linux. Không build lại
   mỗi máy rồi giả định là cùng artifact. Nếu dùng CI, pin JDK/dependencies
   và so artifact identity; repo hiện chưa có cấu hình `.github`, không coi
   matrix đã sẵn hay tự chọn một dịch vụ có phí.
2. Dataset bao phủ particle point/sphere, expression folding↔runtime,
   stochastic force fields, cloth/rod, shear/tear, fluid WCSPH/PBF 16 hạt thực
   seed 47001; thêm các seed hợp lệ 0/1/424242 và cận được schema cho phép.
   Timeline có activation lệch lưới, partition khác nhau theo contract,
   phase self-loop/on-off-on, parameter control, pause/seek/checkpoint/late join.
3. Freeze world/collision/attachment facts theo event/tick trong input bundle;
   không dùng world Minecraft ngẫu nhiên, wall clock hay input sinh bằng math
   khác nhau trên từng máy để làm nguồn facts. CPU backend là profile exact;
   GPU chạy profile khác và không được tính thay CPU portability.
4. Ghi canonical state stream tại từng mốc: time/phase/RNG/counters, particle
   state, mesh topology, solver state cần cho continuation, schema/revision.
   Encode thứ tự trường/index xác định, UTF-8 và raw floating-point bits;
   không hash identity object, timing diagnostics hoặc stringify theo locale.
   Dùng state serializer đầy đủ; không bỏ trường authoritative chỉ để hash khớp.
5. So digest và xuất first differing field/tick/component cùng bit pattern.
   Negative test: đổi một input, seed, revision hoặc một bit state phải bị
   phát hiện; report thiếu/corrupt/run sai identity phải fail. Exact comparison
   không được âm thầm đổi sang epsilon. Math tolerance là bài kiểm accuracy
   riêng, không thay thế guarantee bitwise.
   Giữ reference golden có version/nguồn gốc được QA duyệt; các fixture toán
   đơn giản còn có expected độc lập (analytic/reference), không chỉ hai instance
   cùng sai nhưng khớp nhau. Không tự regenerate golden để hấp thụ mismatch;
   mọi đổi golden phải đi cùng lý do contract/ruleset và review tác động.
6. Matrix đóng việc tối thiểu: Windows x86_64 + Linux x86_64 + Linux ARM64,
   Java 21 cùng vendor/patch/build tương ứng kiến trúc đã ghi. Mỗi cell chạy
   cùng bundle ít nhất hai lần; so nội bộ và so chéo toàn dataset. Nếu thêm
   claim vendor/JDK patch/macOS thì thêm cell tương ứng, không suy rộng.
7. Nếu mismatch: khoanh first difference; phân biệt math, RNG consumption,
   unordered traversal, timestep/reduction và input. Sửa tại owner với repro
   độc lập. Với sin/cos, cân nhắc deterministic no-allocation implementation
   hoặc profile guarantee hẹp hơn, có review accuracy/performance. Không đổi
   sang `StrictMath` hàng loạt rồi bỏ qua allocation đã từng đo.
8. Sau mọi thay đổi authoritative cuối cùng, chạy lại toàn bộ cell và gate
   K1/K4 liên quan. Gói “đã chuẩn bị trên Windows” chỉ đóng runner, không đóng
   portability. Nếu chưa có Linux/ARM64, ghi dependency môi trường còn mở,
   cung cấp bundle/lệnh thu kết quả; không thay nó bằng hai client cùng máy.

**Đạt K3:** matrix tối thiểu có raw outputs, exact hashes/state khớp và metadata
cùng artifact/profile; diagnostic đủ tái hiện khác biệt. Chỉ miền đã kiểm chứng
được công bố là portable. Không hứa toàn bộ JVM/hardware đều khớp từ ba cell.

### 15.8 H2 — Cổng đóng toàn đợt và bàn giao

1. Sau edit production cuối: focused regression → `powershell.exe -File dev.ps1 test`;
   xác nhận Core check/allocation/boundary/coverage, runtime tests và JAR.
   Không dùng UP-TO-DATE làm bằng chứng red→green hay benchmark mới.
2. Chạy mới các launcher hiện có theo behavior đổi; đọc prerequisites/tasks
   trước khi launch. Lệnh dưới đây đã tồn tại, còn runner K3 là deliverable mới:

   ```powershell
   python tools/run-dynamic-mesh-probe.py
   python tools/run-multiplayer-probe.py
   python tools/run-multiplayer-wake-probe.py
   python tools/run-wake-render-probe.py
   ```

3. QA đối chiếu actual diff, manifest/source identity, raw samples, captures,
   hash host/guest và matrix. Kiểm failure/skip/fallback path; không chỉ đọc
   `success=true`. CPU performance, allocation, real rendering, multiplayer
   và portability có kết luận riêng.
4. Bàn giao một bộ kết quả theo run ID dưới build reports: manifest, raw timing,
   allocation attribution, JFR nếu dùng, ảnh/telemetry tear, matrix per-cell và
   verifier exit status. Không rải thêm status/history Markdown; cập nhật mục
   này, DNA/guide liên quan theo implementation cuối.
5. Chỉ ghi **4/4 đã đóng** khi cả K1–K4 đạt đúng scope. Với K4, nếu vanilla/
   driver còn allocation, thu hẹp claim bằng bằng chứng và giữ mục tiêu toàn
   backend mở; không gộp vào “0 byte” của geometry CPU. Với K3, thiếu máy là
   chưa kiểm chứng. Với K1, 14 ms vẫn là không đạt dù các suite correctness xanh.

Mốc bàn giao kỹ thuật: H0/H1 cho harness đúng → K4 cho allocation có attribution
→ K1 cho hiệu năng đạt → K2 cho tear thực → K3 cho matrix → H2 cho kiểm chứng
chung. Không cam kết số ngày hoặc mức tăng FPS chưa đo. Phương án tốt hơn được
thử có giới hạn, so cùng fixtures/workload và cập nhật kế hoạch theo Mục 13;
không kéo dài prototype vô hạn hay đổi mục tiêu để kết thúc sớm.
