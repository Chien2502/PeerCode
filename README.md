# PeerCode 1.5.1 — cộng tác code qua LAN

Ứng dụng desktop Hybrid P2P LAN, chạy cạnh IDE. Có chế độ tích hợp nhánh mới và chế độ đồng bộ workspace 1.1. Không áp dụng Dely theo yêu cầu người dùng.

Giao diện chỉ có hai trang: **Phiên làm việc** và **Kết quả**. Một nút chính chuyển giữa Mở phiên / Hủy kết nối / Rời phiên. **Trợ giúp · F1** mở hướng dẫn offline với các bước cho người mới, tìm kiếm không dấu và trợ giúp theo ngữ cảnh. Kết quả sạch có nút mở bản tích hợp và xuất nhánh trực tiếp; lịch sử, báo cáo, quyền module và cấu hình nằm trong **Tùy chọn**, hiện theo chế độ và trạng thái kết nối. [Hướng dẫn sử dụng](docs/modern-desktop-quickstart.md), [cải tiến tính dễ dùng](docs/usability-and-in-app-guide.md) và [báo cáo rà soát, kiểm thử](docs/review-modernization-report.md).

## Tích hợp các nhánh — mặc định

1. Chọn thư mục Git đang code hiện có. Ứng dụng tự nhận diện root, branch, commit và upstream; URL GitHub tự điền từ origin nếu hợp lệ.
2. Xác nhận URL và bấm **Mở phiên**. Người tạo là máy điều phối; IP/cổng được tự thiết lập.
3. Thành viên khác chọn lời mời LAN và thư mục Git hiện có của mình. Cho phép khác nhánh, khác HEAD và có thay đổi chưa commit.
4. **Phiên làm việc** hiển thị từng nguồn; head chọn nguồn bằng ô đánh dấu. Code đã Save được tạo checkpoint qua bundle TLS.
5. **Kết quả** hiển thị trạng thái merge và file conflict. Head có thể giải quyết trong vùng riêng; đối chiếu các cặp nhánh mở rộng ngay ở trang này.
6. **Kết quả → Mở bản tích hợp** mở repository riêng trên head hoặc tải bản sạch vào cache của guest. Head dùng **Xuất nhánh sạch…** để tạo branch mới khi lượt còn mới và CLEAN. Báo cáo và lịch sử nằm trong Tùy chọn.

HEAD/index/refs và source của người dùng không được pipeline sửa. Checkpoint chưa commit được tạo trong private object repository. Có thể đổi nhánh/commit bằng IDE/Git bình thường; ứng dụng cập nhật nguồn khi Git trở lại trạng thái ổn định.

Không tự build hay phân tích tương thích API theo phạm vi rút gọn. Merge CLEAN chỉ xác nhận ghép Git, không xác nhận chương trình chạy đúng.

[Hướng dẫn tích hợp nhánh](docs/branch-integration-quickstart.md) và [phạm vi triển khai](docs/branch-integration-implementation.md).

## Chạy bản Windows

Giải nén toàn bộ thư mục PeerCode rồi mở **PeerCode.exe**. Giữ app/runtime/tools đi cùng; không cần cài Java hoặc Git CLI. Bản build tại target/dist/PeerCode.

### Người mở phiên đầu tiên

Phần dưới áp dụng khi chọn **Đồng bộ workspace**, chế độ cũ.

1. Chọn thư mục trống để clone, hoặc Git repository đã có cùng origin.
2. Dán URL GitHub và bấm **Mở phiên**.
3. App chuẩn bị repository, tự chọn mạng/cổng rồi phát tín hiệu LAN. Người tạo là Head peer.

Nếu đã có một phiên cùng repository và cùng chế độ, app tự tham gia. Nếu có nhiều phiên, chọn trong cửa sổ LAN. Không tự pull/reset/commit repository đã có. Phiên mới cần shared working tree sạch; repo private dùng clone đã có sẵn.

### Người tham gia

1. Mở app; dịch vụ LAN tự chạy ngay, chưa cần chọn folder.
2. Cửa sổ **Phiên trong LAN** hiện head và dự án. Chọn phiên, bấm **Tham gia**.
3. Chọn thư mục làm việc trống; app nhận Git history/raw baseline từ head và catch-up accepted revisions.
4. Sau onboarding, sửa/lưu bằng IDE. File nhận tiếp theo nằm ở **Kết quả**; chọn file → **Xem và xử lý**, rồi nhận bản mới hoặc giải quyết conflict.

