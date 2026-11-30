# Kiểm thử nâng cấp LAN/onboarding — 03/10/2026

## Gates

| Chặng | Kết quả |
|---|---|
| 8 | 33 test qua: interface ranking, wildcard/loopback, OS cấp port |
| 9 | 35 test qua: multicast nhiều instance, query/reply và malformed advertisement |
| 10 | 40 test qua: Git bundle/history/raw baseline, grant isolation, stream 11 MiB, corrupt artifact |
| 11 | 42 test qua: UI và ba JVM discovery/bootstrap/direct B→C; initial accepted create/modify/delete |
| 12 | 44 test qua: endpoint generation, rediscover head khi port đổi, offline draft replay |
| 13 | 45/45 tests + 5/5 stress, native/bundled smoke, public GitHub clone; evidence/lan-final-verification.md |

Gate 11 ban đầu tìm thấy metadata đến trước bytes; UI hiện “Đang tải” và chặn Apply từ hàng chưa sẵn sàng. Test direct B→C ổn định membership trước publish, vì fallback tới approved holder khác là hành vi hợp lệ khi author chưa cập nhật member cache.

Regression bổ sung: cancel onboarding không promote target, retry giữ identity, cleanup container chỉ sau promote verified.

## Chứng cứ

- AutomaticLanIntegrationTest: ba JVM/ba workspace riêng, B/C từ target chưa tồn tại, không truyền IP/pin/cổng cho guest.
- BootstrapIntegrationTest: không gọi GitHub; Git history/HEAD/origin, raw CRLF và ignore scope khớp head; provisional không publish.
- InitialCatchupTest: guest có accepted create/modify/delete; unpublished draft tại head bị policy deny không vào baseline.
- ArtifactTransferTest: 11 MiB streaming độc lập với snapshot cap 10 MiB; corruption không replace existing target.
- AppDiscoveryTest: nhiều listener trên một host, TTL-cache/protocol validation và source endpoint.
- EndpointGenerationTest: metadata endpoint cũ không rollback địa chỉ mới; diagnostics không báo connectivity remote từ self-test.
- DesktopSmokeTest: JavaFX main và invitation window thật, PNG tại target/qa.
- Stress suite: 5 ca cũ gồm 2.000 files, concurrent stores, corruption/oversize và portable paths.

## Giới hạn kiểm chứng

Chưa chạy 2–3 máy vật lý, clean VM, AP/client isolation, adapter bị thay thực sự, OS lock/disk đầy thật hoặc power loss. Chưa chạy elevated firewall helper; đã kiểm tra cú pháp và đóng gói, không tuyên bố rule đã được thiết lập. Public GitHub clone/network smoke đã chạy thành công bằng bundled runtime, log trong evidence.

Resume bootstrap hiện tái sử dụng artifact đã verified; stream .part bị hủy tải lại từ đầu, chưa có byte-range resume. Target không bị recursive delete. Phiên cũ manual giữ policy/membership, có advanced flow.

## Quyết định chi tiết

- Git bundle có artifact TLS listener riêng tự cấp port; không chở source qua control và không làm tăng giới hạn snapshot.
- Guest checkout branch peercode-session tại immutable base; origin trỏ GitHub.
- Windows multicast/fan-out đã hoạt động trong test hiện tại; chưa cần app-local broker fallback.
- Discovery port cố định, TCP/artifact và unicast reply ports động; firewall application rule phục vụ cả hai.
- Repo chưa materialize LFS/submodule/sparse checkout giữ giới hạn MVP. Private clone mới chưa có OAuth; dùng clone private sẵn có.
