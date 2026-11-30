# PeerCode 1.3 — báo cáo rà soát source và cải tiến giao diện

Ngày nghiệm thu: **05/10/2026**. Phạm vi: toàn bộ source PeerCode, giao diện desktop và gói chạy Windows. Không áp dụng Dely theo yêu cầu người dùng. Không bổ sung phân tích tương thích API hoặc tự build dự án được chia sẻ.

## Kết quả

Đã đọc và rà soát các nhóm chức năng trong **73 file Java production**: domain, workspace/Git, SQLite/blob, watcher, conflict, sync, protocol/TLS, discovery/onboarding, runtime, checkpoint/branch integration, UI, CLI và demo; đồng thời kiểm tra tài nguyên giao diện và script đóng gói. Đây là số file hiện tại sau khi bổ sung ba thành phần hỗ trợ UI.

Giao diện được tổ chức lại thành **hai trang ở cả hai chế độ**:

1. **Phiên làm việc:** chọn thư mục, GitHub, chế độ; xem nhánh, peer và nguồn tham gia.
2. **Kết quả:** xem trạng thái tích hợp/conflict hoặc duyệt và áp dụng thay đổi trong chế độ đồng bộ thư mục.

Màn hình ban đầu có ba nút chính: **Chọn thư mục**, **Mở phiên**, **Phiên trong LAN**. Khi đã kết nối, phần thiết lập dùng một nút **Rời phiên**. Menu **Tùy chọn** chứa các thao tác ít dùng và chỉ hiện thao tác phù hợp với chế độ/vai trò/trạng thái. Giải quyết conflict vẫn xuất hiện tại kết quả cần xử lý.

## Các bất cập đã xử lý

| Nhóm | Vấn đề trước sửa | Thay đổi và tác dụng |
|---|---|---|
| Vòng đời desktop | Hủy kết nối có thể nhận runtime tạo muộn; phiên cũ có thể cập nhật UI phiên mới; đóng app chặn UI | `SessionLifecycle` sở hữu runtime, loại kết quả muộn, chờ tài nguyên cũ đóng trước kết nối tiếp; callback có kiểm tra thế hệ; công việc và shutdown chạy ngoài JavaFX thread |
| Chọn workspace | Folder rỗng có thể thành thư mục hiện hành; xem phạm vi chia sẻ tạo metadata | Kiểm tra folder rỗng; preview chỉ đọc qua `WorkspaceScopePreview`, không khởi tạo engine/DB/blob/lock |
| SQLite snapshot | Rescan ghi từng hàng riêng lẻ, lỗi giữa chừng để lại snapshot một phần | Một transaction cho toàn bộ batch, rollback khi lỗi; đọc ledger một lần và chỉ ghi thay đổi |
| Hiệu năng scan | Kiểm tra tên khác hoa/thường theo số cặp file | Dùng tập tên chuẩn hóa, giảm phần kiểm tra này từ O(n²) xuống O(n) |
| Tài nguyên | Constructor lỗi có thể giữ profile lock; watcher giữ trạng thái đăng ký thất bại | Dọn engine/executor/lock khi mở lỗi; cho phép đăng ký lại thư mục sau thất bại |
| Shutdown runtime | Đóng lặp/đóng trong trạng thái interrupt có thể dọn tài nguyên thiếu hoặc đụng worker | Đóng idempotent, đợi worker, bảo toàn interrupted flag và luôn giải phóng profile lock |
| Capture draft | File lớn lên lúc đọc có thể vượt giới hạn; tổng budget dựa vào số liệu trước đọc | Đọc giới hạn thực tế, tính budget từ bytes đã đọc, tính cả đường dẫn bị xóa |
| Registry/run manifest | Thứ tự input ảnh hưởng key; collection mutable; progress/key sai có thể đi tiếp | Input key xác định theo nguồn/checkpoint, defensive copy, kiểm tra nguồn trùng, key, tiến độ và trường bắt buộc |
| Runtime tích hợp | Lỗi ngoài merge không retry; lỗi preview có thể bị che bởi báo cáo CLEAN | Retry tự động và lỗi thao tác được công bố trong report/UI; hết lỗi mới xóa thông báo |
| LAN/presence | Beacon không cập nhật adapter định kỳ; lệch đồng hồ peer ảnh hưởng tuổi dữ liệu | Head cập nhật advertisement theo tick; quy đổi timestamp từ thời gian được báo về tuổi quan sát cục bộ |
| Conflict | Bấm xử lý hoặc tải preview trong lúc run đổi; lỗi Git không thể resolve bị trình bày như conflict | Serialize thao tác với worker/cleanup, kiểm tra exact run; chỉ Git CONFLICTING là conflict có thể xử lý, lỗi khác là BLOCKED |
| Conflict lớn | Danh sách dài vượt giới hạn metadata và mất khả năng công bố run | Bounded đường dẫn/preflight/report; index Git vẫn giữ đầy đủ conflict, xử lý nhóm hiện tại rồi hiện nhóm tiếp |
| Preview guest | Download/import lỗi có thể để final folder dở dang | Import vào staging sở hữu riêng, đánh dấu sẵn sàng và công bố nguyên tử; dọn staging khi thất bại |
| Cache/keytool | Cache walk gặp file vừa bị xóa; keytool không có timeout/cancellation đầy đủ | Cho phép file tạm biến mất; keytool có timeout, output bounded, kết thúc process khi hủy và chỉ công bố identity sau thành công |
| Git/CLI/onboarding | Unmerged index trong SAFE; auto-join mode cũ nhận phiên branch; lỗi tham số/URL khó hiểu | Nhận diện index conflict, lọc đúng mode, đọc stdin UTF-8, validation URL/command và thông báo rõ |
| Nội dung conflict UI | Editor có thể ghi bản bị cắt, sai encoding/EOL hoặc còn marker diff3 | Chỉ cho sửa toàn bộ UTF-8 hợp lệ ≤256 KiB, giữ CRLF đồng nhất, chặn marker; binary/large file chọn nguyên phiên bản |
| Bố cục | Sáu/bảy tab, nút sai mode, báo cáo thô và danh sách bị che ở cửa sổ nhỏ | Hai tab, card trạng thái, hành động theo ngữ cảnh, tìm/lọc review; ScrollPane bảo đảm tới được peer list khi thu nhỏ |

