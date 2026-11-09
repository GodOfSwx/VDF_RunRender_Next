# Giao Anti: hoàn thiện bộ đặc tính khí động học hiện có

> **Vai trò: tài liệu thiết kế/baseline tham chiếu.** Các tiêu chí nghiệm thu
> trong bản này vẫn cần đối chiếu bằng chứng; vị trí “reference” không có nghĩa
> mọi tiêu chí đã hoàn tất. Công việc hiện hành theo
> [kế hoạch C0–C9](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md).

> **Cách dùng tài liệu:** đây là kế hoạch thiết kế theo điểm xuất phát được ghi
> bên dưới, không phải danh sách tính năng hiện còn thiếu. Source hiện đã có
> `GroundCompressionSpec` và đường authoring/presentation tương ứng. Dùng
> [AERODYNAMICS.md](../../guides/AERODYNAMICS.md) để cấu hình hiện hành; kiểm tra source và
> bằng chứng mới trước khi thực hiện lại một bước. Sự tồn tại của code không
> xác nhận toàn bộ tiêu chí hình ảnh, multiplayer hoặc allocation đã đạt.

## 1. Kết quả cần đạt và phạm vi đã chốt

Người dùng chọn: **thêm cấu hình đất đá, hướng dẫn sử dụng và kiểm chứng** để khép kín bộ khí động học hiện có, sau đó chuyển sang đặc tính chất lỏng. Đây là phạm vi thiết kế được chọn khi lập kế hoạch này. Chỉ lập kế hoạch trong lượt giao này; Anti thực hiện các bước dưới đây.

Khi hoàn tất, tác giả chỉnh JSON để bật/tắt phản ứng mặt đất, thay độ rộng, biên độ nổi/chìm, độ trong và thời gian hồi. Wake/lớp bao vẫn dùng 11 trường đã có. Asset mặc định giữ nguyên hình và nhịp chuyển động.

Phạm vi giữ nguyên: một component khí động học trong một effect, AIR_TUNNEL cho cầu bán kính cố định trên straight_projectile. Ground là VFX dựa trên mẫu địa hình client: lớp phủ mặt đất, bụi và đá vụn; không sửa block, không biến dạng terrain thật. Các preset legacy tiếp tục hoạt động theo nhánh hiện có.

Không mở thêm lift/drag/AoA, đường cong, phản ứng theo tốc độ, nhiều tunnel, shader mới, expression/live slider cho spec, hoặc đặc tính chất lỏng trong đợt này. Không gộp lại hai nhánh render khí động học và không đổi thuật toán lấy mẫu địa hình chỉ để thêm cấu hình.

Đọc AGENTS.md cùng skill local brainstorming, writing-plans, test-driven-development, runrender-quality và verification-before-completion. Handoff tuần tự Core → runtime/render → probe/tools → QA. Một người build/chạy probe tại một thời điểm; phạm vi ghi file của specialist không chồng nhau. Không yêu cầu Git/worktree cho snapshot và không tạo tài liệu lịch sử/status.

## 2. Điểm xuất phát khi lập kế hoạch

- AirTunnelSpec hiện có 11 trường; decoder hỗ trợ overrides.air_tunnel, default merge, strict keys/types/ranges, exact wake_count và bind. Giữ constructor 5 và 11 đối số.
- AirTunnelProfile và AirTunnelPlayback đã có deadline wake/sheath riêng; VdfInstance kết hợp air/ground/tail và hỗ trợ pause sau Core COMPLETED.
- GroundCompressionPlayback nhận AirTunnelPlayback, lưu mẫu terrain tại setup; width hiện là clamp(radius * 2.2, .25, 8.8), tối đa 64 stations × 5 cross samples, track tối đa 64 block.
- GroundCompressionMath giữ các envelope thuần: surface tail 2.50s, rise .10s, fade bắt đầu 2.12s; dust/debris/lift có các mốc riêng và seed ổn định.
- GroundCompressionRenderer có surface, dust và clod; recess overlay bị giới hạn .010 block, bias .018. vertexCost(playback) hiện là upper bound theo số stations, không phải số đỉnh thực tại một tuổi cụ thể. RenderQuality đang gọi overload này.
- Probe sphere đã bắt buộc ảnh/telemetry, so default byte-for-byte và numeric 1e-12. Multiplayer đã có default 99009, Stop 99010, custom 99011 và delayed delivery 99012, cùng natural-removal-before-stopAll.
- Baseline ở build/reports chỉ là bằng chứng lần chạy trước. Trước sửa vẫn phải tạo baseline mới từ code hiện tại, không coi báo cáo cũ là kiểm chứng cho patch mới.

