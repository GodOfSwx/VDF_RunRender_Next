# Kế hoạch giao Anti: hoàn thiện đặc tính gom và phóng

> **Vai trò: tài liệu thiết kế/baseline tham chiếu.** Các tiêu chí nghiệm thu
> trong bản này vẫn cần đối chiếu bằng chứng; vị trí “reference” không có nghĩa
> mọi tiêu chí đã hoàn tất. Công việc hiện hành theo
> [kế hoạch C0–C9](../../../ARCHITECTURE_DEBT_CLOSURE_PLAN.md).

> **Cách dùng tài liệu:** đây là bản thiết kế hoàn thiện asset, không phải
> danh sách thay đổi còn phải áp dụng nguyên trạng. Sáu tham số và nhịp
> gom/nén/phóng đã được mô tả trong [FORCE_FIELDS.md](../../guides/FORCE_FIELDS.md).
> Đối chiếu asset/test/probe hiện có trước khi sửa; cần kết quả mới để xác
> nhận tiêu chí nghiệm thu, không suy ra từ kế hoạch hoặc báo cáo cũ.

## 1. Kết quả cần đạt

Hoàn thiện VFX `vdfrunrender:audit/attraction_launch` theo nhịp:

1. Các luồng sáng từ vùng xung quanh bị hút về một tâm; nhìn được hướng chuyển động vào trong.
2. Lõi cầu lớn lên, sau đó có một nhịp nén ngắn để thể hiện tích lực.
3. Lõi rời đúng tâm vừa tích lực, phóng theo hướng ban đầu của hiệu ứng.
4. Đuôi bám sau đầu đạn, mảnh dần rồi tan; vùng gom cũ cũng tan sạch.

Quả cầu là điểm chính. Luồng hút và halo giúp đọc chuyển động nhưng không che lõi.
Dùng mesh cầu, billboard và trail với shader vanilla hiện có.

Đây là kế hoạch hoàn thiện trên implementation đã có. Đọc các file bên dưới trước
khi sửa; không tạo lại một hệ lực hoặc một bộ schema song song.

## 2. Điểm xuất phát cần giữ

| Phần | Nơi sở hữu | Hành vi hiện có |
|---|---|---|
| Asset gom/phóng | `src/next/resources/assets/vdfrunrender/vdf/audit/attraction_launch.vdf.json` | Hai phase `gather` → `launch`, chuyển ở 1.05 giây |
| Gom | Component `gather_stream` | Burst 32 hạt LOCAL, spawn cầu bán kính 2.6, ATTRACT radius 4 / strength 12 |
| Lõi | `charge_orb`, `charge_halo` | Mesh cầu và halo tại tâm, scale tăng trong lúc gom |
| Phóng | `launch_head`, `launch_halo`, `launch_wake` | Đường LOCAL +Z, mặc định 14 block / 28 block/giây; wake chậm hơn đầu |
| Test asset | `tests/next/java/dev/vdfrunrender/runtime/AttractionLaunchAssetsTest.java` | Gom, lớn lõi, chuyển phase, hướng xoay, phóng chậm và hết vòng đời |
| Probe client | `tests/client/java/dev/vdfrunrender/render/AttractionLaunchRenderProbe.java` | Chụp 6 giai đoạn (`gather`, `charge`, `release`, `launch`, `flight`, `expired` theo `STAGES` trong `tools/run-attraction-launch-probe.py`), đo co cụm, vị trí đầu và trail riêng của wake |
| Launcher/verifier | `tools/run-attraction-launch-probe.py`, `tools/tests/test_attraction_launch_probe.py` | Chạy client thật, kiểm tra telemetry và đọc PNG |
| Hướng dẫn | `../../guides/FORCE_FIELDS.md` | Schema, tham số, tọa độ, API và giới hạn hiện tại |

Ba asset `trajectory_attract`, `trajectory_repel`, `trajectory_compare` cũng đã
có tham số tâm X/Y/Z, radius và strength. Giữ chúng làm mẫu đối chứng và hồi quy.

Core đã có bản sửa đổi lực tại thời điểm nằm giữa hai bước RK4:

- `CoreParameterUpdates`: chỉ rebase sau khi validate/bind/layout kiểm tra xong.
- `CoreParticlePlayback.rebaseChangedForceParticles`: lấy trạng thái dưới lực cũ
  tại đúng thời điểm cập nhật rồi mới commit vị trí, vận tốc và mốc tích phân.
