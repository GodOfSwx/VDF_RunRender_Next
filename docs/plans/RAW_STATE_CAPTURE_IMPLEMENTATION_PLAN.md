# Hoàn thiện raw-state capture cho determinism

Ngày lập: 2026-10-28. Người thực hiện dự kiến: DeepSeek.
Trạng thái (cập nhật 2026-11-09): **đã triển khai** — `RawStateWriter` tồn tại,
`CoreEffectInstance.writeRawState(Appendable)` và `PlaybackCheckpoint` nối vào nó,
bundle emit `determinism-stream schema=3 capture=raw-typed`. Phần R0–R4 trong tài
liệu này là bản ghi công việc đã làm; các mục còn mở nằm ở danh sách giới hạn
cuối tài liệu, không phải ở dòng trạng thái cũ.

## 1. Quyết định phạm vi

- Người dùng đã bỏ K3 đa CPU/OS. Chỉ yêu cầu chạy và kiểm trên Windows với JDK 21;
  không cần Linux, ARM64, emulator, cloud hoặc một matrix Windows mới.
- Đây là công việc độc lập: làm cho công cụ so sánh thấy đúng state ảnh hưởng
  continuation, thay vì đi qua JSON checkpoint đã chuẩn hóa số.
- Giữ runner, comparator, bundle và các regression hữu ích đang có. K3 được
  đóng do bỏ khỏi phạm vi, **không** được ghi là portability PASS.
- Lượt thực thi này không mở Material/UV, promotion distortion/volume, solver
  governance, network, client hoặc benchmark hiệu năng.

## 2. Vấn đề và căn cứ source

| Nơi đọc | Hiện trạng | Việc cần làm |
|---|---|---|
| `tests/core/java/dev/archetype/vfx/core/DeterminismBundleMain.java` | Frame không còn bị cắt ở 16 hạt/24 vertex; checkpoint vẫn được lấy bằng `exportCheckpointJson()` rồi flatten | Giữ kiểm frame nhưng thay nguồn continuation bằng dữ liệu có kiểu gốc |
| `src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointCodec.java` | `jsonNumbers` và `jsonFloats` đổi cả hai signed zero thành `+0`; nhiều mảng được ghi toàn backing storage | Không dùng codec này làm nguồn raw capture; không thay đổi codec durable |
| `src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java` | `Checkpoint` bọc `PlaybackCheckpoint` bằng field private | Bổ sung đường đọc diagnostic hẹp, không reflection và không mở mảng mutable |
| `src/core/java/dev/archetype/vfx/core/playback/PlaybackCheckpoint.java` | Có typed state/counters/queues cùng mesh và GPU-particle snapshots; nhiều field chỉ package-visible | Writer nằm cùng package để đọc typed state; kiểm coverage field theo restore/continuation |
| `CoreMeshPlayback.State`, `CoreGpuParticlePlayback.State` | Có logical counts, identity, timeline và snapshot arrays | Đọc đủ state có ý nghĩa tiếp diễn; không lấy render vertices làm đại diện solver |
| `tools/determinism_bundle.py` | Bundle pin Core/runner/Gson bằng hash; stream hiện `streamSchema: 3`, `checkpointSchema: 10` | Đồng bộ schema mới và kiểm bundle thực chạy, không chỉ mock launcher |

`CoreCheckpointCodec` là nguồn tham khảo field/restore, không phải danh sách đủ
để tự động copy. Phải lần theo nơi state được đọc khi advance/restore. Ví dụ:
vận tốc/rest state/tear flags có thể khác trong khi vị trí hiện tại vẫn giống.

## 3. Contract đích

1. Capture từ object checkpoint đã copy tại mốc xác định. Không advance, restore,
   thay RNG, đổi queue, sửa source buffers hoặc đổi định nghĩa để phục vụ capture.
2. Float dùng `Float.floatToRawIntBits`, double dùng
   `Double.doubleToRawLongBits`; hex cố định 8/16 ký tự. Không ép float qua double,
   không stringify decimal rồi parse lại, không đổi signed zero hoặc làm tròn.
3. Integer/long/bool giữ đúng kiểu; long không đi qua double. Chuỗi/path được
   escape nhất quán, không tạo record mới khi chứa khoảng trắng/newline.
4. Stream có schema, field path, kiểu, logical count, definition fingerprint và
   execution revision. Thứ tự section/field/component/index ổn định; map sort
   theo key. Các ID/seed/topology thuộc state, không dùng object identity/hashCode.
5. Phân biệt ba nhóm: (a) cần continuation, (b) derived có thể dựng lại,
   (c) scratch/allocated tail. Chỉ bỏ nhóm b/c khi chứng minh nơi đọc và cách dựng
   lại. **Inactive không đồng nghĩa vô nghĩa**: cursor, generation, free-slot
   history, event flags và configured capacity vẫn phải giữ nếu chi phối tương lai.
6. Không phát schema mới dưới nhãn cũ. Reference cũ (schema 2 tại thời điểm lập kế
   hoạch; hiện hành là `streamSchema: 3`) không được lặng lẽ đổi
   hoặc regenerate để làm hết mismatch; lỗi phải nói rõ schema không khớp.