## 3. Schema cuối: đúng một object con ground

Vị trí duy nhất:
`components[i].aerodynamics.overrides.air_tunnel.ground`

Thêm Core record gốc `GroundCompressionSpec`, cạnh AirTunnelSpec. AirTunnelSpec giữ record này bằng trường `ground`. Không thêm trường ground vào Model.AerodynamicsSpec, preset enum hay các tham số wake cũ.

| Key | Getter | Default | Giới hạn | Tác động |
|---|---|---|---|---|
| enabled | enabled() | true | boolean | Bật cả nhóm mặt đất/bụi/đá |
| width_scale | widthScale() | 1.0 | hữu hạn [0.5, 2.0] | Nhân nửa bề rộng footprint đã tính theo radius |
| surface_relief_scale | surfaceReliefScale() | 1.0 | hữu hạn [0, 2.0] | Nhân độ dịch mặt phủ: hõm giữa và gờ hai bên |
| opacity_scale | opacityScale() | 1.0 | hữu hạn [0, 2.0] | Nhân alpha cả surface, dust và debris; clamp alpha cuối [0,1] |
| recovery_seconds | recoverySeconds() | 2.50 | hữu hạn [0.10, 10.0] | Thời gian trọn phản ứng ground trên mỗi station, kéo giãn đồng bộ các chuyển động |

Các giới hạn trên là authoring bounds. Width là hệ số nửa bề rộng, không phải đường kính. Relief=0 giữ lớp phủ phẳng, không phải tắt ground. Relief lớn vẫn giữ recess cap .010 nên chủ yếu tăng gờ nổi; không hứa nền đất thật lún sâu hơn. Opacity=0 tương đương ground không có đầu ra nhìn thấy.

Chưa mở riêng dust/debris opacity, clod count/lift, mesh resolution, station stride, clearance/terrain step, track range, surface bias hoặc recess cap. Giữ các giới hạn lấy mẫu/cost hiện có.

Ví dụ thay riêng ground; 11 key air_tunnel cũ được phép cùng tồn tại và không đổi nghĩa:

```json
{
  "aerodynamics": {
    "enabled": true,
    "preset": "air_tunnel",
    "overrides": {
      "air_tunnel": {
        "ground": {
          "enabled": true,
          "width_scale": 1.4,
          "surface_relief_scale": 1.5,
          "opacity_scale": 0.8,
          "recovery_seconds": 4.0
        }
      }
    }
  }
}
```

### Defaults và tương thích

- GroundCompressionSpec.DEFAULT là nguồn mặc định ground duy nhất. AirTunnelSpec.DEFAULT dùng canonical constructor mới có đủ 11 trường cũ + ground DEFAULT.
- Giữ overload 5 và 11 đối số, delegate sang constructor mới. Không đọc AirTunnelSpec.DEFAULT trong lúc chính DEFAULT đang khởi tạo. Canonical constructor yêu cầu ground khác null; decoder và overload cũ tự cấp DEFAULT.
- Không có ground, ground={}, 11 key cũ, constructor 5/11 và explicit ground defaults đều cho đầu ra cũ. Partial override chỉ đổi key được khai.
- Decoder chỉ cho 5 key đã liệt kê; reject unknown/null/wrong type, numeric strings/bools, nonfinite và out-of-range. Chặn ground ở preset khác AIR_TUNNEL theo guard air_tunnel hiện có. Giữ semantics aerodynamics.enabled=false và các test legacy.
- Lỗi typed API và JSON có CoreException/code/path hữu ích; bind/rebind/copy giữ đầy đủ 11 trường air và 5 trường ground. Không resolve lại spec trong tick/render.

## 4. Công thức và ownership

### Hình dạng, màu và địa hình

```text
rGround = clamp(air.radius, .05, 4.0)
baseWidth = clamp(rGround * 2.2, .25, 8.8)
width = baseWidth * ground.widthScale
shape = oldSurfaceOffset(lateralFraction, rGround, normalizedAge)
        * ground.surfaceReliefScale
surfaceY = sampledY + max(-.010, shape) + .018
finalAlpha = clamp(oldLayerAlpha(normalizedAge) * ground.opacityScale, 0, 1)
```

