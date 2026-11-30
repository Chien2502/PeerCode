# Báo cáo triển khai cải tiến thực tế cho PeerCode

Ngày nghiệm thu: 14/10/2026  
Phạm vi: cải thiện xử lý conflict, lịch sử, báo cáo, nhật ký và các thao tác cần thiết để dùng kết quả tích hợp nhánh trong quy trình Git.

## Kết quả

PeerCode đã bổ sung các luồng sử dụng thực tế được ưu tiên trong [đề xuất cải tiến](practical-improvement-proposal.md), đồng thời giữ ứng dụng là desktop Hybrid P2P trong LAN. Chế độ tích hợp nhánh tiếp tục lấy checkpoint từ nội dung đã Save, gửi qua peer, tạo kết quả trong vùng Git riêng và không stage/reset/commit/push vào repository làm việc của thành viên.

### Xử lý conflict ổn định hơn

- Resolver cho biết file, lượt tích hợp, nguồn đã ghép và peer/nhánh đang được nhập; có thể mở mốc base khi cần.
- Danh sách conflict có tìm kiếm và số lượng; giao thức hiện nhận tối đa 1.000 đường dẫn với ngân sách metadata 48 KiB.
- Với file text, có thể xử lý từng block conflict bằng cách giữ phía đã ghép hoặc phía incoming, đồng thời giữ nguyên nội dung ngoài block. Người dùng vẫn có thể sửa kết quả trực tiếp.
- Nháp được lưu cục bộ theo đúng session, run, path và fingerprint của ba phía. Nháp cũ không tự áp vào run có đầu vào khác.
- Trong lúc resolver đang mở, lượt và checkpoint đầu vào được đóng băng; cập nhật mới được chờ cho lượt sau. Nguồn đã chọn nhưng tạm offline được báo rõ và giữ trạng thái `WAITING_ARTIFACT`, không tạo kết quả sạch từ phần nguồn còn online.
- Với file binary và trường hợp xóa, lựa chọn được trình bày ở mức toàn file; không giả lập diff theo dòng.

### Lịch sử và đối chiếu

- Metadata lượt tích hợp được giữ độc lập với repository cache: tối đa 500 lượt hoặc 90 ngày. Snapshot đầy đủ có thể được dọn riêng; giao diện báo rõ khi chỉ còn metadata.
- Lịch sử có tìm kiếm, trạng thái dễ đọc, nguồn/nhánh, số nguồn đã ghép, conflict, thời điểm và tình trạng snapshot.
- Head có thể so sánh hai snapshot `CLEAN` còn tồn tại trong cache, hiển thị các file thêm/xóa/sửa/đổi tên. Kết quả giới hạn ở 500 file đầu và chạy trong vùng tạm đã xác minh.
- Xuất báo cáo Markdown hoặc HTML offline. HTML được dựng trực tiếp từ dữ liệu cấu trúc, có nguồn, nhánh, checkpoint, trạng thái, danh sách conflict và cảnh báo phạm vi; nội dung peer/file/message được escape. Báo cáo không khẳng định đã chạy build hoặc kiểm tra tương thích API.

### Nhật ký và thao tác hằng ngày

- Workspace và branch mode lưu sự kiện vào SQLite cục bộ, hỗ trợ tìm kiếm literal, xem chi tiết và xuất nhật ký chẩn đoán.
- Sự kiện giống nhau trong cửa sổ thời gian ngắn được gộp; giới hạn lưu trữ là 10.000 dòng hoặc 30 ngày. Log hoạt động cũ vẫn được đọc để tương thích.
- Danh sách dự án gần đây giữ tối đa 8 folder/URL/tên peer trên máy hiện tại.
- Head có thể xuất một lượt `CLEAN` thành Git branch mới trong repository đã chọn. Thao tác chỉ tạo ref từ bundle; không checkout, ghi source/index, commit hay push. Tên ref được kiểm tra và nhánh có sẵn không bị ghi đè.
- Giao diện giữ hai trang chính, đưa lịch sử, báo cáo, log và thao tác phụ vào vùng kết quả hoặc menu theo ngữ cảnh. JavaFX smoke chụp giao diện ở kích thước chuẩn và cửa sổ 820 px.

