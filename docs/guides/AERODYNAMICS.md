# Sử dụng đặc tính khí động học

Hướng dẫn này dành cho preset `air_tunnel`: quả cầu bay thẳng, lớp bao ngắn sát đầu cầu, các vòm wake nở rồi tan chung, và phản ứng mặt đất khi bay gần địa hình. Các tham số điều khiển hình ảnh và thời gian trình diễn; quỹ đạo thân cầu vẫn thuộc Core.

## Ví dụ đầy đủ

Ví dụ dưới đây dựa trên asset sphere có sẵn. Các giá trị ground đều là mặc định; 11 trường wake/sheath được bỏ trống để dùng `AirTunnelSpec.DEFAULT` chính xác.

Để thay sphere đang dùng bởi lệnh preview, đặt file trong resource pack đang bật tại `assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json`. Texture tham chiếu đã nằm trong mod. Nếu tạo effect mới, đổi cả đường dẫn tài nguyên và `id` cho phù hợp.

```json
{
  "vdf_version": 1,
  "id": "vdfrunrender:audit/aero_sphere",
  "metadata": {
    "effect_kind": "PROJECTILE",
    "procedural_profile": "runrender:straight_projectile"
  },
  "parameters": {
    "range": {"default": 12.0, "min": 0.0, "max": 4096.0, "mutability": "STRUCTURAL"},
    "speed": {"default": 75.0, "min": 0.1, "max": 256.0, "mutability": "STRUCTURAL"},
    "wake_max_slots": {"default": 12.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
    "wake_max_lifetime": {"default": 0.6, "min": 0.05, "max": 10.0, "mutability": "STRUCTURAL"},
    "wake_max_spawns_per_tick": {"default": 8.0, "min": 1.0, "max": 64.0, "mutability": "STRUCTURAL"},
    "wake_teleport_threshold": {"default": 128.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"}
  },
  "paths": [
    {
      "id": "flight",
      "kind": "LINEAR",
      "space": "LOCAL",
      "start": [0.0, 0.0, 0.0],
      "end": [0.0, 0.0, {"parameter": "range"}]
    }
  ],
  "geometries": [
    {"id": "sphere_body", "kind": "SPHERE", "radius": 0.42, "facets": 32}
  ],
  "materials": [
    {"id": "sphere_blue", "texture": "vdfrunrender:textures/vfx/orb_surface.png", "color": [0.32, 0.66, 1.0, 1.0], "blend": "OPAQUE", "lighting": "FULLBRIGHT"}
  ],
  "components": [
    {
      "id": "head",
      "role": "CORE",
      "geometry": "sphere_body",
      "material": "sphere_blue",
      "path": "flight",
      "emission": {
        "burst_count": 1,
        "rate_per_second": 0,
        "element_lifetime_seconds": {"parameter": "range", "divisor": "speed"}
      },
      "drivers": [],
      "aerodynamics": {
        "enabled": true,
        "preset": "air_tunnel",
        "sound_speed": 8.0,
        "pulse_interval_distance": 2.4,
        "overrides": {
          "air_tunnel": {
            "ground": {
              "enabled": true,
              "width_scale": 1.0,
              "surface_relief_scale": 1.0,
              "opacity_scale": 1.0,
              "recovery_seconds": 2.5
            }
          }
        }
      }
    }
  ],
  "composition": {
    "initial_phase": "flight_phase",
    "phases": [
      {
        "id": "flight_phase",
        "components": ["head"],
        "completion": {"kind": "ALL_COMPONENTS"}
      }
    ],
    "transitions": []
  }
}
```

`ground` có thể bỏ hẳn hoặc dùng `{}` để nhận cùng mặc định. Chỉ ghi trường muốn thay đổi. Cấu hình được giải quyết một lần khi tạo instance; reload rồi phát lại áp dụng thay đổi.

## Wake và lớp bao

Vị trí: `components[i].aerodynamics.overrides.air_tunnel`. Mọi số phải hữu hạn. JSON không chấp nhận null, chuỗi hoặc boolean thay số. Không có tự clamp giá trị authoring sai.

| Key | Mặc định | Miền hợp lệ | Tác dụng |
|---|---|---|---|
| `wake_count` | 8 | số nguyên chính xác [2, 64] | Số vòm dọc đường bay |
| `sheath_front_ratio` | 0.49 / 0.42 | (0, 16] | Khoảng nhô trước / bán kính cầu |
| `sheath_rear_ratio` | 0.74 / 0.42 | (0, 16] | Chiều dài phía sau / bán kính cầu |
| `sheath_radius_scale` | 1.0 | (0, 8] | Nhân bề rộng lớp bao |
| `sheath_opacity_scale` | 1.0 | [0, 8] | Nhân alpha lớp bao; 0 làm lớp bao không có geometry |
| `wake_radius_start_ratio` | 2.0 | (0, 8] | Bán kính vòm mới sinh / bán kính cầu |
| `wake_radius_end_ratio` | 2.6 | [start ratio, 8] | Bán kính vòm sau khi nở / bán kính cầu |
| `wake_expansion_start_seconds` | 0.02 | 0 <= start < end | Tuổi riêng vòm khi bắt đầu nở |
| `wake_expansion_end_seconds` | 0.42 | start < end <= 10 | Tuổi riêng vòm khi nở đủ |
| `wake_fade_start_after_flight_seconds` | 0.19 | 0 <= start < end | Độ trễ bắt đầu tan chung sau khi thân bay xong |
| `wake_fade_end_after_flight_seconds` | 0.53 | start < end <= 10 | Độ trễ tan hết sau khi thân bay xong |