Giữ màu/texture, seed, cross fractions, hình clod/dust, hướng bay và số mẫu cũ. Cấu hình opacity áp dụng nhất quán vào alpha layer đã tính, không thay màu hoặc random. Các phép tính mặc định phải giữ thứ tự cũ khi cần để không lệch ảnh.

Core sở hữu validation và phép chuẩn hóa/envelope/shape thuần. Runtime sở hữu mẫu địa hình, world frame, cached stations và vertex submission. Dữ liệu terrain không đưa vào Core và không được server mô phỏng.

### Một đồng hồ cho toàn bộ ground

Với a = effectTime - stationBirthTime, T = recovery_seconds:

```text
normalizedAge = a                          nếu T == 2.50
normalizedAge = a * (2.50 / T)             nếu T khác 2.50
stationEnd = stationBirthTime + T
groundEnd = max(stationEnd của station thuộc valid segment)
```

Dùng cùng normalizedAge cho surface envelope, surfaceOffset, dustOpacity, debrisOpacity, debrisLift và chuyển động suction trong renderer. Không chỉ thay TAIL_SECONDS hoặc opacity rồi bỏ quên lift/suction. Seed/station/piece/channel không đổi. Giữ overload Math cũ dùng DEFAULT và alias thời gian public nếu đang có caller.

Thêm derived time scale một lần tại setup. Kiểm deadline hữu hạn và lớn hơn birth khi ground có đầu ra hợp lệ. Không có đường bay/terrain hợp lệ thì không giữ instance sống.

- Ground có đầu ra khi spec.enabled && opacityScale > 0 và có valid segments.
- Với disabled/opacity=0, VdfInstance bỏ qua việc dựng ground playback trước khi cấp phát các cache/lấy mẫu terrain. Constructor trực tiếp phục vụ caller cũ phải không gọi sampler khi disabled/invisible; không hứa constructor có mảng khởi tạo sẵn là zero allocation.
- Tại đúng groundEnd: không emit vertex, bounds rỗng, keepsAlive false. Stop dọn ngay; pause dùng tuổi Core, kể cả khi Core đã COMPLETED.
- Natural finish của instance vẫn chờ tất cả air/ground/các tail. Không dùng airEnd thay groundEnd, không dùng groundEnd kéo dài wake.
- Tất cả layer trong suốt phải có zero geometry/cost/bounds. Nếu globalAlpha=0 cũng không emit vertex.

### Cost, bounds và quality

Giữ vertexCost(playback) là upper bound để không phá caller cũ. Thêm overload nhận effectTime hoặc gate tương đương và chuyển RenderQuality sang đường có tuổi nội suy đúng: hết ground/disabled/invisible phải reserve 0. Trong lúc có ground, upper bound được phép lớn hơn actual vertex count nhưng tuyệt đối không nhỏ hơn.

Bounds phải chứa mọi đỉnh cho width/relief lớn nhất và mọi phase của clod/dust/suction; kiểm cả endpoint của live segment chưa sinh có alpha 0. Giữ bounds của air độc lập. Không viết nhánh culling mới nếu caller RenderBounds hiện có đã đủ.

## 5. Thứ tự thực hiện và file sở hữu

### A — Baseline và test đỏ trước behavior

Chạy regression hiện có, sau đó dùng launcher hiện tại chụp vào `runtime/build/reports/air-tunnel-final/before` trước mọi thay đổi production. Giữ manifest source/classes/input SHA, seed/camera/tuổi/quality và tám PNG default. Không sửa/rebuild baseline bằng code mới cho xanh.

Viết test JSON ground qua VdfLoader hiện có; quan sát fail vì key ground chưa được hỗ trợ. Thiếu constructor/getter gây compiler error không phải bằng chứng behavior đỏ. Viết regression tương ứng trước khi đổi lifecycle/cost. Không xóa các test hay expected cũ.

### B — Core specialist

- Mới: src/core/java/dev/archetype/vfx/core/GroundCompressionSpec.java.
- Sửa: AirTunnelSpec.java; definition/VdfComponentDecoder.java; wake/GroundCompressionMath.java.
- Rà Model/LegacyAerodynamicsAdapter/bind/copy: chỉ sửa khi cần bảo toàn record; không refactor package/activation.
- Test: GroundCompressionSpecTest mới; AirTunnelSpecTest; ComponentAerodynamicsBindingTest; wake/GroundCompressionMathTest. Giữ AirTunnelProfileTest và legacy tests.

### C — Runtime/render specialist