## Kiểm thử đã chạy trên mã cuối

| Kiểm tra | Kết quả |
|---|---|
| `mvnw -Pwindows-package clean verify` | **83 test, 0 failure, 0 error, 0 skipped**, BUILD SUCCESS (2 phút 21 giây) |
| `mvnw -Dtest=Stage12StressSpec test` | **5 test, 0 failure, 0 error, 0 skipped** (37,90 giây); gồm quét 2.000 file và ghi đồng thời |
| Test HTML report/XSS + branch review có mục tiêu | **6/6 đạt** |
| Bốn peer độc lập và JavaFX thật | Qua trong clean verify; gồm luồng bốn nhánh, resolver/recovery, giao diện hai mode và bảo toàn index |
| Smoke app-image: workspace/TLS | Phiên hoạt động, fixture được đồng bộ; 10 lượt cho mỗi cỡ 1 KiB, 100 KiB, 1 MiB và 10 MiB; bytes nhận được xác minh |
| Smoke app-image: tích hợp nhánh | Phiên hoạt động, checkpoint được nhận, kết quả `CLEAN 1/1`, report xuất thành công |
| Launcher Windows | `PeerCode.exe` còn chạy sau 3 giây; runtime Java 21.0.4 được đóng kèm |
| Kiểm tra ảnh giao diện | Đã xem ảnh Kết quả JavaFX; ảnh cửa sổ nhỏ và nội dung cuộn được tạo trong `target/qa` |

Hai lệnh Maven chính đã chạy tuần tự trên mã cuối; stress suite là tập riêng nên có **88 lượt test tổng cộng** giữa hai lệnh. Các kết quả Surefire chi tiết và smoke evidence nằm trong `target/surefire-reports`, `target/package-smoke-release` và `target/branch-package-smoke-release`.

## Bản Windows

App-image phiên bản **1.4.0** đã build ở `target/dist/PeerCode`. Gói ZIP phân phối được tạo tại `target/dist/PeerCode-1.4.0-windows-x64.zip`; có thể giải nén toàn bộ thư mục rồi chạy `PeerCode/PeerCode.exe`. Không yêu cầu cài Java riêng. ZIP SHA-256 được cung cấp cùng kết quả bàn giao.

## Giới hạn còn lại

- Chưa nghiệm thu trên nhiều máy vật lý hoặc Windows VM sạch; smoke mạng hiện chạy trên cùng máy, nên firewall, Wi-Fi client isolation và khác biệt adapter cần được thử tại LAN triển khai.
- Kiểm thử EXE chỉ xác nhận native launcher khởi động; luồng UI được kiểm tra qua JavaFX test trong tiến trình test, không phải tự động hóa đầy đủ mọi thao tác trên cửa sổ EXE.
- So sánh hai lượt chỉ hỗ trợ head và hai snapshot `CLEAN` còn trong cache; hiện chưa có ghim/đặt tên mốc hoặc so sánh checkpoint riêng từng peer.
- Log được giới hạn và tìm kiếm được, nhưng chưa có gói xuất đầy đủ trạng thái adapter/mạng; event chưa được phân trang qua RPC theo nhiều bộ lọc.
- Chưa tích hợp merge tool/IDE bên ngoài, syntax-aware diff, undo/redo theo vùng, guest đề xuất resolution hoặc lịch sử resolution tương tự `rerere`.
- Theo phạm vi đã chốt, ứng dụng không phân tích build/test hay tương thích API của repository người dùng.
- Các test xác nhận những tình huống đã chạy, không chứng minh không thể còn lỗi khác. Cần thử nghiệm LAN thực tế trước khi dựa vào nó cho nhóm nhiều máy.

Ảnh và log nghiệm thu là bằng chứng kiểm thử; chúng không chứa source code dự án được chia sẻ.
