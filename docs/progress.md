# Tiến độ triển khai — 03/10/2026

Cả chặng 1–7 của MVP đã triển khai. Không áp dụng Dely theo yêu cầu người dùng.

| Chặng | Kết quả | Gate trước khi tiếp tục |
|---|---|---|
| 1 | Maven Java21, JavaFX, domain | 4 test |
| 2 | SQLite, verified blobs, raw baseline, Git/scope | 10 test + stress |
| 3 | TLS direct transfer, framed protocol, pinning | transfer/codec loopback |
| 4 | discovery, enrollment, membership/policy, CAS/event replay | 16 test tổng |
| 5 | watcher, durable outbox, Inbox, safe apply/recovery | 19 test tổng |
| 6 | three-way merge, conflict resolution, stale head | 21 test tổng |
| 7 | runtime/UI, reconnect, readiness, CLI/demo, Windows package | gate cuối trong test-report.md |

Sau từng gate, bổ sung regression tests khi kiểm tra sâu tìm thấy race/edge case: ACK cũ, simultaneous CAS, delete/recreate, nested repository, candidate mất khi stale head, corrupted transfer, và profile lock.

P1/P2 (CRDT, leader election, Internet relay, distributed barrier, GC) không thuộc phần hoàn thành MVP. Kiểm tra ba máy vật lý/VM sạch còn là nghiệm thu môi trường triển khai, không được ghi nhận như đã chạy.

## Nâng cấp LAN/onboarding 1.1

Chặng 8–13 đã triển khai và qua gate lần lượt 33/35/40/42/44/45 test. Gate cuối thêm 5/5 stress, native/bundled runtime smoke và public GitHub clone thật; kết quả tại [báo cáo LAN](lan-upgrade-test-report.md). Cửa sổ discovery mở cùng app; host folder+URL; guest chọn lời mời+folder; tự nhận Git từ head và rediscover khi cổng đổi.

## Tích hợp nhánh 1.2 — chặng 14–20

Đã implement phạm vi rút gọn: bỏ API/OpenAPI/build analysis. Nhận diện nhánh, đa HEAD registry, bundle TLS, synthetic saved checkpoints, private repository merge, conflict/pending/resolution, stale/history/Markdown và head recovery. Full regression 60/60; stress nền 5/5; UI đổi mode đã được chụp/render lại. Gate bốn JVM và giới hạn tại [báo cáo tích hợp nhánh](branch-integration-test-report.md).

App-image Windows 1.2 đã được đóng gói; native launcher, smoke đồng bộ/TLS và smoke tích hợp nhánh bằng Java đi kèm đều đạt. Gói được phát hành riêng để giữ nguyên các bản tải MVP/1.1 trước đó.

## Rà soát và giao diện 1.3 — 05/10/2026

Đã rà soát source, sửa vòng đời kết nối/shutdown, transaction snapshot, bounded draft/manifest, retry/report lỗi, preview staging, stale conflict và resource cleanup. Desktop còn hai trang ở cả hai mode, menu theo ngữ cảnh, editor bảo toàn bytes và cuộn được ở cửa sổ nhỏ. Full regression cuối 72/72, stress 5/5; bốn JVM và JavaFX thật đạt. Chi tiết tại [báo cáo review 1.3](review-modernization-report.md) và [hướng dẫn desktop mới](modern-desktop-quickstart.md).

App-image Windows 1.3.0 đã đóng gói; native launcher, workspace/TLS và branch integration bằng Java đi kèm đều đạt smoke. Phát hành ZIP/SHA-256 riêng, giữ nguyên gói tải cũ.

## Cải tiến theo phản hồi sử dụng — 14/10/2026

Đã triển khai các cải tiến ưu tiên cho resolver conflict, giữ ổn định lượt đang review, báo nguồn offline, lịch sử bền vững/có tìm kiếm, so sánh snapshot sạch, báo cáo HTML/Markdown, log SQLite có tìm kiếm/xuất, dự án gần đây và xuất kết quả sạch thành Git branch an toàn. Chi tiết phạm vi, giới hạn và bằng chứng tại [báo cáo triển khai cải tiến](practical-improvement-implementation.md) và [đề xuất ban đầu](practical-improvement-proposal.md).