## Chức năng được giữ lại

- Tự tìm phiên trong LAN, nhận diện interface/IP và cấp port; head quảng bá, peer chọn phiên và thư mục làm việc.
- Mặc định tích hợp nhánh: phát hiện branch/HEAD, checkpoint từ file đã Save, truyền bundle, chọn nguồn ở head, merge trong repository riêng, conflict, pending, lịch sử và preview sạch.
- Source, branch và Git index người dùng không bị stage/reset/commit bởi chế độ tích hợp nhánh. Resolve tác động repository tích hợp riêng.
- Chế độ đồng bộ thư mục: quyền/vai trò, Inbox/Review/Apply, ownership, pause/resume, backup/recovery và lưu trữ phiên cũ vẫn có trong menu hoặc dialog tương ứng.
- TLS, pin identity, giới hạn dữ liệu, chống stale run và các kiểm tra đường dẫn hiện có tiếp tục áp dụng.

Hướng dẫn sử dụng giao diện mới: [modern-desktop-quickstart.md](modern-desktop-quickstart.md).

## Kiểm thử đã thực chạy

| Gate | Kết quả | Bằng chứng |
|---|---|---|
| Full regression sau sửa cuối | **72/72 đạt** | `mvn -q -Pwindows-package verify`, XML trong `target/surefire-reports` |
| Stress chặng 1–2 | **5/5 đạt** | `Stage12StressSpec`; tổng hợp XML cuối có 77 ca, không fail/error/skip |
| Bốn peer độc lập | Đạt trong full regression | `FourBranchProcessTest`: bốn JVM, discovery, draft burst, đổi nhánh, restart head, offline draft, resolve và kiểm tra index nguồn |
| Vòng đời UI | Đạt | Hủy kết nối trả runtime muộn, chờ cleanup, retry sau lỗi, đóng app không chặn |
| Rollback snapshot | Đạt | Cố ý gây lỗi SQLite ở hàng thứ hai; hàng đầu không được ghi một phần; scan sau sửa lỗi phục hồi |
| Conflict lớn | Đạt | 350 file có tên dài; metadata bounded, index giữ đủ 350 conflict, resolve một file còn 349 |
| Fault/recovery preview | Đạt | Cố ý chặn thư mục preview bằng file; lỗi hiện trong report, sửa môi trường rồi runtime tự retry và công bố bundle |
| Resource lock | Đạt | Binding hỏng làm mở phiên thất bại; lần mở sau lấy được profile lock |
| Desktop JavaFX thật | Đạt | Hai tab cả hai mode; ba nút lúc đầu, kết nối/hủy, menu theo trạng thái, head đạt CLEAN, source index giữ nguyên và disconnect |
| Kiểm tra hình ảnh | Đã xem ảnh render | `target/qa/session-modern.png`, `integration-modern.png`, `desktop-small.png`, `desktop-small-scrolled.png`; peer list truy cập được bằng cuộn |

Lượt full regression được chạy lại sau sửa cuối về cuộn cửa sổ nhỏ, phân loại Git BLOCKED và công bố lỗi tích hợp. Stress đã chạy riêng; XML còn lưu cả hai nhóm, tổng **77 ca khác nhau đạt**. Không coi bước đóng gói với `-SkipTests` là một lượt kiểm thử mới.

## Giới hạn nghiệm thu