- runtime/.../runtime/GroundCompressionPlayback.java: spec immutable, cached width/timeScale, deadline và disabled sampling.
- VdfInstance.java: resolve ground một lần, skip construction khi invisible; giữ các constructor/API cũ.
- render/GroundCompressionRenderer.java: normalizedAge xuyên suốt, relief/alpha, bounds và cost gates.
- render/RenderQuality.java: cost có tuổi; chỉ sửa RenderBounds/BasicRenderBackend nếu consumer thực sự cần.
- Test GroundCompressionPlaybackTest, GroundCompressionRendererTest, SphereAerodynamicsAssetTest và SphereAerodynamicPresentationTest. Dùng sampler injectable sẵn có; nếu owner cần test seam thì thêm package-private seam nhỏ, không thêm public API chỉ để test.

### D — Probe/tools specialist

Mở rộng SphereAerodynamicsRenderProbe và tools/run-sphere-aerodynamics-probe.py, giữ toàn bộ guard baseline/path/type và các test Python hiện có của probe (đếm lại 2026-11-09: 34 `def test_` trong `tools/tests/test_sphere_aerodynamics_probe.py`, không phải 18 như bản gốc ghi). Giữ numeric-baseline.json và wake-config-telemetry.json như contract cũ; xuất ground-config-telemetry.json riêng.

Ground telemetry bắt buộc: resolved 5 trường, width, timeScale, số lần sampler được gọi tại setup/sau setup, valid segments, ground/air deadlines, vertices/cost/bounds ở từng tuổi; metadata ảnh và pixel count thực. Cấu hình hoặc ảnh thiếu/sai phải làm launcher exit nonzero; thêm Python negative tests trước sửa verifier.

Tạo biến thể in-memory từ cùng sphere, không thêm menu hay production asset chỉ để chụp ảnh:
- NoGround: enabled=false; có air bình thường, ground cost/bounds=0.
- Soft: width=.75, relief=.5, opacity=.6, recovery=1.0.
- Heavy: width=1.5, relief=1.8, opacity=1.2, recovery=4.0.
- LongRecovery: chỉ recovery=8.0 để kiểm độc lập lifetime.

Dùng cùng loaded solid terrain/origin và camera. Ảnh ở .20/.55/1.0 giây, thêm mốc 3.0/8.3 phù hợp từng case. So với ground-off và default để chứng minh hiệu ứng ground, không lấy sự khác nhau của quả cầu làm bằng chứng. Ground-off/opacity0 cần ảnh so với air-only, không ép phải có pixel ground.

Trong real client, dùng local manager + các bước thời gian xác định để kiểm natural removal với mẫu terrain thật; không chờ wall-clock 8 giây và không sửa terrain để làm giả bằng chứng. Ghi rõ đây là kiểm playback ở client, không gọi nó là phép kiểm scheduling server.

Giữ MultiplayerWakeProbe + Python launcher và các case 99009/10/11/12. Xuất và assert resolved ground spec ở hai peer; đưa ground config vào canonical input nếu cần. Ground samples/geometry/bounds phụ thuộc terrain mỗi client nên không đưa vào hash parity bắt buộc. Có thể thêm ground override vào fixture custom hiện có; giữ nguyên 11 trường air và giữ probe geometry ở trên cao để không kéo dài lifecycle fixture cũ ngoài ý muốn. Kiểm ground lifetime riêng bằng synthetic sampler và real-client near-ground case.

Completion gate vẫn phải chờ final/natural-removal/Stop/delayed Start; không nới timeout để che lỗi. Không để trường ground mới làm yếu các expected-value checks hiện tại.

Server TTL do caller truyền vẫn là quyền cắt effect theo chủ ý. Với case cần quan sát tail tự kết thúc/late join, caller phải cấp TTL đủ: tối thiểu ceil((flightDuration + max(air fade-end offset, ground recovery nếu enabled/visible) + .1) / .05) ticks và trong giới hạn 1..1200. Server không biết terrain client nên dùng ground tail cấu hình như upper bound. Không tự đổi chính sách TTL chung trong đợt này; hướng dẫn phải nói rõ TTL/Stop chủ động có thể kết thúc effect sớm. Fixture ground 8 giây không được dùng TTL 5 giây rồi coi đó là lỗi natural retirement.

### E — Đo allocation và authoring guide

