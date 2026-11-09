# Kế hoạch nối mesh Core vào RunRender Next bằng shader vanilla

> **Vai trò: tài liệu thiết kế/baseline tham chiếu.** Các tiêu chí nghiệm thu
> trong bản này vẫn cần đối chiếu bằng chứng; vị trí “reference” không có nghĩa
> mọi tiêu chí đã hoàn tất. Công việc hiện hành theo
> [kế hoạch C0–C9](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md).

> **Cách dùng tài liệu:** bảng “điểm xuất phát” và các tên “tạo mới” ghi
> snapshot lúc thiết kế. Source hiện đã có `CoreMeshPlayback`, `MeshFrameBuffer`,
> `ContinuousTubeBuilder`, `DynamicMeshRenderer`, hai asset `test/mesh_whip` /
> `test/mesh_cloth` và `tools/run-dynamic-mesh-probe.py`; capability có CLOTH/ROD.
> Xem [FLOWS.md](../../../FLOWS.md) và [REPO_MAP.md](../../../REPO_MAP.md) cho cầu nối hiện có.
> Không tạo lại bridge. Các yêu cầu bên dưới vẫn dùng để kiểm tra khoảng thiếu;
> chưa được đánh dấu hoàn thành chỉ vì class, asset hoặc launcher đã tồn tại.

## 1. Mục tiêu và phạm vi giao Anti

Tạo cầu nối mesh động dùng chung từ Core sang renderer Minecraft; đưa vào sử dụng hai trường hợp cụ thể: roi/dây dạng ống liền mạch và vải biến dạng. Kết quả phải xem được bằng asset trong browser, chạy theo lifecycle hiện có, có số đo hiệu năng và ảnh/chuỗi ảnh từ client thật.

Đây là kế hoạch thực hiện, chưa phải báo cáo tính năng đã hoàn thành. Chưa có số đo vải/roi cũ trên workload tương đương trong lần rà này; các điểm nghẽn nêu dưới đây là quan sát mã nguồn hoặc giả thuyết cần đo. Dùng skill `brainstorming`, `writing-plans`, `runrender-quality`; khi triển khai áp dụng thêm `test-driven-development`, `code-reviewer`, `verification-before-completion`.

Phạm vi đợt này:

- Một contract mesh dùng chung, một đường submit triangle bằng shader vanilla, tích hợp bounds/budget/lifecycle.
- ROD V2 dạng một chuỗi không phân nhánh: ống nối liên tục, chuyển động mượt, UV liên tục.
- CLOTH V2 dạng lưới cố định: pinning, biến dạng và collider giải tích theo phần được xác nhận hỗ trợ.
- Giữ CPU solver hiện có làm baseline; chỉ tối ưu công đoạn có số đo chứng minh cần sửa.
- Giữ FULLBRIGHT như contract runtime hiện tại; màu/texture và shading CPU nếu cần. Chưa triển khai ánh sáng thế giới, PBR, phản xạ hay shader hình ảnh riêng.

Ngoài đợt này: cắt/xé, phân nhánh roi, fracture, ghép vải–roi–fluid, importer mesh tổng quát, world collision tự động và vật lý xoắn Cosserat đầy đủ. Không chuyển fluid đang chạy sang cầu nối mới trong cùng patch; có thể tái dùng sau khi hai mẫu trên qua kiểm chứng.

## 2. Điểm xuất phát khi lập kế hoạch

Các đường dẫn trong tài liệu tính từ gốc dự án. Tên file ở mục **tạo mới** là đề xuất, không phải API đã có.