7. `verify` tiếp tục tính candidate mới ở output riêng. Reference không đổi khi
   pass, mismatch hoặc I/O lỗi; giữ bảo vệ đường dẫn lồng nhau và hard-link.
8. Phạm vi on-demand diagnostic được phép allocate. Không gắn writer vào
   steady-state tick/render và không claim writer zero-allocation.

## 4. Thiết kế ưu tiên và edit scope

Tận dụng snapshot hiện có; không thêm một engine/checkpoint song song.

- Đề xuất **API mới**, chưa tồn tại: `Checkpoint.writeRawState(Appendable out)`
  trên façade `CoreEffectInstance.Checkpoint`, forward tới gateway tương ứng
  trên `PlaybackCheckpoint`. Writer package-private trong `playback` đọc state
  có kiểu. Tên có thể điều chỉnh theo convention, nhưng ownership phải như trên.
- Caller cung cấp buffer; API không trả reference tới array hay snapshot nội bộ.
  `Appendable`/I/O failure được truyền ra, không sửa state. Runner chỉ publish
  stream + digest hoàn chỉnh sau capture thành công bằng cơ chế ghi thay file.
- Dùng typed traversal tường minh. Không `setAccessible`, `Unsafe`, quét mọi
  field bằng reflection, Java object serialization hoặc flatten JSON numeric.
- Schema raw capture độc lập với durable checkpoint: dự kiến stream schema 3.
  Không tăng checkpoint schema 10 hoặc execution revision 1 chỉ vì đổi công cụ
  quan sát; không đổi luật vật lý, Math/StrictMath, tolerance hay protocol.

| Owner | File có thể sửa |
|---|---|
| Core capture | `src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java` (gateway hẹp), `playback/PlaybackCheckpoint.java`, writer mới trong `playback` |
| Core tests | `tests/core/java/dev/archetype/vfx/core/playback/*RawState*Test.java`, `DeterminismBundleTest.java` và fixture nhỏ liên quan |
| Runner | `tests/core/java/dev/archetype/vfx/core/DeterminismBundleMain.java` |
| Bundle | `tools/determinism_bundle.py`, `tools/tests/test_determinism_bundle.py` |
| Tài liệu | Cập nhật chính kế hoạch này và C1c của `ARCHITECTURE_DEBT_CLOSURE_PLAN.md` |

Chỉ sửa module build nếu thật sự thiếu đường compile/package; không thêm task
Gradle hoặc dependency để tiện gọi một writer. Nếu runner sinh thêm nested/helper
class, bundle phải mang đủ class cần chạy; helper production nằm trong Core jar
đã được bundle mang theo. Kiểm bằng chạy ZIP thực, không bằng suy từ file list.

## 5. Thứ tự thực thi cho DeepSeek

### R0 — Inventory state trước khi viết serializer

Đọc AGENTS.md và skills `runrender-quality`, `test-driven-development`,
`java-unit-testing`, `verification-before-completion`. Workspace đang có patch
chưa commit của đợt trước; giữ nguyên và xem diff trước khi sửa.

Lập bảng trong phần triển khai của chính tài liệu này:
`field/array -> writer source -> continuation reader -> logical domain -> include/omit -> oracle`.
Không tạo thêm status/history documents.

Tối thiểu đối chiếu các nhóm:

| Nhóm | Những loại state phải kiểm |
|---|---|
| Lifecycle/input | effect/phase time, status, visits, transition counters, parameter version/values, anchors, queued signals và paths đã rebind |
| Ordinary particle | identity, slot/generation/pool cursors, emission/RNG, analytic/RK4 initial/current state, forces, event flags/queues, trail heads/counts/times |
| Cloth/rod | logical vertex/node/edge/face counts, positions/velocities, rest/plastic/tear/topology state, pin/material/config identity, solver state có đọc lại ở bước sau |
| Fluid | state mà checkpoint/restore thực sự dùng: particle state, solver/history/emission, boundary inputs hoặc frozen external facts cần thiết |
| GPU-particle playback | CPU-owned snapshot của pool, alive/identity/spawn sequence, origins, time/phase, pending emission và các trường continuation; không phải GPU buffer readback |

Không thêm coupled-pair snapshot API: production playback hiện không tạo pair.
External surface/collider/provider không nằm trong checkpoint phải có frozen
input/fingerprint hoặc diagnostic unsupported rõ. Không chỉ ghi ID tùy ý rồi
gọi đó là full capture. Một field chưa phân loại phải được ghi thành giới hạn
cụ thể, không mặc định bỏ vì không hiện trên ảnh.

### R1 — Regression cho typed raw writer

Viết test đỏ trước. Dùng snapshot có kiểu/fixture Core thật; test cùng package
để tiếp cận checkpoint internals khi cần, không reflection vào private façade.

- `+0.0` và `-0.0` khác nhau ở float lẫn double; hai số hữu hạn kề nhau khác
  một bit cũng khác. Kiểm raw encoder với payload NaN nếu nó hỗ trợ diagnostic
  invalid state; không làm loader chấp nhận NaN để dựng fixture.