- `CoreParticleStore.ensureParticleForceRebaseScratch`: scratch cấp phát lười và dùng lại.
- `ForceFieldParameterBindingTest`: kiểm tra liên tục, LOCAL xoay/dịch, rollback và checkpoint.

Giữ bản sửa này. Không thay bằng reset hạt, respawn hoặc gọi lại mô phỏng từ tuổi 0.

## 3. Phạm vi và ranh giới

Đợt này chủ yếu sửa asset, kiểm thử, probe và hướng dẫn. Giữ hai phase hiện có;
nhịp nén là phần cuối của phase `gather`, chưa cần thêm state machine.

- Giữ Core thuần Java; không đưa Minecraft/LWJGL/JOML vào Core.
- Các pass hình ảnh dùng shader vanilla; không thêm custom GLSL.
- Không đổi protocol, cơ chế server scheduling, anchor hoặc late join.
- Giữ browser, các slider vị trí, playback, gizmo và marker hiện có.
- Chưa thêm UI chỉnh trường lực hoặc điều khiển giữ nút/thả nút để phóng.
- Trường lực trong asset thuộc component hạt thường. Không coi nó là lực tác động
  lên entity, block hoặc Core fluid solver.
- Lõi phóng và các hạt gom là các component được phối hợp bằng phase/anchor.
  Đợt này không chuyển khối lượng hạt sang một vật thể vật lý mới.

## 4. Thứ tự thực hiện

### Bước 0 — Đọc và tái tạo mốc so sánh

Đọc `AGENTS.md`, các file trong bảng trên, và skill `runrender-quality` trước khi chạy client.
Workspace có thể không có `.git`; không yêu cầu tạo worktree để bắt đầu.

1. Chạy test tập trung và probe hiện tại theo mục 6.
2. Xem trực tiếp cả ảnh gom, charge và flight; không kết luận thẩm mỹ từ số vertex.
3. Ghi lại các giá trị mặc định từ source, tránh chỉnh nhầm kích thước hình học
   với `size_over_life`. Ví dụ, billboard width nhân với particle size mới ra kích thước cuối.
4. Các ảnh/report trong `runtime/build/reports` là đầu ra tái tạo được. Không thêm
   log, báo cáo trạng thái hoặc tài liệu lịch sử vào source chỉ để lưu tiến trình.

### Bước 1 — Làm rõ chuyển động gom

Sửa `attraction_launch.vdf.json` trước; giữ seed, số hạt và cơ chế ATTRACT.

- Điều chỉnh width/alpha/đường cong kích thước để thấy được cụm ban đầu và luồng vào tâm.
- Lõi vẫn nổi bật ở giai đoạn giữa và cuối; tránh chỉ tăng số hạt để phủ kín hình.
- Giảm cảm giác các tia tỏa ra hoặc tua đứng yên bằng envelope của hạt/trail:
  phần đuôi cũ mờ hơn đầu đang tiến về tâm.
- Hạn chế các hạt đi xuyên tâm rồi bật ra rõ rệt sau khi đã phóng. Ưu tiên cho
  hạt gom hết tuổi ở thời điểm release và để trail cũ tan ngắn sau đó.
- Không sửa công thức ATTRACT để chữa vấn đề mỹ thuật. Hiện gia tốc là
  `strength * (1 - distance / radius)` trong vùng ảnh hưởng, không phải lực không đổi.

Thay đổi có chủ đích khi làm bước này: cho lifetime hạt gom đi theo thời gian charge
thay vì giữ cứng 1.4 giây. Cập nhật assert tương ứng; vẫn kiểm tra cùng một cohort
32 hạt ở các mốc trước release, và không còn hạt gom sống sau release.

### Bước 2 — Hoàn thiện nhịp nén và bàn giao sang đầu đạn

Trong khoảng cuối của charge, cho lõi tăng sáng và co nhẹ thay vì tiếp tục phình đều.
Điểm khởi đầu để thử: gom trong khoảng 70–80% thời gian, nén trong phần còn lại.
Đây là định hướng mỹ thuật; kiểm chứng bằng hình và chuyển động thực tế.

- Dùng keyframe scale/opacity hiện có; giữ hình cầu đọc được rõ.
- Giữ transition anchor `charge_orb` / `CURRENT`.
- Scale cuối của `charge_orb` phải nối được với scale đầu của `launch_head`.
- Halo gom kết thúc cùng thời điểm release, tránh giữ lại một quả cầu sáng thứ hai.
- Đuôi phóng phải nằm sau đầu; không để đầu đạn bay trong một bó hạt che hết thân.
- Kiểm tra lúc sắp chuyển, đúng ranh giới và ngay sau chuyển; ảnh giữa phase chưa đủ.

