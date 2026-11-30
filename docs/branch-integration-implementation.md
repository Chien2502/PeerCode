# Triển khai tích hợp nhánh — phạm vi rút gọn

Theo yêu cầu ngày 03/10/2026, bỏ phân tích API, OpenAPI, consumer contract và build/type checker tự động của dự án người dùng. Các phép kiểm thử dưới đây kiểm tra chính PeerCode.

- Chặng 14: chọn checkout hiện có, nhận diện nhánh và trạng thái Git.
- Chặng 15: phiên BRANCH_INTEGRATION, registry nguồn, immutable checkpoint, bundle TLS qua LAN.
- Chặng 16: repository riêng, tích hợp theo thứ tự cố định, preflight từng cặp, conflict/pending.
- Chặng 17: saved draft, đổi nhánh/commit, source generation, stale result.
- Chặng 18: giao diện, lịch sử và báo cáo Markdown.
- Chặng 19: recovery, quota, fault/stress và demo bốn JVM.
- Chặng 20: regression, đóng gói desktop Windows và hướng dẫn sử dụng.

Giữ WORKSPACE_SYNC hiện có và các Git guard. Không ghi HEAD/index/refs của source để tích hợp. Nhánh thử nằm trong cache riêng. Merge sạch chỉ có nghĩa đạt phép merge; không kiểm tra API hay build của dự án.