- Long lớn hơn `2^53` và các giá trị biên encoder không mất precision.
- Sửa velocity, RNG/counter, rest state hoặc tear/topology nhưng giữ vị trí
  hiện tại: stream vẫn phải khác ở đúng field.
- Hạt thứ 17 và vertex/node thứ 25, cả X/Z và topology, không bị cắt.
- Bỏ hẳn một field hoặc đổi logical count phải bị phát hiện, không chỉ đổi value.
- Đổi allocated tail đã được chứng minh unused không làm canonical state đổi;
  đổi cursor/configured limit có ý nghĩa continuation vẫn bị phát hiện.
- Hai lần capture cùng checkpoint có bytes giống nhau; map khác insertion order
  cùng nội dung có output giống nhau. Chuỗi Unicode/newline không phá record.
- Capture không sửa live state: có/không capture ở k rồi advance N bước phải cho
  cùng kết quả tại k+N. Restore checkpoint ở k rồi chạy N cũng so baseline k+N.

Không cần thêm test riêng cho mọi phép gán scalar giống nhau; chọn các family
và field phân nhánh để chứng minh traversal đủ. Không dùng hai JSON đã normalize
làm expected cho chính raw writer.

### R2 — Writer và inventory đầy đủ

Implement writer nhỏ nhất đáp ứng bảng R0. Truy cập trực tiếp typed checkpoint;
ghi counts/shape/identity trước array entries. Chỉ loại scratch/tail theo bảng,
không loại cả mảng vì name có chữ cache. Giữ mọi configured bound cần continuation.

Nếu state ảnh hưởng continuation không có trong checkpoint hiện có: tái hiện
save -> mutate/advance -> restore -> continue trước. Không tự mở schema migration
hoặc thêm state mới vào solver. Ghi rõ đây là checkpoint defect riêng nếu sửa nó
vượt diagnostic capture; không công bố capture đủ trong khi bỏ trường đó.

### R3 — Nối runner, comparator và dataset Windows

- Giữ nguyên case/input của runner; thay `appendCheckpoint` qua raw gateway.
  Giữ frame output nếu hữu ích cho observable regression, ghi section khác với
  authoritative continuation để người đọc không nhầm hai vai trò.
- Comparator báo case/tick/component/field/type và expected/actual raw bits.
  Dòng thiếu/extra, section/count lệch và schema sai đều fail rõ.
- Unit tests phải thay dữ liệu nguồn mà writer đọc, không chỉ sửa một chuỗi
  expected tự viết. Giữ các test read-only reference/hard-link và corruption.
- Dùng CPU profile, input/collision facts cố định. Không đổi backend hoặc bỏ
  workload để hash khớp. Không yêu cầu chạy Linux/ARM hay một máy Windows khác.

### R4 — Bundle và smoke thực

- Đồng bộ `streamSchema`/header/manifest, reject phiên bản không khớp. Giữ hash
  cho Core jar, runner, Gson và expected SHA của ZIP; không rebuild bundle giữa
  reference và candidate.
- Chạy ZIP thật với JDK 21 trên Windows, dump reference rồi verify ra candidate
  mới trong process riêng. Ghi JDK vendor/build, CPU backend và bundle identity
  ngoài canonical physics digest; không đưa thời gian chạy/path máy vào digest.
- So hash reference trước/sau cả pass và fail. Sửa một byte bundle/reference,
  dùng output trùng/lồng/hard-link, hoặc thiếu artifact phải fail trước làm hỏng
  reference. Sửa candidate cũ không phải negative oracle vì verify tạo lại nó.
- Nếu lệch, giữ first difference và sửa đúng owner; không tự đổi golden, bỏ
  field, thêm epsilon hay normalize signed zero để làm xanh.

## 6. Kiểm chứng và điểm dừng

Từ root, dùng JDK/temp/cache như `dev.ps1`. Tên test mới dưới đây là **đề xuất**;
thay bằng tên thực đã tạo, không báo một command dự kiến như đã chạy.

```powershell
.\gradlew.bat :core:test --tests '*RawState*Test' --tests 'dev.archetype.vfx.core.DeterminismBundleTest' --offline --no-daemon --console=plain --max-workers=1
python -m unittest discover -s tools/tests -p 'test_determinism_bundle.py'
python -O -m unittest discover -s tools/tests -p 'test_determinism_bundle.py'
powershell.exe -File dev.ps1 test
python tools/determinism_bundle.py pack --help
python tools/determinism_bundle.py run --help
```

Sau focused xanh, chạy project gate một lần sau edit cuối; đọc actual task/XML,
skip/failure và Core boundary. Không chạy đồng thời Gradle nặng và smoke đo state.
Smoke ZIP dùng CLI thật với các artifact vừa build; giữ output trong build/.tmp,
không đưa file execution tạm vào maintained docs. Không cần client/GL/JFR/timing.

Đạt khi: bảng R0 không còn field chưa phân loại trong subset đã nhận; raw bits
đúng; semantic state/tail phân biệt có test; capture không ảnh hưởng continuation;
comparator/reference/bundle guards hoạt động; focused + project gate + smoke
Windows xanh. Field/route chưa hỗ trợ phải liệt kê cụ thể, không ghi full engine
capture khi mới hỗ trợ vài case. Không kết luận portability ngoài Windows.

