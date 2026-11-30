# Kết quả gate cuối — 03/10/2026

- Build: Windows, Temurin 21.0.4+7, Maven Wrapper 3.9.9.
- `scripts/package-windows.ps1`: BUILD SUCCESS; **30 tests, 0 failures, 0 errors, 0 skipped**; tạo JAR/runtime/app-image.
- `scripts/smoke-windows.ps1`: thành công. Bundled JVM tạo Git fixture, tạo identity bằng bundled keytool, mở session và trả NETWORK ACTIVE. Native PeerCode.exe còn chạy sau 3 giây; đóng đúng process thử nghiệm.
- JavaFX test tạo cửa sổ/7 tabs thật; ảnh scene tại desktop.png, đã xem trực quan.
- Stress suite Stage12StressSpec: 5 ca, gồm 2.000 file và 32 tác vụ/8 luồng/8 blob stores. Kết quả XML đi kèm.
- Ba-process integration trong gate dùng A/B/C JVM độc lập trên cùng host, coordinator restart cùng certificate/database; B→C transfer được xác nhận qua activity, source không đổi trước Apply.

## Benchmark runtime đi kèm

30 lượt mỗi kích thước; TLS 1.3 mTLS loopback + SHA-256 verified storage. Thời gian dưới đây là median/p95, không gồm enrollment/coordinator/watcher/review.

| Snapshot | Median ms | P95 ms | Verified received bytes |
|---|---:|---:|---:|
| 1 KiB | 10.831 | 30.418 | 30.720 |
| 100 KiB | 10.651 | 17.749 | 3.072.000 |
| 1 MiB | 15.275 | 26.517 | 31.457.280 |
| 10 MiB | 73.167 | 84.143 | 314.572.800 |

CSV và environment gốc được giữ để tái lập. Median trong harness là upper median (phần tử thứ 16 của 30 mẫu đã sắp); p95 dùng nearest-rank. Lượt lặp đã có blob đích nên có reuse/dedup trên disk, nhưng toàn bộ bytes vẫn thực sự truyền và xác minh; không coi đây là cold-cache disk benchmark.

## Giới hạn chứng cứ

Chưa chạy ba máy LAN vật lý hoặc clean VM. Native smoke chỉ xác nhận launcher sống, không tự thao tác mọi màn hình của bản EXE; JavaFX scene test kiểm chứng giao diện lớp ứng dụng. Journal crash kiểm chứng bằng fault injection; không cam kết mất điện ở mọi instruction. Các tính năng P1/P2 không nằm trong MVP.