| Nơi hiện có | Quan sát | Hệ quả cho kế hoạch |
|---|---|---|
| `src/core/java/dev/archetype/vfx/core/v2/render/DynamicMeshRenderBuffer.java` | Vertex gồm position/normal/UV, 8 float; index triangle; có nội suy theo stable vertex ID | Tái dùng dữ liệu và các test nội suy; không tự làm lại một hệ buffer song song |
| `src/core/java/dev/archetype/vfx/core/v2/render/DynamicTubeRenderBuffer.java` | Dựng hai vòng riêng cho mỗi segment; basis chọn theo từng segment; UV dọc đặt lại 0–1; sin/cos tính trong vòng cập nhật | Đo chi phí; mẫu roi cần builder chuỗi liên tục, không chỉ nối renderer vào hình ống cũ |
| `src/core/java/dev/archetype/vfx/core/v2/V2ClothInstance.java`, `V2RodInstance.java` | `step(dt)` vừa solve vừa cập nhật render buffer | Phải tách đường solve/publish khi cần, tránh dựng mesh sau mỗi substep và dựng lại ở runtime |
| `src/core/java/dev/archetype/vfx/core/RotationMinimizingFrames.java` | Có `build(...)` dùng mảng tái sử dụng, vận chuyển frame bằng double reflection | Tái dùng cho mặt cắt roi; bổ sung test đầu vào suy biến và ổn định theo thời gian |
| `src/core/java/dev/archetype/vfx/core/Model.java`, `definition/ParticleGeometryParser.java` | Đã có `ClothGeometry`, `RodGeometry`, `ClothSpec`, `RodSpec` | Dùng schema CLOTH/ROD hiện có; không thêm một bộ thông số vật lý cạnh tranh |
| `src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java` | Là gateway lifecycle hiện tại, chưa có owner playback mesh vải/roi tương ứng | Việc nối cần cả lifecycle Core, không thể chỉ thêm một nhánh render |
| `src/next/resources/assets/vdfrunrender/capabilities.json` | Chỉ công bố BILLBOARD/SPHERE/CUBE/DIRECTIONAL_HULL/RIBBON | Chỉ bật từng kind mới khi cả validation, playback và renderer đã hoàn chỉnh |
| `src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java` | FULLBRIGHT; giới hạn PNG/kind; RIBBON hiện từ chối rod | Sửa allowlist có giới hạn, tiếp tục báo lỗi cấu hình không hỗ trợ |
| `src/next/java/dev/vdfrunrender/render/PlaybackRenderTypes.java` | Có triangle POSITION_COLOR cho wake/fluid; PNG hiện dùng vanilla beacon-beam shader và QUADS | Tạo variant TRIANGLES đúng vertex format; không dùng factory QUADS cho mesh |
| `src/next/java/dev/vdfrunrender/render/FluidSurfacePresentation.java` | Có tiền lệ mesh Core được runtime trình bày riêng | Tham khảo cách nối; không coi đó là hỗ trợ mesh tổng quát đã xong |
| `src/next/java/dev/vdfrunrender/diagnostics/VfxProfiler.java` | Đo CPU tick/prepare/submit/flush/render, chưa tách riêng mesh | Bổ sung phép đo solve/build/prepare phù hợp; không gọi submit time là GPU time |

`revision()` của các buffer hiện tăng sau cập nhật pose, không phải revision topology riêng. Direct NIO buffer cũng không làm đường `VertexConsumer` thành zero-copy: runtime vẫn phải đọc index và ghi vertex vào buffer Minecraft.

## 3. Kiến trúc chốt

```text
VDF CLOTH/ROD + seed/timeline/anchor/control
                    |
             Core playback mesh owner
         solver -> previous/current pose
           topology + stable IDs + bounds
                    |
              reusable mesh view
                    |
        Runtime prepare: interpolate / LOD
                    |
          cached vanilla triangle RenderType
                    |
       VertexConsumer / batching Minecraft
```

Core sở hữu mô phỏng, thời gian, pin/constraint, trạng thái dùng để replay và mesh math. Runtime sở hữu dữ liệu platform đầu vào, texture/material, camera-relative transform, lựa chọn chi tiết hiển thị và submit. Render/bounds không được gọi solver hoặc tiến đồng hồ.

Không tạo một V2 instance độc lập chạy theo render frame bên trong `BasicRenderBackend`. Kết nối owner mới vào `CoreEffectInstance`/`PlaybackEngine` và phase machine; `VdfInstance` chỉ nhận state/view. Server vẫn gửi Start/Stop/Control và lịch hiện tại, không mô phỏng vải/roi.

### 3.1. Contract dữ liệu và vòng đời buffer

Tạo API thu hẹp, dự kiến `MeshFrameBuffer` hoặc `MeshFrameView` tại package Core; tránh công bố mutable solver qua runtime API. Contract cần ghi rõ:

- component ID/phase visit, active counts, stride, local positions/normals/UV, triangle indices, local bounds, pose time, `poseRevision`, `topologyRevision`.
- Hai pose trước/hiện tại có cùng nguồn và mốc thời gian rõ ràng. Publish chỉ sau khi solve/snapshot hoàn chỉnh; bản đầu chạy theo thread hiện tại, không tự đưa vào worker thread.
- Topology/UV/index không đổi thì giữ nguyên storage và index cache. Pose đổi không làm tăng topology revision. Init/rebind phải vô hiệu hóa cache đúng lúc.
- Stable IDs hoặc mapping tường minh bảo đảm không nội suy nhầm vertex sau compaction. Contract xử lý được topology đổi; đợt này chưa mở cắt/xé cho asset.
- Runtime chỉ đọc, dùng absolute buffer access; không sửa position/limit của buffer Core. Read-only wrapper nếu dùng phải tạo lúc setup, không tạo mỗi frame.
- Nêu rõ view hợp lệ tới lần publish/rebind nào; consumer không giữ tham chiếu qua lần tái sử dụng ngoài contract. Không copy toàn bộ mesh vô điều kiện mỗi lần gọi getter.
- Kiểm tra count/index/stride, số hữu hạn và phép nhân kích thước bằng toán học chống overflow trước cấp phát. Không silently truncate geometry.
- Reserve dung lượng ở setup theo giới hạn đã validate. Không allocate/grow trong steady state; asset vượt giới hạn bị từ chối rõ ràng.