Bàn giao: file đổi, bảng field coverage, API/schema mới, red/green hoặc mutation
đúng lỗi, command/exit/XML thực, ZIP smoke + reference nguyên vẹn và giới hạn.
Không commit, không mở các gói nợ khác nếu người dùng chưa giao tiếp.

## 7. Triển khai

> **Ghi chú lịch sử (2026-11-09).** Các con số test trong §§7.5–7.10 là kết quả
> của **lượt chạy tại thời điểm viết** (Core 1664→1677, Runtime 1022), không phải
> trạng thái hiện hành. XML mới nhất trong `build/test-results` (2026-11-08) là
> Core 1691 test/243 suite và Runtime 1398 test/198 suite, trong đó Runtime có
> **1 fail** (`TexturedCubePipelineTest.warmedCubeSubmissionAllocatesNoHeapForFillAndWire`,
> 680 B) và **1 skip** — nên "0 skip · 0 fail" dưới đây **không còn đúng**. Muốn
> trạng thái hiện tại, chạy `dev.ps1 test` và đọc XML, đừng trích các số này.

### 7.1 R0 — inventory state

Nguồn đọc: `PlaybackCheckpoint` (field package-visible), `CoreMeshPlayback.State`,
`CoreGpuParticlePlayback.State`/`ComponentSnapshot`, `V2ClothInstance.Snapshot`,
`V2RodInstance.Snapshot`. Bảng dưới là **tập con dự kiến ghi**; cột include/omit
chỉ chốt sau khi lần theo nơi đọc lúc advance/restore.

Ký hiệu domain: L=lifecycle, P=ordinary particle, M=cloth/rod mesh, G=GPU playback,
F=fluid (nằm trong particle state của Core), X=external input.

| Field/array | Writer source | Continuation reader | Domain | Include | Oracle |
|---|---|---|---|---|---|
| `effectTime`, `phaseTime` | `PlaybackCheckpoint.effectTime/phaseTime` | `CoreEffectInstance.advance` | L | có | raw bits `Double.doubleToRawLongBits` |
| `status`, `phaseId` | `.status`, `.phaseId` | `phaseState` restore | L | có | enum name + string escape |
| `phaseVisit`, `transitionCount` | long fields | `advance`/transition | L | có | raw long |
| `parameterVersion` | long | `updateParameters` | L | có | raw long |
| `activeParameters` | `Map<String,Double>` | resolver | L | có | key sort + raw bits |
| `instancePaths`, `componentTargetPaths` | `Map<String,Path>` | path evaluate | L | có | path id + kind + shape digest |
| `anchor`, `anchorNormal`, `anchorDirection` | `Vec3` | transform | L | có | 3 raw bits |
| `lastSignal` | `SignalPayload` | signal queue | L | có | field-wise |
| `queuedSignals` | `List<QueuedSignal>` | pending signal head | L | có | order + raw bits |
| `transitionsTaken` | `List<String>` | replay guard | L | có | order + escape |
| `parameterValues` | `double[]` | resolver | L | có | full array, no truncation |
| `emissionOffsets`, `particleProcessedTotals` | `double[]` | emission rate | P | có | full array |
| `particlePoolCursors` | `int[]` | slot reuse | P | có | **inactive slot vẫn ghi** |
| `particleSpawnIndices`, `particlePhaseVisits` | `long[]` | identity | P | có | full array |
| `particleRandomSeed`, `particleDroppedCount` | long | RNG | P | có | raw long > 2^53 |
| `particleEventQueue` | `ParticleEventQueue` | pending events | P | có | count + entries |
| `particleBirthTimes`..`particleSplineRadii` (nhóm ~40 mảng) | `double[]` | RK4/analytic | P | có | full array |
| `particleDeathReported`, `particleSpeedBelowReported` | `boolean[]` | event flags | P | có | bit per slot |
| `particleTrail*` (heads/counts/next/times/xyz) | int[], long[], double[] | trail emit | P | có | full array |
| `particleFlipbookOffsets` | `int[]` | material animation | P | có | full array |
| `meshState.count`, `meshComponentIds` | `CoreMeshPlayback.State` | mesh step | M | có | count+ids |
| `meshState.simTimes`, `phaseVisits`, `active` | `State` arrays | mesh step | M | có | full array |
| `clothSnapshots[i]` | `V2ClothInstance.Snapshot` | cloth restore | M | có | toàn bộ field public |
| `rodSnapshots[i]` | `V2RodInstance.Snapshot` | rod restore | M | có | toàn bộ field + materialState + seed |
| `gpuParticleState.componentIds`, `componentCount` | `State` | gpu playback | G | có | count+ids |
| `ComponentSnapshot` scalar (aliveCount, spawnSequence, origin, simTime, phaseVisit, active, burstEmitted, unprocessedEmission) | `ComponentSnapshot` | gpu playback | G | có | field-wise |
| `ComponentSnapshot` arrays (pos/prevPos/vel/age/lifetime/size/color/flipbook/seed) | `ComponentSnapshot` | gpu playback | G | có | float raw bits |
| `surfaceProviders` | `Map<String,TriangleSurfaceSampler>` | sampling | X | **omit có điều kiện** | chỉ ghi key + không ghi sampler |
| `definition` (sourceJson) | `definition.toVdfJson()` | reload/admit | L | **omit khỏi canonical** | fingerprint riêng ngoài digest |

