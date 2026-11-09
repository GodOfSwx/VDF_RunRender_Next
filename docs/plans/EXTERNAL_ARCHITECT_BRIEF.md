# Brief cho kiến trúc sư bên ngoài — VDF RunRender

> **CẢNH BÁO — không gửi nguyên văn (rà soát 2026-11-09).**
>
> Bản 2026-11-05 này mô tả sai trạng thái dự án ở đúng phần dễ gây hậu quả nhất:
> nó nói dự án **"chưa có gameplay"**, trong khi repo đã có module `:gameplay`
> (38 file Java: `Projectile*`, `Laser*`, `Sweep*`, `ChargedOrb*`, `GravityOrb*`,
> `Area*`) và 18 adapter server dưới
> `src/next/java/dev/vdfrunrender/gameplay/runtime/` chạy mỗi tick từ
> `VfxServerEvents`. Kiến trúc sư nhận bản này sẽ thiết kế lại một bài toán đã
> được giải một phần.
>
> Đã sửa trong bản hiện tại: Phần 1 (nêu đúng gameplay đã có), Phần 3 (số hiệu
> ứng 73 → 83), Phần 4 (bỏ hai mục đã sai: "chưa tách gameplay khỏi VFX" và
> "server không chạy mô phỏng nào").
>
> **Vẫn giữ nguyên chủ đích:** không mô tả kiến trúc hiện tại ở Phần 1, và bắt
> trả lời Phần 5 trước khi đọc code. Phần 2 (ràng buộc cứng) và Phần 5 (câu hỏi)
> vẫn dùng được.

Tài liệu này để anh gửi nguyên văn cho người thiết kế. Nó cố tình **không** mô tả kiến trúc
hiện tại trước, và cố tình đặt câu hỏi trước khi cho đọc code.

---

## Phần 1 — Sản phẩm là gì (góc người chơi, không phải code)

Mod VFX cho Minecraft Java Edition. Người chơi và server dùng để tạo hiệu ứng hình ảnh
phức tạp: đạn bay có vệt, nổ, vòng xung kích, vải, dây leo, khối thể tích, sét.

Hiệu ứng được **viết bằng file JSON** (gọi là VDF), không phải bằng code. Một hiệu ứng
khai báo: đường bay, hình học, vật liệu, các pha thời gian, hạt, mô phỏng vật lý.

Server gửi cho client một **seed + tham số + mốc thời gian**. Client tự chạy lại mô phỏng
để ra hình ảnh giống hệt. Server **không** tốn CPU cho việc dựng hình.

Mục tiêu tiếp theo: mở rộng **gameplay** — hiện đã có năm loại kỹ năng chạy được
(đạn bay thẳng, laser, đòn quét, cầu tích lực, cầu hút) với server quyết định va chạm và
sát thương, client chỉ dựng hình. Phần còn thiếu là định nghĩa kỹ năng bằng dữ liệu
(hiện mỗi loại là code Java) và editor trực quan; tương tác môi trường như đốt cháy hay
phá block chưa có.

Mục tiêu dài hạn: khi Minecraft lên phiên bản mới, chỉ phải đổi phần adapter và renderer,
không phải viết lại logic.

## Phần 2 — Ràng buộc cứng (không thương lượng)

1. **Java 21**, Gradle, NeoForge, Minecraft Java Edition 1.21.1.
2. **Chỉ dùng shader có sẵn của Minecraft.** Không viết GLSL tuỳ biến cho đường hình ảnh.
   (Compute shader cho mô phỏng là tuỳ chọn, có fallback CPU.)
3. **Zero allocation** ở đường chạy nóng (tick và render). Đây là yêu cầu thật, có test đo.
4. **Client replay tất định.** Hai client nhận cùng seed phải ra cùng kết quả hình ảnh.
5. **Server không dựng hình.** Không chạy particle/mesh/cloth playback ở server.
6. Có cơ chế capability gate: nếu client không hỗ trợ một loại hình học, phải báo rõ và
   giữ bản hợp lệ cuối, không crash.

## Phần 3 — Những gì đã biết là đúng

- Hiệu ứng JSON → parse → validate → chạy được ở client. Đếm 2026-11-09: 83 file
  `*.vdf.json` (83 `id` khác nhau) trong `src/next/resources/assets/vdfrunrender/vdf/`,
  19 loại hình học được `capabilities.json` công bố (Core chấp nhận 21).
- Checkpoint/restore hoạt động: lưu và khôi phục trạng thái mô phỏng đầy đủ
  (schema 10, có `executionRevision`).
