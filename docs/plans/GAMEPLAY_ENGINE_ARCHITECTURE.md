# Kiến trúc gameplay engine cho RunRender

**Kiến trúc đích.** RunRender là engine kỹ năng chiến đấu định nghĩa bằng dữ liệu, có editor trực quan. Server quyết định toàn bộ diễn tiến gameplay. Viết lại lớp điều phối gameplay và hợp đồng chuyển kết quả sang VFX. Tái sử dụng các thuật toán va chạm và hành vi đã có fixture. VDF Core và renderer tiếp tục phụ trách trình diễn. Minecraft sở hữu thế giới, entity và kết quả áp tác động lên chúng.

Phạm vi là engine kỹ năng và combat chạy trong Minecraft 1.21.1/NeoForge, với Java 21. Bản đầu lấy đạn thẳng, cầu tích lực, đòn quét và laser làm chuẩn. Đây là thiết kế đề xuất. Những phần mô tả code hiện tại có dẫn chiếu riêng.

## 1. Thiết kế từ hành vi của người chơi

- Người chơi bấm hoặc nhả phím. Server quyết định chiêu có hợp lệ, đã tích lực bao lâu và được phóng từ đâu. VFX, âm thanh và HUD của chiêu đang chơi chỉ bắt đầu sau khi nhận trạng thái server xác nhận.
- Đạn chạm tường thì hai người quan sát thấy vệt kết thúc tại điểm nổ do server chốt. Minecraft có thể từ chối damage vì miễn nhiễm hoặc luật của thế giới. Vụ nổ và kết quả damage là hai dữ kiện riêng.
- Người vào muộn thấy các lần thi triển và vật thể kỹ năng còn hoạt động ở pha hiện tại. Tua VFX chỉ dựng lại phần trình diễn. Tua preview kỹ năng chỉ cập nhật cảnh giả lập của editor.
- Người làm nội dung ghép cơ chế có sẵn, chọn VDF và preview hitbox trong editor. Editor và file JSON dùng chung một định nghĩa. Cơ chế gameplay mới được triển khai, kiểm thử và đăng ký bằng Java.

## 2. Ba phương án và quyết định