Trong probe hiện có hoặc harness chẩn đoán gọn, đo riêng đường ground render/bounds/cost đã sửa bằng non-allocating consumer, scratch/buffers được tạo trước, warmup ít nhất 10.000 lượt rồi đo ít nhất 10.000 lượt. Bao phủ default/max width+relief, opacity0 và post-end. Không tính dựng instance, terrain scan, collection/PNG/JSON/log vào vùng đo. Sampler không được gọi sau setup. Dùng allocation counter JDK đang có hoặc JFR nếu counter không khả dụng; ghi công cụ, JVM, workload và bytes/op thực.

Mục tiêu hot path đã sửa: không phát sinh allocation sau warmup. Nếu đo thấy allocation, tìm và sửa đúng đường đó rồi đo lại. Không gọi đây là chứng minh toàn engine zero-alloc, đo FPS, GPU timing hay shader-pack compatibility. Không dùng RecordingConsumer dạng List để đo allocation.

Tạo tài liệu sử dụng bền vững `../../guides/AERODYNAMICS.md` tại root; link ngắn từ REPO_MAP.md. Nội dung:
- Một ví dụ JSON đầy đủ load/validate được từ sphere hiện có, default + ví dụ Soft/Heavy.
- Bảng 11 key wake/sheath và 5 key ground với đơn vị, bounds, defaults, preset applicability; minh họa radius ratio và hai đồng hồ capAge/effectTime.
- Reload + phát lại để áp dụng spec; không hứa live editing hoặc tự tạo UI slider.
- Phân biệt AIR_TUNNEL với preset legacy, ground overlay với thay đổi block, ground lifetime với wake lifetime.
- Với API mạng, chỉ rõ cách chọn TTL bao phủ tail, giới hạn 1..1200 ticks và tác dụng cắt effect của Stop/TTL; không hứa client tự kéo dài retention server.
- Lệnh có thật hiện tại: vdf preset sphere cross/forward; meteor, subtle, kinetic, anime chỉ ghi theo mapping đã kiểm. Không thêm lệnh để hợp với ví dụ tài liệu.
- Giới hạn: fixed sphere, straight path, một tunnel, terrain cached ở spawn, tối đa track/stations hiện có. Nêu không có chung geometry ground giữa hai client.

Không chép test counts, timestamp, log tạm hoặc lịch sử thực hiện vào guide. Xác minh code blocks JSON bằng loader, file links và command mapping; không chỉ đọc lại văn bản.

## 6. Ma trận nghiệm thu

| Nhóm | Kiểm tra bắt buộc |
|---|---|
| Schema/compat | Omitted/{} / explicit defaults / partial; overload 5/11; bind giữ 11+5 giá trị; preset mismatch; enabled:false không kích hoạt legacy ngoài ý muốn |
| Validation | Boolean strict; số null/string/bool/1e309/NaN/±Inf; min/default/max/out-of-range cho từng scalar; error code/path; unknown keys |
| Geometry | Cặp JSON chỉ khác width/relief/opacity/recovery; width đổi footprint, relief đổi Y có giữ recess cap, opacity đổi alpha, recovery đổi trạng thái ở cùng tuổi; Core body checkpoint không đổi |
| Disabled | enabled=false và opacity=0: no sampler calls, không tạo ground runtime trong owner, zero vertices/cost/bounds, không kéo dài lifetime; air vẫn hoạt động |
| Timing | normalizedAge=1.25 tại age .50/T=1.0 và age 2.0/T=4.0; cùng seed cho surface/dust/clod/suction khớp default ở tuổi tương đương; before/exact/after deadline |
| Terrain | Flat valid, cliff, missing chunk/no world, near vertical, range=0/>64; lấy mẫu bounded tại setup; không có floating ground; topology limits giữ nguyên |
| Render/quality | Bounds chứa mọi emitted vertex ở min/max scale, hướng xiên, camera-relative tọa độ lớn; upper cost >= actual; zero cost sau end; air dài hơn ground không reserve ground đã tắt |
| Lifecycle | Pause flight/tail, resume, Stop, manager active/natural removal; replay cùng seed/tuổi; ground và air hết theo deadline riêng |
| Visual | Default tám PNG byte-identical và numeric 1e-12; Soft/Heavy/NoGround/LongRecovery có telemetry/ảnh đúng expected, không thể pass với artifact thiếu hoặc dùng nhầm ảnh |
| Network | Case cũ giữ parity/control/late join; delayed Start lúc fade; cả peer nhận đúng spec ground; natural removal trước stopAll; không ép ground terrain hash parity |
| Allocation | Đo đường đã sửa sau warmup; setup/sampler/diagnostics tách riêng; giữ vanilla shaders và render state |