- Determinism test tồn tại. **Không** nói "đang xanh": lượt rà 2026-11-09 không
  chạy suite, và XML mới nhất trong `build/test-results` có một failure allocation
  (`TexturedCubePipelineTest`, 680 B) chưa đóng.
- Ranh giới "Core thuần, không biết Minecraft" có task cưỡng chế ở mức build
  (`:core:verifyCoreBoundary`). Module `:gameplay` giữ cùng quy tắc nhưng **chưa**
  có task tương đương — hiện dựa vào review.

## Phần 4 — Những gì đã thử và không ổn (triệu chứng, không phải giải pháp)

1. Thêm gameplay vào hệ VFX thì bị trộn hai vòng đời: VFX có thể replay/tua, gameplay
   không được phép. Đã tách bằng module `:gameplay` (luật) + adapter runtime, nhưng
   đường nối VFX ↔ gameplay vẫn còn lệch nhịp (VFX đặt mốc `gameTime + 2`).
2. "Client replay tất định" và "server quyết định sát thương" là hai yêu cầu có thể xung đột
   nếu không có hợp đồng rõ giữa hai bên. Hiện server quyết định va chạm/sát thương,
   client chỉ dựng hình — nhưng payload gameplay dùng capability/version riêng vẫn
   chưa được thiết kế.
3. Checkpoint khôi phục được trạng thái engine nhưng **không** hoàn tác được hiệu ứng đã
   gây ra trên thế giới (máu đã mất, block đã vỡ). Đây là bất đối xứng chưa có thiết kế.
4. Số lượng loại hình học và solver tăng nhanh; chi phí bảo trì mỗi loại mới chưa được tính.
   Mỗi loại kỹ năng mới hiện vẫn là 6–8 file luật + 3 file cầu nối, chưa có tầng dữ liệu.

## Phần 5 — Câu hỏi dành cho kiến trúc sư

**Quan trọng: trả lời Phần 5 TRƯỚC khi đọc code.** Nếu đọc code trước, câu trả lời sẽ bị
neo vào thiết kế hiện tại. Đó chính là điều cần tránh.

1. Với mô tả ở Phần 1 và ràng buộc ở Phần 2, bạn sẽ chia hệ thống thành những phần nào?
   Phần nào sở hữu trạng thái nào?
2. Cái gì **bắt buộc** phải tất định, cái gì không cần? Hai client cần khớp nhau ở mức nào?
3. Server cần biết gì để quyết định sát thương mà không phải chạy toàn bộ mô phỏng hình ảnh?
4. Bạn thấy mâu thuẫn nào trong các yêu cầu ở Phần 2? Cái nào không thể thoả đồng thời?
5. Nếu chỉ được giữ 50% phạm vi hiện tại, bạn bỏ gì và giữ gì?
6. Hợp đồng nào giữa "server quyết định" và "client replay" là tối thiểu mà vẫn đúng?

Sau khi trả lời xong, mới xem repo. Lúc đó câu hỏi tiếp theo là: thiết kế của bạn khác gì
với cái đang có, và **tại sao** khác.

## Phần 6 — Những gì KHÔNG nên đưa cho họ ở lần đầu

- Sơ đồ kiến trúc hiện tại
- Tên module, tên class
- Các quyết định đã chốt (sẽ khiến họ coi đó là ràng buộc)
- Lý do các quyết định đó được chọn (sẽ khiến họ bảo vệ chúng thay vì chất vấn)

Đưa những thứ đó ở vòng 2, sau khi họ đã có quan điểm độc lập bằng văn bản. Có văn bản
trước là có mốc để so — nếu không, họ sẽ đồng ý với mọi thứ sau khi đọc code.

## Phần 7 — Điều nên nói rõ với họ

Họ không thể biết những gì chỉ người trong dự án biết: chi phí thật của từng loại hình học,
chỗ nào đã từng bug, chỗ nào code chạy được nhưng khó bảo trì. Nói thẳng: **góc nhìn bên
ngoài có giá trị nhất ở tầng ranh giới và quyền sở hữu, ít giá trị ở tầng chi tiết miền.**
Đừng để họ thiết kế chi tiết mà họ không có dữ liệu để thiết kế.

Câu hỏi họ nên trả lời tốt nhất: "ranh giới nào đang đặt sai chỗ, và tại sao".
Câu hỏi họ không nên trả lời: "hình học X nên có bao nhiêu tham số".
