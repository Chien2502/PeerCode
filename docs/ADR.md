# Quyết định triển khai so với blueprint

1. **MVP Hybrid P2P cố định coordinator.** Không mở rộng CRDT/election/Internet. Source đi trực tiếp, authority chỉ metadata.
2. **Binary bounded codec thay JSON/Jackson.** Dùng contract frame versioned của chặng 3, strict UTF-8, field/frame caps; không cần thêm serializer. Protocol được mô tả trong transfer-protocol.md.
3. **Enrollment dựa trên mTLS proof-of-possession.** TLS transcript và certificate key chứng minh identity; fingerprint pin + admin approval thay challenge/signature ứng dụng riêng. UDP không cung cấp trust.
4. **Review/Apply là mặc định.** Auto-publish saved draft có quyền, nhưng incoming không tự ghi source. Own-write suppression bằng hash/applied state, không bỏ sự kiện theo khoảng thời gian.
5. **Crash recovery bảo toàn dữ liệu.** PREPARED không mặc nhiên coi move là completed; rollback từ backup verified khi nhận diện target, giữ target thành candidate. Nếu bytes khác/backup hỏng, giữ source và yêu cầu review.
6. **ADMIN không vượt ownership.** Role quản trị và quyền ghi tách riêng; root creator rule tường minh, longest prefix, default deny.
7. **Full snapshots có caps.** 10 MiB/file, 10.000 file, 512 MiB active blobs, 1 GiB application budget. Chưa GC history/archives; không cam kết hard disk quota.
8. **UI giới hạn editor result.** Merge UTF-8 text tới 1 MiB, chỉnh result tới 256 KiB. Raw snapshots/binary chọn version vẫn được bảo toàn. CRLF/no-final-newline có test; chỉnh nội dung thủ công dùng convention newline candidate.
9. **Windows app-image có runtime.** jlink giữ keytool và crypto modules; jpackage app-image không cần WiX. Chưa có MSI, signing hoặc auto-update.
10. **Checkpoint advisory.** Đã báo readiness theo event sequence và trạng thái workspace; chưa khóa tất cả peer để commit nguyên tử. Barrier/reservation thuộc phần mở rộng.
11. **Kiểm chứng local thật.** Ba JVM riêng và native desktop trên một Windows host; benchmark loopback. Không coi đó là benchmark ba máy LAN hoặc clean-VM certification.

## Nâng cấp 1.1

- Discovery multicast/broadcast/query sống theo app; rendezvous UDP cố định, ports TCP tự cấp. Không phụ thuộc Bonjour hoặc Internet để tìm head.
- Head mới open enrollment và shared root rule để guest chọn tham gia một lần; phiên cũ không đổi approval/policy. TOFU/pinning tự xử lý từ phiên người dùng chọn.
- Bootstrap có identity-bound grant riêng, Git bundle self-contained tại frozen base và raw baseline overlay; branch guest peercode-session, origin GitHub. Bundle history không được lọc bởi .peercodeignore.
- Artifact TLS listener riêng dùng port tự cấp, tối đa 2 transfers, bundle 256 MiB, staging 2 GiB. SOURCE_BLOB vẫn 10 MiB. Không truyền bundle qua coordinator metadata.
- Initial accepted heads được materialize cho target mới, sau đó quay lại Review/Apply. Dirty workspace cũ không auto overwrite.
- Restart head không giữ port nhưng giữ UUID/pin/database. Rediscovery pinned INFO/JOIN; không leader election hoặc merge hai phiên cùng URL.
- Partial artifact download retry từ đầu; completed artifact reuse, identity/journal preserved. Sau promote success dọn owned container.

## ADR — Branch integration 1.2, phạm vi rút gọn

