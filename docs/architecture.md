# Kiến trúc triển khai

PeerCode là ứng dụng Java 21/JavaFX chạy cạnh IDE. Domain không phụ thuộc UI. Mỗi project có profile độc quyền trong .peercode; không cho hai runtime cùng ghi một profile.

## Luồng dữ liệu

IDE Save → watcher recursive/debounce → snapshot SHA-256 → working state/outbox → coordinator CAS → event/head → peer tải blob trực tiếp từ author hoặc approved holder → Inbox → Review/Apply.

Coordinator chỉ nhận metadata: session, membership, policy, revision, hash, size và event. Coordinator cũng là một peer; source không được relay qua control RPC. Data server chỉ phục vụ hash đã thuộc revision được chấp nhận cho thành viên đang active.

## Các lớp và source

- domain/model: path chuẩn hóa NFC, hash, revision, proposal và trạng thái workspace.
- workspace, git: baseline raw bytes, ignore scope, Git compatibility.
- storage: content-addressed blob store và SQLite state cục bộ.
- transfer: persistent certificate identity, TLS 1.3 mTLS, pinning, bounded frames, verified raw transfer.
- session: discovery UDP, control client/server, transactional coordinator store.
- sync: working/known/applied, durable outbox, watcher, backup/journal và recovery.
- conflict: JGit three-way merge và retained resolution candidates.
- runtime: session lifecycle, catch-up, reconnect, authorization, Git guard, checkpoint readiness.
- PeerCodeApplication, DesktopLauncher: JavaFX UI và native package entry point.
- PeerCodeCli, demo: ba process thật và benchmark; src/test là kiểm chứng tích hợp.

## Trạng thái bền vững

workspace.db lưu known head, applied base, working snapshot, outbox immutable, conflict và apply journal. coordinator.db lưu membership, policy versions, heads/revision history, proposal outcome và event sequence. Blob raw bytes ở blobs; source không nằm trong SQLite.

Revision không lùi khi replay hoặc ACK cũ tới trễ. Proposal retry giữ ID và payload; cùng ID khác payload bị từ chối. CAS so expected revision/hash/base và policy version trong một transaction; tombstone vẫn có revision.

Apply kiểm tra disk hiện tại vẫn bằng applied base. Backup lấy từ snapshot đã xác minh; stage cùng filesystem, journal PREPARED, recheck preimage, move, verify postimage rồi cập nhật ledger. Khi local đã đổi, apply dừng và giữ conflict. Recovery không ghi đè bytes không nhận diện.

## Quyền và session

ADMIN quản lý membership/policy, DEVELOPER publish theo rule, OBSERVER chỉ đọc. ADMIN cũng phải có write rule. Longest-prefix thắng, default deny; root rule ban đầu cấp cho người tạo. Duyệt peer bằng fingerprint cert, không tin tên/ID tự khai. Baseline commit/digest/scope phải khớp.

Discovery chỉ giúp tìm IP/cổng, không tạo trust. Coordinator phải được pin riêng. TLS proof-of-possession xác thực peer; pending chỉ được INFO/JOIN. Session UUID nằm trong RPC. Coordinator ngừng thì publish ngừng; giữ draft và retry có backoff.

## Giới hạn và vận hành

Snapshot tối đa 10 MiB; 10.000 file; blob active tối đa 512 MiB; budget state 1 GiB; control metadata 256 KiB; data control 16 KiB. Budget state là kiểm tra ứng dụng, không phải OS disk quota: temp/SQLite/external writes có thể tạm vượt. Merge text tối đa 1 MiB, UI chỉnh result tối đa 256 KiB; binary/large-text giữ nguyên snapshot hoặc chọn version.

Git HEAD/branch/index hoặc ignore scope đổi sẽ yêu cầu pause/new session. Git submodule, sparse checkout, nested repo, LFS pointer chưa materialize, symlink/junction không thuộc phạm vi MVP. Live nested repo chặn scan để tránh tạo draft xóa giả.

Không tự GC history. Archive phiên cũ giữ identity, source và Git, di chuyển state phiên vào .peercode/archives. Log chỉ metadata, bounded/rotating.

## LAN/onboarding 1.1

NetworkEnvironmentService liệt kê IPv4/interface; listener wildcard và advertised endpoints tách riêng. TCP control/data/artifact tự cấp port. AppDiscoveryService sống theo app, multicast + directed broadcast + query/unicast reply, bounded 1.200-byte messages và TTL cache 10 s.

RepositorySetupService dùng repo sẵn có đúng origin hoặc clone public GitHub vào owned staging. BootstrapService xuất self-contained Git bundle tại frozen base, cấp identity-bound grant; ArtifactTransferService stream bundle/base blobs trên TLS listener riêng. Guest dựng Git và raw manifest, COMPLETE_JOIN rồi catch-up accepted heads; source tiếp theo vẫn Review/Apply. Git bundle chứa Git history, không chịu ignore scope của working snapshot.

