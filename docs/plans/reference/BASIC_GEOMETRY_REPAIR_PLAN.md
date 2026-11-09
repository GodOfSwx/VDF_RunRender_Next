# Kế hoạch sửa logic geometry mới trong Runtime

> **Vai trò: tài liệu thiết kế/baseline tham chiếu.** Các tiêu chí nghiệm thu
> trong bản này vẫn cần đối chiếu bằng chứng; vị trí “reference” không có nghĩa
> mọi tiêu chí đã hoàn tất. Công việc hiện hành theo
> [kế hoạch C0–C9](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md).

## 1. Phạm vi và trạng thái

Sửa PYRAMID/CONE/ANNULUS/ARC_BLADE/RING_SHELL mới nối vào renderer Next,
ưu tiên lỗi cone biến mất và các sai lệch so với contract Core hiện hành.
Phần sửa logic đã được triển khai; checklist cuối tài liệu phân biệt kết quả
unit/build với các bước client và project gate chưa chạy.
Mốc logic đầu tiên dành cho material màu không texture như fixture hiện có;
texture/UV có phạm vi riêng ở §4.4, không nằm trong claim hoàn tất mốc này.

Theo yêu cầu hiện tại của người dùng: sửa và kiểm logic, không benchmark.
Lượt thực hiện dùng JUnit tập trung, unittest verifier, compile probe và build
JAR. Không chạy client, benchmark hoặc JFR. Kiểm hình ảnh/client và project
gate (có hardware timing test) chưa chạy. Không kết luận FPS hay allocation
exact từ lượt kiểm logic này.

Không gộp việc này với fluid_drop, K1 mesh performance hoặc K3 matrix. Không
port thêm geometry khác hoặc dọn Model.java/v2 trong đợt sửa này.

## 2. Căn cứ đã truy từ source

| Mã | Vấn đề | Đường gây lỗi |
|---|---|---|
| L1 | Cone được admit nhưng không có đỉnh | Hai lượt `RenderQuality.prepare` chỉ lấy authored facets cho sphere/hull; cone nhận 0; backend gọi `BasicMeshes.cone(0)` sinh mảng rỗng |
| L2 | Cone nhỏ hơn radius authored | Mesh có bán kính 0.5, backend nhân với radius thay vì đường kính |
| L3 | Annulus sai kích thước/plane | Builder cố định inner/outer 0.25/0.5, mọi đỉnh có y=0; backend chỉ nhân innerRadius, bỏ outerRadius và plane |
| L4 | Arc/shell không phản ánh kích thước động | Cache dựng từ geometry gốc; backend bỏ qua geomParam0/geomParam1 đã evaluate |
| L5 | Arc sai width/taper/thickness | Width bị chia đôi hai lần; taper khác smoothstep của Core; builder chưa dùng thickness/plane |
| L6 | Shell cần sửa cả hình học | Builder không dùng plane; DOME hiện dựng profile khác công thức Core; cách nối bốn góc không đi theo hai ring × hai profile liên tiếp |
| L7 | Test chưa bao phủ đường tích hợp | Test gọi cone(8), đếm mảng/cache; chưa đi qua quality plan hoặc đối chiếu tọa độ theo contract |

`quality.component(e,row)` không reserve tại chỗ: nó đọc cờ admission đã có.
Plan thiếu trả true. `SceneRenderProbe` đi qua backend và vẫn gọi
`quality.prepare`. Vì vậy không sửa bằng cách bypass quality, tăng budget,
hoặc luôn lấy authored facets khi plan đang ghi sai.

## 3. Contract phải giữ

Nguồn chuẩn: `Model`, `CorePresentationEvaluator`,
`GeometrySurfaceSpawnSampler`, `GeometrySurfaceFrameSampler` và
`DynamicBoundsEvaluator`. Không đổi JSON/IR, checkpoint, protocol, seed,
lifecycle hoặc luật mô phỏng để khớp mesh đang sai.

