# Bộ nhớ dùng chung — VDF RunRender Next

Điểm vào cho agent mới. Code và cấu hình trong repo là nguồn chuẩn;
các trang này là lớp truy xuất, không thay thế việc đọc caller/guard/test trước khi sửa.
Không sửa quy tắc trong [AGENTS.md](../../AGENTS.md) thông qua bộ nhớ.

## Snapshot và cách đọc bằng chứng

**RR-META-SNAPSHOT** — phạm vi toàn repo; kiểm tra **2026-11-04, Asia/Bangkok**.
`git rev-parse HEAD` trả về `b01b60277d91250d5937aba1bf671274672be111`;
`git branch --show-current` trả về `main`. Working tree đã có modified/untracked
code, test, tài nguyên và tài liệu trước lượt này. Phân tích bao gồm nội dung đó;
checkout riêng HEAD không tái tạo đầy đủ snapshot. Trạng thái: **xác minh bằng chạy**
cho thông tin Git, **xác minh từ code** cho các quan hệ kiến trúc được dẫn nguồn.
Kiểm tra lại khi chuyển commit, sửa source hoặc tiếp nhận thay đổi ngoài lượt này.

Metadata mặc định cho mọi ID trong bộ tài liệu này và các mục `RR-*` ở bản đồ/luồng:
snapshot trên, ngày trên, trạng thái **xác minh từ code** trừ khi ghi khác.
Mỗi mục nêu phạm vi, nguồn theo file/symbol và điều kiện kiểm tra lại. Số dòng
chỉ là gợi ý; tìm symbol trong file hiện tại. “Có test” nghĩa là đã thấy source
assertion/fixture, không có nghĩa test đã chạy hoặc pass.

## Đọc theo nhiệm vụ

1. Đọc [AGENTS.md](../../AGENTS.md), rồi chọn hàng nhiệm vụ trong bảng bên dưới.
   Không cần đọc toàn bộ DNA hoặc bộ nhớ trước mỗi thay đổi.
2. Dùng [REPO_MAP.md](../../REPO_MAP.md) để tìm owner/symbol/test;
   đọc đúng mục trong [FLOWS.md](../../FLOWS.md) để theo entry → state → output.
3. Chỉ mở mục liên quan trong [DECISIONS.md](DECISIONS.md) và
   [RISKS_AND_UNKNOWNS.md](RISKS_AND_UNKNOWNS.md) để kiểm hợp đồng và giới hạn.
4. Trước khi sửa, mở declaration, caller, validation và test được dẫn;
   chọn kiểm chứng từ [VERIFICATION_MAP.md](VERIFICATION_MAP.md).
5. Sau thay đổi, cập nhật đúng ID có invariant/edge thay đổi; giữ ID ổn định,
   thay nguồn/ngày/snapshot và hạ trạng thái nếu chưa xác minh lại.

[DNA.md](../../DNA.md) dành cho khảo sát tổng thể hoặc khi thiếu bối cảnh miền.
Luồng đọc mặc định: **INDEX → hàng nhiệm vụ trong REPO_MAP → đoạn FLOWS liên quan
→ source/test → VERIFICATION_MAP**. Đọc quy tắc AGENTS trước khi thực hiện.

## Nơi duy trì từng loại thông tin

Đây là quy ước biên tập, không phải kết quả kiểm chứng kiến trúc mới.
Source/config vẫn là nguồn chuẩn cho hành vi hiện tại; AGENTS là quy tắc làm việc.

| Thông tin | Trang duy trì chính |
|---|---|
| Điểm vào và cách tra cứu | INDEX (trang này) |
| Tổng quan sản phẩm và thuật ngữ | [DNA](../../DNA.md) |
| Owner, symbol và vị trí source | [REPO_MAP](../../REPO_MAP.md) |
| Trình tự gọi, dữ liệu và vòng đời | [FLOWS](../../FLOWS.md) |
| Invariant và hợp đồng cần bảo toàn | [DECISIONS](DECISIONS.md) |
| Unknown, mâu thuẫn và điều kiện kiểm tra lại | [RISKS_AND_UNKNOWNS](RISKS_AND_UNKNOWNS.md) |
| Provenance: cái gì còn kiểm được, cái gì là hồ sơ chết | [SOURCE_PROVENANCE_STATUS](SOURCE_PROVENANCE_STATUS.md) |
| Chọn gate/probe và cách khảo sát phạm vi thay đổi | [VERIFICATION_MAP](VERIFICATION_MAP.md) |

Trang khác chỉ tóm tắt đủ để điều hướng rồi dẫn sang trang chính; không sao chép
toàn bộ trình tự, bảng lệnh hoặc kết quả kiểm chứng. Khi quan hệ thay đổi, sửa
nơi duy trì chính và kiểm các liên kết/tóm tắt liên quan. Giữ ID để tránh đứt
tham chiếu; không tạo thêm một bản tổng quan cho mỗi lượt bàn giao.

| Tìm gì | ID / điểm đọc |
|---|---|
| Core ↔ Runtime, dependency/packaging | RR-ARCH-CORE, RR-BUILD-GATES; REPO_MAP: RR-MAP-BUILD |
| Definition/resource/reload/admission | RR-LOAD-RESOURCE; FLOWS §1 |
| Particle/phase lifecycle và buffers | RR-LIFE-STATE; FLOWS §§2–3 |
| Checkpoint/seek/raw determinism | RR-SNAP-CONTRACT; FLOWS §9 |
| Render/cache/cleanup/shader | RR-RENDER-STATE; FLOWS §4 |
| Fluid compute, fallback, quyền commit | RR-COMP-AUTHORITY, RR-RISK-COMPUTE; FLOWS §5 |
| Payload/timeline/audience/replay | RR-NET-REPLAY; FLOWS §§6–7 |
| Browser/placement/gizmo/overlay | RR-UI-PREVIEW; FLOWS §8 |
| Gameplay rule và cầu nối server | [WHERE_THINGS_LIVE](../plans/WHERE_THINGS_LIVE.md); REPO_MAP phần `:gameplay`; `docs/plans/GAMEPLAY_ENGINE_ARCHITECTURE.md` là thiết kế đích, không phải trạng thái hiện tại |
| Cloth/rod và các solver API khác | FLOWS §10; REPO_MAP phần core/v2; RR-RISK-HISTORY |