Mã cuối qua `clean verify` **83/83**, stress **5/5**, smoke app-image workspace/TLS, smoke tích hợp nhánh `CLEAN 1/1`, và kiểm tra launcher Windows. Gói 1.4.0 được tạo riêng, không ghi đè phiên bản cũ.

## Tính dễ dùng và hướng dẫn trong ứng dụng — 22/10/2026

Đã bổ sung cửa sổ hướng dẫn offline **Trợ giúp · F1** (`HelpCenter`, `UserGuide`) gồm 9 chủ đề theo tác vụ, tìm kiếm tiêu đề/nội dung không phân biệt dấu tiếng Việt, trợ giúp theo ngữ cảnh tại trang Kết quả và hướng dẫn riêng trong cửa sổ giải quyết conflict. Đưa hai thao tác chính cho lượt `CLEAN` (**Mở bản tích hợp**, **Xuất nhánh sạch…**) ra trực tiếp trang Kết quả và bổ sung giải thích tác động ngay tại nơi chọn chế độ. Chi tiết tại [cải tiến tính dễ dùng](usability-and-in-app-guide.md).

Gate 22/10/2026 qua `clean verify` **85/85** (bổ sung `UserGuideTest` và mở rộng `DesktopSmokeTest`), kèm smoke app-image workspace/TLS (30 lượt/cỡ), smoke tích hợp nhánh và chụp kiểm tra ảnh giao diện resolver/hướng dẫn.

## Củng cố edge case và tái nghiệm thu đóng gói — 17–28/11/2026

Đã bổ sung xử lý các tình huống biên và test hồi quy tương ứng:

- **Checkpoint & merge (`CheckpointCaptureService`, `RepositoryIntegrationEngine`):** hỗ trợ chuyển đổi qua lại file ↔ thư mục trong saved draft (`SavedDraftTest`); chặn file/directory tree conflict sang trạng thái `BLOCKED` để tránh mất subtree và hỗ trợ resolve bằng thao tác xóa file (`BranchFaultTest`).
- **Resolver & text (`ConflictHunks`, `PreviewText`):** nhận diện đầy đủ marker diff3 (`|||||||`), khoảng trắng cuối `=======` và phát hiện unclosed marker (`ConflictHunksTest`, `PreviewTextTest`).
- **Nhật ký & chính sách phạm vi (`SessionEventLog`, `ProjectFilePolicy`):** chặn symlink trên đường dẫn SQLite log, tìm kiếm không phân biệt hoa/thường tiếng Việt Unicode (`SessionEventLogTest`), xử lý UTF-8 BOM trong `.peercodeignore` và các biến thể hoa/thường thư mục/file nhạy cảm (`Stage12StressSpec`).

Kiểm chứng lại trên mã nguồn cuối ngày 28/11/2026:

- `scripts/package-windows.ps1` (`.\mvnw.cmd -Pwindows-package clean verify` + đóng gói `1.4.0`): **88/88 tests, 0 failures, 0 errors, 0 skipped**, BUILD SUCCESS; toàn bộ `.class` đồng bộ thời gian với source và SHA-256 của `peercode-0.1.0-SNAPSHOT.jar` khớp với bản trong `target/dist/PeerCode/app/`.
- `.\mvnw.cmd -Dtest=Stage12StressSpec test`: **5/5 tests, 0 failures, 0 errors, 0 skipped** (tổng **93/93** ca độc lập giữa hai lệnh).
- Smoke app-image workspace/TLS (`scripts/smoke-windows.ps1 -BenchmarkIterations 30 -EvidenceName final-2026-11-28-package-smoke`): `NETWORK ACTIVE`, fixture `SYNCHRONIZED`, `PeerCode.exe` chạy ổn định sau 3 giây; benchmark loopback 30 lượt/cỡ (`349.132.800` bytes xác minh): `1 KiB` median `14,637 ms` (p95 `24,882 ms`), `100 KiB` median `15,035 ms` (p95 `28,143 ms`), `1 MiB` median `18,976 ms` (p95 `33,771 ms`), `10 MiB` median `70,129 ms` (p95 `80,823 ms`).
- Smoke app-image tích hợp nhánh (`scripts/smoke-branches-windows.ps1 -EvidenceName final-2026-11-28-branch-smoke`): `NETWORK ACTIVE`, `RUN ... CLEAN 1 1`, xuất báo cáo Markdown thành công.
- Đóng gói phát hành: `target/dist/PeerCode-1.4.0-windows-x64.zip` kèm `PeerCode-1.4.0-windows-x64.zip.sha256`.