| Geometry | Kích thước và hình học chuẩn |
|---|---|
| PYRAMID | baseSize là toàn cạnh đáy; y từ -height/2 tới +height/2; dùng làm đối chứng |
| CONE | radius là bán kính thực; trục +Y; đáy -height/2, apex +height/2; facets hợp lệ theo Core |
| ANNULUS | geomParam0=innerRadius, geomParam1=outerRadius; vòng phẳng, inner=0 tạo đĩa; đọc plane |
| ARC_BLADE | geomParam0=centerlineRadius, geomParam1=width; radial=R+W*(u-0.5)*taper(t); góc=start+sweep*t; thickness theo taper của Core |
| RING_SHELL | geomParam0=centerlineRadius, geomParam1=width; TORUS dùng radial=R+W/2*cos(phi), axial=H/2*sin(phi); DOME dùng radial=R-W/2*cos(phi), axial=H*sin(phi), phi trong [0,pi] |

- Dùng đúng quy ước plane hiện có, kể cả dấu XZ khác nhau giữa annulus và
  arc/shell. Không tự đồng nhất bằng một rotation có thể đảo hướng contract.
- Mọi kích thước lấy từ sample ở tuổi/fraction đang vẽ. Scale/Euler/path/
  placement/attachment áp đúng một lần sau hình học local.
- Giữ các trường hợp kích thước evaluate bằng 0 mà Core cho phép: hình co
  hoặc không có diện tích là kết quả hợp lệ, không nới hoặc siết validation
  Core để né lỗi renderer. Phân biệt chúng với topology facets=0 không hợp lệ.
- Giữ vanilla shader, blend/depth/cull và controls/gizmo hiện có. Không đụng
  compute backend, server scheduling hoặc particle integration.
- Chốt tolerance tọa độ float trước test: `1e-5 * max(1, kích thước liên quan)`;
  so công thức double độc lập trước khi chuyển float. Count/admission/seed/
  checkpoint là so exact; không tăng tolerance sau khi thấy geometry lệch.

## 4. Thiết kế sửa gốc

### 4.1 Một contract topology cho planning và emission

Tạo helper nhỏ `BasicGeometryTopology` trong package render, dùng chung cho
authored detail, selected detail và số đỉnh. Không tạo một registry geometry
mới thay hệ Model. Hai lượt demand/admission và emitter phải dùng cùng quy
ước; số đỉnh được reserve khớp số đỉnh thực sự submit.

- Cone lấy authored facets từ ConeGeometry; LOD dùng số facets đã chọn ở cả
  count và mesh. Ví dụ 12 facets: 24 quads, 96 vertices; 6 facets: 48 vertices.
- Annulus có resolution renderer mặc định 32 như caller hiện có; không thêm
  trường JSON. Nếu giảm detail thì count và topology cùng giảm.
- Arc dùng arcSegments/widthSegments authored, shell dùng ringSegments/
  profileSegments authored trong lượt sửa đầu; không ép chúng vào một biến
  facets vốn chỉ diễn tả một chiều. Chỉ thêm LOD hai chiều khi có thiết kế riêng.
- Plan của geometry tĩnh không cần facets phải được phân biệt với geometry
  cần facets nhưng nhận 0. Builder từ chối topology không hợp lệ; không âm
  thầm clamp về 3 để che lỗi ở planner.
- Wireframe phải tính số vertex phát ra thực tế, kể cả kiểu fan dùng quad có
  đỉnh lặp. Reservation thất bại không tiêu budget, không phát mesh một phần.

Chốt công thức đếm, với wire phát 8 vertex/quad thay vì 4:

| Geometry | Số quad Q; vertex màu=4Q, wire=8Q |
|---|---|
| Pyramid | Q=5 |
| Cone, detail F | Q=2F |
| Annulus, detail S | Q=S |
| Arc, arcSegments S, widthSegments B, thickness=0 | Q=S*B |
| Arc, thickness>0 | Q=2*S*B+2*S+B*(Cs+Ce); thường Cs=1 khi taperStart=0, Ce=1 khi taperEnd=0; riêng sweep=360 và không taper hai đầu thì Cs=Ce=0 vì seam đã đóng |
| TORUS, ring R, profile P | Q=R*P; không thêm cap kể cả closedBottom=true |
| DOME | Q=R*P+(closedBottom?R:0) |