Tra cứu text có giới hạn scope, ví dụ:

```powershell
rg -n 'integrateForceParticlesTo|CoreParticleLifecycle|checkpoint' src/core/java tests/core/java
rg -n 'VfxPayloads|EffectSpawn|VfxTimeline' src/next/java tests/next/java tests/client/java
rg -n 'renderPrepared|resetWorld|VolumeRenderPipeline' src/next/java tests/next/java
```

Đây là text references, chưa phải semantic references/call graph. Phân biệt lời
gọi trực tiếp, NeoForge event, callback được cài và reflection theo ký hiệu ở FLOWS.

## Công cụ thực sự kiểm kê và sử dụng — RR-META-TOOLS

| Khả năng | Thực tế lượt này / giới hạn |
|---|---|
| File/content search | `rg --files`, `rg -n`, PowerShell `Get-Content`; đọc có chọn lọc entry/caller/test. |
| Snapshot/review | Git `status`, `rev-parse`, `branch`, `log`, `diff`; SHA-256 qua `Get-FileHash` để đối chiếu source/config không bị sửa bởi lượt tài liệu. History chỉ hỗ trợ snapshot; không suy lý do thiết kế từ commit title. |
| Symbol/references | Không thấy Serena/LSP/symbol tool trong catalog được cấp. Đã lọc cả tên tool (`serena`, `codebase.memory`, `language.server`, `symbol`, `memory`) và mô tả (`knowledge graph`, `shared memory`, `memory server`). Dùng declaration và call-site text; overload/dynamic edge có thể bị bỏ sót. |
| Code graph | Không thấy codebase-memory-mcp/graph API qua catalog trên; không dựng AST graph và không tuyên bố đã gọi công cụ đó. |
| Java/Gradle dependencies | Đọc settings, properties và ba module build (`core`, `gameplay`, `runtime`). `Get-Command` tìm được Java/Javac/jdeps; `jdeps --version` trả về 21.0.12. Không chạy dependency resolution, jdeps trên bytecode hay Gradle task. Graph trong map là dependency khai báo, không phải resolved classpath. |
| Môi trường shell | `python --version` trả về 3.15.0; một lệnh stdin có diagnostic locator, nên không dựa vào nó để kết luận kiểm chứng. `java -version` qua PATH không hoàn tất trong lần kiểm tra và đã bị ngắt; chưa xác nhận default Java phù hợp. Không cài gì hoặc đổi cấu hình máy. |
| Reports | Kiểm tra metadata của XML test/JaCoCo có sẵn, không dùng kết quả cũ làm pass hiện tại. Xem RR-RISK-REPORTS. |
| Shared memory server | Không có API bộ nhớ dự án được expose trong catalog đã kiểm tra. Không ghi server, không xác nhận agent khác đã nhận. Bộ nhớ dùng chung ở đây là các file trong repo; agent tiếp theo cần chủ động đọc. |

Trạng thái tool inventory: **xác minh bằng chạy** cho lệnh đã nêu và catalog
đã xem; sự vắng mặt chỉ áp dụng cho công cụ được expose trong phiên này.
Kiểm kê lại khi tool catalog, phiên hoặc môi trường thay đổi. Không khảo sát
credential/config tài khoản, không cài thêm plugin/server.

## Phạm vi đọc và loại trừ — RR-META-SCOPE

Đã đối chiếu source roots, Gradle/packaging/gates, entry events/API,
definition/resource admission, lifecycle/checkpoint, render/compute,
network/replay và browser integration. Đã lần theo gateway và test tiêu biểu;
không đọc tuần tự toàn bộ source hoặc chứng minh mọi tổ hợp geometry/solver.

Chỉ lập inventory code từ `src/core/java`, `src/next/java`, test/benchmark/tool
source liên quan. Loại `build/`, `bin/`, `.gradle/`, `.tmp/`, `.lwjgl/`,
`logs/`, `run*`, `__pycache__/`, game worlds và probe output khỏi lập chỉ mục code.
Ngoại lệ chỉ đọc metadata report có sẵn để phân loại bằng chứng lịch sử.
`examples/` và `tests/fixtures/` là input/fixture; `.run/`, `.idea/`, `.vscode/`
là hỗ trợ IDE; `gradle/` là wrapper; `.agents/` là quy tắc/skill;
`source-provenance.json` là inventory import lịch sử.

Không chạy Java unit suite, build, allocation gate, benchmark, Minecraft,
GL context hoặc probe nhiều client. Lượt này chỉ xác minh tài liệu, đường dẫn,
symbol và quan hệ từ source. Những kiểm chứng cần thực thi sau được ghi riêng
trong VERIFICATION_MAP; test/coverage/visual/network/performance hiện tại chưa xác minh.

Giới hạn cần đọc tiếp: thuật toán số của từng solver, mọi kernel/shader branch,
mọi material/texture combination, gameplay server authority, deployment và
determinism giữa máy/JVM. Xem từng unknown có điều kiện giải quyết trong RISKS.
Kiểm tra lại phạm vi khi nhiệm vụ chạm source/contract ngoài các gateway đã đọc;
không mở rộng trạng thái xác minh của lượt này sang phần chưa khảo sát.