Giới hạn chưa nghiệm thu: chưa thử nghiệm thực tế trên 2–4 máy vật lý trong mạng LAN thật hoặc Windows VM sạch (toàn bộ kiểm chứng nhiều peer chạy bằng nhiều JVM độc lập trên cùng máy Windows).

## Tự bầu Head peer mới (Quorum Failover) 1.5.0 — 28/11/2026

Đã triển khai tính năng tự bầu Head peer mới (Quorum Failover + Monotonic Term + mTLS Pin Fencing + Controlled Handoff) cho chế độ mặc định `BRANCH_INTEGRATION`, đồng thời giữ nguyên hợp đồng coordinator cố định của chế độ `WORKSPACE_SYNC` 1.1:

- **Lõi đồng thuận & giao thức (`HeadElectionCoordinator`, `SessionAdvertisement`, `AppDiscoveryService`, `BranchControlServer`):** trạng thái bầu cử `LEADER`/`CANDIDATE`/`FOLLOWER`, ngưỡng đa số `floor(N/2)+1` (`N >= 3`), nhiệm kỳ đơn điệu `term`/`leaderTerm`, giãn bước khởi ứng cử theo `candidateRank` kèm retry jitter, phát `VOTE_REQUEST` song song bằng virtual threads và cơ chế fencing theo `(term DESC, generation DESC)` tránh split-brain.
- **Runtime, lưu trữ & UI (`BranchIntegrationRuntime`, `BranchIntegrationStore`, `PeerCodeApplication`, `UserGuide`, `BranchIntegrationCli`):** mở `BranchControlServer` trên mọi peer (`sources.control_port`), lưu trạng thái bền vững (`election.bin`, bảng `session_meta`), nối tiếp `run generation`, **Tùy chọn → Chuyển quyền điều phối…** (`HANDOFF` hoạt động từ 2 peer) và hiển thị `Kỳ #N` trên thanh trạng thái.
- **Kiểm chứng chức năng & hồi quy:**
  - `.\mvnw.cmd -Pwindows-package clean verify` (`scripts/package-windows.ps1` đóng gói `1.5.0`): **94/94 tests, 0 failures, 0 errors, 0 skipped**, `BUILD SUCCESS` (bao gồm `HeadElectionTest` 4/4 và `BranchHeadFailoverProcessTest` 2/2: 4-JVM Head crash tự bầu + fencing Head cũ quay lại + bàn giao 2-peer handoff).
  - `.\mvnw.cmd -Dtest=Stage12StressSpec test`: **5/5 tests, 0 failures, 0 errors, 0 skipped** (tổng **99/99** ca độc lập giữa hai lệnh).
  - Smoke app-image workspace/TLS (`scripts/smoke-windows.ps1 -BenchmarkIterations 30 -EvidenceName final-2026-11-28-v150-package-smoke`): `NETWORK ACTIVE`, `SYNCHRONIZED`, `PeerCode.exe` ổn định; benchmark loopback 30 lượt/cỡ (`349.132.800` bytes xác minh): `1 KiB` median `9,980 ms` (p95 `31,705 ms`), `100 KiB` median `9,679 ms` (p95 `19,424 ms`), `1 MiB` median `13,218 ms` (p95 `23,625 ms`), `10 MiB` median `62,993 ms` (p95 `127,603 ms`).
  - Smoke app-image tích hợp nhánh (`scripts/smoke-branches-windows.ps1 -EvidenceName final-2026-11-28-v150-branch-smoke`): `NETWORK ACTIVE`, `ROLE HOST 1`, `RUN ... CLEAN 1 1`, xuất báo cáo Markdown thành công.