Hai mặt arc, hai vách biên và cap là các mặt hình học khác nhau; không nhân
đôi một mặt phẳng chỉ vì NO_CULL. Count helper và emitter dùng chung quyết
định topology, còn expected test tính độc lập từ bảng trên.

### 4.2 Cache topology, evaluate kích thước khi submit

Giữ unit mesh đơn giản cho pyramid/cone. Cone đổi unit radius thành 1,
unit height vẫn 1 để phép nhân radius/height ở backend đúng nghĩa.

Annulus/arc/shell dùng một representation nhỏ `ParametricBasicMesh`, cache
theo topology/geometry bất biến. Mỗi đỉnh biểu diễn:

`localPosition = geomParam0 * A + geomParam1 * B + C`.

Với arc, C chứa thickness/taper cố định theo definition; shell chứa phần
height; plane được map cho các hệ số ở lúc dựng. Đây là phép biểu diễn đúng
các công thức tuyến tính theo hai kích thước, không phải xấp xỉ vật lý.

- Ba mảng primitive XYZ hệ số, 9 float/vertex, payload 36 byte/vertex; không
  tạo key theo giá trị double hoặc cache thêm mesh cho từng frame/time.
- Key chỉ gồm loại geometry, detail/segments, plane, góc/taper, thickness hoặc
  height cố định và flags topology/cap. Loại radius/width baseline, scalar
  programs, instance, age và identity definition khỏi key. Core có thể rebind
  definition khi update parameter; việc đó không được tạo topology mới khi
  những thuộc tính tĩnh không đổi. Lookup tính hash/so thuộc tính bằng primitive,
  không tạo record/key/boxed number mỗi lần gọi.
- Chốt budget thiết kế cho cache mới: tối đa 32 MiB payload hệ số và 256 entry
  mỗi backend; đây là giới hạn bộ nhớ, chưa phải kết quả performance đo được.
  Entry/key/metadata cũng bị chặn theo 256 entry và phải ghi tách payload.
  Chỉ dựng mesh đã được admit và còn đủ cache budget. Không giữ thêm strong
  reference tới mảng ở map binding khác làm entry sống ngoài budget.
- Cache đầy: submit bằng evaluator analytic không cấp phát, giữ đủ hình và
  vertex count; không drop component vì cache miss, không mở rộng cache hoặc
  xoay vòng allocate/evict mỗi frame. Dùng cùng công thức hệ số/cast float và
  thứ tự kết hợp như cached path để hai đường khớp raw-bit ở local vertex.
  Không claim đường fallback nhanh như cached path nếu chưa đo riêng.
- Cache thuộc backend, clear tại resource revision, resetWorld và close;
  không dùng static cache sống qua mọi world cho representation mới. Không
  tạo bảng binding theo từng definition nếu không cần, vì lookup đã dựa trên
  thuộc tính primitive bất biến. Kiểm release byte/entry về 0 khi clear.
- Tính số đỉnh bằng long và kiểm giới hạn trước khi cấp mảng. Với shell tối
  đa 256×128 body quads cộng 256 cap quads, representation này tối đa 132096
  vertex, payload 4755456 byte (dưới 4.54 MiB) mỗi topology; đây là chi phí
  setup, phải ghi riêng metadata/cache khác.
- Backend đọc hệ số và sample trực tiếp, dùng lại transform/buffer hiện có;
  không tạo vector, mảng XYZ, stream, lambda capture hoặc rebuild mỗi frame.
- Cache resolution có miền nhỏ như cone 3..128 ưu tiên array theo chỉ số,
  tránh boxing Integer ở facets=128 trong hot lookup. Không mở cache vô hạn
  theo segment input chưa validate hoặc theo từng cặp kích thước động.