- Mode BRANCH_INTEGRATION tách khỏi WORKSPACE_SYNC; không bỏ Git/base/scope guards cũ.
- Identity/profile lock ở source metadata; các ghi Git chỉ ở private cache. Đầu vào HEAD + saved draft, raw manifest được xác minh lại trước publish.
- Registry SQLite khóa theo peer/workspace; generation/idempotency; bundle TLS giới hạn 256 MiB.
- Target suy ra từ tổ tiên chung của committed heads để luồng chỉ cần folder+URL. Merge JGit RECURSIVE theo source ID, preflight từng cặp, conflict giữ prefix/pending.
- Run immutable input, history/Markdown, resolution trong exact run, latest queue một worker và stale tracking. Restart giữ checkpoint IDs, đánh dấu orphan interrupted.
- Bỏ build/type checking/OpenAPI/API compatibility theo yêu cầu người dùng. Mode mới không thêm observer/module ownership nâng cao; mode cũ giữ quyền đầy đủ.
- Budget cache ứng dụng 5 GiB, lịch sử gần 10 run, không tự GC tất cả Git objects/bundles; nhiều merge base/linked worktree chưa support chính thức.

## ADR — Desktop và tính nhất quán 1.3

- Giữ hai trang chính cho cả hai mode; đưa công cụ phụ vào menu/dialog theo ngữ cảnh. Không loại bỏ quyền, backup hoặc lịch sử của mode cũ để giảm số trang.
- SessionLifecycle sở hữu runtime; cancel/disconnect không nhận kết quả muộn và không chặn JavaFX thread. Snapshot UI chỉ áp cho thế hệ kết nối hiện tại.
- Rescan ledger atomic theo transaction. File draft đọc bounded và tính budget theo bytes thật; manifest immutable/key xác định theo nguồn.
- Metadata conflict bounded; index Git giữ toàn bộ conflict và UI xử lý theo nhóm. Chỉ CONFLICTING cho phép resolve, trạng thái Git lỗi khác là BLOCKED.
- Guest preview công bố sau staging hoàn tất; resolve/preview/cleanup serialize với worker. Lỗi runtime phải hiện trong report và có retry thay vì giữ CLEAN khó hiểu.
- Không thêm phân tích API/build hoặc thay đổi phạm vi chia sẻ đã thống nhất; giữ nguyên coordinator cố định ở chế độ `WORKSPACE_SYNC` 1.1.

## ADR — Tự bầu Head peer mới 1.5 / 1.5.1

- Áp dụng Quorum Failover + Pha thăm dò Pre-Vote (`PRE_VOTE_REQUEST`) + Nhiệm kỳ đơn điệu (`term >= 1`, `leaderTerm`) + Fencing + Chuyển quyền chủ động (`HANDOFF`) cho chế độ mặc định `BRANCH_INTEGRATION`; không làm thay đổi hợp đồng coordinator cố định của `WORKSPACE_SYNC`.
- Ngưỡng đồng thuận đa số tuyệt đối `quorum = floor(N / 2) + 1` trên roster thành viên đã xác thực mTLS trong `election.bin` (chỉ bầu tự động khi `N >= 3`; phiên 2 máy dùng **Chuyển quyền điều phối…** để tránh split-brain).
- Sau `8 giây` mất liên lạc với Head (`peercode.failover.timeoutMs`), follower phát thăm dò `PRE_VOTE_REQUEST` trước khi tăng `term` (ngăn phình nhiệm kỳ gây livelock ở cụm thiểu số khi chia cắt mạng đối xứng); chỉ khi đủ đa số đồng ý mới gọi `beginCandidacy` và `VOTE_REQUEST(session, term)` qua TLS 1.3 mTLS, nâng cấp `PromoteToHead`, mở SQLite `registry.db` (`control_port` + `session_meta`), nối tiếp `generation` (`max(last_run_gen) + 1`) và quảng bá `LEADER_ELECTED`.
- Chống Split-Brain & Fencing: RPC kiểm tra `leaderTerm` của Head đang hoạt động và kèm gợi ý (`headPin`/`headHost`/`headControl`). Head cũ quay lại phát hiện quảng bá hoặc phản hồi `NOT_HEAD` / `STALE_TERM` / `VOTE_REJECTED` có `term` cao hơn sẽ tự rút beacon UDP, đóng `registry.db` và hạ vai trò về `GUEST`. `AppDiscoveryService` lập chỉ mục theo `session`, ưu tiên `(term DESC, generation DESC)` và chặn gói `HEAD_CLOSED` từ Head cũ.
