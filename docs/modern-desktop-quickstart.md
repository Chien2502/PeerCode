# PeerCode 1.5.1 — hướng dẫn sử dụng

## Hướng dẫn ngay trong ứng dụng

Bấm **Trợ giúp · F1** ở đầu cửa sổ hoặc nhấn **F1**. Chọn **Bắt đầu trong 4 bước** cho lần đầu sử dụng. Các mục bên trái giải thích tham gia LAN, tích hợp nhánh, xử lý conflict, dùng kết quả sạch, lịch sử/nhật ký, workspace và sự cố. Ô tìm kiếm hỗ trợ cả tiếng Việt không dấu, ví dụ `mat ket noi`, `xuat nhanh` hoặc `luu nhap`.

Trang **Kết quả** có liên kết hướng dẫn tương ứng với trạng thái đang xem. Cửa sổ xử lý conflict cũng có hướng dẫn riêng, có thể mở để đối chiếu mà không đóng bản nháp. Đọc hướng dẫn không mở phiên, đổi chế độ hoặc ghi code; nút điều hướng chỉ đưa tới trang/cửa sổ cần dùng. Hướng dẫn hoạt động offline và không thêm trang quản lý vào giao diện chính.

## Bắt đầu

Giải nén cả thư mục PeerCode và mở PeerCode.exe. Không cần cài Java hoặc Git CLI.

Ở **Phiên làm việc**, chọn thư mục Git đang code. GitHub tự điền từ origin khi hợp lệ; xác nhận URL và bấm **Mở phiên**. Nhánh Git và mạng được nhận diện tự động. Người mở đầu tiên là máy điều phối; nếu đã có một phiên cùng dự án/chế độ, app tham gia phiên đó. Nếu có nhiều phiên, chọn qua **Phiên trong LAN**.

Khi đang chuẩn bị, nút chính đổi thành **Hủy kết nối**. App chờ thu hồi tài nguyên trước khi cho mở phiên khác. Khi đã kết nối, nút đổi thành **Rời phiên**. Việc đóng/hủy không khóa cửa sổ.

App tự mở cửa sổ LAN khi tìm thấy phiên mới. Chọn phiên → **Tham gia** → chọn folder. Tích hợp nhánh dùng Git checkout hiện có; đồng bộ workspace có thể dùng folder trống để nhận Git từ head.

## Hai trang chính

**Phiên làm việc:** thư mục, GitHub, chế độ và các thành viên/nguồn. Trong tích hợp nhánh, máy điều phối chọn nguồn bằng ô đánh dấu; khách chỉ xem. Các nguồn khác nhánh hoặc khác HEAD được giữ riêng. Chỉ code đã Save được đưa vào checkpoint; vẫn được chuyển nhánh bằng IDE/Git khi dùng chế độ tích hợp.

**Kết quả:** trạng thái và số nguồn đã ghép. Khi CLEAN, **Mở bản tích hợp** xuất hiện ngay tại đây. Máy điều phối có thêm **Xuất nhánh sạch…**; nút chỉ khả dụng khi lượt còn mới, CLEAN và không đang xử lý tác vụ khác. Nếu có conflict, chọn file → **Giải quyết file**, hoặc nhấp đúp/nhấn Enter. Kết quả, bản đã ghép, nguồn và mốc chung được so sánh trong một cửa sổ. Chọn giữ một bên, chỉnh text rồi lưu hoặc xóa file; resolution chỉ tác động repository tích hợp riêng. Khi có code mới, lượt cũ được đánh dấu. Nếu đã mở review, đầu vào được giữ ổn định và code mới đợi đến khi review đóng.

Với **Đồng bộ workspace**, trang Kết quả gom danh sách Files/Inbox/Conflict cũ. Mặc định chỉ hiện file cần xử lý; bỏ ô lọc để xem tất cả, hoặc tìm theo đường dẫn. Chọn file → **Xem và xử lý**. Nhận bản mới có backup và kiểm lại dữ liệu; lưu/đóng buffer IDE trước khi áp dụng. Chế độ này cần baseline cố định; đổi nhánh/HEAD cần kết thúc phiên và chuẩn bị phiên mới.

## Tùy chọn

- **Mở bản tích hợp:** chỉ khả dụng khi merge sạch đã hoàn tất. Head mở vùng riêng; guest tải bản sạch qua TLS, xác minh bundle rồi mới công bố checkout trong cache.
- **Tích hợp lại:** dùng khi muốn chạy lại; thông thường ứng dụng tự chạy sau Save/thay đổi nguồn.
- **Báo cáo, xuất Markdown, lịch sử:** tra cứu các lượt với checkpoint đóng băng; không cần trang lịch sử riêng.
- **Nhật ký phiên:** xem hoạt động hoặc lỗi nền khi cần.
- **Quyền thành viên và module, tạm dừng, tiếp tục, backups:** chỉ hiện trong đồng bộ workspace. Chỉ admin được thay quyền.
- **Phạm vi file chia sẻ:** xem danh sách theo policy mà không tạo metadata/DB/khóa trong folder. Đây là xem trước; bundle Git vẫn chứa lịch sử commit, còn policy giới hạn draft và đồng bộ file.
- **Chuyển quyền điều phối…:** chỉ hiện trên máy điều phối của chế độ Tích hợp nhánh khi có thành viên đang online; bàn giao vai trò điều phối (cả phiên 2 máy) trước khi rời phiên. Khi mất kết nối đột ngột ở phiên từ 3 máy trở lên, thành viên còn lại tự bầu máy điều phối mới bằng đa số phiếu sau khoảng 8 giây; máy điều phối cũ quay lại sẽ tự hạ thành thành viên.
- **Kết nối và cấu hình:** tên máy, thông tin LAN, kiểm tra/helper Windows và kết nối thủ công. Các trường IP/cổng không cần điền trong luồng thường.
- **Lưu phiên cũ để mở phiên mới:** dùng sau khi đóng phiên workspace; giữ Git và source.

## Trạng thái và giới hạn

CLEAN xác nhận merge Git sạch. CONFLICT cần resolution; BLOCKED cần xem lý do; WAITING_ARTIFACT tự thử lại khi nguồn có thể truyền bundle. Lỗi tạm thời khi chạy/publish kết quả cũng được thử lại sau khoảng 15 giây. Các file conflict quá nhiều được chia nhóm hiển thị; index giữ đầy đủ file chưa xử lý.

File binary, encoding khác UTF-8 hoặc text quá 256 KiB không được chỉnh qua preview; chọn một phiên bản giữ nguyên bytes. Text UTF-8 được giữ newline CRLF khi bản gốc dùng CRLF thống nhất. Không lưu các dấu conflict chưa xử lý.

Không tự build/kiểm tra API, không tự merge vào main hoặc push GitHub. Tích hợp nhánh không sửa source/index/HEAD; đồng bộ workspace chỉ ghi source khi bạn áp dụng/resolve. Không thấy buffer IDE chưa Save.

Giữ giới hạn đã công bố: IPv4 LAN, tối đa 8 nguồn, draft 10 MiB/file và 64 MiB tổng; bundle 256 MiB; cache budget ứng dụng 5 GiB; lịch sử gần 10 lượt. Tự bầu Head chỉ áp dụng cho Tích hợp nhánh khi đủ đa số (`>= 3` thành viên; phiên 2 máy dùng chuyển quyền thủ công). Không thêm target-ref tùy chỉnh, linked worktree/sparse/submodule hay bộ phân tích API. Chưa nghiệm thu LAN nhiều máy vật lý hoặc Windows VM sạch.
