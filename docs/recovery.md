# Vận hành và phục hồi

- IDE phải Save trước khi đồng bộ. PeerCode không đọc hoặc bảo vệ buffer chưa lưu; trước Apply/Merge hãy kiểm tra buffer của IDE.
- Đóng ứng dụng không mất draft/outbox/known head. Mở lại cùng folder và chọn create/join với cùng identity/binding để resume. Coordinator dùng lại database và certificate; người join dùng pin cũ.
- Coordinator offline: peer giữ bytes và outbox; giao diện hiện reconnect. Khi coordinator lên lại, heartbeat/catch-up/retry tiếp tục. Không tạo session mới chỉ vì mất kết nối.
- Sau Git commit/checkout/staging hoặc scope thay đổi, dừng phiên. Dùng Settings → phiên mới/archive để lưu phiên cũ, rồi tạo/join từ baseline mới giống nhau. Archive giữ source, Git và identity.
- Backup nằm trong .peercode/backups; journal trong workspace.db; result bị stale được giữ cùng provenance trong conflict/resolution history.
- PREPARED recovery: target nhận diện được thì khôi phục preimage verified và giữ target candidate; bytes khác hoặc backup hỏng thì không ghi đè, đánh dấu review. Đọc Conflict Center/Activity trước xử lý.
- Không xóa .peercode khi đang chạy. Sao lưu toàn bộ folder khi ứng dụng đã đóng nếu cần kiểm chứng/khôi phục. Chưa có garbage collection; archive/history làm tăng dung lượng.
- Hai runtime cùng folder bị chặn bằng profile lock. Mỗi peer demo cần một clone riêng.
- Firewall cho phép TCP control (mặc định 45455), TCP data đã chọn và UDP discovery 45454 trong LAN. Có thể manual join nếu discovery không hoạt động. Chọn IPv4 LAN có thể truy cập từ máy khác, không dùng loopback cho demo nhiều máy.

## Phiên tự động 1.1

Control/data/artifact ports tự cấp; app-image có helper rule theo executable cho TCP/UDP trên Private LAN. Dịch vụ discovery tìm lại cùng UUID/pin khi head đổi port/IP. Không chuyển sang head khác chỉ vì mất kết nối.

Onboarding ở sibling .<folder>.peercode-onboarding có journal/attempt lock và identity. Khi hủy, target chưa promote được giữ nguyên; thử lại cùng target/session để tái dùng identity/artifacts verified. Container được dọn sau khi runtime hoàn tất. Clone GitHub bị gián đoạn tải lại từ đầu trong staging owned.

Sau promote nhưng catch-up chưa xong, target là Git repo thật; mở lại cùng folder để tiếp tục initialPending. Nếu người dùng sửa source trước khi hoàn tất, giữ source; chuyển sang Review trong Settings sau manual join để tự xử lý thay đổi. Archive phiên mới bao gồm bootstrap grants/bundle để không dùng nhầm cache phiên cũ.

## Failover và chuyển quyền Head trong Tích hợp nhánh 1.5 / 1.5.1

- Khi Head đột ngột mất kết nối ở chế độ **Tích hợp các nhánh** với ít nhất 3 thành viên (`N >= 3`), các thành viên còn lại giữ danh sách `sources` và `controlPort` cục bộ trong `election.bin`. Sau ~8 giây không liên lạc được Head (sau bước rediscover ngắn), ứng viên thực hiện thăm dò `PRE_VOTE_REQUEST` qua mTLS; chỉ khi thấy đủ `floor(N/2) + 1` đồng ý mới tăng `term` và gửi `VOTE_REQUEST` để tránh kẹt nhiệm kỳ nếu bị cô lập ở cụm thiểu số. Bên đạt đủ đa số phiếu tự động trở thành Head mới (`term + 1`), mở `registry.db` từ snapshot nguồn có generation cao nhất và tiếp tục đánh số `run generation` kế tiếp (`last_run_gen + 1`).
- Khi Head cũ khởi động lại hoặc kết nối lại LAN (`resume` hoặc `tick()` phát hiện beacon/RPC có `term` cao hơn), nó tự hạ vai trò về thành viên (`GUEST`), thu hồi beacon cũ và đồng bộ về Head đương nhiệm mà không gây xung đột hai Head.
- Với phiên chỉ có 2 thành viên (hoặc khi Head cần thoát có kế hoạch), Head dùng **Tùy chọn → Chuyển quyền điều phối…** (`HANDOFF`) để bàn giao trạng thái và danh sách nguồn trực tiếp trước khi rời phiên. Phiên 2 peer không tự bầu khi Head sập đột ngột nhằm tránh split-brain.