Ghi chú phân loại:

- `surfaceProviders` là external provider, không phải state nội tại. Ghi **key** và
  đánh dấu `external-provider` là giới hạn cụ thể; không ghi sampler object.
- Backing-array tail: các mảng particle có length = capacity, chỉ `count` slot là
  logical. Vẫn ghi **toàn mảng** trước, rồi chứng minh bằng test rằng tail đổi
  không ảnh hưởng canonical (R1). Không omit mảng theo tên.

### 7.2 API và schema

- `CoreEffectInstance.Checkpoint.writeRawState(Appendable)` → forward tới
  `PlaybackCheckpoint.writeRawState(Appendable)` → writer package-private
  `playback/RawStateWriter`.
- Stream schema **3**, header riêng:
  `determinism-stream schema=3 capture=raw-typed ...`
- Encoder: `Float.floatToRawIntBits` (8 hex), `Double.doubleToRawLongBits` (16 hex),
  long/int/bool giữ nguyên kiểu, string escape nhất quán.

### 7.3 File thay đổi

| File | Loại |
|---|---|
| `src/core/.../CoreEffectInstance.java` | sửa: thêm gateway `writeRawState` |
| `src/core/.../playback/PlaybackCheckpoint.java` | sửa: thêm gateway |
| `src/core/.../playback/RawStateWriter.java` | **mới** |
| `tests/core/.../playback/RawStateWriterTest.java` | **mới** |
| `tests/core/.../DeterminismBundleMain.java` | sửa: dùng raw gateway |
| `tests/core/.../DeterminismBundleTest.java` | sửa: assert schema 3 |
| `tools/determinism_bundle.py` | sửa: schema 3 |
| `tools/tests/test_determinism_bundle.py` | sửa: schema 3 |

### 7.4 Giới hạn đã biết

- Chỉ Windows + JDK 21. Không kết luận portability.
- `surfaceProviders` ghi key, không ghi nội dung sampler — external input.
- Không chứng minh full raw-bit authoritative continuation cho field chưa có
  trong checkpoint; nếu phát hiện field thiếu, ghi là checkpoint defect riêng.

### 7.5 Kết quả thực thi

Đã làm R0–R4. Số liệu đọc từ XML, không suy từ log.

| Bước | Kết quả |
|---|---|
| R1 focused | `RawStateWriterTest` **12 test · 0 skip · 0 fail** |
| R1 focused | `DeterminismBundleTest` **4 test · 0 skip · 0 fail** |
| R2 mutation | bỏ `particleRandomSeed` → đỏ; bỏ `particleVx0` → đỏ |
| Gate | `dev.ps1 test` exit **0** |
| Gate XML | Core **1664** · Runtime **1022** · 0 skip · 0 fail |
| R4 bundle | `pack` SHA-256 `7143e6f9…38011` |
| R4 dump | digest `4ea1a1b6…a47b4`; header `schema=3 capture=raw-typed` |
| R4 verify | **VERIFY OK** · exit 0 · reference không đổi |
| R4 âm 1 | sửa reference 1 byte → `VERIFY FAIL reference digest invalid` exit 1 |
| R4 âm 2 | candidate trùng reference → `IllegalArgumentException` exit 1 |
| R4 âm 3 | sửa bundle 1 byte → `ValueError: bundle hash mismatch` exit 1 |
| Python | `test_determinism_bundle` **5 test** OK cả `-O` |

Ghi chú phát sinh trong lúc làm:

1. **`Path` không có `toString()` override.** Bản writer đầu tiên ghi
   `String.valueOf(path)` nên stream chứa `Model$Path@4f9a6c2d` — identity hash
   đổi theo lần chạy, làm test "hai capture giống nhau" đỏ. Đã thay bằng
   `pathMap` chỉ ghi `id`/`kind`/`space`.
2. **`core:jar` không tự build lại sau khi sửa `CoreEffectInstance`.** Smoke ZIP
   đầu tiên fail `NoSuchMethodError: writeRawState` dù `javap` trên jar thấy
   method — vì jar được đóng gói từ bản cũ. Phải `:core:jar --rerun-tasks`.
   Đây là lý do plan yêu cầu "kiểm bằng chạy ZIP thực, không bằng suy từ file list".
3. **Test cũ tìm field theo JSON path schema 2** (`checkpoint.state.particleRandomSeed=0`).
   Cập nhật sang raw path (` particleRandomSeed type=long value=`).

Giới hạn còn lại:

- Chỉ Windows + JDK 21; không kết luận portability.
- `surfaceProviders` ghi key, không ghi sampler — external input, đã ghi là
  `type=external` trong stream.
- `particleEventQueue` mới ghi count; entry chưa serialize vì
  `ParticleEventQueue` chưa có accessor đọc entry. Đây là **field chưa phân
  loại xong** — cần bổ sung accessor diagnostic trước khi tuyên bố full capture.

