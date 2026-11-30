# Cải tiến tính dễ dùng và hướng dẫn trong ứng dụng

Ngày cập nhật: 22/10/2026. Phạm vi: giúp người mới sử dụng chức năng hiện có; giữ hai trang chính và cơ chế mạng/Git hiện tại.

## Những điểm gây khó trong giao diện trước

- Hướng dẫn nằm cuối menu và chỉ là một khối text, khó tra cứu khi đang làm việc.
- Hai chế độ khác nhau về cách tác động source nhưng trước đây thiếu giải thích ngay tại nơi chọn.
- Người mới phải tự suy ra bước tiếp theo sau kết nối và sau khi merge sạch.
- Mở bản tích hợp, xuất nhánh là thao tác quan trọng nhưng nằm sâu trong menu.
- Thuật ngữ ĐÃ GHÉP, nguồn mới, checkpoint, kết quả cũ và CLEAN dễ bị hiểu sai.

## Đã triển khai

1. **Trợ giúp luôn nhìn thấy.** Liên kết Trợ giúp · F1 ở header, phím F1 và mục menu cũ đều mở cùng một cửa sổ hướng dẫn. Không tự bật tutorial làm gián đoạn công việc.
2. **Hướng dẫn theo việc cần làm.** Chín mục: bắt đầu trong 4 bước; tham gia LAN; code và tích hợp nhánh; conflict; kết quả sạch; lịch sử/báo cáo/nhật ký; workspace; sự cố; thuật ngữ. Mỗi mục có các bước ngắn và giải thích kết quả cần thấy.
3. **Tra cứu offline.** Tìm cả tiêu đề và nội dung, không phân biệt hoa thường/dấu tiếng Việt. Có trạng thái không tìm thấy và nút xóa tìm kiếm. Nội dung cuộn, tên mục tự xuống dòng; không yêu cầu đọc file ngoài hay kết nối Internet.
4. **Giúp ngay tại ngữ cảnh.** Liên kết ở Kết quả đổi theo trạng thái. Resolver có hướng dẫn riêng phía trên hai nguồn; mở đọc không đóng review hoặc ghi kết quả. Hướng dẫn thuộc cửa sổ resolver để đọc được khi resolver đang modal; không có nút điều hướng gây mất ngữ cảnh.
5. **Chỉ rõ bước tiếp theo.** Phiên làm việc có giải thích tác động của từng chế độ và lời nhắc theo trạng thái: bắt đầu, đang kết nối, đã kết nối, đang đóng.
6. **Đưa việc thường dùng ra trang Kết quả.** Mở bản tích hợp khi CLEAN; Xuất nhánh sạch cho Head khi đủ điều kiện. Dùng lại các kiểm tra và thao tác sẵn có; giữ menu cũ để người quen vẫn dùng được. Conflict có thể mở bằng nhấp đúp hoặc Enter.

## Cách viết hướng dẫn

Hướng dẫn bắt đầu từ thao tác người dùng và kết quả quan sát được. Phân biệt rõ hai chế độ, chỉ dữ liệu đã Save, máy điều phối cố định, CLEAN chưa xác nhận chương trình chạy đúng, và xuất nhánh không tự checkout/push. Nêu rõ ĐÃ GHÉP có thể gồm nhiều nguồn, nháp gắn đúng phiên bản và code mới chờ khi review mở. Các bước khắc phục lỗi bắt đầu từ mạng, Git và thông báo hiện tại; không yêu cầu xóa metadata hay reset repository.

## Những cải tiến nên cân nhắc sau khi dùng thử

- Cho 1–2 người chưa biết PeerCode làm bốn việc chỉ bằng hướng dẫn: mở phiên, tham gia, xử lý một conflict và xuất nhánh sạch. Ghi lại chỗ họ dừng hoặc hiểu sai; ưu tiên sửa câu chữ/bố cục từ quan sát này.
- Nếu họ vẫn nhầm hai phía trong resolver, thêm ví dụ minh họa nhỏ ngay trong mục hướng dẫn conflict. Chưa cần xây một trình soạn thảo mới.
- Nếu thường xuyên cần tìm lại nhật ký, bổ sung nút xóa bộ lọc tại cửa sổ nhật ký sau khi xác nhận nhu cầu; hiện hướng dẫn giải thích bộ lọc ảnh hưởng file xuất.

Chưa thêm wizard bắt buộc, tài khoản, thông báo dày đặc, trang quản lý mới hay chức năng cộng tác ngoài phạm vi ban đầu.

## Kiểm thử

`UserGuideTest` kiểm tra tìm kiếm có/không dấu, truy vấn không có kết quả, các mục bắt đầu/ngữ cảnh và điều hướng. `DesktopSmokeTest` chạy JavaFX thật: mở từ header/F1, giữ một cửa sổ hướng dẫn, tìm và chọn chủ đề, điều hướng không mở phiên, cửa sổ nhỏ có cuộn và không có thanh cuộn ngang cho tên mục, CTA của lượt CLEAN và bảo toàn index sau kết nối/hủy/rời phiên.

Nghiệm thu ngày 22/10/2026:

- `scripts/package-windows.ps1` chạy clean verify: **85 tests, 0 failures, 0 errors, 0 skipped**, sau đó tạo lại bản Windows trong `target/dist/PeerCode`.
- `scripts/smoke-branches-windows.ps1 -EvidenceName usability-branch-package-smoke`: runtime đóng gói tạo phiên, tích hợp CLEAN và xuất báo cáo thành công.
- `scripts/smoke-windows.ps1 -EvidenceName usability-package-smoke`: runtime workspace, native launcher và truyền TLS với dữ liệu được xác minh đều qua. Benchmark 30 vòng mỗi cỡ 1 KiB, 100 KiB, 1 MiB, 10 MiB.
- Fixture hai checkout thật tạo conflict trên bản đóng gói: mở resolver, mở hướng dẫn thuộc chính resolver, xác nhận hướng dẫn không có nút rời ngữ cảnh, đóng hướng dẫn và tiếp tục giữ resolver; sau đó mở lịch sử và nhật ký thành công. Ảnh tại `target/usability-workflow/images/`.
- Đã xem ảnh hướng dẫn, kết quả sạch, conflict, resolver và cửa sổ nhỏ. Đã sửa việc tên mục phải cuộn ngang bằng cách cho chữ tự xuống dòng.

Ảnh smoke giao diện chính tại `target/qa/`; evidence bản đóng gói tại `target/usability-branch-package-smoke/` và `target/usability-package-smoke/`. Chưa có bằng chứng thử người dùng mới hoặc kiểm thử mạng LAN nhiều máy vật lý cho đợt cải tiến này.
