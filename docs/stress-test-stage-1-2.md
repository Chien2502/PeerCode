# Stress test và kiểm tra lạm dụng — chặng 1–2

Ngày kiểm tra: 2026-10-02. Phạm vi là domain/path, policy chọn file, baseline manifest, blob store và SQLite cục bộ. Chưa có network, giao thức P2P, nhận file từ peer, merge hoặc UI session để kiểm tra ở giai đoạn này.

## Cách chạy

```powershell
.\mvnw.cmd clean verify
.\mvnw.cmd -Dtest=Stage12StressSpec test
```

Stress suite được giữ riêng khỏi `verify` thường ngày vì bài quét 2.000 file chạy chậm hơn unit test. Các trường hợp chính:

Kết quả sau sửa: `clean verify` đạt **10/10** unit test; stress suite đạt **5/5**; ca ghi đồng thời được lặp thêm **5 lần**, đều đạt. Các lần chạy này xác nhận hành vi trong môi trường kiểm tra hiện tại, không phải bảo đảm tuyệt đối cho mọi thiết bị hoặc hệ thống tệp.

| Trường hợp | Tải/đầu vào | Bất biến kiểm tra |
| --- | --- | --- |
| Blob quá lớn | 10 MiB + 1 byte qua file và stream; stream khai sai kích thước | Bị từ chối, không publish blob hoàn chỉnh, dọn file tạm |
| Blob bị sửa sau khi lưu | Ghi đè bytes trực tiếp tại đường lưu | `open`, `find`, và ghi trùng hash đều từ chối bytes hỏng |
| Ghi đồng thời | 32 tác vụ, 8 luồng, 8 `LocalBlobStore` cùng state, ghi SQLite | Chỉ một blob hoàn chỉnh, index tra cứu được |
| Path/scope | `TARGET`, `.Git`, `.ENV.production`, `.KEY`, tên Windows dành riêng, ký tự `:` | Không chia sẻ file nhạy cảm/build; path không portable bị từ chối |
| Baseline lớn | 2.000 file nguồn, tạo manifest 2 lần | Cùng digest, đúng số entry/blob, bỏ qua state và output |

## Lỗ hổng tìm thấy và sửa

1. Hai tác vụ publish cùng hash có thể gặp `AccessDeniedException` trên Windows. Đã khóa đoạn publish theo target trong JVM và kiểm tra blob đích khi gặp cuộc đua từ tiến trình khác.
2. `open`/`find` trước đây tin tên file SHA-256, nên blob cục bộ bị sửa vẫn có thể được đọc. Nay đọc có giới hạn và xác minh lại hash; ghi trùng cũng từ chối blob cũ đã hỏng.
3. Danh sách loại trừ thư mục phân biệt hoa/thường; `TARGET` và `.Git` có thể bị quét. `.ENV.production` cũng lọt qua. Nay built-in directory matching không phân biệt hoa/thường, loại `.env.*`, và bỏ qua cả subtree bị loại.
4. Path protocol từng chấp nhận tên không portable như `CON.txt` và dấu `:` giữa tên. Nay từ chối các segment không thể dùng an toàn trên Windows.
5. Giới hạn 10 MiB chưa được thực thi. Nay kiểm tra trước khi đọc và trong lúc stream, kể cả khi bên gửi khai kích thước thấp hơn thực tế.

## Giới hạn còn lại

**Cập nhật 03/10/2026:** phần dưới là giới hạn tại thời điểm chặng 2. MVP hiện đã có profile lock liên tiến trình, cap 10.000 file/512 MiB active blobs và budget state 1 GiB, kiểm tra đường dẫn lúc apply, TLS/CAS/ownership/conflict tests. Suite 5 ca cũ đã chạy lại thành công sau các thay đổi; xem test-report.md. Budget ứng dụng không thay thế OS quota hoặc chống mọi thay đổi do tài khoản khác thực hiện đồng thời.

- Đây là stress/abuse test trong **một JVM**. Chưa chứng minh tính an toàn của hai tiến trình cùng ghi vào một `.peercode`; triển khai P2P dự kiến mỗi peer có state riêng. Không dùng chung thư mục state giữa các process cho đến khi có khóa liên tiến trình.
- Chưa có quota tổng dung lượng blob hoặc giới hạn số file manifest. Repo rất lớn có thể dùng nhiều đĩa/RAM/thời gian; cần thêm hạn mức trước khi cho người dùng chọn và chia sẻ project tùy ý.
- Không chứng minh được thao tác chống thay đổi file có chủ đích đồng thời với lúc đọc, hoặc phòng chống junction/reparse point do tài khoản khác kiểm soát. Khi thêm apply engine cần kiểm tra lại đường dẫn tại thời điểm ghi.
- Các kiểm tra TLS identity, frame limits, replay, ownership và conflict thuộc chặng 3–6, chưa có mã để stress test.