Ví dụ cầu bán kính .42, ratio 2.0 cho bán kính vòm .84 và ratio 2.6 cho 1.092 block. Ratio không nhân thêm hệ số đường kính. End ratio bằng start ratio tạo vòm không nở; end nhỏ hơn start bị từ chối.

Các tham số wake/pulse cũ thuộc nhánh wake legacy. Với AIR_TUNNEL, chỉnh số lượng/kích thước/thời gian qua object `overrides.air_tunnel` ở trên. Các preset legacy vẫn giữ cấu hình và renderer của chúng; `air_tunnel` overrides không được khai cho preset khác.

## Mặt đất, bụi và đá vụn

Vị trí: `components[i].aerodynamics.overrides.air_tunnel.ground`.

| Key | Mặc định | Miền hợp lệ | Tác dụng |
|---|---|---|---|
| `enabled` | true | boolean | Bật cả nhóm surface, dust và debris |
| `width_scale` | 1.0 | [0.5, 2.0] | Nhân nửa bề rộng footprint |
| `surface_relief_scale` | 1.0 | [0, 2.0] | Nhân độ dịch mặt phủ: hõm giữa và gờ nổi |
| `opacity_scale` | 1.0 | [0, 2.0] | Nhân alpha đã tính của từng layer, clamp cuối [0,1] |
| `recovery_seconds` | 2.5 | [0.10, 10.0] | Thời gian trọn phản ứng ground trên mỗi station |

Tắt `enabled` hoặc đặt opacity=0 bỏ qua việc tạo ground playback trong owner và không kéo dài lifetime. Relief=0 giữ lớp phủ phẳng, còn bụi/đá vẫn hoạt động theo opacity.

Ground là lớp phủ VFX dựa trên địa hình được lấy mẫu tại setup. Nó không sửa hoặc phá block. Độ dịch hõm bị chặn ở -.010 block rồi cộng bias .018; tăng relief chủ yếu làm gờ nổi cao hơn, không làm terrain thật lún sâu. Width và relief không đổi số station hay số mảnh đá.

Các đoạn JSON sau là fragment để ghép vào `air_tunnel`, không phải effect đầy đủ.

Mềm, gọn, hồi nhanh:

```json
{"ground":{"enabled":true,"width_scale":0.75,"surface_relief_scale":0.5,"opacity_scale":0.6,"recovery_seconds":1.0}}
```

Mạnh, rộng và lưu lâu:

```json
{"ground":{"enabled":true,"width_scale":1.5,"surface_relief_scale":1.8,"opacity_scale":1.2,"recovery_seconds":4.0}}
```

Chỉ giữ phần khí:

```json
{"ground":{"enabled":false}}
```

## Đồng hồ và lifetime

Với range > 0, launch time hiện tại là 0:

```text
flightEnd  = launchTime + range / speed
sheathEnd  = flightEnd + .01
wakeEnd    = flightEnd + wake_fade_end_after_flight_seconds
airEnd     = max(wakeEnd, sheathEnd)
capAge(i)  = effectTime - wakeBirthTime(i)
```

Expansion dùng capAge riêng; fade dùng cùng effectTime cho cả nhóm vòm. Hai fade offset là mốc tính từ flightEnd, không phải duration cộng thêm sau fade start. Tại airEnd không còn air geometry/cost/bounds. Offset fade-end nhỏ hơn .01 vẫn để sheath sống đến sheathEnd. Range=0 không sinh air/ground tail.

Ground có đồng hồ riêng cho từng station:

```text
age            = effectTime - stationBirthTime
normalizedAge  = age                         nếu recovery_seconds == 2.5
normalizedAge  = age * (2.5 / recovery_seconds) nếu khác 2.5
stationEnd     = stationBirthTime + recovery_seconds
groundEnd      = max(flightEnd, stationEnd của station thuộc valid segment)
```

Normalized age điều khiển surface, dust, debris opacity/lift và suction cùng nhau. Không có đoạn terrain hợp lệ thì ground không giữ instance sống. Instance tự kết thúc khi thân và tất cả air/ground/các tail khác đã xong. Pause đóng băng tuổi Core, kể cả sau khi thân kết thúc; Stop dọn ngay.