### 7.6 Bổ sung sau review (vòng 2)

Review chỉ ra bốn thiếu sót. Đã xác minh từng điểm bằng source và sửa:

| Thiếu sót | Xác minh | Sửa |
|---|---|---|
| Queue chỉ ghi `count` | `ParticleEventQueue` dòng 7-16: mọi mảng, `head`, `count`, `droppedCount` đều **package-visible**; writer cùng package | Ghi `head`, `count`, `droppedCount`, `capacity`, từng entry theo `slot`, và `deadSlots` |
| GPU thiếu `spawnIndices`/`phaseVisits`/`rotation` | `ComponentSnapshot` dòng 719-721 có ba field này | Đã ghi cả ba |
| Cloth thiếu `localX/Y/Z`, `u/v` | `V2ClothInstance.restoreSnapshot` dòng 385+ truyền `s.localX..s.v` vào `mesh.restoreSnapshot` | Đã ghi |
| Rod thiếu `localX/Y/Z`, `junctionStiffness`, `materialState` | `V2RodInstance.restoreSnapshot` dòng 429+ truyền `s.localX..` và đọc `s.junctionStiffness`, `s.materialState` | `localX/Y/Z` + `junctionStiffness` đã ghi; `materialState` ghi thành `type=unsupported` (xem dưới) |
| `pathMap` mất hình dạng | `Path` có `start`/`end`/`segments` | Ghi `start`, `end`, `segmentCount`, từng segment control point dạng raw bits |
| Surface provider chỉ ghi key | `TriangleSurfaceSampler` có `triangleCount()`, `weightedArea()` | Ghi cả hai làm content fingerprint + `type=external` |

**`materialState` là unsupported có chủ ý.** `BranchingRodMaterialFrames.State` nằm ở
`dev.archetype.vfx.core.v2.physics`, giữ các mảng `private` và **không có accessor**.
Writer ở package `playback` không đọc được. Plan §4 giới hạn owner trong `playback`,
nên mở accessor sẽ vượt scope. Stream ghi `type=unsupported` kèm lý do thay vì bỏ im
lặng — đây là giới hạn cụ thể, không phải full capture.

**Regression mới (17 test, tăng từ 12):**

- `theSeventeenthParticleRowIsWrittenNotJustTheCapacity` — đếm số group trong dòng
  `particleVx0`, phải bằng `frame.count` và > 16. Test cũ chỉ kiểm `capacity` xuất hiện,
  không chứng minh row 17 được ghi.
- `pendingParticleEventsAreCapturedBeyondTheirCount` — bật `newParticleEventBuffer()`,
  kiểm `head`/`droppedCount`/`deadSlots` và từng entry `.type`.
- `clothSnapshotFieldsAreCapturedIncludingLocalFramesAndUv` — fixture CLOTH thật, kiểm
  24 tên field.
- `clothRowsBeyondTheTwentyFourthVertexAreCaptured` — đếm entry trong dòng
  `cloth.localX`, phải > 24.
- `restoredRunMatchesUninterruptedRunAtEveryLaterHorizon` — restore rồi chạy tới
  horizon 1/5/20/60, so ở **mỗi** mốc. Test cũ chỉ so ngay sau restore.

**Mutation đã chạy:**

| Mutation | Kết quả |
|---|---|
| Bỏ `particleEventQueue[].type` (giữ count) | đỏ `pendingParticleEventsAreCapturedBeyondTheirCount` |
| Bỏ `cloth.localX` | đỏ 2 test cloth |
| Bỏ `particleRandomSeed` | đỏ `everyValueCarriesItsFieldPathAndType` |
| Bỏ `particleVx0` | đỏ `everyInventoriedFieldFamilyAppearsInTheStream` |

**Phát hiện trong lúc làm:** fixture particle ban đầu không có mesh nào, nên toàn bộ
nhánh cloth/rod trong writer **không được test chạm tới** — mutation bỏ `rod.localX`
vẫn xanh. Phải thêm fixture CLOTH riêng mới bịt được.

**Kết quả gate sau sửa:** Core **1669** · Runtime **1022** · 0 skip · 0 fail ·
`dev.ps1 test` exit 0.

**Smoke ZIP lại:** bundle SHA-256 `5f7646a2…97af9`, dump digest `872e1015…5f6f9`,
**VERIFY OK**, reference nguyên vẹn. Stream thật chứa `cloth.localX`,
`spawnIndices`, `surfaceProviders`.

**Giới hạn còn lại:** runner chưa bật `newParticleEventBuffer()`, nên dataset hiện tại
không có queue để chứng minh end-to-end; phần queue được phủ bằng unit test với
fixture bật capture. Muốn đóng hoàn toàn cần thêm một case runner có event trigger.

### 7.7 Vòng 3 — đóng bốn điểm review