- **Đóng gói phát hành:** `target/dist/PeerCode-1.5.0-windows-x64.zip` kèm `PeerCode-1.5.0-windows-x64.zip.sha256` (chưa nghiệm thu đa máy vật lý trên mạng LAN thật hoặc Windows VM sạch).

## Vá Pre-Vote & Kiểm chứng đa máy 1.5.1 — 28/11/2026

Khi kiểm chứng đa máy qua chia cắt tường lửa `iptables` 2-vs-2 (**TC-05**), đã phát hiện lỗi *term-inflation livelock* khiến cụm thiểu số tự tăng `term` trong lúc bị cô lập và không tự hạ về `term #1` sau khi nối mạng. Bản **1.5.1** đã khắc phục triệt để:

- **Vá giao thức (`HeadElectionCoordinator`, `BranchIntegrationRuntime`, `HeadElectionTest`):** bổ sung pha thăm dò `PRE_VOTE_REQUEST` (`onPreVoteRequest`, `recordPreVoteFailure`) trước `beginCandidacy` (không tăng `term` nếu chưa đủ đa số đồng ý bầu), đồng bộ và đối soát `leaderTerm` trên `REGISTER`/`LIST` và trả kèm gợi ý `headPin`/`headHost`/`headControl` khi từ chối `STALE_TERM`.
- **Kiểm chứng hồi quy & đóng gói `1.5.1` (`scripts/package-windows.ps1`):**
  - `.\mvnw.cmd -Pwindows-package clean verify`: **95/95 tests, 0 failures, 0 errors, 0 skipped**, `BUILD SUCCESS` (`HeadElectionTest` `5/5`, `BranchHeadFailoverProcessTest` `2/2`, `FourBranchProcessTest` `1/1`, `TotalClasses=142`, `StaleClasses=0`, SHA-256 JAR khớp `524ECDA59B0F1418526128187F9C431BDB8C427153EE080FFF3E03B6BB0FE0E5`).
  - `.\mvnw.cmd -Dtest=Stage12StressSpec test`: **5/5 tests, 0 failures, 0 errors, 0 skipped** (tổng **100/100** ca độc lập giữa hai lệnh).
  - Smoke app-image `1.5.1` (`final-2026-11-28-v151-package-smoke` & `final-2026-11-28-v151-branch-smoke`): `NETWORK ACTIVE`, `SYNCHRONIZED`, `PeerCode.exe` ổn định, `Branch CLEAN 1/1`. Benchmark TLS 1.3 loopback (30 lượt/cỡ, `349.132.800` bytes xác minh): `1 KiB` median `13,683 ms` (p95 `23,155 ms`), `100 KiB` median `14,277 ms` (p95 `28,411 ms`), `1 MiB` median `19,113 ms` (p95 `24,966 ms`), `10 MiB` median `66,355 ms` (p95 `83,886 ms`).
- **Kiểm chứng đa HĐH & cụm 4 Node L2 Bridge (`docs/multi-machine-physical-test-report.md`):**
  - Chạy lại **TC-05 3/3 lượt liên tiếp PASS** (`termC=1, termD=1; healed -> single Head A CLEAN 4/4`).
  - Toàn bộ **10/10 bộ kịch bản vật lý/mạng** (**11/11** tình huống con: Cross-OS Windows 11 ↔ WSL 2 Linux `TC-01A/B`, 4-node L2 discovery `TC-02`, rút cáp `eth0 down` failover `TC-03`, cắm lại dây fencing `TC-04`, chia cắt 2-vs-2 `TC-05`, `tc netem` mất 5% gói `TC-06`, chặn UDP `45454` + manual join `TC-07`, đổi IP sống `TC-08`, handoff 2 node + rút cáp `TC-09`, conflict + truyền `5 MiB` SHA-256 `TC-10`) đều **ĐẠT 100%**.
- **Đóng gói phát hành:** `target/dist/PeerCode-1.5.1-windows-x64.zip` kèm `PeerCode-1.5.1-windows-x64.zip.sha256` (nghiệm thu 2–4 laptop vật lý rời dùng [physical-lan-laptop-kit.ps1](../scripts/multi-node-lab/physical-lan-laptop-kit.ps1)).