- Tái sử dụng công thức taper đang có trong Core. Ưu tiên mở entry point
  nhỏ cho `GeometrySurfaceSpawnSampler.taper` với JavaDoc; không viết một
  taper thứ hai trong Runtime. Nếu tách helper Core thì giữ nguyên kết quả
  sampler và chạy regression tương ứng, không sửa semantics.
- Không giữ snapshot/sample mutable trong mesh cache. Hai instance dùng
  chung topology vẫn phải có kích thước và sample độc lập.

### 4.3 Hình học cụ thể

- Annulus: một dải quad/segment là đủ với các pass màu NO_CULL hiện có;
  không tạo rim cho một vòng không có thickness. Khi inner=0 dùng fan quad
  hợp lệ; không lấp lỗ ở inner>0. Cập nhật count/test theo hình thật thay vì
  giữ 4 dải sai chỉ để số đỉnh cũ còn PASS.
- Arc: dùng đúng width, smoothstep ở hai đầu và phần giữa giữ nguyên;
  thickness=0 là mặt phẳng; thickness>0 có hai mặt và các vách cần thiết.
  Cap tại đầu bị taper về 0 được xử lý rõ, không tính như mặt có diện tích.
  Sweep đủ 360 độ không taper hai đầu phải nối seam, không thêm hai mặt
  cap trùng bên trong; dùng lại hệ số góc đầu cho seam cuối để tránh khe do
  sin(2*pi). Với taper chỉ một đầu, profile hai đầu khác nhau nên không áp
  dụng quy tắc bỏ cả hai cap của trường hợp không taper.
  Count phải cùng quy tắc với emitter; fan quad có một tam giác suy biến là
  được phép, nhưng không coi toàn bộ mặt suy biến là hình đã dựng đúng.
- Shell: nối `(ring a, profile p)`, `(ring b, profile p)`,
  `(ring b, profile p+1)`, `(ring a, profile p+1)`; TORUS đóng seam profile.
  Chốt profileSegments=P là số khoảng: DOME có P+1 sample gồm cả phi=0/pi,
  TORUS có P khoảng đóng. DOME min P=2 phải còn sample đỉnh phi=pi/2;
  không giữ expected count P-1 của builder đang sai chỉ để test cũ xanh.
  DOME closedBottom dựng annulus ở axial=0 từ R-W/2 đến R+W/2, không dựng
  cap từ hai điểm gần trùng nhau ở đáy của profile sai.

### 4.4 Giới hạn material cần ghi rõ

Fixture hiện dùng material màu không texture. Nhánh textured non-sphere
trong backend hiện có fallback billboard; không lấy PASS màu làm bằng chứng
mesh textured/UV đã hỗ trợ. Rà caller trước khi sửa nhánh này; nếu hợp đồng
port yêu cầu UV, tách một task có test UV/vanilla textured submission riêng.
Không âm thầm đổi texture thành màu, hoặc công bố cả năm geometry hỗ trợ
đầy đủ mọi material khi mới sửa đường màu.

## 5. Thứ tự thực hiện, TDD và tiêu chí từng bước

### R0 — Giữ công việc đang có, chốt fixture

- Đọc lại file trước khi sửa vì phần port còn có thể được cập nhật.
- Lưu bản trước sửa của các file liên quan vào thư mục tạm theo run ID;
  không cần Git/worktree vì đây đang là source snapshot không có .git.
- Chọn fixture một component CORE, burst=1, lifetime=30, seed=499,
  tick=0.05; sample tuổi 0.25; không tự đổi fixture để che admission lỗi.
- Chốt bảng tọa độ/đỉnh kỳ vọng dưới đây trước khi sửa production.

**Đạt:** có repro logic xác định, phạm vi file và contract rõ.

### R1 — Regression cone rồi sửa quality/topology

- Test load fixture cone radius=0.8, height=1.4, facets=12, prepare instance
  rồi gọi quality.prepare; admission=true, selected facets=12 khi gần,
  mesh không rỗng, vertex count=96, không bị đánh dấu reduced/dropped sai.
