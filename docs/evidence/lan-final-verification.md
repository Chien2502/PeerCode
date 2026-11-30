# Gate cuối PeerCode 1.1 LAN/onboarding — 03/10/2026

## Kết quả

- scripts/package-windows.ps1: **BUILD SUCCESS**, 59 main source files, 21 test source files, **45 tests / 0 failure / 0 error / 0 skipped**.
- Stage12StressSpec chạy riêng sau package: **5 tests / 0 failure / 0 error / 0 skipped**.
- scripts/smoke-windows.ps1 với bundled Java: tạo demo Git bằng JGit, auto-create, keytool identity, bootstrap service và NETWORK ACTIVE.
- Native PeerCode.exe 1.1.0 còn chạy sau 3 giây; đóng đúng process thử nghiệm. JavaFX main và cửa sổ Phiên trong LAN được render thật, ảnh đã xem trực quan.
- Public GitHub smoke qua bundled CLI: clone https://github.com/octocat/Hello-World.git vào target mới → mở phiên tự động → NETWORK ACTIVE → README SYNCHRONIZED rev0. Log nằm trong public-github-smoke.txt.
- AutomaticLanIntegrationTest: ba JVM độc lập, không truyền IP/pin/port cho B/C; folders B/C trống được nhận từ head; B→C direct transfer; head restart sang cổng mới; guest rediscover cùng pin và phát draft offline.
- Cancel/retry: target chưa promote không bị ghi đè; retry cùng session giữ certificate identity, container được dọn sau success.
- Endpoint generation: update trễ không thay địa chỉ mới.

## Benchmark snapshot TLS loopback từ runtime đóng gói

30 lượt/kích thước; verified total 349.132.800 bytes.

| Bytes | Upper median ms | P95 ms |
|---:|---:|---:|
| 1.024 | 10.593 | 21.464 |
| 102.400 | 9.933 | 18.844 |
| 1.048.576 | 13.675 | 21.055 |
| 10.485.760 | 58.262 | 64.562 |

Thời gian là transfer + hash/storage, không gồm discovery/bootstrap Git hay thao tác UI. Median lấy phần tử thứ 16/30, p95 nearest-rank; lượt sau có dedup trên disk nhưng vẫn truyền đủ bytes. CSV/environment gốc được giữ; đây không phải tốc độ LAN nhiều máy.

## Môi trường và giới hạn

Windows 11 amd64, Temurin/bundled runtime 21.0.4+7-LTS, 16 processors. Multicast/direct transfer trên một host dùng địa chỉ LAN thực và các JVM riêng; unit tests còn inject interface inventory.

**SKIPPED — chưa có môi trường:** 2–3 máy vật lý, clean VM, AP/client isolation, adapter bị rút/đổi IP thật và loss/power fault mọi điểm.

**Không chạy thay đổi OS:** helper firewall chưa được elevated/invoke để tạo rule; đã parse cú pháp và có trong app-image. Public/Private profile, administrator policy hoặc explicit block có thể yêu cầu setup trên máy sử dụng.

Invitation screenshot cho thấy cửa sổ thật ở trạng thái chưa có card; discovery/head data được kiểm chứng riêng bằng test nhiều process. Native EXE smoke không tự click toàn bộ workflow GUI; CLI và UI dùng cùng runtime.

Artifact Git bundle 256 MiB và bootstrap 2 GiB là ứng dụng caps; chưa đo cold-cache/full Git bootstrap benchmark cho mọi kích thước repository. Phiên manual cũ có advanced flow và không bị đổi policy.