Giữ API `step(dt)` cũ của V2 tương thích. Thêm solve-only/publish hoặc đường tương đương để nhiều substep chỉ publish một pose cuối. Cập nhật test caller cũ, không khiến một getter vô tình kích hoạt lần rebuild thứ hai.

### 3.2. Thời gian, interpolation và transform

- Mô phỏng theo thời gian effect của Core, không theo FPS. Điểm khởi đầu đo: `h = 1/60` giây, ba bước trên một tick Minecraft bình thường; đây là cấu hình thử nghiệm, chưa là tuyên bố solver ổn định ở mọi asset. Chốt lưới bước tại effect time `n × h`, dùng chỉ số bước nguyên; không lấy lúc getter/render hay lúc client nhận Start làm gốc.
- Lịch solve là hợp của lưới trên với activation/phase/signal/control boundary thật. Ví dụ activation tại 0,013 s: init ở 0,013, bước đầu tới 1/60, sau đó theo lưới; không chạy thêm một bước đủ h ngay khi init. Chốt thứ tự event trùng thời gian theo phase/signal semantics hiện có; không chạy bước dt=0.
- Đầu/cuối mỗi lời gọi `advance()` không tự là boundary vật lý. Phần lẻ chưa tới lưới/event giữ trong accumulator; snapshot ghi đúng pose time. Lưu accumulator, chỉ số bước, mốc activation/phase visit và input cần thiết trong checkpoint; restore tiếp tục lịch cũ. Test activation lệch lưới, event trùng lưới, checkpoint giữa bước và nhiều cách chia `advance()` trên cùng lịch input/effect age phải ra cùng state.
- Catch-up/seek chạy theo lịch vật lý giống chạy bình thường. Giới hạn công việc mỗi lần phục vụ bằng chia batch và giữ phần còn thiếu; không bỏ bước hay giảm iterations theo FPS/camera. Chỉ publish pose nhất quán theo cơ chế presentation readiness hiện có.
- Interpolate position giữa hai pose; normalize normal sau nội suy. Với roi, ưu tiên nội suy centerline rồi dựng tube để tiết diện không bị bóp do frame xoay. Dữ liệu mới/teleport/restore dùng pose hiện tại cho cả hai đầu khi không có history hợp lệ.
- Pause/step/scrub, control/rebind và phase revisit có quy tắc reset history. Không dùng vertex compact index như định danh lâu dài.
- Cache phần nội suy local theo revision + fraction + presentation LOD. Camera/world transform dùng đúng view hiện tại; không tái dùng tọa độ camera cũ. Bounds và ba blend pass dùng chung kết quả prepare, không dựng lại ba lần.
- Solver dùng double trong không gian đã quy định. Chuyển local -> world/camera đúng một lần; trừ camera bằng double trước khi ép float để tránh rung ở tọa độ xa.
- Xác định pivot, parent/anchor và pin frame rõ ràng: object transform không được vừa áp lên solver vừa áp lại lên mesh. Nonuniform scale dùng inverse-transpose cho normal; negative scale phải có winding/cull policy được test. Reject scale suy biến nếu chưa xử lý.

### 3.3. Pass vanilla và vật liệu

- Tạo `DynamicMeshRenderer` trong runtime; backend chỉ điều phối, không chứa thêm toàn bộ logic vải/roi.
- Màu thuần: TRIANGLES + vanilla POSITION_COLOR. PNG: TRIANGLES + vanilla beacon-beam shader với POSITION_COLOR_TEX_LIGHTMAP như pipeline hiện có, ghi đầy đủ UV và fullbright lightmap.
- Xác nhận shader/vertex format bằng code Minecraft đã pin và real-client probe. Normal vẫn cần cho hình học/shading CPU; POSITION_COLOR không tự mang lại lighting từ normal.
- Đợt đầu công bố OPAQUE và ADDITIVE. Mẫu vải mặc định OPAQUE; PNG OPAQUE dùng ảnh có alpha kín. ALPHA cho mesh mới tiếp tục bị reject cho tới khi có kiểm chứng triangle sorting và depth/order; không mặc định cho rằng cơ chế sort quads của Minecraft dùng được cho triangles.
- Cloth hai mặt dùng NO_CULL với một bộ triangle; không đồng thời nhân đôi mặt trong Core. Roi kín dùng CULL với winding đúng. Phần cap đầu/cuối phải có hình học, UV và cost rõ ràng nếu bật.
- Cache RenderType theo texture/blend/cull/format; tạo lúc setup hoặc resource change. Đưa cache texture mới vào `clearTextureCache()` và cleanup khi reload/dispose.
- Submit theo index vào `VertexConsumer`, dùng scratch tái sử dụng; tránh `Vec3`, array, wrapper, stream hoặc lambda capture cho mỗi vertex. Chỉ cache unindexed staging nếu phép đo chứng minh có lợi.
- Batch cùng material/pass qua cơ chế backend hiện có; không `endBatch()` từng component. Giữ AFTER_LEVEL, GUI Post và trạng thái depth/blend/cull của các hiệu ứng khác.
- VBO indexed riêng chỉ là phương án sau khi đo thấy submit là điểm nghẽn. Không mở thêm backend OpenGL hay shader riêng ở đợt này. Optional compute hiện có giữ nguyên CPU fallback/state/cleanup.