| Phương án | Lợi ích | Chi phí và điều kiện chọn |
|---|---|---|
| Giữ từng runtime kỹ năng và vá điểm nối VFX | Đổi ít, phù hợp khi danh sách chiêu cố định | Mỗi chiêu tiếp tục tự nối input, vòng đời, truy vấn, áp damage và VFX. Các quy tắc chung dễ lệch khi thêm chiêu hoặc chuyển phiên bản Minecraft. |
| Điều phối chung và trạng thái chiêu thuần Java | Có một nơi định nghĩa thứ tự, vòng đời và hợp đồng trình diễn. Dùng lại cùng cơ chế đạn cho nhiều cách kích hoạt. Test được luật bằng JVM và kiểm chứng riêng adapter Minecraft. | Engine phải sở hữu rõ giới hạn trạng thái, truy vấn thế giới, đồng bộ người vào muộn và quy tắc lỗi. **Chọn cho các chiêu RunRender hiện tại.** |
| Dùng Minecraft projectile entity làm nguồn trạng thái | Phù hợp khi người chơi hoặc mod khác cần đánh chặn, phản xạ, chọn mục tiêu hay theo dõi đạn như một entity. Có thể dùng cơ chế pairing và đồng bộ entity của NeoForge. | Cần xử lý entity lifecycle, chunk và tương tác vanilla. Chiêu dạng quét hoặc pulse vẫn cần điều phối riêng. Dùng cho cơ chế thực sự cần danh tính entity, với entity là nguồn trạng thái duy nhất của đạn đó. [Đồng bộ entity NeoForge 1.21.1](https://docs.neoforged.net/docs/1.21.1/networking/entities/) |

Quyết định viết lại nằm ở **quyền sở hữu và thứ tự tác động**. Việc đổi tên lớp hoặc gom các `tick()` về một file chỉ có ích khi mỗi trạng thái có chủ rõ ràng và gameplay đi qua cùng một đường commit.

## 3. Ranh giới đích

| Nơi | Sở hữu | Hợp đồng với phần còn lại |
|---|---|---|
| Gameplay engine · `:gameplay` | Định nghĩa, validator/compiler thuần Java, pha chiêu, cooldown, trạng thái delivery và trạng thái tùy biến do engine quản lý | Nhận ý định đã xác thực và dữ kiện truy vấn có kiểu. Xuất quyết định phóng, va chạm, đề nghị áp tác động và kết thúc. |
| Gameplay server host · `:runtime` | Một bộ điều phối theo phiên server, thứ tự tick, trạng thái phân vùng theo dimension, catalog datapack và kết quả commit | Gọi engine với dữ kiện Minecraft, điều phối áp tác động rồi đồng bộ trạng thái đã chốt. |
| Minecraft adapter · `:runtime` | Truy vấn entity, block, AABB và chunk. Áp tác động qua API Minecraft | Chạy trên server thread và xác thực đối tượng trước khi ghi. Minecraft sở hữu sức khỏe, miễn nhiễm và các trạng thái vanilla. |
| Presentation bridge · `:runtime` | Ánh xạ kết quả server sang timeline trình diễn, VDF, âm thanh và HUD | Đóng gói dữ kiện đã commit ở server. Client giải mã và dựng trình diễn theo mốc đã xác nhận. |
| VDF simulation · `:core` | Seed, timeline, checkpoint và solver hình ảnh | Runtime client nội suy và render với shader vanilla và CPU fallback compute hiện có. |
| Skill editor · `:runtime` phía client | Bản nháp, chỉnh sửa, kiểm lỗi, chọn VDF và cảnh preview riêng | Dùng cùng định nghĩa và compiler như server. Preview cung cấp dữ kiện và kết quả tác động giả lập cho engine. |

```text
Ý định người chơi → Server host → Gameplay engine
                         ↕              ↓
                   Adapter Minecraft ← Quyết định gameplay
                         ↓
                   Kết quả đã chốt → Đồng bộ → VDF / âm thanh / HUD
```

Giữ hướng phụ thuộc Gradle `runtime → gameplay` và `runtime → core`. Ranh giới `:gameplay` được cưỡng chế bằng `:gameplay:verifyGameplayBoundary`, chạy trong `:gameplay:check`; nó kiểm cả reference trong production source lẫn nội dung runtime classpath, cho phép package của chính module (`dev.vdfrunrender.gameplay`) và từ chối mọi package `dev.vdfrunrender.*` khác, cộng `dev.archetype.*`. Các truy vấn thế giới chỉ đọc và trả dữ kiện cụ thể như đoạn quét, biên chunk đã tải hoặc ứng viên trong AABB. Adapter dùng chỉ mục không gian Minecraft. Luật game giữ quyền chọn ứng viên thắng và quy tắc hòa. Dùng scratch buffer theo server tick với lifetime rõ ràng, và đo phần cấp phát do adapter Minecraft riêng với phần engine kiểm soát.

## 4. Một tick và điểm commit

1. **Nhận intent.** Input mang mã kỹ năng, hành động và mã tương quan nếu có giai đoạn giữ phím. Server lấy người gửi từ kết nối, tự lấy pose và tick, áp ngân sách input. Xử lý lặp trong phạm vi phiên kết nối. Tách số thứ tự đã nhận với kết quả admission để một yêu cầu bị từ chối không biến thành một cast đã được chấp nhận.
2. **Chụp hàng đợi, xử lý theo thứ tự.** Một hook sau tick thế giới là cửa vào duy nhất. Xử lý lifecycle và intent theo thứ tự nhận đã gán trên server thread. Mỗi tick server được xử lý tối đa một lần. Mặc định, pose phóng lấy tại tick host chấp nhận phóng và bước di chuyển đầu ở tick kế tiếp. `Press` rồi `Release` được xử lý cùng tick có thời gian giữ bằng 0. Đây là quy tắc đề xuất cần fixture riêng khi chuyển đổi.
3. **Giải quyết lần lượt.** Xử lý công việc đến hạn của cast, delivery và status theo thứ tự ổn định do host quy định, dùng ID do server cấp làm khóa phân xử. Trong mỗi lượt, duyệt mục tiêu theo khóa ổn định trong dimension. Dùng trạng thái Minecraft thực tại thời điểm truy vấn, nên lượt sau có thể thấy kết quả đã áp của lượt trước. Với projectile, tính đoạn quét ứng viên rồi truy vấn thành công mới commit vị trí và số bước. Biên chunk chưa tải loại ứng viên ngay tại biên. Nếu hai va chạm cùng khoảng cách, block thắng entity. Tách va chạm ở đúng tầm tối đa khỏi hết tầm. Nếu query lỗi hoặc vượt giới hạn ứng viên, kết thúc đối tượng đang xử lý với lý do riêng, tại trạng thái hợp lệ cuối. Xác định tràn trước khi áp damage để tránh tác động lên một tập mục tiêu bị cắt tùy thứ tự truy vấn.
4. **Commit từng tác động.** Mỗi mục có khóa kiểu `(sourceId, occurrenceOrdinal, targetRef, effectSlot)`. `sourceId` xác định cast, delivery hoặc status phát sinh tác động. `targetRef` được kiểm tra lại theo dimension và danh tính entity. Đánh dấu đã thử trước khi gọi Minecraft để callback tái nhập không lặp tác động. Phân biệt `Applied`, `Rejected`, `InvalidTarget` và `FailedUnknown`. `Applied` mô tả kết quả API adapter nhận được. Chỉ báo lượng máu mất nếu có quan sát đáng tin cậy từ Minecraft. Với lỗi adapter trên một target, tiếp tục target độc lập còn lại. Nếu callback đã có thể thay đổi thế giới rồi ném lỗi, giữ kết quả `FailedUnknown` và tránh tự gọi lại tác động đó. Mỗi đối tượng có một lần kết thúc và mỗi lượt tác động được tiêu thụ một lần trong phiên chạy. Dấu đã thử sống cùng lượt và khả năng tái nhập của nó. Luật như mỗi đòn quét chỉ đánh một lần giữ tập mục tiêu theo vòng đời của đòn.
5. **Công bố.** Lấy trạng thái và điểm kết thúc đã commit để tạo dữ kiện trình diễn. Giữ tác động gameplay độc lập với việc thiếu asset, lỗi dựng hình hoặc lỗi gửi gói. Callback sinh từ chính `hurt` chỉ báo lifecycle hoặc thêm việc vào hàng đợi, tránh gọi lồng tick hoặc commit. Áp báo hủy trước lần xử lý tiếp theo của cast liên quan.

### Vòng đời của từng đối tượng

| Đối tượng | Dữ liệu và vòng đời |
|---|---|
| `SkillDefinition` | Cấu hình dùng chung, đã validate, có ID và revision. Mỗi lượt được nhận giữ định nghĩa đã resolve khi bắt đầu. |
| `CastInstance` | Một lần thi triển có ID, người sở hữu, pha và mốc tick. Windup và channel gắn với người thi triển. Chính sách ban đầu hủy các pha này khi người thi triển chết, rời server hoặc đổi dimension. |
| `DeliveryInstance` | Một đạn, beam hoặc vùng tác động có ID riêng và liên kết với cast gốc. Đạn đã phóng tiếp tục sau khi pha thi triển kết thúc. Khi tới vùng chưa tải hoặc khi dimension bị dỡ, kết thúc mà không ép tải chunk. Delivery đi theo cast hay hoạt động độc lập do cơ chế đó quy định. |
| `StatusInstance` | Trạng thái tùy biến do engine quản lý trên một mục tiêu, có nguồn, thời hạn, lượt tác động và chính sách cộng dồn riêng. Trạng thái có thể sống lâu hơn delivery đã tạo ra nó. Với trạng thái vanilla như cháy, adapter gọi Minecraft và Minecraft quản lý thời hạn. |

Cooldown có mốc hết hạn riêng. Chính sách bắt đầu cooldown, trừ chi phí và hoàn chi phí khi bị ngắt thuộc từng cơ chế. Bước đầu giữ các luật cooldown đã chọn của đạn thường và cầu tích lực. Quy tắc mất mục tiêu và cộng dồn trạng thái cần được chốt khi triển khai cơ chế tương ứng. Runtime đầu tiên giữ trạng thái theo phiên server trong bộ nhớ. Sau restart bắt đầu phiên mới. Trace gameplay có thể chạy lại trong test với world adapter giả để đối chiếu quyết định.

## 5. Hợp đồng mạng và trình diễn

| Dữ kiện | Nội dung tối thiểu | Cách dùng |
|---|---|---|
| `CastAccepted` hoặc `CastRejected` | Mã đối chiếu thao tác, ID cast nếu được nhận, kết quả và mốc server cần cho HUD | Người thi triển nhận xác nhận hoặc lý do từ chối. |
| `CastView` / `CastEnded` | ID cast, dimension, revision, pha, tick và anchor cần thiết | Đồng bộ charge, channel, lúc ngắt và HUD của lần thi triển. |
| `DeliveryView` | ID delivery và cast gốc, dimension, revision, tick bắt đầu và lấy mẫu, pose hoặc anchor, kiểu chuyển động, VDF, seed và tham số | Đạn thẳng dựng từ pose đầu, vận tốc và mốc thời gian. Beam đổi tầm hoặc đạn đổi hướng gửi mẫu mới mang revision. Snapshot tự đủ để dựng phần còn đang hoạt động. |
| `DeliveryEnded` | ID delivery, revision, tick xảy ra, vị trí và lý do kết thúc, dữ liệu dựng impact nếu có | Dùng cùng vị trí và mốc để dừng vệt và dựng vụ nổ. Client vẫn có thể dựng impact nếu đạn đã chạm trước khi kịp thấy vệt. |

- Client gửi `Press`, `Release` hoặc `Cancel` ngay khi có thao tác. `Release` và `Cancel` dùng lại mã đối chiếu do `Press` tạo, kể cả khi chưa nhận cast ID. Server ghép mã trong phạm vi kết nối, xử lý theo thứ tự nhận và bỏ lần gửi lặp để cùng thao tác chỉ có một kết quả gameplay. Client chờ xác nhận mới dựng chiêu. Nếu trạng thái đã chuyển pha khi nhận, bắt đầu dựng ở pha được xác nhận mới nhất.
- `serverTick` là mốc sự kiện gameplay. `presentationTick` là mốc dựng hình trên timeline dimension, do server quy đổi rõ ràng. Nếu dùng đệm hiển thị thì áp chung cho việc kết thúc vệt và bắt đầu impact. Gói đến trễ được catch-up hoặc đặt ngay vào pha tương ứng. Người chơi sẽ cảm nhận độ trễ từ input đến xác nhận theo đường truyền. Pause và tua VFX chỉ ảnh hưởng trình diễn.
- ID và revision theo từng cast hoặc delivery giúp loại bản cũ và ngăn dữ kiện đến trễ dựng lại đối tượng đã kết thúc. Khi bắt đầu theo dõi một dimension, gửi snapshot có giới hạn gồm cast và delivery còn hoạt động, kể cả delivery có cast gốc đã kết thúc. Khi rời dimension hoặc kết nối lại, xóa view và áp snapshot mới. Bắt đầu quan sát từ snapshot, bỏ qua lịch sử các vụ nổ đã kết thúc trước đó. Người đã theo dõi trước va chạm có thể nhận sự kiện kết thúc ngay cả khi đạn tồn tại quá ngắn để kịp gửi view bay.
- Giữ API và payload VFX `Start/Stop/Control` cho cảnh VDF độc lập. Làm bridge gameplay với một chuyển tiếp terminal có kiểu, cùng mốc, được client tiêu thụ qua API playback hiện có. Chốt định dạng wire sau khi lát cắt đầu chứng minh hành vi. Gói gameplay dùng capability và version riêng để có thể triển khai song song với client đang dùng VFX cũ. [Payload NeoForge 1.21.1](https://docs.neoforged.net/docs/1.21.1/networking/payload/)
- Độ tất định gameplay được kiểm bằng input, pose, dữ kiện world query và thứ tự commit giống nhau. Độ tất định VFX được kiểm tại checkpoint cùng tuổi, với cùng phiên bản asset, seed, tham số, timeline và dữ liệu anchor. Điểm impact và pha chiêu phải đồng nhất. So sánh ảnh pixel qua GPU hay góc nhìn khác nhau không phải tiêu chí cho luật gameplay.

## 6. Định nghĩa kỹ năng, editor và reload

### Mô hình dữ liệu dùng chung

**JSON ghép cơ chế có sẵn. Java triển khai và đăng ký cơ chế mới.** Server đọc `SkillDefinition` từ datapack. Định nghĩa chứa cả tham chiếu trình diễn theo cue. Resource pack cung cấp các asset VDF, texture và âm thanh mà client dùng để hiện thực các tham chiếu. Hitbox, tầm và damage lấy từ cấu hình gameplay trên server. VDF nhận pose và tham số hiển thị từ bridge. [Phân tách data và assets trong NeoForge 1.21.1](https://docs.neoforged.net/docs/1.21.1/resources/)

| Khối | Ví dụ |
|---|---|
| Activation | Bấm một lần, giữ rồi nhả, channel |
| Conditions và cost | Cooldown, đủ năng lượng, trạng thái cho phép |
| Delivery | Projectile, ray/beam, đòn quét, vùng tác động |
| Targeting | Kẻ địch, đồng minh, bản thân, điều kiện vật cản |
| Effects | Damage, knockback, hồi máu, buff/debuff |
| Presentation | VDF tích lực, vệt bay, va chạm, âm thanh và HUD |

Ví dụ ở mức mô hình, tên trường dưới đây dùng để thảo luận schema.

```text
fire_orb
  activation   hold_release(min, max)
  conditions   cooldown_ready, enough_energy
  delivery     straight_projectile(speed, range)
  targeting    on_impact: enemies_in_radius(radius), require_line_of_sight
  effects      damage(amount), ignite(duration)
  presentation charge.vdf, flight.vdf, impact.vdf
```

Cầu lửa minh họa mô hình đích có chi phí và trạng thái. Editor đầu tiên dùng đạn thường và cầu tích lực làm mẫu, với các khối đã được chuyển sang engine mới. Mỗi tổ hợp phải được một loại kỹ năng hỗ trợ rõ ràng.

### Editor trực quan và preview

Editor mở và lưu cùng `SkillDefinition` mà server đọc. UI dùng các khối có cấu trúc, kéo thả trong phạm vi tổ hợp hợp lệ và một timeline cho `charge`, `release`, `active`, `impact`. Người dùng chọn kỹ năng, chỉnh tham số, sắp xếp tác động và chọn VDF theo cue. Validator trả đường dẫn trường để editor hiển thị lỗi đúng chỗ. Mục tiêu giả, vật cản, quỹ đạo và hitbox hiển thị cạnh VFX để kiểm tra phạm vi thật của chiêu.

Preview gọi cùng engine và compiler với seed, tick, truy vấn thế giới và kết quả áp tác động giả lập. Mỗi cảnh giữ state và playback handle riêng. Pause, tua và reset chỉ chạy lại cảnh preview. Editor tái sử dụng khả năng chọn và phát VDF qua công cụ hiện có, với quyền sở hữu phiên preview tách khỏi playback live.

Editor lưu hoặc xuất JSON cho người làm nội dung. Server nạp định nghĩa đã triển khai qua datapack bằng quy trình quản trị server. Kết quả validate ở editor giúp sửa dữ liệu, còn server vẫn tự kiểm tra schema và giới hạn trước khi đưa vào catalog đang dùng.

### Kiểm dữ liệu và đổi phiên bản

Editor và server dùng chung validator/compiler thuần Java để kiểm phiên bản schema, trường lạ, số hữu hạn, khoảng hợp lệ, giới hạn kích thước/độ sâu và quan hệ giữa các trường. Server áp thêm ngân sách phiên như số pulse, số cast đồng thời, chiều dài quét và số ứng viên. Khi reload, kiểm toàn bộ catalog ứng viên rồi publish một lần. Catalog lỗi giữ bản hợp lệ trước đó. Lượt mới dùng bản mới. Cast đang chạy và các delivery hoặc status do nó tạo tiếp tục dùng cấu hình đã resolve từ bản cũ. Kiểm tra khả năng hiển thị asset chạy ở client. Lỗi hoặc lệch revision VDF chỉ ảnh hưởng cách dựng, với fallback trình diễn tối thiểu ở các cue cần đọc được khi chơi.

## 7. Đối chiếu với working tree

| Bằng chứng đọc từ source | Quyết định chuyển đổi |
|---|---|
| Một hook gọi VFX rồi gọi lần lượt các runtime kỹ năng. Gameplay dùng clock overworld, còn VFX đặt mốc theo dimension. [VfxServerEvents](../../src/next/java/dev/vdfrunrender/network/VfxServerEvents.java#L26) · [GameplaySessions](../../src/next/java/dev/vdfrunrender/gameplay/runtime/GameplaySessions.java#L24) · [ServerVfxPlayback](../../src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java#L64) | Viết lại điều phối, ingress, lifecycle và phép ánh xạ clock. |
| Đạn thường và cầu tích lực gọi chung đường launch/retire. `ProjectileVolley` bỏ đạn khỏi danh sách trước khi gọi retirement. [ChargedOrbRuntime](../../src/next/java/dev/vdfrunrender/gameplay/runtime/ChargedOrbRuntime.java#L97) · [ProjectileRuntime](../../src/next/java/dev/vdfrunrender/gameplay/runtime/ProjectileRuntime.java#L81) · [ProjectileVolley](../../src/gameplay/java/dev/vdfrunrender/gameplay/ProjectileVolley.java#L73) | Giữ đường flight chung và invariant retire một lần. Giữ luật tích lực và chính sách cooldown bằng fixture, thay lớp host bao quanh. |
| `ProjectileFlight.step` tăng số bước và quãng đường trước khi gọi truy vấn. `ProjectileBlast.apply` gọi damage trong vòng lặp. Từ luồng này suy ra lỗi query có thể để lại tiến độ đã đổi, còn lỗi damage có thể dừng lượt duyệt mục tiêu sau. [ProjectileFlight](../../src/gameplay/java/dev/vdfrunrender/gameplay/ProjectileFlight.java#L127) · [ProjectileBlast](../../src/gameplay/java/dev/vdfrunrender/gameplay/ProjectileBlast.java#L61) | Tách tính đoạn quét, commit state, và áp tác động. Giữ thuật toán va chạm và tách chọn target khỏi ghi thế giới. Kiểm bằng fault injection. |
| Khi retire, projectile dừng VFX đang bay rồi gọi API phát impact. API đặt tick bắt đầu sau mốc hiện tại, còn client xử lý `Stop` trực tiếp. [ProjectileRuntime](../../src/next/java/dev/vdfrunrender/gameplay/runtime/ProjectileRuntime.java#L130) · [ServerVfxPlayback](../../src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java#L64) · [SyncClientScene](../../src/next/java/dev/vdfrunrender/network/SyncClientScene.java#L42) | Thay điểm nối gameplay–VFX bằng sự kiện terminal. Dùng probe xác định tác động thấy được của chênh lệch lịch hiện tại. |
| `VdfInstance.restore` khôi phục Core và dựng lại frame trình diễn. Runtime client có hook riêng cho render và HUD. [VdfInstance](../../src/next/java/dev/vdfrunrender/runtime/VdfInstance.java#L775) · [VdfRunRenderClient](../../src/next/java/dev/vdfrunrender/client/VdfRunRenderClient.java#L53) | Tái sử dụng playback và renderer. Đưa snapshot gameplay vào client bridge, giữ chu trình authoring, seek và render hiện tại. |
| Browser lấy danh sách từ registry VDF và gọi controller để phát. Nút dừng qua controller gọi `stopAll` trên runtime manager dùng chung. [VdfEffectBrowserScreen](../../src/next/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java#L113) · [VdfPlaybackBrowserController](../../src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java#L41) · [Lệnh dừng hiện tại](../../src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java#L107) | Dùng lại danh mục và khả năng phát VDF. Editor giữ handle riêng để thao tác dừng và tua trong preview chỉ tác động tới cảnh editor. |

## 8. Lộ trình viết lại và tiêu chí chuyển đổi

| Bước | Phạm vi triển khai | Bằng chứng cần trước khi chuyển bước |
|---|---|---|
| 0. Ghi hành vi chuẩn | `tests/gameplay`, `tests/next`, probe chuyên combat trong `tests/client` và `tools` | Trace cho đạn/cầu tích lực, đòn quét, laser. Chốt các khác biệt chủ đích về tick, lifecycle và lúc VFX xuất hiện. |
| 1. Lát cắt đạn và cầu tích lực | `src/gameplay` và adapter server trong `src/next`; giữ đường cũ song song theo cấu hình chọn engine lúc khởi động | Cùng fixture so sánh luật hit và cooldown. Fault injection chứng minh query lỗi không tiến state và một target lỗi không làm bỏ các target độc lập. Mỗi input chỉ đi qua một đường có quyền ghi thế giới. |
| 2. Trình diễn và multiplayer cho lát cắt đầu | Client bridge, payload và probe chuyên combat | Hai client và server đối chiếu ID delivery, tick, tọa độ impact và lý do kết thúc. Kiểm đạn trúng ngay sát nòng, `Release` trước xác nhận, gói lặp, thiếu asset và người vào sau khi cast đã xong nhưng đạn còn bay. Dedicated server phải khởi động và chạy không phụ thuộc client. |
| 3. Dữ liệu và editor tối thiểu | Schema/compiler dùng chung, datapack loader, màn hình editor và cảnh preview client | Tạo một biến thể, chỉnh, lưu, mở lại và kiểm server biên dịch cùng định nghĩa. Kiểm lỗi đúng trường, reload lỗi, pin phiên bản cho delivery đang bay và tua preview trong lúc gameplay vẫn chạy. |
| 4. Đòn quét và laser | Chuyển đường xử lý đòn trễ, beam và pulse | Kiểm đổi cutoff, ngắt channel, tác động lặp theo pulse và giới hạn theo mục tiêu. Chỉ bỏ đường cũ sau khi đạt tiêu chí tương đương hoặc xác nhận khác biệt chủ đích. |
| 5. Chi phí và buff/debuff | Mở thêm cơ chế năng lượng, hoàn chi phí và trạng thái tùy biến | Kiểm trả chi phí khi bị ngắt theo luật, thời hạn và cộng dồn, cùng trường hợp status tiếp tục sau khi delivery kết thúc. |

**Ma trận xác minh khi triển khai.** Dùng `powershell.exe -File dev.ps1 test` cho gate logic và JAR. Dùng NeoForge Game Test hoặc probe server chuyên combat để kiểm damage thật, miễn nhiễm, occlusion, callback lỗi và chunk boundary. Dùng probe hai client chuyên combat để kiểm mốc trình diễn và người vào muộn. `python tools/run-multiplayer-probe.py` tiếp tục làm gate hồi quy VDF, vì [probe hiện tại gọi API VFX trực tiếp](../../tests/client/java/dev/vdfrunrender/render/MultiplayerRenderProbe.java#L58). Kiểm thao tác tạo, lưu, chọn VDF và tua preview bằng client thật khi triển khai editor. Giữ các gate GL và probe render tương ứng nếu renderer thay đổi. Đo cấp phát riêng sau warmup trước khi tuyên bố đạt ngân sách. [NeoForge Game Tests](https://docs.neoforged.net/docs/1.21.1/misc/gametest/)

**Điều kiện xem lại kiến trúc.** Nếu yêu cầu sản phẩm chuyển sang đạn là entity có thể bị các mod khác đánh chặn, chọn Minecraft entity làm nguồn trạng thái cho delivery đó. Nếu cần khôi phục combat qua restart, thiết kế lưu phiên và chính sách khôi phục riêng, có test lỗi giữa các lần ghi. Nếu yêu cầu người làm nội dung tự viết luật mới, cần quyết định về quyền, ngân sách và giới hạn API trước khi mở scripting.

**Trạng thái xác minh của tài liệu.** Nhận định về hiện trạng dựa trên mã nguồn working tree. Lỗi runtime và độ lệch trình diễn nêu trên là suy luận từ luồng thực thi. Editor, protocol và vòng đời tách riêng là thiết kế đích. Việc đánh giá này chưa chạy Java test, dedicated server, client probe hoặc phép đo cấp phát.