- Kiểm thử multi-peer dùng các tiến trình độc lập trên máy hiện tại. Chưa nghiệm thu trên nhiều máy vật lý trong LAN hoặc Windows VM sạch; firewall, isolation Wi-Fi và adapter của môi trường thật vẫn cần kiểm tra tại nơi dùng.
- Head cố định theo thiết kế hiện có; không thêm leader election hay Internet relay.
- Chỉ quan sát nội dung đã Save ra đĩa. Buffer IDE chưa Save không nằm trong checkpoint.
- Không kiểm tra API/build/test của repository người dùng theo phạm vi đã thống nhất.
- Budget cache là kiểm tra ở tầng ứng dụng, không phải quota hệ điều hành; chưa bổ sung GC toàn bộ object/bundle history. Các giới hạn file, nguồn và repository đặc biệt vẫn giữ như tài liệu kiến trúc.
- Bộ test và review chứng minh các tình huống đã kiểm tra; không phải cam kết không còn mọi lỗi có thể xảy ra.

## Bản Windows

Gói **1.3.0** đã được tạo bằng `scripts/package-windows.ps1 -SkipTests`, sau full regression nêu trên, với runtime Java đi kèm. Các bản tải MVP, 1.1 và 1.2 được giữ nguyên.

| Kiểm tra app-image | Kết quả thực chạy |
|---|---|
| Native launcher | `PeerCode.exe` khởi động và còn chạy sau 3 giây; log tại `target/package-smoke/launcher-smoke.txt`. Đây là smoke khởi động; kiểm tra hình ảnh nằm ở gate JavaFX thật phía trên |
| Workspace sync bằng Java đi kèm | NETWORK ACTIVE, fixture files SYNCHRONIZED; `target/package-smoke/runtime-smoke.txt` |
| Truyền TLS bằng Java đi kèm | 4 cỡ 1 KiB, 100 KiB, 1 MiB, 10 MiB; 3 lượt/cỡ; bytes nhận được xác minh. `target/package-smoke/benchmark/results.csv`. Số lượt này chỉ là smoke, không đủ suy luận hiệu năng LAN vật lý |
| Branch integration bằng Java đi kèm | NETWORK ACTIVE, CLEAN 1/1, report thành công; `target/modernization-branch-smoke/branch-runtime-smoke.txt` |

Tên gói phát hành: **PeerCode-Windows-Modern-1.3.zip**, kèm SHA-256. Giải nén toàn bộ thư mục PeerCode rồi mở PeerCode.exe; không cần cài Java hoặc Git CLI riêng.

## Tái nghiệm thu source hiện tại — 14/10/2026

Rà soát lại sau khi mở lại dự án cho thấy source vẫn là baseline 1.3 đã mô tả ở trên; không có source diff cần phát hành hoặc lỗi mới tái hiện trong lượt này. Chạy lại build sạch thay vì dựa trên thư mục `target` cũ:

- `mvnw.cmd -Pwindows-package clean verify`: **72/72 đạt**, không lỗi/bỏ qua. Có kiểm thử JavaFX thật, LAN tự tìm phiên, ba và bốn tiến trình, TLS, checkpoint, branch integration và fault recovery.
- `mvnw.cmd -Dtest=Stage12StressSpec test`: **5/5 đạt**, 41,35 giây.
- Windows app-image dựng lại từ JAR của build sạch. Native launcher sống qua smoke 3 giây; workspace sync báo NETWORK ACTIVE và file SYNCHRONIZED; truyền TLS xác minh dữ liệu cho file 1 KiB, 100 KiB, 1 MiB, 10 MiB; branch runtime báo NETWORK ACTIVE và `CLEAN 1/1`.
- JAR trong app-image được dựng lại cùng source đã chạy 72 kiểm thử; gói có Java runtime riêng.

Tổng số ca độc lập của hai gate kiểm thử là **77 đạt, 0 lỗi, 0 bỏ qua**. Smoke hiệu năng dùng ba lượt mỗi cỡ file, chỉ xác nhận đường truyền và nội dung nhận, không đại diện benchmark mạng LAN giữa máy vật lý.

## Ưu tiên sử dụng thực tế

Luồng cần dùng thường xuyên vẫn là chọn folder Git + URL → tự tìm/mở phiên LAN → gửi checkpoint → xem kết quả tích hợp → giải quyết conflict khi có. Giao diện giữ hai trang và đưa nhật ký, lịch sử, báo cáo, quyền chi tiết cùng cấu hình thủ công vào Tùy chọn. Chế độ đồng bộ workspace vẫn được giữ vì nó phục vụ kịch bản nhận/apply thay đổi file; các chức năng phân tích API/build, Internet relay, leader election và đồng bộ buffer IDE chưa lưu nằm ngoài mục tiêu.

Kiểm thử nhiều máy vật lý vẫn là bước nghiệm thu tại môi trường sử dụng; kết quả test nhiều JVM trên máy và smoke loopback không thay thế bước đó.