| Điểm | Xác minh | Sửa |
|---|---|---|
| Surface chỉ count+area | Dịch nguyên mesh giữ cả hai số nhưng đổi vị trí spawn | `TriangleSurfaceSampler.contentDigest()` — SHA-256 trên raw bits của vertices, indices, density, scale |
| Path thiếu shape | `Path` có center/radii/turns/height/angle/axis/arcLength + retarget | Thêm `centerForDiagnostics()`…`axisForDiagnostics()`; writer ghi đủ shape + retarget + fixedRetargetFrame |
| `unsupported` vẫn VERIFY OK | `verify()` chỉ so stream | `unsupportedCaptureMarker()` từ chối cả reference lẫn candidate; test âm trả `VERIFY FAIL capture incomplete: …` exit 1 |
| Fixture thiếu ROD/GPU, queue không có `pending>0` | Fixture CLOTH không chạm nhánh rod | Thêm `ROD_DOC` (nodes 24), `SURFACE_DOC`, bind provider; queue test assert `pending > 0` ngầm qua `pendingParticleEvents=14` |

**Gateway mới (theo chỉ đạo):** `BranchingRodMaterialFrames.State.writeDiagnostics(DiagnosticSink)`
— mảng vẫn `private`, caller chỉ nhận giá trị qua sink, không tham chiếu mutable.

**Bug trong chính bản sửa của tôi:** `contentDigest()` cấp phát `vertexBytes` nhưng
**không đổ dữ liệu** vào (mất vòng lặp khi sửa trước). Test `surfaceProviderIsIdentifiedByContentNotByArea`
đỏ vì hai mesh dịch khác nhau cho cùng digest. Đây là lỗi thật, đã sửa và mutation xác nhận.

**Runner:** thêm `caseParticleEventQueue()` gọi `newParticleEventBuffer()`; stream thật chứa
`pendingParticleEvents=14`, `particleEventQueue.head`, `particleEventQueue[0].type`, `deadSlots`.

**Mutation vòng 3 (đều đỏ):**

| Mutation | Test bắt |
|---|---|
| `contentDigest` trả hằng số | `surfaceProviderIsIdentifiedByContentNotByArea` |
| `startRadius=0` | `everyHelixShapeFieldIsCapturedFromTheAuthoredValue` |
| Bỏ `materialFrames(...)` | `rodMaterialStateIsCapturedSoEqualPositionsDoNotCompareEqual` |
| Bỏ `rod.localX` | `rodSnapshotFieldsAreCapturedIncludingLocalFramesAndMaterialState` |

**Kết quả:** `RawStateWriterTest` **22 test**, `DeterminismBundleTest` **4**; Core **1674** ·
Runtime **1022** · 0 skip · 0 fail; `dev.ps1 test` exit 0.

**Smoke ZIP:** bundle dump digest `280107b0…3e2a`; `VERIFY OK`; reference nguyên vẹn;
test âm `type=unsupported` → `VERIFY FAIL capture incomplete` exit 1.

**Giới hạn còn lại:** chưa có fixture GPU particle trong suite writer (cần VDF GPU_PARTICLE
với snapshot CPU-owned); `materialState` đã capture nhưng chưa có case runner chứa rod có
material để chứng minh end-to-end ở mức ZIP.

### 7.8 Vòng 4 — đóng bốn điểm review (có repro JVM)

| Điểm | Xác minh | Sửa |
|---|---|---|
| Gateway lộ mảng mutable | `writeDiagnostics()` truyền `orientation`, `enabled`… trực tiếp; sink sửa được checkpoint | `DiagnosticSink` **không còn method nhận mảng**: `startDoubles(name,count)` / `doubleValue(name,index,value)` / `endDoubles(name)`, tương tự cho boolean. Mỗi phần tử đi qua scalar. |
| Surface digest thiếu CDF | Cùng mesh, hai region → `sameDigest=true, sameArea=true, sameSample=false` | Digest thêm **CDF** và **totalArea**; CDF được dựng theo region nên phân biệt được lựa chọn region. |
| Test material không kiểm material thật | `ROD_DOC` cho `materialState type=absent` | **Phát hiện gốc:** `V2RodInstance` gọi `addJunction(segA,segB)` **không tensor**; `BranchingCosseratRod.addJunction` chỉ gọi `materialFrames.addJunction` khi `stiffness != null`. Nên **không có VDF nào tạo được materialState**. Test mới dựng `BranchingCosseratRod` trực tiếp với `StiffnessTensor`, assert `.materialState.orientation`/`.bootstrapped` xuất hiện và hai tensor khác nhau cho capture khác nhau. |
| Path thiếu `rmf`/`closed`/programs | Chưa ghi ba field này | Thêm `rotationMinimizingFramesForDiagnostics()`, `closedForDiagnostics()`, `controlPointProgramsForDiagnostics()`; writer ghi cờ + **opcode/operand/constant của từng `ScalarProgram`**. |

**Fixture GPU (yêu cầu vòng trước):** thêm `GPU_DOC` và test assert `gpu[0].spawnIndices`,
`gpu[0].phaseVisits`, `gpu[0].rotation` cùng các field scalar. Fixture dùng `GPU_PARTICLE`
**không** kèm `particle_simulation` — Core từ chối kết hợp cả hai.

**Mutation vòng 4 (đều đỏ):**

