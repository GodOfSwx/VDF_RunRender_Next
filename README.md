# VDF RunRender Next

Java 21 / Minecraft 1.21.1 / NeoForge 21.1.244. Core sở hữu mô phỏng và replay;
Gameplay sở hữu luật kỹ năng thuần Java; Runtime tích hợp Minecraft, resource,
UI và rendering bằng shader vanilla.

Source ứng dụng nằm trong `src/core/java`, `src/gameplay/java`, `src/next/java`
và `src/next/resources`. Unit tests nằm trong `tests/core`/`tests/gameplay`/
`tests/next`, client probes trong `tests/client`; benchmark thực thi riêng ở
`benchmarks/core` và `benchmarks/next`. `core/`, `gameplay/` và `runtime/` là ba
Gradle project theo `settings.gradle`.

## Bắt đầu đọc

| Tài liệu | Vai trò |
|---|---|
| [AGENTS.md](AGENTS.md) | Ranh giới module, phân công và lệnh kiểm chứng |
| [DNA.md](DNA.md) | Kiến trúc và các invariant của dự án |
| [FLOWS.md](FLOWS.md) | Luồng nạp, tick, render, reload và mạng |
| [REPO_MAP.md](REPO_MAP.md) | Tìm source theo nhiệm vụ và owner |
| [CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md) | Trạng thái source, bằng chứng và giới hạn kết luận |
| [docs/agent-memory/INDEX.md](docs/agent-memory/INDEX.md) | Điểm vào cho agent mới, snapshot và cách đọc bằng chứng |

## Gameplay

| Tài liệu | Vai trò |
|---|---|
| [Cái gì ở đâu](docs/plans/WHERE_THINGS_LIVE.md) | Bản đồ ba khu vực `:gameplay` / cầu nối runtime / render, và quy trình thêm một loại kỹ năng |
| [Kiến trúc gameplay engine](docs/plans/GAMEPLAY_ENGINE_ARCHITECTURE.md) | Thiết kế **đích**; dòng "đối chiếu working tree" mô tả trạng thái cũ hơn source hiện tại |

Hai tài liệu sau **không** mô tả repo này — đọc cảnh báo đầu file trước khi dùng:
[EXTERNAL_ARCHITECT_BRIEF.md](docs/plans/EXTERNAL_ARCHITECT_BRIEF.md) (brief gửi
kiến trúc sư ngoài) và [GAMEPLAY_ENGINE_DEFECTS.md](docs/plans/GAMEPLAY_ENGINE_DEFECTS.md)
(audit một project khác trên ổ đĩa, không phải RunRender).

## Kế hoạch đang theo

| Tài liệu | Phạm vi |
|---|---|
| [Kế hoạch đóng nợ C0–C9](ARCHITECTURE_DEBT_CLOSURE_PLAN.md) | Lộ trình chính cho các khoản còn mở; hiện là kế hoạch |
| [Core/Runtime — yêu cầu kỹ thuật K1–K4](docs/plans/CORE_RUNTIME_REPAIR_IMPLEMENTATION_PLAN.md#closure-plan) | Workload mixed, allocation backend, tear client và determinism đa môi trường |
| [Hiệu năng fluid_drop](docs/plans/FLUID_DROP_PERFORMANCE_REPAIR_PLAN.md) | Ngân sách và correctness riêng cho fluid; không dùng thay K1 mixed |

Trạng thái đã kiểm nằm trong audit và bằng chứng của từng lượt. Một kế hoạch
hoặc source class tồn tại không tự chứng minh visual, hiệu năng hoặc allocation.

## Hướng dẫn tạo effect

- [Khí động học, wake và phản ứng mặt đất](docs/guides/AERODYNAMICS.md).
- [Force fields và gom/phóng](docs/guides/FORCE_FIELDS.md).
- [Fluid traits, giọt và surface](docs/guides/FLUID_TRAITS.md).
- [Tham chiếu schema VDF](docs/guides/VDF_SCHEMA.md) — field hợp lệ theo từng decoder, hai dạng tài liệu, và các bẫy đã gặp thật.

## Thiết kế và baseline tham chiếu

Các tài liệu này giữ contract và tiêu chí của những đợt trước. Chúng có thể
còn yêu cầu nghiệm thu chưa được xác nhận; thư mục `reference` không có nghĩa
mọi tiêu chí đã đóng. Dùng C0–C9 và audit để xác định công việc hiện hành.

- [Kế hoạch kiến trúc P0–P8](docs/plans/reference/ARCHITECTURE_DEBT_REPAIR_PLAN.md).
- [Basic geometry](docs/plans/reference/BASIC_GEOMETRY_REPAIR_PLAN.md).
- [Dynamic mesh vanilla](docs/plans/reference/DYNAMIC_MESH_VANILLA_IMPLEMENTATION_PLAN.md).
- [Air tunnel / ground traits](docs/plans/reference/AIR_TUNNEL_IMPLEMENTATION_PLAN.md).
- [Attraction / launch](docs/plans/reference/ATTRACTION_LAUNCH_IMPLEMENTATION_PLAN.md).
- [Fluid traits](docs/plans/reference/FLUID_TRAITS_IMPLEMENTATION_PLAN.md).

## Làm việc từ project root

```powershell
powershell.exe -File dev.ps1 build
powershell.exe -File dev.ps1 test
```

`test` là logic gate, chạy `:core:check`, `:gameplay:check`, `:runtime:test` và
`:runtime:jar`, loại tag `gl` và `benchmark`. `testgl` thêm `:runtime:testGl` cho
GL correctness. `powershell.exe -File dev.ps1 benchmark` chạy benchmark Runtime
một cách tường minh; không được gọi ngầm từ hai gate trên. `dev.ps1 core` và
IntelliJ “Core Logic Tests” đều chạy `:core:check` (unit, boundary, coverage và
allocation). Xem AGENTS trước khi chạy client hoặc probe. Giữ nguyên worlds và
server list của môi trường đang dùng.

Tài liệu trong `.agents/skills/` thuộc các skill, được giữ cùng package của
chúng. `.tmp/` chứa backup, handoff và bằng chứng tạm; đã nằm trong `.gitignore`
và không phải nguồn trạng thái duy trì. `source-provenance.json` là inventory
import lịch sử, không phải hash manifest của source hiện hành.