Automatic guest giữ session UUID/pin; rediscover endpoint mới từ beacon rồi pinned INFO/JOIN; endpoint generations không rollback. Head identity/database không đổi khi restart. Phiên mới open enrollment và root shared-write; phiên cũ giữ manual mode.

## Tích hợp nhánh 1.2

BRANCH_INTEGRATION có runtime/control endpoint riêng; không thay cùng-base CAS/Git guard của WORKSPACE_SYNC. Chọn checkout hiện có, đọc branch/HEAD/upstream/status, cho phép dirty và khác commit. Profile lock/identity dùng .peercode; cache thực ở LOCALAPPDATA/PeerCode/branches/<workspace-hash>.

CheckpointCaptureService đọc saved bytes hai lần, so Git guard; chuẩn hóa EOL bằng JGit attributes. Synthetic commit có parent HEAD thật, chỉ ghi vào bare repository riêng; index/refs/source không stage/reset/stash/commit. Checkpoint persisted giữ ID khi restart không đổi input.

Registry SQLite key theo cert/workspace, generation không rollback. Head nhận bundle verified qua TLS artifact plane, freeze inputs, tính target tổ tiên chung, preflight từng cặp rồi merge tuần tự bằng JGit RECURSIVE trong run repository. Conflict giữ prefix và pending; resolution chỉ áp exact run hiện tại. Run manifest/history/report là bounded metadata files; latest queue chỉ chạy một job.

Guest đọc báo cáo/history qua pinned control và tải clean preview bundle vào cache riêng. Source chuyển nhánh/commit/Save tạo input mới; head restart giữ phiên và nguồn, orphan RUNNING thành INTERRUPTED. Cache budget 5 GiB ở mức ứng dụng, giữ gần 10 run; không GC toàn bộ bundles/objects.

Không có build/API analysis theo yêu cầu rút gọn. Mode mới dùng head/developer đơn giản; observer/ownership chi tiết còn ở mode đồng bộ cũ. Chi tiết và gate: branch-integration-quickstart.md, branch-integration-test-report.md.

## Rà soát và desktop 1.3

SessionLifecycle quản lý kết nối/hủy/đóng trên worker, sở hữu runtime và loại callback muộn. Hai trang Phiên làm việc/Kết quả ở cả hai mode; chức năng phụ dùng menu/dialog theo ngữ cảnh. PreviewText chỉ cho sửa đầy đủ UTF-8 có giới hạn, bảo toàn CRLF và chặn marker; WorkspaceScopePreview chỉ đọc scope.

Ledger rescan dùng transaction/batch atomic. Draft/bundle read bị chặn theo bytes thực tế. Input key xác định theo nguồn/checkpoint; manifest immutable và kiểm tra tiến độ/key. Conflict metadata bounded nhưng Git index giữ đầy đủ. Resolve/preview/cleanup được serialize với job tích hợp, kiểm tra run hiện tại. Guest preview import vào staging trước khi publish nguyên tử. Lỗi capture/publication công bố trong report và có retry; Git merge thất bại ngoài CONFLICTING là BLOCKED.

Kết quả và giới hạn tại [review-modernization-report.md](review-modernization-report.md).

## Tự bầu Head peer mới 1.5 / 1.5.1

- `HeadElectionCoordinator` quản lý máy trạng thái (`LEADER`, `CANDIDATE`, `FOLLOWER`), pha thăm dò không tăng `term` (`onPreVoteRequest`, `recordPreVoteFailure`), `term`, `leaderTerm`, `votedTerm`/`votedFor`, `quorumSize()` và danh sách thành viên hợp lệ theo fingerprint chứng chỉ SHA-256 (`isKnownMember`).
- Mọi peer trong phiên `BRANCH_INTEGRATION` đều mở `BranchControlServer` trên cổng OS tự cấp (`controlPort`, lưu trong bảng `sources.control_port` của `registry.db`) để tiếp nhận `VOTE_REQUEST`, `LEADER_ELECTED` và `HANDOFF` khi Head hiện tại sập đột ngột.
- Trạng thái bầu cử và roster được lưu bền vững nguyên tử vào `election.bin`; thông số `term` và `last_run_gen` được ghi trong `session_meta` của `registry.db` và tách khóa ghi file (`electionFileLock`) khỏi chu kỳ `tick()` để phản hồi phiếu không bị nghẽn khóa I/O mạng.
- UI (`PeerCodeApplication`) hiển thị nhãn kỳ điều phối (`Kỳ #N`) khi `term > 1` và cung cấp **Tùy chọn → Chuyển quyền điều phối…** gọi RPC `HANDOFF` cho phép bàn giao vai trò có kiểm soát ở cả phiên từ 2 peer trở lên.