- Test FULL và AUTO; sau reset và thay thứ tự row/instance không đọc plan cũ.
- Xa/budget pressure: detail hợp lệ, cost bằng mesh thật; không nhận facets=0.
- Test getter khi chưa có plan cho thấy fallback authored vẫn đúng; không
  thay behavior getter này để che plan đã tồn tại nhưng sai.
- Quan sát test đỏ đúng assertion, sửa helper + cả hai lượt prepare + count;
  chạy lại xanh. Không chỉ kiểm `cone(12)` trực tiếp.

**Đạt:** L1 hết qua đường tích hợp logic, budget vẫn là trần thật.

### R2 — Sửa radius cone, giữ pyramid đối chứng

- Test cone có radial distance=0.8 ở đáy, y=-0.7/+0.7; không phải radius=0.4.
- Các facets 3/6/12/128, cap/mantle, winding và fan quad; kiểm bộ tọa độ
  hữu hạn và các kích thước sample hợp lệ/co về 0.
- Pyramid base=1.2, height=1.5 giữ đúng extents và vertex count=20.
- Test sau scale không đều và scale âm; không nhân geometry dimension hai lần.

**Đạt:** L2 hết; cone và pyramid khớp kích thước Core, không sửa Core state.

### R3 — Annulus đúng inner/outer/plane

- Test inner/outer=(0,1), (0.4,1), (0.8,1), trường hợp co diện tích hợp lệ.
- Với inner>0, bán kính nằm trong [inner,outer], có cả hai biên và không
  có tam giác vượt qua tâm lấp lỗ; inner=0 có diện tích đĩa khác 0.
- Chạy cả XY/XZ/YZ; kiểm trục vuông góc bằng 0 và điểm tại các góc chuẩn.
- Parameter update và time expression thay radius; cùng topology/cache,
  tọa độ mới thay theo sample, instance thứ hai không bị thay cùng.
- Cost dùng số đỉnh mới thực tế; không giữ expected count 4 dải của mesh sai.

**Đạt:** L3 hết, annulus không còn co về điểm khi inner=0/outer>0.

### R4 — Arc blade theo công thức Core

- Case taperStart=taperEnd=0 kiểm width=W đầy đủ; taper 0.2/0.2 kiểm
  t=0,0.1,0.2,0.5,0.8,0.9,1: các hệ số kỳ vọng 0/0.5/1/1/1/0.5/0.
- Kiểm taper không đối xứng, tổng start+end=1; không chia 0/NaN.
- Kiểm góc start/sweep khác mặc định, widthSegments>1, thickness=0 và >0,
  cả ba plane; test extents/tọa độ, không chỉ số phần tử array.
- Count cụ thể S=24/B=2, sweep=180 độ: flat 192 vertex; solid taper 0.2/0.2 có 576;
  solid không taper có 592; solid chỉ taper một đầu có 584. Kiểm reservation
  exact các số này và wire lần lượt 384/1152/1184/1168; cache/fallback đều
  phát đúng số đó. Budget sát ngưỡng không được admit dư do dùng cost mặt phẳng.
- Sweep=360, không taper: solid có 576 vertex/1152 wire, seam khớp, không
  phát hai cap trùng. Có thêm ca 360 với taper chỉ một đầu để bảo vệ cách
  xử lý profile đầu/cuối khác nhau, không bỏ cap một cách máy móc.
- Dynamic R/W, nhiều fraction, hai instance dùng chung definition và
  parameter update; hình render không được giữ kích thước cache cũ.

**Đạt:** phần arc của L4/L5 hết; mặt/vách/count/plane đồng nhất.

### R5 — Ring shell theo cùng contract

- TORUS: chọn profile=8 để kiểm radial R±W/2 và axial ±H/2;
  seam cuối nối đúng seam đầu, không tự cắt mặt qua centerline.
- DOME: profile=4 kiểm phi=0/pi ở axial=0 và phi=pi/2 ở axial=H;
  thử profile min=2, chẵn/lẻ; closedBottom cap thật, không có lỗ do thiếu
  profile endpoint và không tự thêm cap cho TORUS.