Deadline fixture flat terrain, range=12/speed=75/launch=0, station cuối .16:
- Ground .10 → end .26, air default .69 → manager còn đến .69.
- Ground 2.50 → end 2.66, air default .69 → manager còn đến 2.66.
- Ground 2.50 → end 2.66, air dài 4.16 → manager còn đến 4.16.
- Ground 8.00 → end 8.16, air dài 4.16 → manager còn đến 8.16.

Test bằng manager thật, sampler deterministic có valid segments; không chỉ assert getter rồi kết luận lifetime đúng.

## 7. Lệnh thực thi và bằng chứng bàn giao

Tại project root, JDK21/cache offline. Đọc launcher và runtime/build.gradle trước probe; chuẩn bị main/probe classes, embedded Core, resources và ModDev args cùng source. Không đoán task nếu local build khác; kiểm :runtime:tasks --all.

Hai lệnh JUnit dưới đây dùng `--rerun` là option của từng task test trên Gradle 9.2.1 hiện tại; option này buộc chạy lại test được chọn và vẫn cho phép các dependency task giữ trạng thái up-to-date.

```powershell
$env:JAVA_HOME = 'F:/DevTools/Java/jdk-21.0.12'
$env:JAVA_TOOL_OPTIONS = '-Djdk.net.unixdomain.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp -Djava.io.tmpdir=D:/VFX-Test/VDF_RunRender_Next/.tmp'
# Nếu python không ở PATH dùng F:/DevTools/Python/Python315/python.exe

# Trước production patch, với launcher hiện tại
python tools/run-sphere-aerodynamics-probe.py --mode baseline --output runtime/build/reports/air-tunnel-final/before

# Test đỏ → implementation → test xanh, chạy lại sau sửa cuối
./gradlew.bat :core:test --rerun --tests '*AirTunnel*' --tests '*GroundCompression*' --tests '*ComponentAerodynamicsBindingTest' --offline --no-daemon --console=plain --max-workers=1
./gradlew.bat :runtime:test --rerun --tests '*GroundCompression*' --tests '*AirTunnelRendererTest' --tests '*SphereAerodynamicPresentationTest' --tests '*SphereAerodynamicsAssetTest' --tests '*AutoAerodynamicsPlaybackTest' --tests '*AerodynamicPresetAssetsTest' --offline --no-daemon --console=plain --max-workers=1
python -m unittest discover -s tools/tests -p test_sphere_aerodynamics_probe.py -v
python -m unittest discover -s tools/tests -p test_multiplayer_wake_probe.py -v

# Gate và real probes, tuần tự
powershell.exe -File dev.ps1 test
python tools/run-sphere-aerodynamics-probe.py --mode verify --output runtime/build/reports/air-tunnel-final/after --baseline runtime/build/reports/air-tunnel-final/before
python tools/run-multiplayer-wake-probe.py
```

Chạy allocation measurement trong probe/harness thực sự đã thêm; bàn giao command cụ thể sau khi task tồn tại. Nếu renderer legacy bị ảnh hưởng, thêm `python tools/run-wake-render-probe.py`; nếu source legacy giữ nguyên, vẫn chạy các regression/preset asset tests nhưng không mở rộng patch chỉ để thay renderer cũ.

QA dùng code-reviewer, runrender-quality và verification-before-completion; kiểm actual changed files, independently rerun/inspect evidence, executor sửa finding rồi chạy lại check bị ảnh hưởng. Với lượt lập kế hoạch này chỉ kiểm Markdown/đường dẫn; các lệnh trên là việc phải thực hiện khi triển khai, không phải kết quả đã đạt.

Bàn giao trong chat: file đổi; JSON đủ 11+5 trường; red/green đúng nguyên nhân; exit code và executed/cache phân biệt rõ; default SHA/numeric/PNG; ảnh và ground telemetry; bốn case deadline; MP summary; số đo allocation và phạm vi đo; guide/links. Thiếu môi trường/check thì báo rõ chưa kiểm, không thay bằng compile hoặc báo cáo executor.

**Điểm kết thúc:** năm key ground có tác dụng thật, default không đổi hình, không còn invisible tail/budget, air/ground lifecycle đúng, guide dùng được, probes và đo hot path đạt. Khi đạt các điều kiện này, khép lại bộ khí động học hiện có và chuyển sang chất lỏng; không tự mở vòng thêm tính năng khí động học mới.
