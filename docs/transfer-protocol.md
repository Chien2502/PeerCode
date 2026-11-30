# Protocol triển khai

## Control plane

TLS 1.3, xác thực mutual certificate và pin SHA-256. Binary map codec version 1: length prefix, bounded field count/string length, UTF-8 strict, frame tối đa 256 KiB; không native object serialization. Session UUID kiểm tra trên mọi RPC đã vào phiên.

RPC: INFO, JOIN, HEARTBEAT, MEMBERS, APPROVE, REVOKE, POLICY, SET_POLICY, HEAD/HEADS, EVENTS, PROPOSE, HAVE/HAVE_BATCH, ACCESS, CAN_WRITE, WORKSPACE_STATUS, LEAVE. HEADS page 128, EVENTS page 64, HAVE_BATCH 128. Client connect timeout 5 s/read 15 s. Server giới hạn 16 kết nối.

JOIN so Git base/baseline/scope rồi đưa pending; admin duyệt. PROPOSE mang ID immutable, expected revision/hash, base/scope, policy version, target exists/hash/size và provenance khi resolve. ACCEPTED tạo revision mới và event; stale/policy failure giữ draft. Retry ID cũ trả outcome cũ, không tạo revision mới.

## Data plane

Peer mở endpoint riêng, được quảng bá qua metadata đã xác thực. Request/response control frame versioned, length-prefixed tối đa 16 KiB; raw bytes theo size đứng riêng. TLS 1.3 mTLS; data server yêu cầu approved peer và hash có liên hệ với accepted revision. Requester xác minh size và SHA-256 trước publish blob. Hash sai/stream thiếu/oversize không thành completed blob.

Snapshot tối đa 10 MiB, timeout, bounded retry, cooperative interrupt, metrics theo endpoint. Blob cũ hỏng không bị trả về như nội dung hợp lệ. Server đóng active sockets khi runtime dừng.

## Discovery và reconnect

UDP datagram tối đa 1.200 bytes: protocol/version, session UUID, name và control port. IP lấy từ source packet. Cache tối đa 64 phiên, hết hạn 10 s. Không lấy trust fingerprint từ discovery.

Heartbeat presence: ACTIVE dưới 6 s, SUSPECT dưới 10 s, sau đó OFFLINE. Catch-up theo event sequence liên tục; gap thì lấy snapshot heads nhất quán. Outbox giữ qua restart. Backoff 1/2/4/8/15 s + jitter. Không tự bầu coordinator mới.

## Discovery/bootstrap V2

UDP 45454, multicast 239.255.42.99 TTL 1 và broadcast theo interface. DISCOVER/OFFER/ANNOUNCE/HEAD_CLOSED có version/session/pin/repository key/ports/generation. Reply socket riêng mỗi app dùng port động; cache key session+pin, max 64, expiry 10 s.

Control thêm SESSION_DESCRIPTION, BEGIN_JOIN, BASE_MANIFEST, COMPLETE_JOIN; session UUID vẫn bắt buộc. Grants bound peer certificate và attempt ID, expiry 10 phút, tối đa 32; provisioning chưa được PROPOSE. Grant được lưu để restart head; revoked identities không được bootstrap.

Artifact listener mTLS tự cấp TCP port, tối đa 2 transfer; metadata descriptor trước stream raw, SHA-256/size và ACK verified. BUNDLE cap 256 MiB; BASE chỉ whitelist baseline hashes và snapshot cap 10 MiB. Không đưa bundle vào LocalBlobStore.

Guest HEARTBEAT có port/generation; endpoint update lấy observed source IP và từ chối generation cũ. Guest dùng địa chỉ head đã kết nối được để tải data, thay vì tin IP ưu tiên của head trên adapter khác.

## Bầu Head peer mới V2.1 (1.5 / 1.5.1 — BRANCH_INTEGRATION)

- Beacon UDP `SessionAdvertisement` mang thêm trường đơn điệu `term` (`>= 1`). Cache `AppDiscoveryService` lập khóa theo `session`, ưu tiên quảng bá có `(term DESC, generation DESC)`, và chỉ cho phép gói `HEAD_CLOSED` xóa cache khi khớp `(pin, term, generation)` của Head hiện tại.
- Control RPC mở rộng cho `BRANCH_INTEGRATION`:
  - `PRE_VOTE_REQUEST` (`session`, `term`, `candidatePin`): thăm dò đa số trước khi tăng `term`; trả về `PRE_VOTE_GRANTED` (không đổi trạng thái cục bộ) hoặc `PRE_VOTE_REJECTED` (`UNKNOWN_MEMBER`, `STALE_TERM`, `LEADER_ACTIVE` kèm gợi ý `headPin`/`headHost`/`headControl`).
  - `VOTE_REQUEST` (`session`, `term`, `candidatePin`, `controlPort`, `lastRunGen`): trả về `VOTE_GRANTED` (kèm snapshot `sources` và `lastRunGen`) hoặc `VOTE_REJECTED` (`UNKNOWN_MEMBER`, `STALE_TERM`, `ALREADY_VOTED`, `LEADER_ACTIVE` kèm gợi ý `headPin`/`headHost`/`headControl`).
  - `LEADER_ELECTED` (`session`, `term`, `headPin`, `host`, `controlPort`): đồng bộ thông tin Head mới; Head cũ nhận được hoặc thấy `term` cao hơn trên LAN sẽ tự hạ vai trò (`steppedDown`).
  - `HANDOFF` (`session`, `term`, `targetPin`, snapshot `sources`, `lastRunGen`): chuyển quyền có kiểm soát từ Head hiện tại sang peer chỉ định (hoạt động cả với phiên 2 peer).
  - `NOT_HEAD` và `STALE_TERM` (kèm `headPin`/`headHost`/`headControl`): kiểm tra `leaderTerm` trên `REGISTER`/`LIST` và điều hướng peer về đúng Head hợp lệ.
