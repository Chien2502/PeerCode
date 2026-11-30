# Báo cáo kiểm thử MVP

## Các gate đã thực hiện

Chặng 4: 16 test; chặng 5: 19; chặng 6: 21 — đều thành công trước khi sang chặng kế. Gate cuối chạy lại toàn bộ suite và stress sau các regression fixes; kết quả cuối và số đo được ghi trong docs/evidence/final-verification.md.

## Bao phủ

| Nhóm | Ca được kiểm chứng |
|---|---|
| Domain/baseline | revision/path/hash contracts, raw bytes, stable manifest, ignore scope |
| Blob/transfer | hash/size/oversize, corrupt completed blob, bad pin, bounded frame, mTLS transfer |
| Authority | enroll/approve/revoke, observer/ownership, longest prefix, admin cũng cần rule |
| CAS | 16 proposal đồng thời chỉ 1 accept; tombstone/recreate; immutable retry; old ACK không rollback |
| Workspace | Inbox không overwrite draft; durable outbox; create/delete apply; hash own-write suppression |
| Watcher | thư mục mới recursive; nested Git abort không tạo delete giả |
| Recovery | interrupted move rollback từ verified backup; profile lock; archive giữ source/identity |
| Conflict | clean/text conflict, add/add, delete/modify, binary/invalid UTF-8, CRLF/no-final-newline |
| Ba process | A/B/C JVM riêng; B→C bytes trực tiếp; same-base conflict; coordinator restart/offline draft replay |
| Desktop | JavaFX thật render 7 tab, scene snapshot; native launcher/runtime smoke |
| Stress | 2.000 file deterministic; 32 writer/8 store concurrent cùng hash; quota/oversize/corruption/path |

Stress suite Stage12StressSpec cần gọi riêng; tên không nằm trong pattern test mặc định. Thử mất kết nối trong ba-process test là coordinator shutdown/restart, không phải OS process kill ở mọi vị trí ghi journal. Crash journal được fault injection tại trạng thái PREPARED.

## Bằng chứng và giới hạn

Ảnh UI và CSV benchmark được lưu ở docs/evidence. Benchmark đo loopback trên một Windows host, giữ environment; không suy diễn thành tốc độ LAN ba máy. Chưa kiểm thử clean VM, firewall nhiều máy, sleep/resume máy tính, LFS materialization lớn hoặc mọi điểm mất điện. Đây là MVP cá nhân đã kiểm chứng local; các ca nghiệm thu môi trường nằm trong demo.md.