### 3.4. Hình học roi: thay đổi có chủ đích

Giữ solver chuỗi V2 làm baseline; thay cách dựng đoạn ống rời bằng builder continuous-chain trong Core.

1. Đọc các node theo thứ tự chuỗi đã validate; không giả định segment storage luôn đúng thứ tự nếu chưa có mapping.
2. Tính tangent liên tục tại node; xử lý node trùng nhau, đầu/cuối và quay gần 180 độ. Tái dùng `RotationMinimizingFrames.build(...)`; seed frame đầu ổn định theo rest/anchor frame để tránh nhảy cả tube giữa hai tick. Tính liên tục dọc dây và ổn định theo thời gian đều cần test.
3. Một ring dùng chung ở khớp; chỉ tách vertex seam UV cần thiết. Cache bảng sin/cos cho từng mức radial LOD và index của topology cố định.
4. U chạy quanh chu vi, V theo chiều dài rest đã tích lũy để texture không đặt lại mỗi segment và không trượt khi dây giãn. Nếu thêm chế độ theo chiều dài hiện tại phải đặt tên rõ và test riêng.
5. Render subdivision độc lập số node vật lý. Bản đầu nội suy tuyến tính có thể là baseline; đường mượt bổ sung phải có giới hạn overshoot, không tạo đoạn ống xuyên collider chỉ để làm đẹp. Không tăng node solver chỉ để có thêm ring.
6. Taper/render subdivision nếu công bố thành JSON phải có key/validate/default/test tác động hình học; nếu chưa làm thì dùng cấu hình nội bộ fixture và không quảng cáo là đặc tính tác giả đã chỉnh được.
7. Giữ builder cũ cho caller phân nhánh hiện có; không đổi hành vi nhánh ngoài phạm vi rồi vô tình làm hỏng Core test.

### 3.5. Vải: ưu tiên ổn định và chi phí dự đoán được

- Bắt đầu grid 17×17, topology cố định, pin TOP_EDGE/TOP_CORNERS và collider giải tích. Map từng field từ `ClothSpec` sang solver: trường được nhận phải có tác động hoặc bị reject rõ, nhất là direction, drag/lift, lực ngoài và soft-body options.
- Constraint/topology chỉ rebuild khi thực sự thay đổi. Normal/bounds cập nhật từ pose, tránh tính lại trong mỗi pass.
- Giữ stretch/shear/bend đúng nghĩa; không tăng damping để che solver lỗi hoặc giảm iterations âm thầm theo camera.
- Tách bước đánh giá chất lượng: nếp gấp, độ giữ chiều dài, chuyển động khi đổi hướng gió và độ rung của pin. Nếu FULLBRIGHT quá phẳng, bổ sung shading CPU có kiểm soát, không đổi shader; ghi chi phí riêng.
- Bản đầu giữ đủ triangle cho vải ở mọi tier được vẽ; budget có thể bỏ nguyên draw theo policy hiện có. Chưa decimate bằng bỏ triangle xen kẽ vì sẽ thủng mặt. Coarse-grid LOD hay render subdivision là bước riêng khi có lưới đối chiếu và số đo.
- Self-collision tắt trong preset nhẹ, bật trong một ca đo riêng có contact thật. Không tắt tính năng đang khai để làm đẹp số đo. Chưa công bố tính năng nếu chưa map/verify đủ.

## 4. Ngân sách, bounds và trạng thái dùng lại

`RenderBounds` lấy bounds từ pose đã publish/prepare, không solve và không đọc lại toàn bộ index cho mỗi lần cull. Khi dùng resampling hoặc shading không đổi vị trí, bounds vẫn phải bao mọi vertex được vẽ; union previous/current cần mở rộng nếu thuật toán dựng tube/spline có overshoot. Kiểm chứng bằng enclosure test trên output thực tế.

`RenderQuality` tính chi phí theo số corner submit: `3 × triangleCount`, cộng cap/backface nếu thực sự có; không dùng số vertex duy nhất làm cost. Radial LOD của roi dùng số mức hữu hạn đã reserve/cache, có hysteresis. Visibility, LOD và budget chỉ thay presentation, không thay Core checkpoint, số bước, seed hoặc lifetime.

Đặt giới hạn runtime cụ thể trước mở capability. Điểm khởi đầu đề xuất: mỗi component tối đa 4.096 vertex và 8.192 triangle sau tessellation; tối đa 32 component mesh vật lý hoạt động trong một effect. Validate số tổng và bộ nhớ được reserve của cả effect, không chỉ từng buffer. Nhu cầu vượt quota bị reject trước khi tạo solver, thông báo rõ; không bớt node vật lý tùy máy. Budget render tổng tiếp tục đi qua `RenderQuality` hiện có.