- Kiểm XY/XZ/YZ, R/W động, shared cache/hai instance và vertex budget.
- Count R=16/P=4: TORUS 256 vertex; DOME mở 256, đóng đáy 320; wire lần
  lượt 512/512/640. Assert reservedVertices bằng actual vertices khi chỉ có
  một shape và đủ budget; có thêm shape gây pressure vẫn không vượt trần.
- So winding/diện tích các mặt với kỳ vọng hình học; không lấy việc
  shader NO_CULL vẫn hiện hình để chứng minh topology đã đúng.

**Đạt:** phần shell của L4/L6 hết; caps/seams/plane theo contract Core.

### R6 — Kiểm tích hợp, probe/verifier và QA

- Mở rộng test tích hợp qua VdfInstance → prepare/sample → quality → mesh
  local vertex → transform/VertexConsumer ghi nhận trong bộ nhớ, không GL.
- Tại tuổi 0.25/0.5/1 và fraction 0/0.5/1, kiểm tọa độ từ sample được dùng
  thật, checkpoint Core giữ nguyên trước/sau render preparation.
- OPAQUE/ALPHA/ADDITIVE không làm geometry bị đổi thành một hình khác;
  wire count/near/far/budget pressure có expected rõ; không assert FPS.
- Sửa BasicGeometryRenderProbe dùng cùng instance cho debug/render;
  bỏ log debug riêng lẻ sau khi có regression; ghi selected detail, actual
  vertices và expected vertices của cùng case, quality AUTO được kiểm.
- Khi mở kiểm visual sau: camera theo plane hoặc có góc xiên, không dùng
  camera nhìn cạnh vòng XZ rồi coi ảnh trống là lỗi mesh. Giữ thêm ca face-on
  để bắt đúng plane; ảnh có pixel chưa đủ chứng minh đúng radius/taper.
- Thêm unittest cho `run-basic-geometry-probe.py` verifier: reject thiếu case,
  ảnh trống/hỏng, sai counts, boolean giả int, frame failed, success=false;
  chỉ đọc/verify report không được tự mở client. Dùng kiểm điều kiện và raise
  rõ ràng thay bare assert cho gate, để `python -O` không vô hiệu hóa verifier;
  thêm negative case xác nhận report sai vẫn bị từ chối ở chế độ này.
- QA đọc code + kết quả unit đã chạy, kiểm không bypass quality, không
  đổi Core semantics, không cấp phát theo frame hoặc cache theo giá trị động.
- Cache test: update R/W nhiều lần kể cả definition bị rebind vẫn chỉ có một
  topology entry; hai instance cùng topology dùng chung entry. Dùng budget
  cache nhỏ để ép fallback; counts và tọa độ raw-bit bằng cache, byte/entry
  không vượt trần. Resource reload/world reset/close phải release cache;
  instance cũ không được giữ mảng sống qua clear.

**Đạt phần logic:** R0–R6 có test đỏ→xanh và QA không còn lỗi chặn.
**Chưa suy ra:** visual client PASS, allocation exact=0 hoặc FPS tăng.

## 6. File và bàn giao

| Owner | File/scope | Đầu ra |
|---|---|---|
| Runtime specialist | BasicMeshes.java, BasicRenderBackend.java, BasicGeometryRenderer.java, BasicGeometryTopology.java, ParametricBasicMesh.java, ParametricBasicMeshCache.java; RenderQuality.java dùng helper topology hiện có | Quality/count/emission thống nhất, mesh động đúng contract, cache có trần và fallback |
| Core specialist, trước phần arc | GeometrySurfaceSpawnSampler.java nếu cần public taper/helper | Reuse công thức hiện có, không đổi kết quả sampler |
| Logic tests | BasicMeshPortTest.java, RenderQualityTest.java, BasicGeometryContractTest.java, BasicGeometryIntegrationRegressionTest.java, ParametricBasicMeshTest.java | Repro cone, tọa độ hình học, dynamics/plane/cache/budgets |
| Probe/tools specialist | BasicGeometryRenderProbe.java, run-basic-geometry-probe.py, test_basic_geometry_probe.py mới | Chẩn đoán đúng instance và verifier fail được dữ liệu sai |
| QA | Review đọc, không sửa cùng file với owner | Phản biện contract và coverage, gửi defect lại owner |