## Preview và reload

Các tên preset có mapping trong command/browser hiện tại:

```text
/vdf preset sphere cross
/vdf preset sphere forward
/vdf preset meteor cross
/vdf preset subtle cross
/vdf preset kinetic cross
/vdf preset anime cross
```

Các preset cũng có biến thể `forward`. Sphere sử dụng asset của ví dụ trên; các preset còn lại có asset/style riêng.

Sau khi sửa resource pack đang bật:

1. Reload tài nguyên client bằng **F3+T** (VdfDefinitionRegistry được đăng ký qua RegisterClientReloadListenersEvent).
2. Đợi reload hoàn tất và kiểm tra lỗi asset trong browser/log.
3. Phát lại effect, ví dụ `/vdf preset sphere cross`.

`/reload` là reload dữ liệu server, không thay cho reload tài nguyên client này. Nếu sửa file trong `src/next/resources` khi chạy development, chạy lại task `:runtime:processResources` để cập nhật resources đầu ra rồi reload client. Spec là cấu hình tĩnh theo lần phát; hướng dẫn này không thêm live slider hoặc expressions cho các trường trên.

## API mạng và TTL

Server giữ timeline, lên lịch Start ở `level.getGameTime() + 2`, gửi Start/Stop/Control và hỗ trợ late join. Client tự mô phỏng/present effect; server không lấy mẫu terrain hay sinh geometry. Height/color ground có thể khác giữa các client, vì vậy không dùng ground mesh làm hash parity bắt buộc.

Caller phải cấp TTL đủ cho tail muốn quan sát. Server chỉ **nâng** TTL caller đưa lên,
không tự hạ: `ServerVfxPlayback.computeMovingLifetimeTicks` (nguồn: file cùng tên) trả về
`max(requestedLifetimeTicks, minLifetime)` với

```text
// chỉ áp dụng khi WakeSequencePlayback.enabled(definition); nếu không, trả nguyên TTL caller
wakeLifetime = parameters "wake_max_lifetime", fallback "max_lifetime", mặc định 0.5 (giây)
flightDuration = pathLength / speed        // pathLength từ MotionPaths.between(distance, motion)
minLifetime    = ceil((flightDuration + wakeLifetime + 0.1) / 0.05) ticks
```

Không có số hạng `ground.recovery_seconds` và không có `wake_fade_end_after_flight_seconds`
trong công thức; ground tail **không** được server cộng vào TTL, nên với ground bật lâu hơn
wake, caller phải tự nâng TTL nếu muốn thấy hết dải ground. Bản trước của mục này mô tả một
công thức không tồn tại trong source.

API nhận 1..1200 ticks (`VfxPayloads.MAX_LIFETIME_TICKS`); nếu `minLifetime` vượt giới hạn,
`computeMovingLifetimeTicks` ném `IllegalArgumentException` chứ không âm thầm cắt. Caller
TTL ngắn hoặc Stop chủ động có thể cắt effect trước natural completion; client không tự kéo
dài retention của server.

## Giới hạn và kiểm chứng

- AIR_TUNNEL hiện yêu cầu một component head/CORE cầu bán kính cố định, straight_projectile, path LOCAL LINEAR theo +Z, lifetime thân bằng range/speed và không attachment. Component phải bắt đầu ở thời điểm 0, không parent/drivers, offset và rotation bằng 0, scale bằng 1.
- Ground chỉ theo track tối đa 64 block, tối đa 64 stations × 5 cross samples. Bay quá cao, gần thẳng đứng hoặc thiếu terrain/chunk phù hợp thì không tạo dải ground nổi lơ lửng.
- Mẫu terrain được cache lúc tạo effect; block thay đổi giữa lúc bay không cập nhật lại footprint đã cache.
- Visual passes dùng vanilla Minecraft shaders. Kiểm chứng một shader pack cụ thể cần chạy trong môi trường đó.
- Yêu cầu allocation áp dụng cho steady-state tick/render; setup/capacity growth và xuất PNG/JSON là giai đoạn khác. Phép đo render/bounds/cost với consumer không cấp phát chỉ chứng minh các đường được đo, không chứng minh toàn engine hoặc GPU.

Mã nguồn chính: [AirTunnelSpec](../../src/core/java/dev/archetype/vfx/core/AirTunnelSpec.java), [GroundCompressionSpec](../../src/core/java/dev/archetype/vfx/core/GroundCompressionSpec.java), [AirTunnelProfile](../../src/core/java/dev/archetype/vfx/core/wake/AirTunnelProfile.java), [GroundCompressionMath](../../src/core/java/dev/archetype/vfx/core/wake/GroundCompressionMath.java), [GroundCompressionPlayback](../../src/next/java/dev/vdfrunrender/runtime/GroundCompressionPlayback.java), [GroundCompressionRenderer](../../src/next/java/dev/vdfrunrender/render/GroundCompressionRenderer.java).