Giới hạn trên là admission limit, không phải mức bảo đảm chạy nhanh. Anti phải tính footprint của solver + hai pose + scratch + indices theo giá trị thực, chặn tổng setup theo trần bộ nhớ xác định từ baseline trước khi bật capability. Không dùng riêng giới hạn 64 MiB của từng buffer làm quota cả effect. Không dựng một allocator/pool toàn cục mới nếu dữ liệu mỗi instance đủ giải quyết.

Checkpoint chứa state vật lý cần tiếp tục chính xác: node/velocity hoặc previous positions, constraint state cần thiết, pin/anchor input, thời gian bước và trạng thái solver liên quan. Tận dụng checkpoint V2 sẵn có rồi kiểm tra trường còn thiếu. Không serialize RenderType, NIO/render cache hoặc LOD. Restore rebuild cache từ state đã validate, có kiểm tra failure không mutate instance đang chạy.

Phân biệt ba đường: checkpoint in-process phục hồi state Core; checkpoint JSON là API lưu/đọc state bền; multiplayer hiện gửi spawn/timeline qua Start/Control rồi client replay. `ClientVfxNetwork` tick instance theo 0,05 s, `VfxPayloads` không truyền solver state/JSON. Đợt này giữ nguyên protocol và dùng replay đầu vào xác định; không thêm gói mesh state hoặc đẩy solver lên server để làm late join.

`CoreCheckpointCodec` hiện ghi `schemaVersion` 10 (có `executionRevision`; restore từ chối schema <10). Bổ sung mesh cho cả checkpoint in-process lẫn JSON công khai, sửa codec/restore/validation cùng nhau và tăng schema khi cần; định nghĩa đường đọc checkpoint cũ không có mesh và lỗi rõ khi dữ liệu mesh bắt buộc bị thiếu. Anti phải truy đúng các đường scrub/replay đang dùng trước khi ghép hook; không coi JSON checkpoint là payload network. Nếu phát hiện yêu cầu mới buộc đổi wire protocol hoặc cần lịch sử attachment/world collision, tách phần đó khỏi capability đợt này và báo bằng chứng, không mở rộng protocol âm thầm.

## 5. Công việc theo thứ tự và file sở hữu

Một người ghi file tại một thời điểm. Nếu Anti dùng specialist: coordinator -> Core engineer -> runtime/render integrator -> QA -> sửa lỗi -> báo bằng chứng. Các bước có phụ thuộc đi tuần tự; không để hai agent cùng sửa gateway/checkpoint/backend. Không cần tạo lịch sử hay nhật ký Markdown.

### Bước 0 — Fixture, baseline và tiêu chí so sánh

Owner QA/performance, trước đổi thuật toán.

- Đọc lại phiên bản hiện tại và mọi thay đổi Anti đang có; chạy fixture Core vải/roi bằng API hiện có để ghi solve + build tách biệt tới mức có thể. Nếu `step()` đang gộp hai phần, ghi tổng và bổ sung timer điểm gọi có kiểm soát trước so sánh.
- Chụp đầu ra buffer cũ bằng bridge thử nghiệm khi dựng được; giữ baseline trong `build/reports/`, không biến tài liệu này thành log.
- Nếu có renderer cũ và scene tương đương, đo thêm cùng seed/setting; nếu không có, chỉ kết luận cải thiện so với baseline Next vừa dựng, không tuyên bố thắng bản cũ.
- Chuẩn hóa camera, seed 20261022, material, pin/root motion, solver settings, backend, độ phân giải, JVM/CPU/GPU và shader pack.
- Chốt giới hạn tổng bộ nhớ dựa footprint; lưu fixture/test số học cho pose/index/UV/frame cũ để thay đổi có chủ đích được nhận diện.

### Bước 1 — Contract mesh và tách solve/publish trong Core

Owner Core engineer.

Sửa: `src/core/java/dev/archetype/vfx/core/v2/render/DynamicMeshRenderBuffer.java`, `DynamicTubeRenderBuffer.java` trong cùng package; `src/core/java/dev/archetype/vfx/core/v2/V2ClothInstance.java`, `V2RodInstance.java` trong cùng package. Tạo mới contract mesh tại `src/core/java/dev/archetype/vfx/core/` và builder continuous-chain trong `v2/render/` khi sang bước 4.

Viết regression trước: pose/topology revision tách biệt, index cache không rebuild vì đổi position, buffer access không đổi cursor, capacity/invalid input, history và lần publish duy nhất sau nhiều substep. Giữ các assert trong `tests/core/java/dev/archetype/vfx/core/v2/DynamicMeshPresentationTest.java`, nhất là stable ID sau compaction.

Đầu ra: API nhỏ có ownership mô tả được và fixture Core cung cấp hai pose mà runtime đọc được; chưa mở capability công khai.

### Bước 2 — Bridge renderer vanilla, fixture nội bộ

Owner runtime/render integrator; phụ thuộc bước 1.

Tạo mới đề xuất: `src/next/java/dev/vdfrunrender/render/DynamicMeshRenderer.java`, presentation/cache tương ứng nếu cần. Sửa `PlaybackRenderTypes.java`, `BasicRenderBackend.java`, `RenderBounds.java`, `RenderQuality.java` trong cùng package; dùng `CountingVertexConsumer` và batching sẵn có.