Scope edit tách rõ: coordinator giữ topology/backend/submission, specialist
giữ công thức mesh/cache và probe, QA đọc độc lập. Không sửa chồng cùng file;
slot Gradle tuần tự để log và XML không ghi đè bởi hai lượt cùng lúc.

## 7. Lệnh kiểm chứng và giới hạn kết luận

Các class test mới chỉ chạy sau khi đã tạo. Dùng JDK 21 và môi trường temp
theo dev.ps1; direct wrapper cần dependencies cache và quyền đọc Gradle cache.

```powershell
# TDD tập trung, không mở client/đo FPS
.\gradlew.bat :runtime:test --tests 'dev.vdfrunrender.render.BasicMeshPortTest' --tests 'dev.vdfrunrender.render.RenderQualityTest' --tests 'dev.vdfrunrender.render.BasicGeometryContractTest' --tests 'dev.vdfrunrender.render.BasicGeometryIntegrationRegressionTest' --tests 'dev.vdfrunrender.render.ParametricBasicMeshTest' --tests 'dev.vdfrunrender.render.PhaseTransparencyTest' --tests 'dev.vdfrunrender.render.TexturedBillboardTest' :runtime:jar :runtime:compileProbeJava --offline --no-daemon --console=plain --max-workers=1
python -m unittest discover -s tools/tests -p 'test_basic_geometry_probe.py'
# Chỉ đọc artifact đã có, không mở client; schema mới yêu cầu telemetry detail/count/admission.
python tools/run-basic-geometry-probe.py --verify-only <report-directory>

# Chỉ khi có thay đổi helper Core
.\gradlew.bat :core:test --tests 'dev.archetype.vfx.core.GeometrySurfaceSpawnSamplerTest' --tests 'dev.archetype.vfx.core.GeometrySurfaceFrameSamplerTest' --offline --no-daemon --console=plain --max-workers=1
```

Project gate `powershell.exe -File dev.ps1 test` vẫn cần trước claim toàn dự
án đạt; task này có hardware timing test, không tự chạy thay kiểm logic trong
lúc game khác đang chạy. Full gate chưa chạy/đỏ phải ghi riêng, không xóa lỗi
cũ hoặc hạ threshold. Nếu chỉ hoàn tất unit thì chỉ ghi logic verified.

Visual riêng khi người dùng muốn mở lại: build/prep probe theo Gradle hiện
có, rồi `python tools/run-basic-geometry-probe.py`. Đọc launcher/prerequisites
trước; run ID/output mới, không ghi đè report cũ. Chỉ cần probe correctness
đúng phạm vi; không kèm JFR, benchmark, multiplayer hoặc matrix cho thay đổi
presentation thuần này. Nếu phát hiện thay đổi Core/network semantics thì
dừng mở rộng, cập nhật scope và kế hoạch trước khi thực hiện phần phụ thuộc.

Không claim exact-zero allocation từ đọc code; chỉ đo vùng submit đã warmup
khi người dùng mở scope đó. Setup/cold cache, vanilla endBatch và capture
được tách khỏi claim. Không claim shader-pack compatibility khi chưa kiểm.

## 8. Nếu phát hiện thiết kế tốt hơn

Giữ fixture/contract và test độc lập; lưu candidate đang có, so độ đúng và
ownership/cache/hot path trước. Nếu representation ít bộ nhớ hơn mà vẫn
không rebuild/allocate theo frame thì cập nhật thiết kế ngay tại kế hoạch
này rồi tiếp tục trong scope. Không đổi expected test sang output production
để giữ xanh; oracle phải từ kích thước/công thức Core, không gọi cùng helper
đang được test để tự chứng minh chính nó. Không chạy benchmark để chọn hướng
trong phạm vi kiểm logic hiện tại.

