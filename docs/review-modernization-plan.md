# PeerCode 1.3 — rà soát source và giản lược giao diện

Ngày bắt đầu: 05/10/2026. Không dùng Dely theo yêu cầu trước đó. Không thêm phân tích tương thích API hoặc build dự án người dùng.

## Hướng triển khai

1. Rà soát domain, lưu trữ, watcher, TLS/protocol, onboarding, discovery, runtime tích hợp và merge Git; sửa các lỗi có bằng chứng hoặc regression test.
2. Quản lý vòng đời kết nối tập trung: hủy/đóng không được công bố runtime muộn; không mở phiên mới khi tài nguyên cũ còn đóng; mọi tác vụ nặng chạy ngoài UI thread.
3. Hai trang chính ở cả hai chế độ: **Phiên làm việc** (folder, GitHub, peer/nguồn) và **Kết quả** (merge/conflict hoặc review/apply). Lịch sử, nhật ký, hướng dẫn và cấu hình nằm trong dialog/phần mở rộng theo ngữ cảnh. Không mất quyền module hoặc chế độ workspace cũ.
4. Giao diện sáng, tương phản rõ, card/trạng thái ngắn, hành động chính duy nhất theo trạng thái; nút không áp dụng phải ẩn hoặc vô hiệu hóa. Không dùng báo cáo Markdown làm nội dung chính của dashboard.
5. Kiểm thử chức năng, hủy/kết nối, lỗi capture/recovery, snapshot transaction và giao diện thật ở kích thước thường/nhỏ; chạy lại regression, stress, bốn JVM, đóng gói Windows và smoke bằng runtime đi kèm.

## Điểm phát hiện cần xử lý

- UI cũ có sáu/bảy tab, lặp hành động phân tích và đưa thao tác của mode cũ vào mode mới.
- Hủy/đóng phiên có race với kết quả kết nối; refresh cũ có thể ghi trạng thái lên phiên mới. `stop()` có thể chờ đóng runtime trên UI thread.
- Preview scope dùng WorkspaceEngine gây tạo metadata trong source chỉ để xem; nhập folder rỗng có thể vô tình dùng thư mục hiện hành.
- Runtime tích hợp giữ `lastAttempt` sau lỗi ngoài merge, không tự retry; publication discovery không cập nhật adapter ở head như mode cũ.
- Preview/download/resolve chưa bảo đảm cùng run trong thao tác; cần chống resolve khi đã có checkpoint mới.
- Snapshot saved draft dùng đọc không giới hạn khi file đang lớn lên; phạm vi tổng draft cần tính theo bytes thực đọc.
- Workspace rescan ghi từng dòng SQLite riêng lẻ và tìm case collision theo O(n²); cần transaction atomic và tập tên chuẩn hóa.
- Constructor/watcher khi lỗi có thể bỏ lại profile lock hoặc đăng ký thư mục chưa hoàn tất.

Kết quả rà soát, giới hạn còn lại và số test thực chạy sẽ được cập nhật trong báo cáo nghiệm thu; không ghi nhận các test chưa chạy là đã đạt.

## Hoàn tất triển khai và review — 05/10/2026

Các bước 1–5 đã hoàn tất ở source và kiểm thử: 72/72 regression, 5/5 stress, bốn JVM và render JavaFX thật. Báo cáo lỗi đã sửa, giới hạn và nghiệm thu bản Windows: [review-modernization-report.md](review-modernization-report.md).
