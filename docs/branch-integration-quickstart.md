# PeerCode 1.5.1 — hướng dẫn tích hợp nhánh

Giao diện mới chỉ có **Phiên làm việc** và **Kết quả**; [hướng dẫn đầy đủ](modern-desktop-quickstart.md).

## Mở phiên

- Mở PeerCode.exe; giữ chế độ **Tích hợp các nhánh**.
- Chọn folder Git đang code. Có thể chọn thư mục con; ứng dụng nhận diện Git root.
- URL GitHub được điền từ origin khi có thể; nếu chưa có, nhập URL của dự án.
- Nhấn **Mở phiên**. Nếu LAN đã có phiên tích hợp cùng dự án, ứng dụng tham gia phiên đó.
- Mỗi máy dùng một checkout riêng và được phép đang ở nhánh khác nhau.

Người được mời mở app → chọn phiên trong cửa sổ LAN → **Tham gia** → chọn folder Git hiện có. Không cần nhập IP/cổng. Folder trống thuộc quy trình **Đồng bộ workspace** cũ, không dùng để tham gia chế độ tích hợp mới.

## Xem và xử lý kết quả

**Phiên làm việc:** mỗi dòng là peer + workspace; hai người cùng tên nhánh vẫn giữ nguồn riêng. Head dùng ô đánh dấu để chọn nguồn.

**Kết quả:** mốc tổ tiên chung, số nguồn đã ghép, conflict và phần mở rộng đối chiếu từng cặp. Báo cáo trong Tùy chọn ghi danh sách checkpoint đóng băng; nếu bước giữa có conflict, các bước sau ở trạng thái chưa ghép.

- Sửa code bằng IDE rồi Save: checkpoint mới làm lượt cũ stale, head tự chạy lượt mới.
- Head có thể chọn conflict → **Giải quyết file** → giữ bản đã ghép, nhận nguồn, chỉnh text hoặc xóa file. Resolution chỉ sửa repository tích hợp; lượt đã có input mới không nhận resolution.
- **Mở bản tích hợp:** head mở vùng riêng; guest tải bundle bản sạch qua TLS vào cache riêng.
- **Tùy chọn → Xuất báo cáo Markdown:** lưu lượt hiện tại; **Lịch sử tích hợp** xem tối đa 10 lượt gần nhất.
- **Tùy chọn → Tích hợp lại:** yêu cầu chạy lại cả khi input không đổi.

Tất cả thao tác này không tự checkout/pull/reset/stash/commit/push trong repository đang code. Không tự merge vào main. File chưa Save trong IDE không có trong checkpoint. Chương trình không chạy build hoặc kiểm tra API.

## Trạng thái

- CLEAN: toàn bộ checkpoint trong lượt đã ghép; không đồng nghĩa build/API đúng.
- CONFLICT: còn conflict; commit hiện tại chỉ là prefix đã ghép.
- BLOCKED: lịch sử không liên quan, object/mode không hỗ trợ hoặc lỗi Git khác.
- WAITING_ARTIFACT: chưa tải được checkpoint; retry có backoff.
- INTERRUPTED: lượt bị ngắt; head khởi động lại giữ lịch sử và tạo lượt phù hợp.
- Có input mới: kết quả vẫn gắn với checkpoint cũ.
- PARTIAL trong scope: một số tracked change nằm ngoài phạm vi chia sẻ; không coi đã lấy toàn bộ workspace.

## Cache và phạm vi

Source chỉ dùng .peercode để giữ identity và khóa profile. Git checkpoint, registry SQLite, lượt tích hợp và preview ở:

%LOCALAPPDATA%/PeerCode/branches/<workspace-id>/

Bundle tối đa 256 MiB; draft file 10 MiB, tổng draft 64 MiB; tối đa 8 nguồn. Cache budget kiểm tra ở mức ứng dụng 5 GiB, không phải OS quota. Run cũ được thu dọn theo lịch sử 10 lượt; bundle/object cache không tự GC toàn bộ, khi đầy cần dọn cache sau khi đóng app. Không xóa .peercode identity nếu muốn giữ nhận diện peer.

Bản hiện tại dùng mốc tổ tiên chung của các committed HEAD, merge theo source ID cố định, và tự bầu Head mới bằng đa số quorum (`floor(N/2) + 1`) khi phiên có từ 3 peer trở lên hoặc chuyển quyền chủ động (**Tùy chọn → Chuyển quyền điều phối…**) từ 2 peer trở lên. Chưa có target-ref tùy chỉnh, observer/ownership chi tiết cho mode mới, distributed build hoặc AST/API analyzer; phiên 2 peer không tự bầu khi Head sập đột ngột để tránh split-brain. Quyền module/observer và coordinator cố định của chế độ đồng bộ cũ vẫn giữ nguyên.

Detached HEAD, repository chưa commit, linked worktree, sparse checkout, submodule, symlink và LFS chưa materialize không được đưa vào lượt tích hợp. Merge/rebase đang thực hiện sẽ chờ Git ổn định. Custom filter/encoding không được dùng để tạo saved-draft checkpoint.

Đã kiểm chứng đa JVM 4 tiến trình trên một máy Windows (failover + fencing Head cũ + handoff 2 peer) và kiểm chứng đa HĐH (Windows 11 ↔ Linux WSL 2) + cụm 4 node L2 Bridge `ip netns` (`10/10` kịch bản vật lý/mạng đạt); nghiệm thu nhiều laptop vật lý rời còn cần chạy thêm qua [physical-lan-laptop-kit.ps1](../scripts/multi-node-lab/physical-lan-laptop-kit.ps1).