- Fixture Core đơn giản biến dạng theo thời gian, mặt màu và mặt PNG kín; chạy bằng probe nội bộ chưa cần mở CUSTOM_MESH hay CLOTH/ROD đại trà.
- Thêm recording-consumer test: đúng 3 corner/triangle, UV/color/lightmap/transform; không mutate nguồn; hai mặt không bị nhân đôi; bounds chứa toàn bộ output; budget khớp số submit; reload bỏ material cache cũ.
- Real client chứng minh triangle mode đúng, depth/cull đúng, không lẫn primitive với quad pass. Pause không rebuild vô cớ; đổi fraction có đổi hình dù poseRevision không đổi.

Đầu ra: đường hiển thị vanilla dùng chung hoạt động; chưa được gọi là hoàn thành vải/roi.

### Bước 3 — Playback Core, lifecycle, checkpoint và runtime binding

Owner Core rồi runtime, phụ thuộc bước 1; ghép renderer sau bước 2.

Tạo mới đề xuất `src/core/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java` và storage cần thiết. Sửa đúng các owner hiện có: `CoreEffectInstance.java`, `playback/PlaybackEngine.java`, `CorePhaseMachine.java`, `CoreParameterUpdates.java`, `PlaybackCheckpoint.java`, `CoreCheckpointCodec.java`, `CoreCheckpointRestore.java`. Chỉ chạm presentation evaluator/context khi hook thực tế yêu cầu.

- Owner mesh quản lý component activation/phase visit, bước vật lý và snapshot. Không tạo một clock khác ở adapter.
- Runtime sửa `src/next/java/dev/vdfrunrender/runtime/VdfInstance.java` để bind/copy view tái sử dụng và xử lý dispose/reload/stop; kiểm tra `isFinished` không retire sớm hoặc giữ mesh vô hạn.
- Chốt bản đầu mỗi component có một mesh, chỉ nhận emission hữu hạn phù hợp một body; reject particle emission/nhân bản không hỗ trợ. Không mặc định dùng một solver để giả nhiều lượt emission.
- Phạm vi đầu: WORLD/LOCAL và parent transform xác định từ Core; collider giải tích. Attachment lịch sử động hoặc collider lấy từ Minecraft chỉ mở khi có hợp đồng input/replay riêng. Không gọi client sampling hiện tại để giả lại quá khứ lúc late join.
- Geometry/spec thay đổi kích thước/topology dùng cơ chế layout/rebind hiện có hoặc reject live update; không âm thầm reset body. Thông số được công bố live-edit phải có policy thời điểm áp dụng và history rõ.
- Test activation/lifetime, pause/step/scrub, signal đúng boundary, Stop, control trước/sau bước, checkpoint thường/JSON, malformed restore không mutate, deterministic late replay. Cùng timeline/input chia `advance()` khác nhau phải cho cùng hash/state tại cùng age.

Đầu ra: fixture chạy bằng instance/effect thật và replay được; vẫn giữ capability kín tới khi từng mẫu đủ điều kiện.

### Bước 4 — Mẫu roi liền mạch và mở ROD có giới hạn

Owner Core geometry -> runtime/asset -> QA; phụ thuộc 1–3.

- Implement mục 3.4 bằng builder riêng cho chain hoặc đường chain có kiểm soát trong buffer hiện có. Không thay solver trước khi số đo buộc phải làm.
- `RodSpec.v2=true`, `branch_depth=1`; tiếp tục reject torsion/Cosserat không hỗ trợ như constructor/initFromSpec hiện tại. Chưa mở RIBBON có rod hoặc nhánh chỉ vì đã mở ROD.
- Regression: đường thẳng, cong chữ S, khớp gấp, node trùng, tangent đối nhau, root quay liên tục; không NaN, ring chung không hở, UV không reset, frame không đổi dấu bất thường. Test count/tessellation thay đổi hình học nhưng Core state không đổi.
- Thêm asset đề xuất `src/next/resources/assets/vdfrunrender/vdf/test/mesh_whip.vdf.json`; phải load/validate và được browser tìm thấy, không chỉ fixture programmatic.
- Cập nhật registry/material allowlist cho đúng subset; chỉ thêm ROD vào capabilities khi lifecycle, bounds, quality và test/probe của ROD đã qua. CoreCompiler capability flags khác cũng phải được rà bằng asset thật; không bật soft-body/collision flag rộng để lách analyzer.

Đầu ra: roi uốn liên tục, không còn hình các ống rời ở khớp; có bằng chứng client và phép đo riêng solve/build/submit.

### Bước 5 — Mẫu vải và mở CLOTH có giới hạn

Owner Core -> runtime/asset -> QA; phụ thuộc 1–3, nên làm sau mẫu roi để tận dụng bridge đã kiểm chứng.