### Bước 3 — Chốt bộ tham số dùng lại

Giữ bốn tham số đã có, bổ sung đúng hai tham số sau:

| Tên | Default | Min–max | Mutability | Nơi phải tác động |
|---|---:|---:|---|---|
| `field_radius` | 4 | 0.1–8 | RUNTIME | Bán kính ảnh hưởng ATTRACT |
| `field_strength` | 12 | 0–64 | RUNTIME | Cường độ ATTRACT |
| `launch_distance` | 14 | 1–32 | STRUCTURAL | Điểm cuối đường phóng và thời lượng |
| `launch_speed` | 28 | 1–64 | STRUCTURAL | Thời lượng = distance / speed |
| `charge_seconds` | 1.05 | 0.6–2.5 | STRUCTURAL | Transition, tuổi lõi/halo/hạt gom và thời gian keyframe charge |
| `core_radius` | 0.6 | 0.2–1.2 | STRUCTURAL | Cùng bán kính cơ sở cho mesh lõi gom và mesh đầu phóng |

`field_radius` là vùng ảnh hưởng lực, không tự đổi bán kính spawn. Ghi rõ nghĩa này.
Không tạo thêm block cấu hình mới để chứa lại các giá trị trên.

Các keyframe charge dùng tỷ lệ của `charge_seconds`. Keyframe launch dùng tỷ lệ
của `launch_distance / launch_speed`. VDF đã có preprocessing thay `{parameter: ...}`
trước typed decoding; có thể dùng expression tham số STRUCTURAL ở thời gian keyframe.
Không cần bổ sung normalized clock vào Core.

Khi đổi charge_seconds, kiểm tra tất cả consumer, bao gồm:

- Trigger chuyển phase; lifetime của lõi, halo và hạt gom.
- Envelope gom/nén; không để một mốc thời gian cứng cắt ngang bản charge dài hơn.
- Độ dài phần trail còn lại và thời điểm retire của instance.
- Các test/probe dùng mốc cố định 1.05: mốc default có thể giữ để so sánh, nhưng
  phải có thêm case charge_seconds khác default.

### Bước 4 — Bổ sung hồi quy có ý nghĩa trước khi đổi hành vi

Mở rộng test hiện có; không thay bằng test chỉ kiểm tra tên key trong JSON.

1. **Gom thật:** cùng 32 spawn identity; bán kính trung bình giảm trước release.
   So thêm case field_strength=0 ở cùng seed/tuổi để xác nhận thay đổi đến từ lực.
2. **Nhịp nén:** lõi lớn lên rồi co nhẹ cuối charge; chưa có đầu phóng trước release.
3. **Bàn giao:** vị trí cuối lõi và vị trí đầu lúc bắt đầu phóng trùng tâm trong sai số số học;
   không có hai lõi sáng cùng tồn tại qua ranh giới.
4. **Hướng:** origin khác 0 và direction +X; đường LOCAL +Z phải xoay đúng sang hướng đó.
5. **Tham số:** charge_seconds=1.5, core_radius=0.9 và launch_speed=14 có tác dụng
   lên dữ liệu render/chuyển động; launch vẫn sáng ở 75% thời gian bay.
6. **Wake:** đếm trail points của đúng `launch_wake`; kiểm tra các điểm nằm sau đầu
   theo trục bay, cho phép sai số nhỏ do variation đã khai báo.
7. **Vòng đời:** default và variant đều tự hết, không dùng stop() để làm test xanh.
8. **Core:** giữ các hồi quy đổi lực ở 0.105 giây, LOCAL, rollback và checkpoint đã có.

Mốc ranh giới dùng `release - epsilon`, `release`, `release + epsilon` với epsilon
có ý nghĩa đối với scheduler. Helper advance phải tới đúng mục tiêu, kể cả bước
cuối ngắn hơn dt; không làm tròn âm thầm sang một thời điểm khác.

Nếu phát hiện lỗi Core mới, tạo repro trước rồi sửa ở Core. Không sửa runtime để
đè vị trí/vận tốc cho qua test. Lỗi về topology hoặc schema là thay đổi phạm vi,
cần nêu bằng chứng trước khi thiết kế thêm lớp mới.

### Bước 5 — Probe và chốt hình

Giữ các case default và góc camera cố định để so sánh trước/sau.
Mở rộng probe/verifier khi có tiêu chí mới; không hạ các kiểm tra cũ chỉ để pass.