## 9. Checklist

Kiểm chứng cuối phần logic: 7 suite Java ở §7 thực chạy 69 test, không
failure/error/skip; 10 unittest verifier đạt. Lệnh Gradle exit 0 và dựng lại
Runtime JAR. Probe đã compile sau sửa R6, task compile là UP-TO-DATE trong
lượt cuối. QA đọc độc lập không còn lỗi chặn trong phạm vi đã sửa.

- [x] R0: contract, fixture và bản trước sửa được giữ.
- [x] R1: cone qua quality plan có topology khác 0, cost đúng; builder reject facets ngoài [3,128].
- [x] R2: cone đúng radius/height và hướng mặt; pyramid không hồi quy.
- [x] R3: annulus đúng hai radius độc lập, plane, case inner=0; không nhân outerRadius hai lần.
- [x] R4: arc đúng width/taper/thickness/plane, mặt/vách/cap không sai thứ tự đỉnh; dùng kích thước động.
- [x] R5: shell đúng TORUS/DOME, seam/cap/plane, hướng mặt, kích thước động và budget theo topology authored.
- [x] R6: test tích hợp, verifier và QA đọc độc lập đạt cho phạm vi logic. Probe dùng cùng instance và report AUTO/detail/admission/count. **Client probe đã chạy (2026-10-24): 5/5 case PASS — PYRAMID 20, CONE 96 (12 facets), ANNULUS 128 (32 segments), ARC_BLADE 576, RING_SHELL 768 vertices; submitted == expected == reserved exact từng case; visible pixels 16.894–57.268; 5 captures 768×512 verified; verifier 10/10 OK (kể cả python -O và negative self-certify).**
- [x] Material textured/UV: phạm vi riêng theo §4.4; không claim đã hỗ trợ mesh textured.
- [x] Project gate: **ĐÃ CHẠY fresh --rerun-tasks (2026-10-24): exit 0, 18/18 tasks executed — Core 1.487 test / Runtime 730 test, 0 failure/error; Runtime JAR dựng lại. Log gốc `.tmp/repair-baseline/gate-basicgeom-final-fresh.log` nằm dưới `.tmp/` (đã gitignore) và **không còn tồn tại trong cây hiện tại** — con số trên không tái lập được từ file; muốn trạng thái hiện hành phải chạy lại `dev.ps1 test`.**
- [x] Visual client: probe BasicGeometryRenderProbe PASS toàn bộ (xem R6); allocation khi cache đầy CHƯA đo — không claim 0 allocation (kế hoạch §7 đã ghi giới hạn này).

## 10. Kết luận kích thước động và allocation (bổ sung sau verification)

- Kích thước động: renderer đọc R/W (geomParam0/1) từ Core sample tại
  thời điểm vẽ; H (shell), thickness và taper (arc) lấy từ geometry bất biến
  — đúng thiết kế §4.2, không phải mọi kích thước đều evaluate từ sample.
- Allocation: probe này chưa đo heap trong trạng thái cache đầy; claim
  "0 allocation" chưa có bằng chứng và KHÔNG được công bố.

Regression tích hợp đi qua time program Core ở tuổi 0.25/0.5/1 và render
fraction 0/0.5/1, kiểm vertex submit và checkpoint không bị đổi bởi render.
Cache được kiểm tái sử dụng giữa instance/definition rebind, trần byte/entry,
clear và cached/fallback raw-bit; không đo hoặc công bố heap/timing.
Verifier từ chối count sai dù vẫn >0, boolean giả int, quality/admission sai,
ảnh thiếu/rỗng/hỏng và report thất bại; negative case chạy cả Python `-O`.

Đóng phần sửa logic khi R0–R6 đạt. Đóng claim render hoạt động trong client
chỉ sau visual check; đóng claim toàn project chỉ sau project gate. Không
dùng một nhóm test xanh thay cho cả ba loại kết luận.
