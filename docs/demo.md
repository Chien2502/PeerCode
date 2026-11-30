# Demo PeerCode LAN tự động

## Chuẩn bị fixture không dùng Internet

```powershell
powershell -ExecutionPolicy Bypass -File scripts/create-demo.ps1 -Directory D:\PeerCodeDemo
```

Directory phải chưa tồn tại. A có Git baseline và origin mẫu https://github.com/peercode-demo/lan-demo.git; URL này chỉ là metadata demo, không cần repository tồn tại trên GitHub vì A đã có history local. B/C fixture cũ vẫn được tạo để demo manual; dùng **B-new/C-new** để chứng minh onboarding folder trống.

## Demo desktop

Mở PeerCode.exe trên A:
- Chọn chế độ **Đồng bộ workspace** cho kịch bản onboarding dưới đây; mặc định app là tích hợp nhánh.
- Chọn D:\PeerCodeDemo\A.
- Link GitHub: https://github.com/peercode-demo/lan-demo.git.
- Bấm Mở phiên.

Mở thêm hai app:
- Cửa sổ Phiên trong LAN tự thấy phiên lan-demo.
- Chọn phiên → Tham gia → chọn folder trống B-new/C-new.
- Không nhập IP/port/fingerprint và không clone Git thủ công.

Sửa/lưu shared/config.txt ở B-new. C-new thấy thay đổi tại **Kết quả**; chọn file → **Xem và xử lý** để nhận hoặc giải quyết conflict. Source giữ nguyên đến khi nhận bản mới. Nhật ký trong **Tùy chọn** có sender/hash/bytes.

Dừng A, tạo draft tại B-new. Mở lại A cùng folder/URL. Cổng mới được quảng bá; guest rediscover cùng head/pin và gửi draft chờ.

## Demo bằng terminal

```powershell
powershell -ExecutionPolicy Bypass -File scripts/run-peer.ps1 -Mode auto-create -Project D:\PeerCodeDemo\A -Name A -GitHubUrl https://github.com/peercode-demo/lan-demo.git
powershell -ExecutionPolicy Bypass -File scripts/run-peer.ps1 -Mode auto-join -Project D:\PeerCodeDemo\B-new -Name B -GitHubUrl https://github.com/peercode-demo/lan-demo.git
powershell -ExecutionPolicy Bypass -File scripts/run-peer.ps1 -Mode auto-join -Project D:\PeerCodeDemo\C-new -Name C -GitHubUrl https://github.com/peercode-demo/lan-demo.git
```

Commands sau READY: status, members, tick, publish, apply shared/config.txt, keep local shared/config.txt, keep remote shared/config.txt, keep merge shared/config.txt, activity, quit.

CLI --url ở auto-join chỉ lọc phiên trong automated demo; GUI không cần URL của guest. Nếu nhiều phiên cùng repository, CLI yêu cầu --session; GUI hiển thị để chọn.

## Nghiệm thu LAN nhiều máy

Copy app-image lên 2–3 máy cùng LAN, A dùng baseline local hoặc public GitHub URL thật. B/C chọn folder trống trên máy mình. Kiểm tra Windows Private profile/firewall, discovery và TCP. Helper tại **Tùy chọn → Thiết lập LAN** hỗ trợ rule riêng cho app.

Đo thời gian thấy phiên, bootstrap, transfer và reconnect; ghi IP/interface/hardware/OS. Không suy diễn test ba JVM cùng máy thành nghiệm thu ba máy vật lý.

## Gate tự động

```powershell
.\mvnw.cmd '-Dtest=AutomaticLanIntegrationTest,BootstrapIntegrationTest,InitialCatchupTest,AppDiscoveryTest' test
.\mvnw.cmd -Dtest=Stage12StressSpec test
```

AutomaticLanIntegrationTest chạy ba JVM thật, empty B/C, discovery→bootstrap→direct transfer→head restart/cổng mới→offline draft replay.
