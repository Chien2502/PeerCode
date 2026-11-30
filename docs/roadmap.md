# Roadmap triển khai

## Chặng 1 — Nền tảng dự án

- Maven, Java 21, JavaFX shell và test domain.
- Model path, hash, revision, file head, workspace state và proposal contract.
- Tài liệu architecture/roadmap/progress.

## Chặng 2 — Lưu trữ và snapshot

- SQLite migration, blob store theo SHA-256, baseline manifest.
- Kiểm tra path/ignore, scope project và Git compatibility read-only.
- Test restart, raw bytes, path safety và quota.

## Chặng 3 — Direct peer transfer

- TLS identity/pinning, length-prefixed control frame và raw blob transfer.
- Hash/size verification, limits, cancel/retry và metrics bytes theo peer.
- Hai process loopback trao blob trực tiếp.

## Chặng 4 — Session Hybrid P2P

- UDP discovery và manual join.
- Coordinator cố định: membership, approval, policy, metadata event log và CAS revision.
- Replay/catch-up và retry proposal idempotent.

## Chặng 5 — Đồng bộ workspace

- WatchService recursive, debounce, rescan và outbox/inbox.
- Create/modify/delete theo full snapshot; Review/Apply mặc định.
- Backup, journal và own-write loop suppression theo hash.

## Chặng 6 — Conflict và quyền module

- Ownership policy; coordinator validation.
- Three-way merge qua JGit adapter, conflict records và Conflict Center.
- Delete/modify, add/add, binary và stale-head workflow.

## Chặng 7 — Hoàn thiện và demo

- Dashboard, peer/activity UI, reconnect/recovery và packaging Windows.
- Harness ba peer, fault tests, benchmark LAN và script demo/report.

Không đưa CRDT, leader election, NAT traversal, Internet relay, AST/LSP hoặc extension IDE vào MVP nếu chưa hoàn tất các chặng trên.

## Nâng cấp LAN — chặng 8–13

Xem [kế hoạch tự thiết lập LAN và Git onboarding](lan-auto-onboarding-plan.md): nhận diện mạng/cổng tự động, discovery chạy khi mở app, lời mời phiên, nhận repository từ head, reconnect và đóng gói. Mỗi chặng có test gate trước khi triển khai chặng kế.

Implementation và giới hạn nghiệm thu: [báo cáo LAN](lan-upgrade-test-report.md).

## Tích hợp nhánh — chặng 14–20

Đã triển khai theo [phạm vi rút gọn](branch-integration-implementation.md). Không build/analyze API của dự án người dùng. Có nhận diện checkout, immutable saved checkpoint, phiên đa HEAD qua TLS/LAN, repository merge riêng, conflict/pending, UI/history/report, recovery/stress và Windows package 1.2.

[Hướng dẫn](branch-integration-quickstart.md), [gate và giới hạn](branch-integration-test-report.md). Các tiện ích target-ref tùy chỉnh/observer chi tiết của mode mới là hướng mở rộng; không thuộc luồng tích hợp tự động hiện tại.