- Map `ClothSpec` theo mục 3.5 và ghi bảng supported/rejected trong hướng dẫn tác giả. Không nhận fields rồi bỏ qua.
- Test numerical: pin không trôi, chiều dài/stretch trong ngưỡng fixture, bounded collision penetration, normal hữu hạn, bounds và replay. Tolerance chốt từ fixture vật lý, không nới chỉ để xanh.
- Asset đề xuất `src/next/resources/assets/vdfrunrender/vdf/test/mesh_cloth.vdf.json`: pin, gió, một collider giải tích; thêm chế độ self-contact riêng nếu đã đủ mapping/test.
- Bật CLOTH trong capabilities sau khi đường asset thật qua đủ gate. Điều kiện v2/fixed topology/soft-body subset/PNG opaque phải enforce bằng registry và compiler phù hợp; legacy/v2=false còn thiếu bị reject rõ.

Đầu ra: một tấm vải nhìn được nếp gấp và chuyển động mềm giữa các tick, không giật theo 20 FPS, không phải tập billboard.

### Bước 6 — Probe, tối ưu có số đo và nghiệm thu chung

Owner QA/performance; specialist sửa lỗi theo khu vực. Tạo mới đề xuất `tests/client/java/dev/vdfrunrender/render/DynamicMeshRenderProbe.java` và `tools/run-dynamic-mesh-probe.py`, theo package các render probe hiện có. Đăng ký mode/launch trong `runtime/build.gradle` và cơ chế bootstrap hiện có, đọc launcher để dùng đúng prerequisite.

- Probe cần snapshot ở các mốc bắt đầu, uốn/gấp mạnh, pause, resume, đổi LOD, Stop. Thêm chuỗi frame/video ngắn để thấy rung/đảo frame; một PNG đẹp không chứng minh chuyển động mượt.
- Kiểm tra từ trước/sau vải, camera sát mặt, root roi đổi hướng, tọa độ xa, cull ra/vào, resource reload và hiệu ứng cũ xuất hiện cùng scene.
- Xác nhận panel/slider/playback/scrub/gizmo/marker còn dùng được. Không cần thêm một UI editor mesh mới ở đợt này.
- Bổ sung ca CLOTH/ROD trong probe multiplayer hiện có: Start/Stop/Control, late join đang chạy và đang pause, state hash tại ít nhất 10 tick mesh chung. Chạy probe multiplayer chung còn phải giữ điều kiện tối thiểu 10 shared tick và 10 fluid checkpoint hiện có; không dùng fluid parity thay cho mesh parity.
- Chạy client vanilla trước. Iris/shader-pack chỉ kết luận tương thích khi thử đúng môi trường mục tiêu; nếu chưa có thì ghi chưa kiểm chứng, không suy ra từ việc dùng vanilla shader.
- Nếu hụt budget, dùng số đo chọn đúng việc: cache index/trig, bớt rebuild, giảm bản copy, batch material, resampling render; chỉ đổi solver/constraint khi solve là nút thắt và chất lượng được đo lại.

## 6. Workload và tiêu chí nghiệm thu

### 6.1. Hiệu năng và cấp phát

Các con số dưới là ngân sách đề xuất để Anti đo và báo đạt/chưa đạt, không phải kết quả hiện có. Chốt máy đo cùng cấu hình ở bước 0; thay ngân sách phải ghi lý do và số đo, không giảm chất lượng vật lý âm thầm để đạt.

| Workload | Cấu hình khởi đầu | Mục đích |
|---|---|---|
| Đơn lẻ | 1 vải 17×17; 1 roi 24 node, radial 8, đo riêng | Phân biệt solve/build/submit và phát hiện lỗi chất lượng |
| Chuẩn hỗn hợp | 10 vải 17×17 + 20 roi 24 node, radial 8, một segment render/segment vật lý | Khoảng 12.480 triangle, 37.440 corner trước cap/subdivision; xác nhận count thực bằng renderer |
| Stress | Gấp 4 workload chuẩn bằng nhiều effect, trong giới hạn admission từng effect | Kiểm tra budget/cull/LOD/bộ nhớ và cleanup; không cam kết full-detail giữ FPS |
| Contact | Một scene vải self-contact/collider có contact thật, settings ghi rõ | Không đánh đồng free-fall benchmark với chi phí collision |

- Warmup ít nhất 300 tick và 300 frame; đo ít nhất 500 tick và 1.000 frame; lặp 3 lần. Ghi median/p95 từng lần, cả workload và số substep/iterations/contact thực.
- Mục tiêu workload chuẩn: p95 solve tổng mesh <= 3 ms/tick Minecraft; p95 publish/build tại tick <= 1 ms/tick; p95 prepare + submit mesh CPU <= 2 ms/frame. Tube build tại render fraction thuộc prepare, không cộng vào tick build lần nữa. Không cộng các stage lồng nhau hoặc lấy CPU time làm GPU time. Báo cả full-detail và AUTO, flush chung báo riêng.
- Đo phần chi phí tăng thêm của feature và frame tổng. Báo flush/material batch, submitted corners, direct-buffer/heap capacity và cấp phát. Không chỉ báo FPS trung bình.
- Hot path mesh ổn định topology sau warmup: 0 byte heap cấp phát do code mesh trên thread đo; dùng allocation counter/JFR phù hợp, tách instrumentation và diagnostic snapshot. Setup, checkpoint/export, resource reload được đo riêng.
- Không grow direct buffer ở steady state; lặp start/stop/reload để phát hiện giữ reference/cache hoặc tăng dung lượng không giới hạn. Không ép GC trong vòng render để làm đẹp số đo.
- Không đặt assert thời gian máy tuyệt đối trong JUnit CI. Unit test kiểm tra invariants/count/capacity; performance probe ghi số đo từ client/máy thực.