- Giữ ảnh các giai đoạn gather, charge, release, launch, flight, expired (`STAGES` của launcher có 6 mục).
- Bổ sung capture sát release và một case charge dài hơn nếu cần để thấy bàn giao.
- Dùng cùng camera ở các frame sát release để phân biệt nhảy hình với đổi góc nhìn.
- Đếm geometry thực sự submit; lọc trail theo component thay vì dùng tổng ribbon.
- Kiểm tra pause, natural completion, manager active=0/failures=0 và ảnh cuối rỗng.
- Duy trì test Python từ chối: không co cụm, phóng sớm, đầu đứng yên,
  không có trail riêng, ảnh lỗi/rỗng và instance không retire.

Gửi người dùng ảnh hoặc chuỗi frame từ client thật cho nhịp gom/nén/phóng.
Phân biệt rõ kiểm chứng chuyển động với việc người dùng đã chốt thẩm mỹ.

## 5. Phân công và thứ tự bàn giao

Một writer sửa mỗi file tại một thời điểm.

1. Người thực thi asset/test: bước 0–4; giữ phần Core hiện có.
2. Người tích hợp probe: cập nhật Java probe và Python verifier theo contract mới,
   sau khi thống nhất ID component/tham số/mốc thời gian với asset.
3. QA: đọc file thật, chạy hoặc kiểm tra kết quả mới, xem ảnh và chỉ ra lỗi cụ thể.
4. Thực thi sửa lỗi được chỉ ra, chạy lại kiểm chứng chịu ảnh hưởng, rồi giao kết quả.

Nếu Anti làm một mình thì làm tuần tự theo các vai trên. Không cần mở thêm writer
hoặc chạy nhiều Gradle/client cùng lúc trên thư mục output dùng chung.

## 6. Lệnh xác minh

Từ root, dùng JDK 21 đã cấu hình cho máy. Đọc launcher trước khi chạy client.

```powershell
# Asset và Core force-control hồi quy tập trung
.\gradlew.bat :core:test --tests dev.archetype.vfx.core.ForceFieldParameterBindingTest :runtime:test --tests dev.vdfrunrender.runtime.AttractionLaunchAssetsTest --tests dev.vdfrunrender.runtime.TrajectoryBendingAssetsTest --offline --no-daemon --console=plain --max-workers=1

# Cổng dự án: Core check/boundary/coverage, runtime tests và JAR
powershell.exe -File dev.ps1 test

# Verifier tests
python -m unittest discover -s tools/tests

# Chạy client tuần tự, sau khi classes/resources/probe/Core bundle đã chuẩn bị
python tools/run-attraction-launch-probe.py
python tools/run-trajectory-bending-probe.py
```

Đầu ra nằm trong `runtime/build/reports/attraction-launch-probe` và
`runtime/build/reports/trajectory-bending-probe`. Đọc result.json và mở PNG.
Kiểm tra JAR chứa asset cuối, không chỉ kiểm tra file trong src.

Nếu có sửa Core playback/parameter replay hoặc network, bổ sung probe hai client
theo `AGENTS.md` (`python tools/run-multiplayer-probe.py`) và ghi rõ hành vi nào
được probe đó bao phủ. Probe mạng hiện có không tự chứng minh hình gom/phóng đẹp
hoặc bao phủ mọi case trường lực mới.

Không suy ra tương thích Iris cụ thể, GPU hardware parity, FPS hoặc zero-allocation
từ build xanh. Không thêm cấp phát vào steady-state tick/render. Rebind tham số
là thao tác control có thể cấp phát; không gọi mỗi frame để giả lập animation.

## 7. Điều kiện giao xong

- Đọc rõ ba nhịp gom → nén → phóng; quả cầu giữ vai trò chính.
- Đầu phóng nối đúng tâm/scale; hướng xoay đúng; đuôi ở phía sau và tan sạch.
- Sáu tham số được tài liệu hóa, có ảnh hưởng thật và không bị bỏ qua ở variant.
- Các test/probe liên quan pass sau thay đổi cuối; ghi rõ phần chưa chạy được.
- `../../guides/FORCE_FIELDS.md` khớp hành vi cuối, có lệnh chạy và ví dụ tham số.
- Bàn giao danh sách file đổi, lệnh đã chạy, kết quả thực và ảnh client; không tạo
  tài liệu lịch sử hoặc chỉ dẫn phải xóa/viết lại toàn bộ implementation trước đó.