| Mutation | Test bắt |
|---|---|
| Bỏ CDF khỏi digest | `surfaceDigestDistinguishesTwoRegionSelections` |
| Thêm lại method nhận mảng vào `DiagnosticSink` | `diagnosticSinkCannotMutateCheckpointState` (reflection qua mọi method) |
| Bỏ ghi `rotationMinimizingFrames` | `everyHelixShapeFieldIsCapturedFromTheAuthoredValue` |
| Bỏ `materialFrames(...)` | `rodMaterialStateIsCapturedAndDistinguishesDifferentFrames` |

**Kết quả:** `RawStateWriterTest` **25 test** (12 → 25 qua bốn vòng); Core **1677** ·
Runtime **1022** · 0 skip · 0 fail; `dev.ps1 test` exit 0.

**Smoke ZIP:** bundle `e0afc932…68216`; dump digest `280107b0…3e2a`; **VERIFY OK**;
reference nguyên vẹn; stream chứa `pendingParticleEvents=14`, `particleEventQueue.head`.

**Giới hạn còn lại:**

- `contentDigest`, `rotationMinimizingFrames`, `closed`, `controlPointProgramCount` **không
  xuất hiện trong ZIP runner** vì dataset của runner không có surface provider hay path
  phức tạp. Chúng được phủ bằng unit test, không phải bằng smoke ZIP.
- Chưa có case runner chứa rod có `StiffnessTensor` để chứng minh materialState ở mức ZIP;
  đường tạo state đó hiện chỉ có qua API trực tiếp, không qua VDF.

### 7.9 Đính chính bằng chứng mutation material (vòng 5)

Bằng chứng mutation ở §7.8 dòng "Bỏ `materialFrames(...)` → test bắt" là **sai**. Test
material khi đó tự dựng chuỗi bằng sink riêng, không đi qua `RawStateWriter`, nên xóa
nhánh material trong writer **không** làm test đỏ. Đã kiểm lại bằng cách chạy đúng
mutation đó và thấy suite xanh.

Test đã viết lại để đi qua đúng writer:

- Dựng `BranchingCosseratRod` với `StiffnessTensor` (đường API, giữ nguyên giới hạn
  RodSpec — không thêm mapping VDF).
- Bọc trong `V2RodInstance.Snapshot` rồi `CoreMeshPlayback.State`, đưa vào
  `PlaybackCheckpoint` (constructor diagnostic mới, ghi rõ không phải checkpoint
  continuation hợp lệ), rồi gọi `RawStateWriter.write`.
- Assert **giá trị** chứ không chỉ tên field: phần tử `orientation[0]` phải là 16 hex
  khác `doubleHex(0.0)`.

**Mutation chạy lại trên đúng đường này:**

| Mutation | Kết quả |
|---|---|
| Bỏ `materialFrames(prefix, snapshot.materialState)` | **đỏ** `rodMaterialStateIsCapturedAndDistinguishesDifferentFrames` |
| `doubleValue` trả `doubleHex(0.0)` thay vì giá trị thật | **đỏ** cùng test (nhờ assert giá trị) |

**Kết quả:** `RawStateWriterTest` **25 · 0 skip · 0 fail**; `DeterminismBundleTest` **4**;
Core **1677** · Runtime **1022** · `dev.ps1 test` exit 0.

**Giới hạn giữ nguyên:** không thêm mapping `StiffnessTensor` từ VDF; `V2RodInstance`
vẫn ghi rõ giới hạn RodSpec. `PlaybackCheckpoint(meshState)` là constructor diagnostic,
mọi section ngoài mesh đều rỗng và không được coi là checkpoint hợp lệ.

### 7.10 Chốt phạm vi bằng chứng (vòng 5, nghiệm thu)

Coordinator kiểm độc lập và xác nhận: 25 test writer + 4 test bundle, 0 lỗi, 0 skip;
bỏ lời gọi material trong bản sao writer → đúng test material đỏ; thay giá trị bằng
`0.0` → đúng test đó đỏ tại assertion `orientation`. Mutation chỉ trong `.tmp`,
không sửa production source.

Constructor `PlaybackCheckpoint(CoreMeshPlayback.State)` là package-private, hiện chỉ
test dùng; không thay đường tạo checkpoint thật. Fixture dựng qua nó **không** phải
checkpoint hợp lệ cho continuation.

**Phân chia bằng chứng (không suy rộng):**

| Lớp bằng chứng | Phủ những gì |
|---|---|
| Unit test (`RawStateWriterTest` 25) | surface digest kể cả CDF/region, mọi field path (kể cả `rmf`/`closed`/control-point program), materialState có giá trị thật, GPU state, queue payload, signed zero, long > 2^53, tail vs cursor, capture không sửa state, continuation sau restore ở nhiều horizon |
| Smoke ZIP (runner hiện có) | 9 case của dataset runner: dump → verify → reference nguyên vẹn, `pendingParticleEvents=14`, `particleEventQueue.head` |
| **Không** được claim | ZIP đã đi qua nhánh dataset không chứa: `surfaceProviders`, `rmf`/`closed`/controlPointProgram, rod materialState |

Không thêm case ZIP chỉ để lặp lại unit test. Vòng sửa này đóng với phạm vi trên.