### 6.2. Chất lượng và correctness

- Roi không hở đường nối, không đảo mặt cắt khi đi qua hướng trục, texture không bắt đầu lại ở mỗi segment; giữ radius/cap/taper đúng cấu hình đã công bố.
- Vải có pin ổn định, mặt liên tục, nếp gấp đọc được, không rung bật theo tick; hai mặt và depth đúng. Đánh giá cùng camera/material với baseline để thấy thay đổi thực.
- Chạy 24/60/144 FPS hoặc profile render fraction tương đương: cùng effect age/input cho cùng Core state/hash; LOD/cull không đổi seed/checkpoint/lifetime.
- Bounds chứa mọi vertex được submit ở fraction 0, 0.5, 1 và khi chuyển LOD/transform; không mất mesh khi camera lia.
- Pause/step/scrub, Control, replay/late join, Stop và reload có test + probe phù hợp. Không giữ solver chạy sau dispose.
- Asset thường, fluid, air tunnel và attraction vẫn giữ behavior; không sửa luồng tích phân particle/compute ngoài phạm vi.

## 7. Bộ test, lệnh chạy và bằng chứng bàn giao

Core dựa trên `tests/core/java/dev/archetype/vfx/core/v2/DynamicMeshPresentationTest.java`, `V2RodInstanceTest.java`, `V2ClothInstanceAndCouplerTest.java`; thêm các regression có ý nghĩa đã nêu và các ca playback/checkpoint. Tham khảo benchmark self-collision hiện có trước tạo một framework đo mới.

Runtime dựa trên `tests/next/java/dev/vdfrunrender/render/RenderVisibilityTest.java`, `RenderQualityTest.java` trong cùng package và recording/allocation test mesh mới. Tạo thêm enclosure test cho mesh tương tự cách kiểm output của `AerodynamicRenderBoundsEnclosureTest.java` trong cùng package. Không coi một assert getter/count đơn thuần thay cho geometry/replay/real rendering.

Chạy từ gốc dự án sau thay đổi Java, theo prerequisite trong AGENTS và skill chất lượng:

```powershell
powershell.exe -File dev.ps1 test
python tools/run-multiplayer-probe.py
```

Gate đầu phải thành công Core boundary/check/coverage, runtime tests và runtime JAR. Chuẩn bị probe classes/resources/embedded Core và ModDev launch files bằng task thực tế; không đoán tên task. Script multiplayer là client thật, phải đọc đường dẫn JDK/temp/world và kiểm tra kết quả mới.

Sau khi Anti tạo launcher mới:

```powershell
python tools/run-dynamic-mesh-probe.py
```

Launcher đã có trong cây source hiện tại. Khi thực thi kế hoạch, phải chạy launcher, kiểm tra log/report và ảnh mới, không chỉ ghi lệnh vào báo cáo. Allocation probe mesh mới phải chạy với cấu hình không bị JaCoCo làm sai số; `:core:allocationTest` đăng ký ba method exact-zero — particle, **cloth** (`ClothDynamicsTest.zeroHeapAllocationDuringClothSimulation`) và batch expression — nên nó đã bao phủ cloth nhưng **không** bao phủ đường mesh publish/submit của Runtime; phần đó vẫn cần probe riêng.

Bàn giao cuối cần:

1. Các file đã đổi và phạm vi CLOTH/ROD được hỗ trợ/reject; hai asset thật load được và có trong JAR.
2. Gate test mới, kết quả checkpoint/late join của mesh; lỗi/fallback hoặc check chưa chạy ghi rõ.
3. Ảnh/chuỗi frame mới so baseline, máy/cấu hình/seed, bảng solve/build/prepare/submit/flush/allocation; không claim thắng bản cũ khi chưa có baseline bản cũ.
4. Hướng dẫn dùng ngắn trong tài liệu tác giả đang duy trì: ví dụ CLOTH/ROD, field nào là vật lý, field nào chỉ render, giới hạn và lỗi unsupported. Không tạo thêm lịch sử/status doc.

Chỉ gọi đợt này hoàn thành khi cả roi và vải chạy qua asset/lifecycle thật, qua gate và có bằng chứng hình ảnh + đo hiệu năng tương ứng. Bridge fixture riêng hoặc test xanh mới chứng minh được một phần của công việc.
