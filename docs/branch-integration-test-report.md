# PeerCode 1.2 — báo cáo kiểm thử tích hợp nhánh

Ngày: 03/10/2026. Phạm vi đã rút gọn theo yêu cầu: không phân tích API/OpenAPI/consumer contract và không build dự án người dùng.

## Các gate đã đạt

| Chặng | Kiểm chứng |
|---|---|
| 14 | Nhận diện root/branch/upstream/dirty, detached/unborn; index/HEAD giữ nguyên |
| 15 | Hai nguồn khác HEAD/cùng branch label, registry SQLite/restart, profile lock |
| 16 | Bốn nhánh ghép sạch, sáu cặp preflight; conflict/resolution/pending và HEAD/index/ref invariant |
| 17 | Staged khác disk, create/delete, CRLF/attributes, scope PARTIAL, chuyển nhánh, checkpoint immutable |
| 18 | Head tải bundle TLS; guest nhận bản tích hợp sạch, xem history/report; JavaFX đổi mode và render đủ tab |
| 19 | Bốn JVM discovery thật; Save burst, đổi nhánh, head restart/cổng mới, offline draft, conflict/resolution; fault/budget/recovery |
| 20 | Full regression; app-image Windows 1.2, native launcher và bundled-runtime smoke đều đạt |

Full verify: **60/60**, không failure/error/skipped. Stress nền LAN: **5/5**. Sau sửa lỗi header tab khi chuyển mode, UI smoke được chạy lại và đạt. Tổng case riêng biệt: **65**, không tính test chạy lại nhiều lần thành case mới.

## Bằng chứng chính

- FourBranchProcessTest: bốn process độc lập với bốn checkout/nhánh; P2P bundle và LAN discovery. Head ghép đủ bốn checkpoint; guest tải bản có saved draft.
- Burst 8 vòng cập nhật hai nguồn; chuyển nhánh feature/switched.
- Head khởi động lại giữ fingerprint/session, đổi endpoint; draft khi offline được đưa vào lượt mới.
- Conflict giữa B/C được giải quyết trong vùng tích hợp; cả hai source vẫn giữ code riêng.
- Index source so trước/sau không đổi, ngoại trừ thao tác checkout chủ động của fixture được lấy mốc lại.
- BranchFaultTest: rollback generation, payload mutation, owner mismatch, source cap, capture restart, unrelated history, corrupted bundle, rename/modify, directory/file, quota, manifest và interrupted recovery.
- RepositoryIntegrationTest kiểm tra HEAD/branch/index của cả bốn source.
- DesktopSmokeTest xác nhận mode tích hợp mặc định, sáu tab hiển thị; mode cũ bảy tab; chụp scene thực.

Evidence tại target/qa/desktop.png, invitations.png, four-branch-report.md và target/surefire-reports.

## Kiểm chứng bản đóng gói Windows

- Native launcher PeerCode.exe mở được và tiếp tục chạy sau 3 giây; bằng chứng tại target/package-smoke/launcher-smoke.txt.
- Runtime Java đi kèm chạy được phiên đồng bộ cũ và truyền TLS với các kích thước 1 KiB, 100 KiB, 1 MiB, 10 MiB; mỗi kích thước ba lượt và nội dung đều được xác minh.
- Runtime đi kèm chạy được phiên tích hợp nhánh: trạng thái CLEAN, tích hợp 1/1 nguồn và xuất Markdown; bằng chứng tại target/branch-package-smoke-ready/branch-runtime-smoke.txt. Bài smoke chờ tín hiệu READY rồi chờ kết quả merge trước khi kết luận.
- JAR trong app-image có SHA-256 trùng JAR được build. Bài bốn JVM dùng môi trường phát triển; smoke runtime đóng gói kiểm tra một head, không được tính là thử nghiệm bốn máy vật lý.

## Phạm vi môi trường

Một Windows host với các JVM/process độc lập và UDP/TLS thật. Chưa nghiệm thu nhiều máy vật lý, firewall elevated, router/AP isolation, mọi biến động adapter hoặc VM sạch. Không có kết luận về tương thích API/build vì không chạy các phép kiểm tra đó.

Bản đầu dùng target tổ tiên chung và nguồn head/developer; observer/ownership chi tiết vẫn ở mode đồng bộ cũ. Linked worktree, sparse, submodule, source symlink, LFS/custom filter chưa thuộc support chính thức. Lịch sử giữ gần 10 run; bundle/object không tự GC toàn bộ, budget cache 5 GiB là budget ứng dụng.