Không nhập IP/port/pin trong luồng thường. Phiên mới mặc định cho developer tham gia tự động và ghi chung. Head vẫn có thể đổi ownership; CAS/role validation không đổi.

Git của guest có branch peercode-session tại frozen base commit và origin GitHub thật. Không tự commit/push. GitHub không cần online để guest nhận từ head đang mở.

## Mạng, reconnect và tự bầu Head

App tự nhận IPv4, mở TCP control/data/artifact bằng cổng OS cấp, discovery multicast/broadcast trên UDP 45454. Chế độ **Tích hợp các nhánh** hỗ trợ tự bầu Head peer mới theo đa số (`floor(N/2) + 1`, từ 3 thành viên trở lên sau ~8 giây mất kết nối) kèm fencing Head cũ quay lại theo `term` đơn điệu và **Tùy chọn → Chuyển quyền điều phối…** (`HANDOFF`) cho mọi phiên từ 2 thành viên. Chế độ **Đồng bộ workspace 1.1** giữ nguyên Head cố định theo hợp đồng đồng bộ; restart giữ identity/session database và quảng bá cổng mới. Guest tìm lại đúng UUID/pin, giữ draft/outbox.

**Tùy chọn → Kết nối và cấu hình** có kiểm tra kết nối và thiết lập LAN trên Windows. Helper tạo rule riêng cho executable của app trên Private LAN; Windows có thể hỏi quyền quản trị. Không có rule hoặc router isolation có thể chặn peer dù máy hiện tại tự kết nối được. Chưa chạy helper thay đổi firewall trong phiên phát triển.

Các trường IP/cổng/fingerprint và tạo/tham gia thủ công ở **Kết nối và cấu hình → Kết nối thủ công**, dùng cho phiên cũ và debug. Phiên cũ không bị tự chuyển approval/policy sang open mode.

## Build, test và demo

Cần JDK 21 khi chạy từ source. Eclipse: Import → Existing Maven Projects, chọn pom.xml.

```powershell
.\mvnw.cmd javafx:run
.\mvnw.cmd clean verify
.\mvnw.cmd -Dtest=Stage12StressSpec test
powershell -ExecutionPolicy Bypass -File scripts/package-windows.ps1
powershell -ExecutionPolicy Bypass -File scripts/smoke-windows.ps1
```

Smoke script cần target/package-smoke chưa tồn tại; build clean sẽ tạo lại target. [Demo ba peer](docs/demo.md) và [báo cáo nâng cấp](docs/lan-upgrade-test-report.md) ghi commands, gates và giới hạn bằng chứng.

## Tài liệu

- [Kế hoạch gốc](docs/blueprint.md), [kế hoạch LAN](docs/lan-auto-onboarding-plan.md), [tiến độ](docs/progress.md).
- [Kiến trúc](docs/architecture.md), [protocol](docs/transfer-protocol.md), [quyết định triển khai](docs/ADR.md).
- [Phục hồi](docs/recovery.md), [test MVP cũ](docs/test-report.md), [stress](docs/stress-test-stage-1-2.md).

## Giới hạn

IPv4 LAN; không NAT relay/CRDT. Tự bầu Head áp dụng cho chế độ **Tích hợp các nhánh** khi có đủ đa số thành viên (`N >= 3`); phiên 2 peer cần dùng chuyển quyền thủ công trước khi Head rời phiên. Git bundle cap 256 MiB, bootstrap budget 2 GiB, snapshot 10 MiB. Bundle chứa Git history của dự án; ignore scope điều khiển đồng bộ file ngoài Git history. Shared file count 10.000; active blobs 512 MiB/state budget 1 GiB. Chưa tự GC session history.

Đã kiểm chứng các JVM độc lập (kể cả kịch bản 4-JVM Head crash failover, fencing Head cũ và 2-peer handoff) trên một Windows host cùng kiểm chứng Cross-OS Windows 11 ↔ WSL 2 Linux và cụm 4 node cô lập L2 Bridge `ip netns` (`10/10` kịch bản vật lý/mạng đạt); chưa chạy trên 2–4 laptop vật lý rời qua Wi-Fi/router ngoài (có sẵn `scripts/multi-node-lab/physical-lan-laptop-kit.ps1`). IDE phải Save; PeerCode không đọc buffer chưa lưu.
