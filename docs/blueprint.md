# PeerCode — Blueprint triển khai ứng dụng cộng tác mã nguồn Hybrid P2P trong LAN

**Phiên bản tài liệu:** 1.0 · **Ngày:** 02/10/2026 · **Ngôn ngữ:** Tiếng Việt  
**Loại tài liệu:** Đặc tả kiến trúc, phạm vi đồ án và kế hoạch triển khai bằng Codex.  
**Trạng thái:** Thiết kế đề xuất để triển khai; chưa có ứng dụng, phép đo hiệu năng hay kết quả kiểm thử thực tế đi kèm.

> PeerCode là ứng dụng desktop chạy song song với IDE. Mỗi thành viên có một workspace và Git repository riêng. Ứng dụng phát hiện thay đổi đã lưu, kiểm tra quyền theo module, trao đổi mã nguồn trực tiếp giữa các peer trong LAN và hỗ trợ phát hiện, hợp nhất, giải quyết xung đột trước khi nhóm tạo Git commit.

## Mục lục

1. [Nguồn ý tưởng và các quyết định](#s01)
2. [Bài toán, mục tiêu và phạm vi](#s02)
3. [Trải nghiệm sử dụng](#s03)
4. [Kiến trúc Hybrid P2P](#s04)
5. [Công nghệ và tổ chức tiến trình](#s05)
6. [Các bất biến bắt buộc](#s06)
7. [Mô hình dữ liệu và lưu trữ](#s07)
8. [Session, discovery và kết nối](#s08)
9. [Giao thức truyền thông](#s09)
10. [Thuật toán đồng bộ và vòng đời thay đổi](#s10)
11. [Versioning, merge và conflict](#s11)
12. [Role, ownership và reservation](#s12)
13. [An toàn workspace và Git](#s13)
14. [Bảo mật và giới hạn tài nguyên](#s14)
15. [Thiết kế giao diện](#s15)
16. [Cấu trúc mã nguồn](#s16)
17. [Cấu hình và hợp đồng nội bộ](#s17)
18. [Roadmap và thứ tự triển khai](#s18)
19. [Kế hoạch kiểm thử](#s19)
20. [Demo, đo lường và báo cáo](#s20)
21. [Rủi ro và hướng mở rộng](#s21)
22. [Kế hoạch thực thi dành cho Codex](#s22)
23. [Prompt khởi động có thể sao chép](#s23)
24. [Checklist nghiệm thu](#s24)
25. [Tài liệu kỹ thuật tham khảo](#s25)

<a id="s01"></a>
## 1. Nguồn ý tưởng và các quyết định

Tài liệu kế thừa cuộc trao đổi **“Ứng dụng mạng P2P phổ biến”**, đặc biệt yêu cầu của người dùng về ứng dụng độc lập phục vụ đồ án môn học, bắt buộc dùng P2P hoặc P2P lai. Bản đọc được có toàn bộ câu trả lời cuối về desktop; một câu trả lời dài trước đó bị giới hạn ở 20.000 ký tự. Đây là bản tổng hợp và hoàn thiện thiết kế từ nội dung truy xuất được, không phải bản chép nguyên văn toàn bộ hội thoại.

Phân biệt hai nguồn quyết định:

| Nội dung | Nguồn / trạng thái |
|---|---|
| Nhóm lập trình cùng LAN, workspace riêng, phân chia module, phát hiện conflict | Yêu cầu cốt lõi trong hội thoại |
| Ứng dụng desktop độc lập, dùng IDE tùy chọn | Lựa chọn cuối của người dùng; thay thế hướng extension làm giao diện chính |
| Hybrid P2P; coordinator giữ metadata; source truyền trực tiếp peer ↔ peer | Hướng kiến trúc đề xuất cuối trong hội thoại |
| Java 21, JavaFX, Maven, WatchService, SHA-256, JGit | Bộ công nghệ đã được đề xuất; tài liệu chọn làm mặc định triển khai |
| SQLite, metadata CAS, immutable snapshot, Inbox mặc định, TLS có pin danh tính | Quyết định bổ sung của blueprint để đóng các khoảng trống khi triển khai |
| Full-file snapshot trước, patch sau; không tự bầu leader trong MVP | Điều chỉnh phạm vi để đạt một phiên bản có thể hoàn thành và kiểm chứng |

Các ý tưởng đã nêu trước đây vẫn được giữ trong roadmap: patch/diff, presence, editing reservation, checkpoint Git, leader election, AST/LSP, semantic conflict, extension IDE và CRDT/OT. Chúng có mức ưu tiên khác nhau; không coi tất cả là việc phải làm ngay.

### 1.1. Tên đề tài

**Tiếng Việt:** Xây dựng ứng dụng đồng bộ và cộng tác phát triển mã nguồn trong mạng LAN sử dụng mô hình Hybrid Peer-to-Peer với cơ chế phân quyền và phát hiện xung đột.

**Tiếng Anh:** Development of a Hybrid Peer-to-Peer Source Code Synchronization and Collaboration Application with Role-Based Ownership and Conflict Detection.

### 1.2. Quyết định kiến trúc tóm tắt

| Mã | Quyết định | Lý do |
|---|---|---|
| ADR-01 | Desktop độc lập; đồng bộ theo lần lưu file | Không phụ thuộc IDE, thể hiện rõ thành phần mạng |
| ADR-02 | Hybrid P2P, một coordinator cố định trong mỗi session | Đơn giản hóa thứ tự metadata và phân quyền |
| ADR-03 | UDP discovery, TCP/TLS cho control và dữ liệu | Discovery nhẹ; dữ liệu có framing và kênh xác thực |
| ADR-04 | Coordinator cấp `eventSeq` và `fileRevision` bằng CAS | Tránh hai bản cùng được nhận làm head của một đường dẫn |
| ADR-05 | Snapshot bất biến theo SHA-256; merge 3 chiều bằng JGit | Có đúng base của thay đổi chưa commit |
| ADR-06 | Inbox / Review mặc định; auto-apply là tùy chọn có giới hạn | Ứng dụng không thấy buffer chưa lưu trong IDE |
| ADR-07 | Quyền chặn publish/accept, không khóa IDE hay filesystem | Thực thi được trong một ứng dụng độc lập |
| ADR-08 | Khi mất coordinator, ngừng công bố revision mới | Tránh split-brain khi chưa có consensus |
| ADR-09 | Git là lịch sử và checkpoint; không đồng bộ `.git/` | Không làm hỏng Git database và index của từng người |

<a id="s02"></a>
## 2. Bài toán, mục tiêu và phạm vi

### 2.1. Bài toán

Một nhóm 3–5 người cùng sửa một dự án. Mỗi người có IDE, compiler và Git riêng. Nếu chỉ trao đổi code ở bước push/pull, nhóm có thể biết quá muộn rằng hai người đã sửa cùng file, cùng API hoặc sai phạm vi phụ trách. PeerCode bổ sung phản hồi trong lúc làm việc: ai đã lưu thay đổi, thay đổi dựa trên phiên bản nào, ai được phép công bố nó và workspace nào còn đang chờ xử lý.

Ứng dụng phát hiện **khác biệt nội dung đã lưu và xung đột văn bản**. Merge sạch không chứng minh chương trình đúng, không bảo đảm build qua và không phát hiện đầy đủ xung đột nghiệp vụ/API.

### 2.2. Phạm vi nghiệm thu MVP

| Nhóm | Bắt buộc |
|---|---|
| Desktop | Create/Join Session, chọn thư mục, dashboard, peers, files, Inbox, Conflict Center, activity |
| Mạng | 3–5 peer trên cùng IPv4 LAN; UDP discovery; nhập IP:port dự phòng; direct TCP/TLS |
| Session | Kiểm tra repository/base commit; duyệt thành viên; heartbeat; rời/rejoin |
| Đồng bộ | Theo dõi đệ quy; create/modify/delete; snapshot; hash; queue; retry; anti-entropy |
| Nhất quán | Một head được chấp nhận cho mỗi path; revision; idempotency; chống ghi đè revision mới |
| Conflict | 3-way merge cho UTF-8; xử lý thủ công; binary và delete/modify được phân loại rõ |
| Quyền | Admin/Developer/Observer, module ownership, shared module, chặn publish sai quyền |
| An toàn | Ignore secrets, chống path traversal, backup trước apply/delete, staging, crash recovery |
| Git | Cùng HEAD và manifest nền; phát hiện thay đổi Git trong phiên; không auto commit/push |
| Chứng minh | Log luồng B → C trực tiếp, test 3 tiến trình và demo 3 máy |

**MVP thực dụng có hai mốc:** vertical slice 2 peer để chứng minh đường truyền; MVP hoàn chỉnh 3 peer trở lên để nghiệm thu. Vertical slice chưa có bảo mật/merge đầy đủ chỉ được chạy trên fixture kiểm thử, không coi là sản phẩm hoàn thành.

### 2.3. Ngoài phạm vi MVP

- Internet, NAT traversal, STUN/TURN, cloud relay, DHT, QUIC.
- Sửa đồng thời từng ký tự bằng CRDT/OT; theo dõi con trỏ hoặc buffer chưa lưu.
- Semantic merge, AST/LSP, phân tích tác động API, lock theo symbol.
- Leader election tự động và tiếp tục ghi khi mạng bị phân vùng.
- Đồng bộ symlink, junction, submodule, nested repository, quyền Unix và executable bit.
- Rename nguyên tử nhiều file; giao dịch nguyên tử cho cả cây mã nguồn.
- Tự chạy build/test của repository được đồng bộ; tự push lên Git remote.

### 2.4. Tiêu chí thành công

Một người sửa file hợp lệ và lưu. Coordinator nhận metadata, peer khác tải đúng bytes từ tác giả hoặc replica khác, xác minh SHA-256, hiển thị thay đổi và có thể áp dụng an toàn. Hai người sửa từ cùng base không làm mất một nhánh; UI dẫn đến merge hoặc quyết định rõ ràng. Peer sai quyền không được công bố thay đổi. Mất mạng, lặp gói và khởi động lại không tạo revision trùng hoặc ghi đè ngầm.

<a id="s03"></a>
## 3. Trải nghiệm sử dụng

### 3.1. Tạo phiên

1. Chien clone repository, checkout commit nhóm đã thống nhất và mở PeerCode.
2. Chọn thư mục project; ứng dụng kiểm tra Git, file được chia sẻ, đường dẫn và giới hạn kích thước.
3. Xem danh sách sẽ chia sẻ và ignore; giữ bí mật ngoài phạm vi.
4. Chọn **Create Session**; ứng dụng tạo `sessionId`, lưu manifest nền và bắt đầu listener.
5. Giao diện hiển thị mã phiên dễ đọc, địa chỉ, fingerprint của coordinator và số thành viên.
6. Chien tạo module ownership. Đây là vai trò Admin trong ứng dụng; coordinator là vai trò kỹ thuật riêng.

### 3.2. Tham gia

1. An chọn repository riêng có cùng base commit; tìm phiên qua discovery hoặc nhập IP:port.
2. Kiểm tra fingerprint với Chien bằng kênh đã tin cậy; gửi yêu cầu tham gia.
3. Chien duyệt danh tính; An nhận registry thành viên, policy và manifest có revision.
4. PeerCode so sánh nền Git và working tree. Nếu bẩn hoặc khác nền, đưa hướng dẫn sửa; không tự reset.
5. Nếu phiên đã có thay đổi, An tải snapshot cần thiết trực tiếp từ peer giữ blob.
6. Thay đổi đến xuất hiện trong Inbox. Sau khi áp dụng đủ, workspace mới được gắn nhãn **Đã đồng bộ**.

### 3.3. Làm việc hằng ngày

- An lưu `frontend/LoginPage.jsx`; PeerCode debounce, lưu snapshot, kiểm quyền và đề nghị revision.
- Coordinator chấp nhận metadata; Binh tải bytes trực tiếp từ An, có thể xem diff và áp dụng.
- Binh sửa file ngoài module: vẫn giữ được file local, nhưng publish bị từ chối và UI giải thích owner.
- Hai người được quyền cùng sửa `shared/config.json`: nhánh đến sau phải rebase/merge trên head hiện tại.
- Nhóm giải quyết hết conflict, xử lý hết Inbox, chạy build theo thao tác người dùng, rồi kết thúc phiên để tạo checkpoint Git.

<a id="s04"></a>
## 4. Kiến trúc Hybrid P2P

```mermaid
flowchart TB
    CA[Coordinator service trên máy A]
    PA[Peer engine A và workspace A]
    PB[Peer engine B và workspace B]
    PC[Peer engine C và workspace C]
    CA -. Membership / policy / revision .-> PA
    CA -. Membership / policy / revision .-> PB
    CA -. Membership / policy / revision .-> PC
    PA <-->|TLS: blob| PB
    PB <-->|TLS: blob trực tiếp| PC
    PC <-->|TLS: blob| PA
```

### 4.1. Control plane

Coordinator quản lý session, thành viên, địa chỉ, certificate fingerprint, role, ownership, manifest head, revision, event log và gợi ý peer đang giữ blob. Các thao tác thay đổi metadata chạy tuần tự và được ghi bền vững trước khi phản hồi thành công.

Coordinator **không nhận source bytes qua giao thức điều phối** và không merge nội dung thay các peer. Máy A vẫn có peer engine như mọi máy khác: nếu A tải code cho workspace của mình hoặc phục vụ một blob đã có thì đó là lưu lượng data plane bình thường. Phân biệt trách nhiệm logic này trong cả mã nguồn và báo cáo.

### 4.2. Data plane

Mỗi peer mở listener TLS để phục vụ blob đã được phép chia sẻ. Peer nhận chủ động kéo blob theo hash từ tác giả hoặc một holder khác. Không gửi cả project sau mỗi lần Save; chỉ tải những blob chưa có. B và C phải trao đổi trực tiếp dù A là coordinator.

MVP dùng kết nối data theo nhu cầu, không bắt buộc giữ full mesh lâu dài. Nếu giữ một kết nối cho mỗi cặp peer thì số cặp là `n(n−1)/2`; với 5 peer là 10. Control connection riêng có thể làm số socket thực tế lớn hơn công thức này.

### 4.3. Mô hình nhất quán

- Metadata: tuần tự tại một coordinator; CAS trên revision của từng path.
- Blob: bất biến, xác minh theo content hash, sao chép giữa peer.
- Working tree: cập nhật trễ theo Inbox, quyền áp dụng và trạng thái local.
- Hội tụ có điều kiện: các peer phải kết nối lại, còn nguồn dữ liệu và giải quyết/áp dụng thay đổi đang chờ.
- Không tuyên bố mọi workspace luôn giống nhau tức thời hoặc toàn bộ project có giao dịch nguyên tử.

### 4.4. Khi coordinator tắt

Peer vẫn lưu được thay đổi vào outbox local, đọc snapshot đã có và làm việc trong IDE. Không cấp revision, đổi quyền hoặc duyệt thành viên mới. MVP dừng mở transfer mới khi không xác nhận được membership hiện hành; transfer đang chạy có thể hoàn thành vào staging nhưng chưa apply/publish.

Coordinator cũ khởi động lại với cùng identity và database sẽ tiếp tục session sau recovery. Nếu mất database/identity thì dừng phiên cũ và tạo phiên mới từ trạng thái đã đối chiếu. Không tự chọn peer có ID nhỏ nhất làm leader: cách đó thiếu fencing và có thể tạo hai coordinator.

<a id="s05"></a>
## 5. Công nghệ và tổ chức tiến trình

| Thành phần | Lựa chọn mặc định | Ghi chú triển khai |
|---|---|---|
| Language/runtime | Java 21 | Pin toolchain; không cần preview feature |
| Desktop | JavaFX 21.x | Chọn patch cụ thể đã kiểm tra với JDK 21; không lấy major mới nhất tùy ý |
| Build | Maven Wrapper, Maven 3.9.x | Pin phiên bản wrapper và plugin trong repository |
| Discovery | `DatagramSocket` IPv4 broadcast | Manual address là fallback bắt buộc |
| Transport | JSSE `SSLServerSocket` / `SSLSocket` | TLS 1.3, certificate identity được kiểm tra |
| Serialization | Jackson | DTO allowlist; không bật polymorphic default typing |
| File watcher | Java NIO `WatchService` | Recursive registration, debounce, overflow rescan |
| Hash | `MessageDigest` SHA-256 | Hash exact bytes, không hash chuỗi đã đổi newline |
| Git và merge | Eclipse JGit | Đọc HEAD/status, merge nội dung 3 chiều |
| Metadata | SQLite qua JDBC | Transaction, WAL; blob để ngoài database |
| Log | SLF4J + Logback | Log có cấu trúc, không ghi source/secrets |
| Test | JUnit, integration harness nhiều process | Pin phiên bản tương thích JDK 21 |
| Đóng gói | `jpackage`, runtime kèm theo | Làm Windows trước; build gói cho từng OS riêng |

Phiên bản thư viện cụ thể được chốt ở milestone đầu sau một lần build thử, ghi vào `pom.xml` và `docs/dependencies.md`. Không dùng `LATEST`, version range hoặc snapshot động. Đây không phải danh sách khẳng định phiên bản mới nhất tại thời điểm triển khai.

Ứng dụng gồm một JVM cho UI và peer engine; chỉ instance tạo session bật coordinator service. Core không phụ thuộc JavaFX để chạy headless test. I/O, hash và merge chạy nền; cập nhật UI qua JavaFX Application Thread. Có bounded queue, giới hạn kết nối và một executor ghi SQLite; không để thread mạng tự sửa model UI.

<a id="s06"></a>
## 6. Các bất biến bắt buộc

1. **Không dùng timestamp hoặc “last writer wins” để chọn nội dung thắng.** Thời gian chỉ phục vụ hiển thị/log.
2. **Không có source bytes trong coordinator protocol.** Chỉ path, hash, size, revision và thông tin điều phối.
3. **Không thay thế local bytes chưa được bảo vệ.** Lưu snapshot/backup và kiểm tra lại trạng thái trước apply.
4. **Hash giống nhau chỉ chứng minh bytes giống nhau.** Không chứng minh quan hệ tổ tiên, quyền hay độ mới.
5. **Tách `knownHead`, `appliedBase` và `workingHash`.** Nhận thông báo revision không có nghĩa đã áp dụng.
6. **Mỗi proposal có identity bất biến.** Retry cùng ID/cùng payload trả lại kết quả cũ; cùng ID/khác payload bị từ chối.
7. **ACK phân biệt rõ.** `COMMITTED` là metadata bền vững; `HAVE_BLOB` là đã có bytes; `APPLIED` là đã tích hợp vào workspace.
8. **Merge cần snapshot base thật.** Git base commit chỉ là nền ban đầu; không thay thế các base chưa commit sau đó.
9. **Kiểm quyền ở coordinator và nơi phục vụ/nhận dữ liệu.** Không tin UI, `peerId` hoặc role tự khai trong JSON.
10. **Tombstone giữ lịch sử xóa.** Không bỏ record ngay sau xóa rồi làm file cũ sống lại khi peer offline trở về.
11. **Không đưa `.git/`, state nội bộ hoặc secret mặc định vào mạng.** Không tự thay đổi index/branch của Git.
12. **Đồng bộ thành công phải có nghĩa cụ thể.** UI chỉ báo workspace synced khi revision đã áp dụng khớp, bytes khớp và không có local pending/conflict.

<a id="s07"></a>
## 7. Mô hình dữ liệu và lưu trữ

### 7.1. Danh tính và version

| Trường | Ý nghĩa |
|---|---|
| `peerId` | Định danh gắn với public key/certificate đã duyệt; không dựa vào display name/IP |
| `sessionId` | UUID ngẫu nhiên đầy đủ; mã ngắn trên UI chỉ để nhận diện |
| `projectId` | UUID của cấu hình dự án; commit hash không đủ làm project identity |
| `sessionGeneration` | Số thế hệ cố định của session; MVP không đổi leader/generation giữa phiên |
| `eventSeq` | Số thứ tự tăng toàn phiên cho sự kiện metadata bền vững |
| `fileRevision` | Số tăng trên một path, chỉ coordinator cấp khi accept |
| `proposalId` | UUID của một đề nghị nội dung bất biến |
| `messageId` | UUID cho một message; retry logic dựa thêm vào proposal/request ID |
| `contentHash` | 64 ký tự hex SHA-256 lowercase của raw bytes; `null` cho tombstone |
| `baseRevision` / `baseHash` / `baseExists` | Phiên bản nội dung mà proposal dựa trên; không tồn tại thì hash=null, exists=false |
| `expectedHeadRevision` | Head mà proposal kỳ vọng khi coordinator thực hiện CAS |
| `membershipVersion` / `policyVersion` | Version của registry và quyền; độc lập với file revision |

MVP khởi tạo revision 0 cho mỗi file trong manifest nền. Path chưa từng tồn tại có head ảo revision 0, `exists=false`; lần create đầu được revision 1. Path bị xóa vẫn giữ revision và tombstone; recreate phải dựa trên revision tombstone hiện tại. Revision không quay về 0.

### 7.2. Các thực thể

| Thực thể | Trường quan trọng |
|---|---|
| Session | ID, project, baseCommit, baselineManifestHash, coordinatorId, policyVersion, state |
| Member | peerId, certFingerprint, displayName, appRole, moduleRoles, endpoints, status |
| OwnershipRule | ruleId, pathPrefix, writers, resolvers, shared |
| FileHead | path, revision, exists, hash, size, authorId, proposalId, eventSeq |
| Proposal | ID, author, path, operation, base revision/hash, expected head, result hash/size, policy version |
| FileState local | known head, applied revision/hash/exists, working hash, incoming state, local draft ID |
| Blob | hash, size, verified, local storage location, pinned references |
| Conflict | ID, path, base/local/remote snapshot refs, target revision, kind, status, resolver |
| Outbox | proposal hoặc draft, immutable payload digest, retry count, last outcome |
| ApplyJournal | path, preimage hash, target hash/tombstone, backup ref, stage, error |
| ActivityEvent | timestamp, category, peer, path, eventSeq/messageId, result |

### 7.3. Cấu trúc state local

```text
<workspace>/
  .git/                         # do Git quản lý; tuyệt đối không truyền
  .peercodeignore                # policy loại trừ đã thống nhất cho session
  .peercode/
    project.json                # project/session binding, schema version
    state.db                    # metadata local; coordinator có thêm bảng authority
    blobs/ab/<full-sha256>       # immutable content-addressed snapshots
    incoming/<transfer-id>.part  # bytes chưa xác minh
    backups/<operation-id>/      # preimage và metadata phục hồi
    conflicts/<conflict-id>/     # base/local/remote/result cho UI
    logs/                       # log xoay vòng
```

Private key đặt trong app profile của hệ điều hành, không trong thư mục dự án có thể chia sẻ. Export ownership/session để báo cáo là bản JSON đã bỏ credentials; `state.db` là nguồn state chính, không đồng thời dùng nhiều file JSON mutable làm authority.

### 7.4. Database

Bảng coordinator: `sessions`, `members`, `policies`, `file_heads`, `file_history`, `proposal_outcomes`, `metadata_events`, `blob_holders`. `proposal_outcomes` lưu cả accepted và rejected, digest payload và tác giả đã xác thực. Bảng mỗi peer: `local_files`, `blobs`, `drafts`, `outbox`, `inbox`, `conflicts`, `apply_journal`, `event_cursor`.

- Unique `(session_id, proposal_id)` và `(session_id, path, revision)`.
- Transaction accept gồm: kiểm quyền hiện tại → kiểm expected revision/hash → ghi history → cập nhật head → ghi event và kết quả proposal → commit → gửi ACK.
- Serialize thao tác coordinator bằng một executor; transaction vẫn là ranh giới bảo đảm khi crash.
- Commit blob vào kho bằng verify-hash + durable write trước khi ghi reference đã hoàn tất.
- Giữ toàn bộ blob/history/tombstone trong phiên MVP, đặt quota và dừng nhận thay đổi khi hết dung lượng. GC chỉ làm sau khi phiên kết thúc và không còn draft/conflict/journal tham chiếu.
- WAL hỗ trợ đọc trong lúc ghi nhưng vẫn phải xử lý writer contention; chọn cấu hình durability rõ ràng và test restart.

### 7.5. Ba trạng thái không được nhập làm một

Ví dụ local đang dựa trên revision 7 nhưng sửa chưa publish; mạng báo revision 9:

```text
knownHead       = (rev 9, hash R)
appliedBase     = (rev 7, hash B)
workingSnapshot = hash L

merge(base=B, local=L, remote=R)
```

Không gán `appliedBase=9` khi chỉ mới nhận metadata. Nếu người dùng giữ file local, trạng thái tiếp tục là diverged/pending, không báo synced.

<a id="s08"></a>
## 8. Session, discovery và kết nối

### 8.1. Trạng thái session và peer

```text
Session local:
IDLE → VALIDATING → CREATING hoặc JOINING → SYNCING → ACTIVE
ACTIVE → PAUSED → SYNCING → ACTIVE
ACTIVE → COORDINATOR_UNREACHABLE → RECONNECTING → SYNCING
ACTIVE/PAUSED → LEAVING → CLOSED

Member tại coordinator:
PENDING_APPROVAL → ACTIVE → SUSPECT → OFFLINE
ACTIVE/OFFLINE → REVOKED
```

`ACTIVE` chỉ nói kết nối và membership hợp lệ, không đồng nghĩa mọi file đã đồng bộ. UI phải hiển thị riêng network state và workspace state.

### 8.2. LAN discovery

Mặc định coordinator gửi `SESSION_ANNOUNCE` mỗi 3 giây trên broadcast address của interface IPv4 được chọn; session list hết hạn sau 10 giây không thấy announce. Discovery dùng UDP port cấu hình được, mặc định `45454`; control TLS mặc định `45455`, peer data TLS mặc định `45456`. Đây là cổng ứng dụng đề xuất, không phải cổng được đăng ký riêng cho PeerCode. Cho phép đổi cổng và báo lỗi bind cụ thể.

```json
{
  "protocolVersion": 1,
  "type": "SESSION_ANNOUNCE",
  "sessionId": "11111111-1111-4111-8111-111111111111",
  "displayName": "ChatApp LAN",
  "coordinatorId": "peer-chien",
  "controlPort": 45455,
  "peerCount": 3
}
```

Tên và ID trong ví dụ chỉ minh họa. `peerId` production phải được ràng buộc với khóa đã tin cậy. Không quảng bá token, secret, file list hoặc source. Packet discovery tối đa 1.200 bytes; từ chối JSON lỗi/quá cỡ, rate-limit và coi mọi trường là chưa xác thực.

Lấy địa chỉ nguồn của packet làm gợi ý kết nối; endpoint được xác nhận lại qua handshake. Không coi IP khai trong JSON hay discovery fingerprint là bằng chứng danh tính. Multi-NIC/VPN có thể làm discovery nhầm interface; UI cho chọn card mạng. Wi-Fi client isolation/firewall có thể chặn peer-to-peer dù cùng SSID; nhập IP chỉ giải quyết discovery, không vượt qua cô lập mạng.

### 8.3. Join handshake

1. Peer khởi tạo identity local và mở data listener.
2. Mở kênh enrollment TLS xác thực server; người dùng kiểm tra fingerprint coordinator qua màn hình máy tạo phiên hoặc kênh nhóm đã tin cậy. Kênh này chỉ nhận các message enrollment bị giới hạn, chưa phải control connection của member.
3. Gửi `HELLO`: protocol version, capabilities, candidate certificate/public key, endpoint data. `HELLO_ACK` trả challenge nonce mới cùng cấu hình join tối thiểu: `projectId`, baseCommit, frozen scope/ignore, policy hash và giới hạn. Chưa cung cấp file manifest, registry đầy đủ hoặc blob.
4. Peer đọc cấu hình đó, kiểm tra local Git/tree, snapshot baseline và tính baseline manifest hash. Với clone chưa có project binding, tiếp nhận `projectId` từ session đã xác minh sau khi kiểm tra tương thích; không tạo UUID khác rồi bắt buộc chúng giống nhau.
5. Gửi `JOIN_REQUEST` với baseline hash, policy hash, display name và chữ ký chứng minh sở hữu candidate private key. Chữ ký ràng buộc nonce dùng một lần, session, coordinator fingerprint và digest request bằng encoding xác định; không dùng display name làm danh tính. Nếu cấu hình join đổi trong lúc tính, trả lỗi để tải/tính lại.
6. Coordinator xác minh chữ ký và baseline, để `PENDING_APPROVAL`. Admin kiểm fingerprint của người tham gia trước khi duyệt; identity chưa duyệt không được truy cập manifest/blob. Nonce hết hạn hoặc đã dùng không được replay.
7. Admin duyệt; coordinator ghi membership trước khi trả `JOIN_ACCEPT`. Peer đóng enrollment connection và mở control connection mTLS với identity đã pin; nhận registry và policy đầy đủ qua kênh này.
8. Peer tải metadata snapshot nhất quán và log sau snapshot; mở data connection mTLS đến holder cần thiết.
9. Catch-up hoàn tất về metadata; bytes được tải, xác minh rồi đưa vào Inbox. Trạng thái workspace chỉ synced sau apply cần thiết.

MVP giới hạn join mới ở working tree sạch trong phạm vi chia sẻ. Khi tạo/join, snapshot mọi file nền revision 0 vào blob store trước khi cho phép thay đổi; đăng ký holder cho baseline. Manifest hash đơn thuần không bảo đảm base bytes còn tồn tại khi workspace đã bị sửa. Rejoin là luồng khác: được phép có dirty local và outbox, phải giữ base cũ và reconcile trước khi publish.

### 8.4. Heartbeat và reconnect

- Heartbeat 2 giây; sau khoảng 6 giây hiển thị suspect, sau 10 giây đánh dấu mất control connection.
- Dùng thời gian đơn điệu của máy để tính timeout; không so timestamp giữa hai máy.
- Reconnect với backoff có jitter, ví dụ 1 → 2 → 4 → 8 → 15 giây, tối đa 15 giây.
- Mỗi kết nối được gán `connectionId` và handshake nonce mới. Response cũ không được giải quyết request trên kết nối mới; revision vẫn được đối chiếu bằng session/generation/eventSeq.
- Coordinator restart giữ nguyên session generation và event sequence bền vững. Các socket cũ bị loại; không cần tăng generation như một cách giả lập consensus.
- Rejoin gửi `lastEventSeq`, danh tính đã duyệt và outbox IDs cần tra cứu. Không tự cấp lại quyền đã bị thu hồi.

### 8.5. Snapshot và replay không bị hở dữ liệu

Coordinator tạo manifest snapshot tại `snapshotSeq=S` bằng consistent read. Snapshot phân trang tối đa 256 record hoặc 192 KiB/trang, có `snapshotId`, `pageIndex`, `isLast`; các trang cùng nhìn một state. Peer lắp snapshot vào transaction local, đặt cursor S, rồi replay event `S+1...`.

Event stream giữ thứ tự nhưng client vẫn kiểm tra: duplicate seq bỏ qua sau đối chiếu; seq bị thiếu thì dừng advancement và xin replay. Không áp dụng page snapshot cũ đè lên event mới đã nhận; buffer event đến trong lúc lắp snapshot. MVP giữ log suốt phiên; nếu cursor/snapshot không còn hợp lệ thì tải snapshot mới.

<a id="s09"></a>
## 9. Giao thức truyền thông

### 9.1. Framing

Control channel: mỗi message gồm **4-byte unsigned length, big-endian**, sau đó đúng `length` bytes JSON UTF-8. Giới hạn JSON frame mặc định 256 KiB. TCP là byte stream; phải đọc đủ header và body, xử lý partial read, nhiều frame trong một read và EOF giữa frame. Không dùng `readLine()` hoặc giả định một `write()` tương ứng một message.

Data channel dùng cùng kiểu JSON framing cho `DATA_HELLO`, `BLOB_GET` và `BLOB_HEADER`. Sau header thành công là **đúng N raw bytes** như `size`; sau N bytes trở về framed JSON cho ACK. Mỗi data connection chỉ có một transfer đang chạy. Không nhét blob vào JSON/base64. MVP retry từ đầu khi tải dở; block resume/patch chưa thuộc v1.

Không cấp phát array theo length tùy ý trước khi kiểm tra giới hạn. Transfer đọc stream từng buffer, ví dụ 64 KiB, có deadline và quota. Không bật Java native object deserialization trên socket.

### 9.2. Envelope chung

```json
{
  "protocolVersion": 1,
  "type": "PROPOSE_CHANGE",
  "messageId": "22222222-2222-4222-8222-222222222222",
  "requestId": "33333333-3333-4333-8333-333333333333",
  "sessionId": "11111111-1111-4111-8111-111111111111",
  "sessionGeneration": 1,
  "senderPeerId": "peer-an",
  "payload": {
    "proposalId": "44444444-4444-4444-8444-444444444444",
    "path": "frontend/LoginPage.jsx",
    "operation": "UPSERT",
    "baseRevision": 7,
    "baseExists": true,
    "baseHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    "expectedHeadRevision": 7,
    "resultHash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
    "size": 2048,
    "policyVersion": 3,
    "mergeParents": []
  }
}
```

Hash lặp `a`/`b` là placeholder có hình dạng hợp lệ để đọc schema, không phải hash của file mẫu. Fixture kiểm thử phải sinh hash từ bytes thật. Mọi ID tác giả được đối chiếu certificate của connection; `senderPeerId` không tự chứng thực. JSON timestamp nếu bổ sung chỉ dùng log. V1 từ chối protocol major khác; trường mở rộng không biết có thể bỏ qua, nhưng type/operation lạ phải trả lỗi.

`UPSERT` bao gồm create hoặc modify theo trạng thái head; `DELETE` yêu cầu `resultHash=null`, `size=0`. File rỗng vẫn là `UPSERT` với hash SHA-256 của zero bytes, khác hoàn toàn tombstone. Trong proposal thường, base phải đúng expected head. Proposal merge dùng current head làm base công bố; base cũ và các candidate nguồn được giữ trong `mergeParents`/conflict metadata, không làm CAS dựa trên head cũ.

### 9.3. Nhóm message v1

| Message | Hướng | Tác dụng / response |
|---|---|---|
| `SESSION_ANNOUNCE` | Coordinator → LAN UDP | Hiển thị session; không xác thực |
| `HELLO`, `HELLO_ACK` | Peer ↔ Coordinator | Enrollment: version, capability, challenge và frozen join config; không cấp quyền đọc |
| `JOIN_REQUEST`, `JOIN_PENDING`, `JOIN_ACCEPT`, `JOIN_REJECT` | Peer ↔ Coordinator | Duyệt membership, kiểm tra nền |
| `HEARTBEAT`, `HEARTBEAT_ACK` | Peer ↔ Coordinator | Liveness, version registry/policy, eventSeq mới nhất |
| `MEMBERS_SNAPSHOT`, `MEMBER_CHANGED` | Coordinator → Peer | Endpoint và certificate registry đáng tin cậy |
| `POLICY_GET`, `POLICY_SNAPSHOT`, `POLICY_CHANGED` | Peer ↔ Coordinator | Ownership versioned; thay đổi bởi Admin |
| `POLICY_UPDATE`, `POLICY_UPDATE_RESULT` | Admin peer ↔ Coordinator | Đổi ownership bằng expected policy version, không đổi frozen shared scope |
| `MEMBER_REVOKE`, `MEMBER_REVOKE_RESULT` | Admin peer ↔ Coordinator | Thu hồi membership; phát `MEMBER_CHANGED` |
| `MANIFEST_REQUEST`, `MANIFEST_PAGE` | Peer ↔ Coordinator | Catch-up hoặc anti-entropy |
| `EVENTS_REQUEST`, `EVENTS_PAGE` | Peer ↔ Coordinator | Replay từ cursor |
| `PROPOSE_CHANGE` | Author → Coordinator | Đề nghị metadata bằng CAS |
| `CHANGE_ACCEPTED`, `CHANGE_REJECTED` | Coordinator → Author | Kết quả bền vững hoặc mã lỗi |
| `PROPOSAL_STATUS_REQUEST`, `PROPOSAL_STATUS` | Peer ↔ Coordinator | Khôi phục sau mất ACK |
| `HEAD_CHANGED` | Coordinator → Members | Head mới; metadata-only |
| `BLOB_LOCATE`, `BLOB_HOLDERS` | Peer ↔ Coordinator | Tìm holder; đây là hint có thể đã cũ |
| `BLOB_ACCESS_CHECK`, `BLOB_ACCESS_RESULT` | Holder ↔ Coordinator | Kiểm quyền requester trên path/revision/hash trước transfer mới |
| `HAVE_BLOB` | Peer → Coordinator | Đã lưu và verify blob của một revision |
| `APPLIED_STATUS` | Peer → Coordinator | Báo trạng thái workspace để hiển thị; không cấp revision |
| `DATA_HELLO`, `DATA_HELLO_ACK` | Peer ↔ Peer | Xác thực membership ở data endpoint |
| `BLOB_GET`, `BLOB_HEADER`, `BLOB_RECEIVED` | Peer ↔ Peer | Yêu cầu hash, truyền N bytes, ACK đã verify |
| `CONFLICT_NOTICE`, `CONFLICT_STATUS` | Peer ↔ Coordinator | Metadata trạng thái conflict; không gửi nội dung |
| `PEER_LEAVE`, `SESSION_CLOSE` | Peer ↔ Coordinator | Đóng sạch; không xóa local edits |
| `ERROR` | Bên nhận → Bên gửi | Mã lỗi có cấu trúc, requestId tương ứng |

Tên `FILE_CREATE`, `FILE_CHANGE`, `FILE_DELETE`, `SYNC_REQUEST/RESPONSE` trong ý tưởng ban đầu được chuẩn hóa thành operation của `PROPOSE_CHANGE` và các message manifest/blob ở trên. Không triển khai song song hai protocol khác nhau. `EDIT_START/EDIT_END` giữ cho reservation ở giai đoạn sau.

### 9.4. Kết quả accepted và thông báo head

```json
{
  "type": "CHANGE_ACCEPTED",
  "payload": {
    "proposalId": "44444444-4444-4444-8444-444444444444",
    "path": "frontend/LoginPage.jsx",
    "fileRevision": 8,
    "eventSeq": 104,
    "exists": true,
    "contentHash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
    "size": 2048,
    "authorPeerId": "peer-an"
  }
}
```

Ví dụ rút gọn bỏ envelope đã định nghĩa. Coordinator phát `HEAD_CHANGED` chứa cùng dữ liệu tới các peer. Không dùng ACK accepted làm bằng chứng rằng mọi peer đã nhận hoặc apply.

### 9.5. Mã lỗi tối thiểu

| Mã | Cách client xử lý |
|---|---|
| `PROTOCOL_UNSUPPORTED`, `INVALID_FRAME` | Dừng connection; giải thích incompatibility |
| `UNAUTHORIZED`, `MEMBER_REVOKED` | Dừng đọc/publish, giữ local work |
| `BASE_MISMATCH`, `MANIFEST_MISMATCH` | Join bị từ chối; không tự reset repository |
| `POLICY_STALE` | Tải policy; đánh giá lại quyền, tạo proposal mới khi cần |
| `OWNERSHIP_DENIED` | Giữ draft, hiển thị owner và quyền hiện tại |
| `STALE_HEAD` | Nhận current head, tải blob, merge/review; không retry payload cũ vô hạn |
| `PROPOSAL_ID_REUSED` | Lỗi logic nếu ID cũ dùng payload khác |
| `INVALID_PATH`, `CASE_COLLISION` | Không ghi file; yêu cầu xử lý đường dẫn |
| `TOO_LARGE`, `QUOTA_EXCEEDED` | Dừng trước cấp phát/ghi quá giới hạn |
| `CONTENT_UNAVAILABLE` | Giữ pending; tìm holder khác, không suy ra delete |
| `HASH_MISMATCH`, `TRANSFER_INTERRUPTED` | Xóa/quarantine `.part`, retry có giới hạn |
| `LOCAL_CHANGED`, `APPLY_BLOCKED` | Rescan và đưa lại vào Inbox/conflict |

### 9.6. Retry và chống trùng

Outbox lưu payload canonical và digest trước lần gửi đầu. Retry sau timeout giữ nguyên `proposalId` và payload; có thể đổi `messageId` cho attempt mới. Coordinator tra accepted/rejected result trước rồi mới xử lý mới; kết quả retry cũ không bị đánh giá lại theo quyền vừa thay đổi nếu proposal đã commit. Membership đã bị thu hồi vẫn không được mở connection mới để lấy dữ liệu.

Khi gặp `STALE_HEAD`, `POLICY_STALE` hoặc payload cần sửa, tạo proposal ID mới có liên kết `supersedes`; không đổi nội dung của ID cũ. Giới hạn retry transfer tự động 3 lần trước khi chuyển sang chờ người dùng/mạng; không busy-loop. Lỗi kết nối control có backoff riêng.

<a id="s10"></a>
## 10. Thuật toán đồng bộ và vòng đời thay đổi

### 10.1. Quét nền và theo dõi file

1. Quét cây trong phạm vi chia sẻ; chỉ file thường; áp dụng ignore/path policy trước khi đọc.
2. Đăng ký watcher cho từng thư mục; thư mục mới phải đăng ký cây con và quét ngay để không bỏ sót file đã được tạo bên trong.
3. Gom sự kiện theo path, debounce mặc định 400 ms.
4. Đọc bytes vào snapshot; kiểm size/mtime trước và sau đọc, retry nếu thay đổi. Đây là heuristic đọc ổn định, không phải lock với IDE.
5. Hash snapshot đã đọc; nếu khác state thì lưu blob và tạo local draft.
6. Khi `OVERFLOW`, key invalid hoặc sự kiện không đủ để suy luận, đánh dấu subtree cần rescan; chạy periodic rescan 30 giây và anti-entropy metadata 15 giây.
7. Hash là quyết định cuối; event chỉ là gợi ý. Pattern IDE ghi temp + rename phải được đối chiếu thành thay đổi nội dung thật.

WatchService có thể mất/trùng sự kiện và `ENTRY_MODIFY` không chứng minh writer đã hoàn tất. Xem [Java 21 WatchService](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/WatchService.html) và [ví dụ recursive watcher của Oracle](https://docs.oracle.com/javase/tutorial/essential/io/notification.html). Debounce/rescan là thiết kế của PeerCode để xử lý giới hạn này.

### 10.2. Publish một thay đổi bình thường

```mermaid
sequenceDiagram
    participant IDE as IDE của B
    participant B as Peer B
    participant A as Coordinator A
    participant C as Peer C
    IDE->>B: Lưu file trên đĩa
    B->>B: Debounce, snapshot, SHA-256, lưu outbox
    B->>A: PROPOSE_CHANGE với expected revision
    A->>A: ACL + CAS + transaction metadata
    A-->>B: CHANGE_ACCEPTED
    A-->>C: HEAD_CHANGED
    C->>B: BLOB_GET qua TLS trực tiếp
    B-->>C: BLOB_HEADER và raw bytes
    C->>C: Verify hash, lưu blob, đưa vào Inbox
    C-->>A: HAVE_BLOB
    C->>C: Người dùng xem và Apply
    C-->>A: APPLIED_STATUS
```

Pseudocode của coordinator:

```text
accept(proposal, authenticatedPeer):
  validate envelope, session, path, sizes and immutable payload digest
  begin transaction on coordinator writer
    if proposalId exists:
      reject if authenticated author or payload digest differs
      otherwise return stored outcome
    verify active membership and latest ownership policy
    current = fileHead(path) or virtualAbsentRevision0
    if baseRevision != expectedHeadRevision or expectedHeadRevision != current.revision:
      persist rejection STALE_HEAD with observed head
    else if proposal.baseHash/baseExists is inconsistent with current:
      persist rejection STALE_HEAD
    else:
      assign fileRevision = current.revision + 1
      assign eventSeq = previousEventSeq + 1
      atomically store history, head, event and accepted result
  commit durable transaction
  send stored outcome; broadcast event if newly accepted
```

Coordinator chỉ biết hash/size do author khai, không chứng minh nội dung có thật hay hợp lệ về nghiệp vụ. Peer nhận phải verify bytes; author lỗi/ác ý được đánh dấu và có thể bị thu hồi membership. Không biến hash thành cơ chế chứng thực nội dung đúng.

### 10.3. Replica và khả dụng dữ liệu

Để v1 đơn giản, **accepted chỉ yêu cầu blob đã lưu tại author**. Mỗi receiver tải thành công sẽ gửi `HAVE_BLOB`; coordinator lưu holder hint. Ưu tiên author, sau đó các holder online khác. Holder chỉ phục vụ blob gắn với revision/path được chia sẻ và requester có membership hợp lệ; không phục vụ mọi file theo hash tùy ý.

Hệ quả bắt buộc ghi rõ: author offline trước khi có replica thì revision vẫn accepted nhưng bytes tạm thời `CONTENT_UNAVAILABLE`. Không rollback metadata, không ghi file rỗng và không coi đó là delete. UI hiện “Đã công bố; dữ liệu hiện chưa có peer online cung cấp”. Author quay lại hoặc replica lên mạng thì tải tiếp.

Nâng cấp P1 có thể yêu cầu một replica bền vững trước accept, thêm ticket/receipt xác thực của peer giữ blob. Phải đặc tả riêng luồng phân phối candidate chưa accepted; không thêm quy tắc này vào v1 khi protocol chưa hỗ trợ. Snapshot đã dùng làm base/conflict không bị GC giữa phiên.

### 10.4. Peer nhận thay đổi

1. Lưu `HEAD_CHANGED` theo event sequence; cập nhật `knownHead`.
2. Nếu blob đã có và verified thì dùng lại; nếu chưa có, tải vào `.part` từ một holder.
3. Kiểm đúng N bytes, size, hash và path association. Chỉ sau verify mới đặt vào blob store.
4. Đọc `appliedBase` và snapshot working tree; phân loại clean/dirty/diverged/conflict.
5. Mặc định đưa vào Inbox và tính diff/merge preview trong staging; không sửa source thật.
6. Sau apply thành công, cập nhật applied base và trạng thái. Nếu publish candidate mới thì chờ CAS accepted.

Cho phép peer bỏ qua việc áp dụng revision trung gian bằng cách tải head mới nhất, nhưng phải giữ base của local draft và lịch sử cần thiết. Nếu target đang xem đã bị thay bằng revision mới, UI báo preview cũ và yêu cầu refresh.

### 10.5. Publish trong lúc người dùng tiếp tục sửa

Chỉ cho một proposal đang chờ kết quả trên mỗi path. File có thể tiếp tục được lưu; các save mới nằm trong draft kế tiếp, không thay bytes của proposal đã gửi.

Khi proposal P accepted và workspace vẫn khớp bytes của P, có thể đặt applied base thành revision của P và clean. Nếu có bản local mới tiếp nối P, đặt base thành P nhưng vẫn dirty với snapshot mới. Nếu không xác định được quan hệ do restore/apply/Git operation xen vào, giữ base cũ, chuyển sang reconcile; không đoán.

Khi proposal P bị stale và đã có save L2 mới hơn snapshot P, merge trên snapshot local mới nhất còn đúng quan hệ với base; giữ P và L2 để phục hồi. Không tự publish P rồi ghi P trở lại đè L2.

### 10.6. Own-write và feedback loop

Khi PeerCode apply, lưu expected post-write hash trong journal và ledger. Watcher nhận event đọc lại actual bytes: nếu khớp content đã apply thì không tạo proposal lặp. Nếu khác thì là thay đổi cần xử lý. Không tắt watcher toàn cục hoặc bỏ mọi event của path trong 500 ms, vì có thể bỏ mất một lần Save của người dùng ngay sau apply.

### 10.7. Delete và rename

- Delete là proposal metadata có tombstone; chỉ delete file local sau xác nhận/áp dụng, backup và journal.
- Delete thư mục chuyển thành các delete cho file trong scope; không recursive-delete thư mục nhận từ mạng. Chỉ dọn thư mục trống khi an toàn.
- Rename/move được biểu diễn delete path cũ + create path mới, kiểm quyền ở cả hai path.
- V1 không bảo đảm hai operation rename là nguyên tử; có thể có trạng thái tạm thời chứa cả hai hoặc thiếu một. UI/log ghi rõ.
- Case-only rename và file-vs-directory collision trên Windows chuyển sang lỗi có hướng dẫn, không đoán cách đổi tên.

<a id="s11"></a>
## 11. Versioning, merge và conflict

### 11.1. Xác định base, local, remote

`B` là snapshot mà local edit dựa vào, `L` là local snapshot hiện tại, `R` là nội dung của authoritative head. Snapshot tồn tại/xóa phải có kiểu riêng; đừng dùng empty bytes để đại diện file không tồn tại.

| Trạng thái | Xử lý |
|---|---|
| `L == R` và trạng thái tồn tại giống nhau | Không ghi file; đối chiếu revision/history rồi cập nhật base phù hợp |
| `L == B`, `R != B` | Incoming fast-forward; đưa vào Inbox |
| `L != B`, `R == B` | Local change; vẫn CAS theo current revision vì có thể có ABA |
| `L != B`, `R != B`, `L != R`, cả ba là text | Thử merge 3 chiều trên snapshot |
| Merge text sạch | Candidate kết quả; preview, áp dụng có kiểm tra, publish CAS trên R |
| Merge có hunk xung đột | Tạo ConflictRecord; giữ source local |
| Cả hai create cùng path, bytes khác | `ADD_ADD`; không có common file base |
| Một bên delete, bên kia modify | `DELETE_MODIFY`; cần quyết định |
| Cả hai delete | Đồng thuận tombstone; cập nhật revision phù hợp |
| Binary/encoding không hỗ trợ | `BINARY_DIVERGENCE`; không line-merge |
| Không lấy được base/remote blob | `MISSING_BASE`/`CONTENT_UNAVAILABLE`; dừng merge |

`revision` ngăn ABA: nội dung A → B → A có cùng hash cuối nhưng revision khác. Client vẫn phải reconcile theo revision, không lờ đi các operation đã xảy ra.

### 11.2. Ví dụ hai tác giả

```text
Head ban đầu: rev12, hash H0
An sửa từ H0 → HA; Binh sửa từ H0 → HB

An:   CAS expected=12 → accepted rev13, HA
Binh: CAS expected=12 → STALE_HEAD rev13, HA

Binh tải HA và thực hiện merge(B=H0, L=HB, R=HA).
```

Nếu merge sạch tạo HM, Binh review kết quả và gửi proposal mới `expectedHeadRevision=13`, `baseHash=HA`, `resultHash=HM`, cùng provenance của H0/HB/HA. Coordinator accepted thành rev14 nếu head còn là rev13. Nếu người khác đã tạo rev14 trước, merge candidate phải được rebase lên head mới; không force overwrite.

Nếu merge conflict, có thể giữ `BASE`, `LOCAL`, `REMOTE`, `RESULT` trong Conflict Center. Resolver không được dùng timestamp để tự chọn một bên.

Nếu người dùng áp dụng candidate M vào workspace **trước** khi publish, đặt `appliedBase=R`, `working=M` và trạng thái dirty: R đã được tích hợp, M vẫn là thay đổi local chưa accepted. Chỉ sau accept M mới trở thành base có revision mới. Nếu CAS stale, merge tiếp với base R, snapshot local mới nhất và head mới. Không đánh dấu candidate tạm là phiên bản chung. Nếu chỉ publish M từ staging mà chưa apply local, giữ applied base cũ và pending local integration; nên tránh luồng này trong UI v1 để dễ kiểm chứng.

### 11.3. Adapter JGit

Dùng `RawText` và `MergeAlgorithm` cho merge nội dung trong bộ nhớ, đọc kết quả conflict qua API đã kiểm tra ở phiên bản JGit được pin. Không gọi repository-level merge/rebase để giải quyết từng file PeerCode vì có thể tác động index/worktree Git.

Chỉ auto-merge file UTF-8 hợp lệ, không NUL/binary theo heuristic và nhỏ hơn giới hạn merge. File CRLF/LF, BOM, thiếu newline cuối hoặc mixed EOL phải có test; raw bytes nhận không được tự chuẩn hóa. Khi adapter không thể bảo toàn quy tắc encoding/newline đã khai báo, chuyển sang review thủ công.

Tham khảo [JGit MergeAlgorithm](https://archive.eclipse.org/jgit/site/5.12.0.202106070339-r/org.eclipse.jgit/apidocs/org/eclipse/jgit/merge/MergeAlgorithm.html) và [JGit RawText](https://download.eclipse.org/jgit/site/6.4.0.202211300538-r/org.eclipse.jgit/apidocs/org.eclipse.jgit/org/eclipse/jgit/diff/RawText.html). Đây là tài liệu API lưu trữ, không phải yêu cầu dùng phiên bản thư viện cũ.

Hai chỉnh sửa ở dòng khác nhau **có thể** merge sạch nếu các hunk không xung đột; không bảo đảm mọi thay đổi khác số dòng đều merge được. Kết quả merge sạch vẫn có thể sai syntax/semantics.

### 11.4. Quyết định của người dùng

| Nút | Nghĩa chính xác |
|---|---|
| Dùng bản chung / Use Remote | Backup local rồi áp dụng R; không tạo revision mới nếu nội dung không đổi |
| Giữ bản local để công bố / Use Local | Tạo candidate từ L; cần quyền và CAS trên head mới nhất, không force |
| Merge thủ công | Sửa bản RESULT trong vùng tạm; xem diff và publish như proposal mới |
| Giữ cả hai | Giữ bản phụ local ngoài scope; nếu thêm file vào project thì tạo proposal path mới có kiểm quyền |
| Xử lý sau | Giữ pending và local bytes; không báo synced |

Không có nút “Ignore” mang nghĩa vừa bỏ qua vừa báo đồng bộ thành công. Có thể snooze thông báo, nhưng trạng thái lệch vẫn tồn tại.

### 11.5. Vòng đời conflict

```text
DETECTED → WAITING_FOR_DATA → READY_FOR_REVIEW
READY_FOR_REVIEW → RESOLVING → CANDIDATE_READY
CANDIDATE_READY → PUBLISHING → RESOLVED
PUBLISHING → HEAD_ADVANCED → READY_FOR_REVIEW
```

Conflict ở một peer là record local có thông báo metadata cho nhóm; không tự khóa toàn session. `RESOLVED` chỉ khi nội dung được chấp nhận/đối chiếu và local đã tích hợp tương ứng. Một peer khác có local edits độc lập vẫn có thể còn conflict của riêng mình. Dashboard nhóm tổng hợp trạng thái, không suy luận mọi peer đã hết conflict từ một nút resolve.

<a id="s12"></a>
## 12. Role, ownership và reservation

### 12.1. Ba khái niệm riêng biệt

| Khái niệm | Ví dụ | Ý nghĩa |
|---|---|---|
| Vai trò mạng | Coordinator, Peer | Trách nhiệm điều phối hoặc truyền dữ liệu |
| Vai trò ứng dụng | Admin, Developer, Observer | Quản trị session, công bố code, chỉ đọc |
| Vai trò module | Frontend, Backend Auth, Database | Path mà người đó được publish/resolve |

Admin được đổi membership/policy nhưng không mặc nhiên được sửa mọi code. Nếu Admin cần quyền đó, phải được gán rule root rõ ràng. Observer đọc được source nằm trong phạm vi chia sẻ nhưng không được publish, kể cả khi sửa local bằng IDE.

### 12.2. Quy tắc ownership mặc định

- Dùng **path prefix có ranh giới thư mục** trong v1; `backend/auth` không match `backend/authentication`.
- Prefix cụ thể nhất thắng. Một prefix không có nhiều rule cạnh tranh; schema từ chối duplicate.
- Rule ghi rõ danh sách writer và resolver; resolver phải là thành viên có quyền publish tại path đó.
- Default deny write; tất cả thành viên đã duyệt có read trên toàn bộ shared scope.
- Module shared cho phép nhiều writer; không loại bỏ yêu cầu CAS và conflict handling.
- Glob linh hoạt như `**` trong ý tưởng ban đầu chỉ là cách hiển thị minh họa. Nếu mở rộng syntax ownership thì phải có đặc tả precedence và test riêng.

```json
{
  "policyVersion": 3,
  "defaultWrite": "DENY",
  "rules": [
    {"pathPrefix": "frontend", "writers": ["peer-an"], "resolvers": ["peer-an"]},
    {"pathPrefix": "backend/auth", "writers": ["peer-chien"], "resolvers": ["peer-chien"]},
    {"pathPrefix": "backend/chat", "writers": ["peer-binh"], "resolvers": ["peer-binh"]},
    {"pathPrefix": "database", "writers": ["peer-minh"], "resolvers": ["peer-minh"]},
    {"pathPrefix": "shared", "writers": ["peer-an", "peer-chien"], "resolvers": ["peer-an", "peer-chien"]}
  ]
}
```

ID ví dụ cần thay bằng identity thực. `pathPrefix=""` biểu diễn root nếu UI/Admin chủ động cấu hình. Không dùng prefix chuỗi tùy tiện chưa normalize.

### 12.3. Soft restriction

V1 thực thi **soft restriction đối với local filesystem, hard validation đối với publish**:

1. Developer vẫn sửa được mọi file bằng IDE.
2. App phát hiện thay đổi ngoài quyền, giữ nguyên local bytes và đánh dấu `OWNERSHIP_DENIED`.
3. Không gửi source candidate đó cho peer khác; chỉ hiển thị local warning.
4. Coordinator tiếp tục kiểm quyền dù client đã kiểm trước.
5. Người dùng có thể đề nghị Admin đổi assignment; ứng dụng không tự cấp quyền.

Monitor-only và strict filesystem restriction là ý tưởng mở rộng. Monitor-only có thể dùng để minh họa nhưng không được gọi là chế độ có enforce ownership. Strict read-only flags/OS locks chưa giải quyết được mọi cách ghi của IDE và không thuộc MVP.

### 12.4. Thay ownership

Admin gửi update có expected policy version. Coordinator serialize thay đổi quyền với accept proposal để có thứ tự xác định. Proposal đã accepted vẫn là lịch sử hợp lệ. Proposal chưa accepted phải dùng policy hiện tại; draft bị mất quyền vẫn được giữ local. Không xóa file hoặc âm thầm hoàn tác công việc của thành viên khi đổi owner.

Policy có version nhưng phạm vi file được chia sẻ/ignore cố định trong mỗi session. Thay ignore/scope yêu cầu pause, đối chiếu và tạo session mới trong v1; tránh biến một thao tác ignore thành delete hàng loạt trên peer khác.

### 12.5. Presence và editing reservation — P1

Desktop app chỉ quan sát disk save; không biết người dùng đang đặt con trỏ hoặc gõ ở file nào. UI MVP hiển thị “lưu gần đây”, “đang publish”, “đang xử lý conflict”. Không dựng trạng thái “đang gõ” từ watcher.

P1 thêm nút **Đặt chỗ chỉnh sửa** thủ công theo file/module. `EDIT_START` tạo reservation với TTL 60 giây, renew mỗi 20 giây; `EDIT_END` giải phóng. Đây là advisory warning, không phải quyền hay khóa phân tán. Hai reservation chồng lấn vẫn phải xử lý bằng policy/merge. Hard lock cần lease, fencing token, xử lý partition và tích hợp quy trình chỉnh sửa, để sau.

<a id="s13"></a>
## 13. An toàn workspace và Git

### 13.1. Những gì ứng dụng quan sát được

PeerCode thấy bytes trên đĩa, không thấy buffer chưa Save của VS Code/IntelliJ/Eclipse. Ngay cả khi disk hash khớp base, IDE vẫn có thể đang giữ nội dung mới trong RAM. Vì vậy:

- Mặc định **Receive & Review**: tự nhận metadata/blob và phân tích; Apply do người dùng chủ động.
- Trước Apply, UI yêu cầu lưu và tạm ngừng sửa các file liên quan; hiển thị danh sách thao tác sẽ làm.
- Auto-apply chỉ là tùy chọn sau MVP hoặc trên workspace nhận riêng, với giới hạn được giải thích rõ.
- Không tuyên bố đảm bảo “không bao giờ mất ký tự đang gõ” với IDE bất kỳ.

Hash-check rồi atomic rename không phải filesystem CAS đối với writer ngoài PeerCode. Vẫn có cửa sổ race với IDE; khóa nội bộ theo path chỉ khóa các luồng PeerCode. Backup, recheck và recovery giảm rủi ro, không biến ứng dụng thành editor có quản lý buffer.

### 13.2. Apply pipeline

```text
1. Kiểm tra session/policy/Git state/path vẫn hợp lệ.
2. Khóa nội bộ path; snapshot bytes hiện tại và lưu preimage backup.
3. Verify target blob; chuẩn bị temp cùng filesystem với target.
4. Ghi journal PREPARED gồm old/new hash, revision, backup và operation.
5. Đọc lại trạng thái target; nếu khác expected local state thì dừng LOCAL_CHANGED.
6. Replace bằng primitive đã kiểm thử trên filesystem đích; delete cũng có backup.
7. Đọc xác minh postimage; cập nhật applied ledger trong DB.
8. Đánh dấu journal COMPLETE; watcher đối chiếu hash để tránh publish vòng lặp.
```

Nếu OS khóa file, disk full, permissions sai hoặc atomic replacement không được hỗ trợ, giữ pending và thông báo. Không fallback âm thầm sang truncate rồi ghi source đang dùng. Fallback không nguyên tử chỉ được thiết kế riêng với journal và thao tác Apply rõ ràng; MVP có thể từ chối trên filesystem chưa hỗ trợ.

`Files.move(..., ATOMIC_MOVE)` có thể không được hỗ trợ, và khi target tồn tại thì hành vi thay thế phụ thuộc provider; ghép `REPLACE_EXISTING` không làm phát sinh bảo đảm phổ quát. Xem [Java 21 Files.move](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html#move(java.nio.file.Path,java.nio.file.Path,java.nio.file.CopyOption...)).

### 13.3. Crash recovery

Khi mở project, xử lý journal chưa complete trước khi bật watcher publish:

| State trên đĩa | Recovery |
|---|---|
| Khớp target hash/tombstone | Hoàn tất ledger nếu proposal/revision vẫn hợp lệ; sau đó reconcile head mới |
| Khớp preimage | Giữ hoặc retry thao tác trong Inbox sau kiểm tra hiện trạng |
| Khác cả preimage và target | Không ghi đè; lưu snapshot lạ và mở Recovery Center |
| Backup/temp thiếu hoặc hash sai | Báo lỗi, dừng apply path đó, giữ mọi dữ liệu còn lại |

Backup chỉ xóa theo retention do người dùng chọn sau khi phiên kết thúc. Database transaction không bao phủ atomically thao tác filesystem; journal tồn tại để xử lý khoảng trống đó.

### 13.4. Git base và baseline manifest

Tạo/join session mới yêu cầu:

- Git repository bình thường, không trong merge/rebase/cherry-pick đang dở.
- Cùng base commit đã chốt; không chỉ cùng tên branch.
- Working tree và index sạch trong shared scope; không có untracked eligible file chưa quyết định đưa vào nền. File local bị loại trừ không cần commit.
- Cùng include/ignore policy đã đóng băng và cùng hash manifest nền của **bytes checkout thực tế**.

Cùng commit chưa đủ bảo đảm cùng bytes do EOL conversion, Git filters hoặc cấu hình môi trường. Manifest baseline serialize theo format cố định: path normalized UTF-8, exists, size, contentHash; sort theo thứ tự byte UTF-8, không theo locale. Hash canonical JSON với serializer quy định hoặc length-prefix records; không dùng nối chuỗi mơ hồ.

Nếu manifest khác, chỉ ra path và lý do có thể kiểm tra; không tự đổi newline, reset hoặc overwrite. Khuyến nghị nhóm dùng `.gitattributes` thống nhất trước khi bắt đầu. V1 từ chối checkout thiếu blob LFS/sparse path cần chia sẻ, submodule và nested repository trong scope thay vì coi chúng là file thường.

### 13.5. Git trong phiên

- `.git/` không đi qua watcher sync nhưng Git adapter theo dõi HEAD, branch và trạng thái index/repository.
- Trước `switch`, `checkout`, `reset`, `merge`, `rebase`, `pull` có thay working tree: Pause PeerCode và kết thúc/rebase session theo quy trình.
- Nếu phát hiện Git state đổi bất ngờ: ngừng publish/apply, giữ snapshots/outbox và yêu cầu rescan; không diễn giải hàng nghìn thay đổi checkout là sửa code bình thường.
- App không tự `add`, commit, stash, clean, reset, push hoặc pull. Không sửa `.gitignore` âm thầm; hướng dẫn thêm `.peercode/` vào local exclude khi cần.

### 13.6. Checkpoint nhóm

MVP cung cấp **Ready for checkpoint**: mọi peer tham gia được chỉ định đã áp dụng head, không có draft/outbox/conflict đang chờ; sau đó người dùng chạy build/test và tạo Git commit bên ngoài app. Việc chạy lệnh phải là thao tác rõ ràng của người dùng, không thực thi script nhận qua P2P.

Quy trình ổn định: pause và chốt manifest → kết thúc session → một integrator commit/push → các thành viên đồng bộ Git bằng quy trình nhóm → tạo session mới từ commit chung. Không yêu cầu mọi peer tự commit độc lập rồi kỳ vọng có cùng commit hash.

P1 mới thêm checkpoint barrier có ID, timeout, member set và ACK trên cùng manifest. Peer offline phải được loại khỏi phạm vi checkpoint có chủ đích hoặc checkpoint tiếp tục chờ; không giả vờ đã xác nhận.

<a id="s14"></a>
## 14. Bảo mật và giới hạn tài nguyên

### 14.1. Threat model

MVP bảo vệ trước thiết bị LAN chưa được duyệt, endpoint giả, payload lỗi, path traversal và lỗi thao tác thông thường. Thành viên đã được cấp read có thể lưu/sao chép source; ownership là quyền công bố thay đổi, **không phải cơ chế giấu module khỏi thành viên**. Một thành viên có quyền ghi vẫn có thể đưa code lỗi/độc hại; không chạy code đó tự động.

### 14.2. TLS và identity

- TLS 1.3 cho cả control và data; dùng JSSE thay vì tự viết encryption.
- Mỗi peer có key pair/certificate riêng được tạo bằng công cụ/thư viện được hỗ trợ; không dựa vào API `sun.*` nội bộ.
- Bootstrap coordinator fingerprint được đối chiếu ngoài discovery. Enrollment là TLS xác thực server cộng proof-of-possession theo challenge ở mục 8.3; sau duyệt, chuyển sang mTLS và certificate được pin trong member registry. Không mở TrustManager chấp nhận mọi client certificate để dùng chung kênh member.
- Data endpoint yêu cầu xác thực hai phía và certificate ↔ peerId khớp registry đã nhận qua control TLS tin cậy.
- Không có `trust-all TrustManager`, không tắt certificate verification để “demo cho dễ”. Hostname/IP tự khai không thay cho identity pinning.
- Key không vào log, repo, packet discovery hoặc export báo cáo. Đổi key yêu cầu re-enrollment rõ ràng.

Raw `SSLSocket` không tự kiểm tra hostname như HTTPS; ứng dụng phải cấu hình và kiểm tra danh tính đúng với mô hình trust đã chọn. Xem [JSSE Reference Guide](https://docs.oracle.com/en/java/javase/21/security/java-secure-socket-extension-jsse-reference-guide.html).

### 14.3. Quyền đọc blob và thu hồi thành viên

Thêm control message `BLOB_ACCESS_CHECK` / `BLOB_ACCESS_RESULT`: holder hỏi coordinator trước mỗi transfer mới, mang authenticated requester, path, revision/hash và session. Coordinator chỉ allow khi cả requester/holder còn active và blob gắn với nội dung đã được chia sẻ. Đây vẫn là metadata, không source.

Nếu coordinator không phản hồi, không mở transfer mới; UI báo tạm dừng xác thực. Khi nhận revocation, đóng connection và hủy transfer đang phục vụ theo khả năng. Không thể thu hồi bytes đã được người khác nhận; transfer đang chạy có cửa sổ trước khi notice đến. Ghi nhận giới hạn này, không hứa xóa source từ xa.

### 14.4. Scope và ignore

Policy frozen cho session gồm shared root, include scope, ignore của project và built-in deny. Chỉ admin cấu hình lúc tạo session, thành viên xem trước và chấp nhận cùng policy hash khi join. `.gitignore` và `.peercodeignore` có semantics được đặc tả/test; nếu dùng Git-style patterns thì dùng adapter/thư viện có kiểm chứng, không tự giả định Java glob tương đương Git ignore.

Mặc định xét file tracked và file mới không bị ignore; Git ignore áp dụng cho untracked theo quy tắc Git, còn built-in deny và `.peercodeignore` áp dụng cho cả tracked. Thay `.gitignore`/`.peercodeignore` giữa phiên được cảnh báo policy change pending; không đổi shared scope ngay.

```gitignore
# Ví dụ policy ban đầu; cần review theo dự án
.git/
.peercode/
target/
build/
dist/
node_modules/
.idea/
.vscode/
.env
.env.*
*.pem
*.key
credentials.json
application-secrets.yml
```

Danh sách mặc định không phát hiện được mọi secret. UI cần preview file sẽ chia sẻ; không hứa secret scanning hoàn chỉnh. Built-in deny cho `.git`, `.peercode` và key identity không cho negate bằng pattern. Không quảng bá tên file bị loại trong manifest.

### 14.5. Path safety

Wire path là đường dẫn tương đối root, separator `/`, Unicode normalization có quy ước cố định. V1 dùng tập path portable, từ chối trường hợp không thể biểu diễn nhất quán thay vì tự đổi tên.

- Từ chối absolute path, drive letter, UNC, NUL/control characters, `..`, segment rỗng bất thường và Windows alternate data stream `:`.
- Từ chối Windows reserved names, dấu chấm/khoảng trắng cuối segment và tên quá giới hạn đã công bố.
- Kiểm tra cả lexical normalized path lẫn canonical parent thực tế nằm trong selected root.
- Không đi theo symlink, junction hoặc reparse point ở bất kỳ ancestor nào; kiểm tra lại trước read/write. V1 từ chối project root trên network filesystem.
- Phát hiện case-fold và Unicode-normalization collision; không để `Foo.java` ghi đè `foo.java` trên Windows.
- Blob store được truy cập bằng hash validated, không ghép path do peer gửi thành đường dẫn tự do.

Không tuyên bố chống được mọi cuộc tấn công của process local đã có quyền sửa chính workspace; threat model này cần sandbox/OS isolation riêng.

### 14.6. Giới hạn mặc định đề xuất

| Tham số | Mặc định ban đầu |
|---|---:|
| Peer trong một session | 5, cấu hình tối đa demo 8 |
| File trong shared scope | 20.000 |
| File snapshot lớn nhất | 10 MiB |
| Text auto-merge lớn nhất | 1 MiB |
| Discovery packet | 1.200 bytes |
| Control JSON frame | 256 KiB |
| Manifest page | 256 record và tối đa 192 KiB |
| Transfer đồng thời mỗi peer | 2 |
| Connection pending chưa xác thực | 8 |
| Idle transfer timeout | 15 giây |
| Connect timeout | 5 giây |
| Tổng timeout transfer 10 MiB | 120 giây, có cấu hình |
| Blob/backup quota mỗi project | 1 GiB, hiển thị mức dùng |

Đây là giá trị thiết kế để bắt đầu đo, không phải năng lực đã benchmark. Vượt quota thì backpressure và cảnh báo; không tự xóa snapshot đang tham chiếu. Parse depth, string length, request rate, pending queue đều cần giới hạn. Đầu vào lỗi từ một peer không được làm crash toàn ứng dụng.

<a id="s15"></a>
## 15. Thiết kế giao diện

### 15.1. Điều hướng

```text
PeerCode
├── Home: mở project / tạo phiên / tham gia
└── Project Session
    ├── Overview
    ├── Peers & Network
    ├── Files & Ownership
    ├── Incoming Changes
    ├── Conflicts & Recovery
    ├── Activity
    └── Settings
```

Không cần xây IDE. Chỉ cần preview/diff nội dung và editor nhỏ cho kết quả merge tạm. Có nút mở file/thư mục bằng ứng dụng người dùng chọn, không cần tích hợp plugin IDE.

### 15.2. Home và Join

- Recent projects, chọn thư mục, trạng thái Git baseline.
- Create Session: tên, phạm vi chia sẻ, ignore preview, module roles, interface/cổng.
- Join Session: session LAN list, manual IP:port, fingerprint verification, trạng thái chờ duyệt.
- Lỗi hiển thị hành động cụ thể: khác commit, working tree bẩn, manifest khác, port bận, firewall, peer bị thu hồi.

### 15.3. Overview

```text
Project: ChatApp                   Session: P2P-X92AK1
Network: Connected               Coordinator: Chien
Peers: 3 online / 1 offline       Apply mode: Review

Local drafts: 2     Incoming: 3     Conflicts: 1
Known metadata: current          Workspace: cần xử lý

[Pause] [Publish eligible drafts] [Review incoming]
```

Phân biệt rõ “đã tải về”, “đã áp dụng”, “đã công bố”, “đã có replica”. Không dùng một dấu tích xanh cho mọi trạng thái. Thông báo ownership violation không được tự xóa sau vài giây; giữ ở danh sách cần xử lý.

### 15.4. Peers & Network

Bảng gồm display name, vai trò mạng, vai trò module, online state, control RTT, endpoint, bytes sent/received và fingerprint rút gọn. Chế độ demo vẽ cạnh **control** nét đứt và **data** nét liền, cập nhật theo transfer thật, không giả lập traffic. Byte counter ở protocol codec phân biệt payload blob và metadata ngay cả khi packet capture chỉ thấy TLS.

### 15.5. Files & Ownership

Cây project có owner, shared badge, local revision/head revision, trạng thái file. Bộ lọc: local modified, incoming, denied, conflict, excluded. Chỉ Admin thấy nút sửa policy; backend vẫn phải kiểm quyền. Không gọi trạng thái file là “read-only” nếu IDE vẫn sửa được; dùng “Không có quyền công bố”.

### 15.6. Incoming Changes

Mỗi row: path, tác giả, operation, revision, local dirty hay không, size, đã tải hay chưa. Actions: Compare, Apply, Apply selected sau review, Later. Delete phải thấy rõ sẽ xóa path nào và có backup. Batch apply là nhiều thao tác per-file; nếu một file thất bại thì báo kết quả từng file, không tuyên bố cả batch rollback atomically.

### 15.7. Conflict Center

```text
shared/config.json — DELETE_MODIFY hoặc TEXT_OVERLAP
Base rev12      Local: Binh       Remote rev13: An
┌──────────────┬────────────────┬────────────────┐
│ BASE         │ LOCAL          │ REMOTE         │
└──────────────┴────────────────┴────────────────┘
Result preview / editor tạm

[Use remote] [Publish local] [Merge result] [Later]
```

Trước publish: xác nhận quyền, target head vẫn như lúc preview, local bytes chưa đổi. Nếu head đã tiến, giữ kết quả người dùng vừa sửa và đưa vào vòng merge tiếp theo. Không vứt bỏ kết quả thủ công.

### 15.8. Activity và Settings

Activity lọc theo peer/path/type; correlation ID giúp ghép watcher → proposal → accepted → transfer → apply. Export log đã redact để làm báo cáo. Không log content, token hoặc full private key.

Settings gồm network interface, cổng, debounce, quota, chế độ apply, log level và cấu hình local. Thay scope/ignore phải theo quy trình session mới. Có nút mở thư mục backups và hướng dẫn recovery; không có nút “Reset everything” mơ hồ.

### 15.9. Tiêu chí UI

UI vẫn phản hồi khi hash/download; có progress và cancel đúng trạng thái. Dùng text/icon cùng màu để người khó phân biệt màu vẫn đọc được. Các message kỹ thuật có phần chi tiết mở rộng; luồng chính dùng ngôn ngữ đơn giản. Không hiển thị stack trace thay cho thông báo lỗi có thể xử lý.

<a id="s16"></a>
## 16. Cấu trúc mã nguồn

Bắt đầu bằng một Maven project và package boundaries rõ; chưa cần nhiều module Maven. Khi core ổn định có thể tách module mà không đổi domain API.

```text
peercode/
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/
├── README.md
├── docs/
│   ├── blueprint.md
│   ├── architecture.md
│   ├── protocol-v1.md
│   ├── adr/
│   ├── dependencies.md
│   ├── test-plan.md
│   ├── demo-script.md
│   └── progress.md
├── src/main/java/vn/peercode/
│   ├── Main.java
│   ├── bootstrap/              # composition root, lifecycle
│   ├── config/                 # typed config và validation
│   ├── domain/
│   │   ├── model/              # Session, Peer, Head, Proposal, Conflict
│   │   ├── policy/             # OwnershipPolicy, PathPolicy
│   │   └── event/              # domain events
│   ├── application/
│   │   ├── SessionService.java
│   │   ├── PublishService.java
│   │   ├── IncomingService.java
│   │   ├── ConflictService.java
│   │   └── RecoveryService.java
│   ├── coordinator/            # authority, CAS, membership, event replay
│   ├── network/
│   │   ├── discovery/          # UDP announcer/listener
│   │   ├── control/            # coordinator client/server
│   │   ├── transfer/           # direct blob client/server
│   │   ├── protocol/           # DTO, codec, framing, validation
│   │   └── security/           # TLS identities, trust registry, access checks
│   ├── sync/
│   │   ├── watcher/            # recursive watcher, debounce, rescan
│   │   ├── snapshot/           # hash, stable read, manifest
│   │   ├── engine/             # reconcile state machine, outbox/inbox
│   │   ├── merge/              # MergeEngine, JGit adapter
│   │   └── apply/              # journal, backup, safe write, recovery
│   ├── git/                    # read-only Git adapter và state guard
│   ├── storage/                # SQLite repositories, migrations, blob store
│   ├── observability/          # structured events, metrics, export
│   ├── ui/
│   │   ├── view/               # JavaFX/FXML
│   │   ├── viewmodel/          # UI state, commands
│   │   └── component/          # diff, status badge, tables
│   └── cli/                    # headless peer, integration support
├── src/main/resources/
│   ├── fxml/
│   ├── css/
│   ├── db/migration/
│   └── logback.xml
├── src/test/java/vn/peercode/
│   ├── domain/
│   ├── protocol/
│   ├── sync/
│   ├── storage/
│   └── integration/
├── src/test/resources/fixtures/
└── scripts/                    # fixture/demo startup, packaging
```

### 16.1. Quy tắc phụ thuộc

- `domain` không import JavaFX, socket, SQLite hoặc JGit.
- `application` điều phối qua interface; adapters ở network/storage/git/merge/apply.
- `ui` chỉ gọi application commands và nhận view state/events; không viết thẳng file hay SQL.
- `coordinator` dùng metadata repositories; interface protocol của nó không chấp nhận byte array source.
- `network` không trực tiếp apply incoming bytes vào working tree.
- Một lifecycle owner đóng watcher/socket/executor/database đúng thứ tự khi thoát.

### 16.2. Interface gợi ý

```java
interface BlobStore {
    BlobRef storeVerified(InputStream input, long expectedSize, String expectedHash);
    InputStream open(String hash);
}

interface MergeEngine {
    MergeOutcome merge(SnapshotRef base, SnapshotRef local, SnapshotRef remote);
}

interface ChangeAuthority {
    ProposalOutcome propose(AuthenticatedPeer peer, ChangeProposal proposal);
}

interface WorkspaceApplier {
    ApplyOutcome apply(ApplyPlan plan, ExpectedLocalState expected);
}

interface GitStateGuard {
    GitCompatibility inspect(Path projectRoot, SessionBaseline baseline);
}
```

Đây là phác thảo hợp đồng, chưa phải source compile-ready; implementation cần exception/async/cancellation contract phù hợp. `WorkspaceApplier` trả `LOCAL_CHANGED`/`RECOVERY_REQUIRED` thay vì chỉ boolean. Model snapshot biểu diễn absent/tombstone riêng, không dùng null bytes để đoán.

<a id="s17"></a>
## 17. Cấu hình và hợp đồng nội bộ

### 17.1. Cấu hình mẫu

```yaml
app:
  language: vi
network:
  discoveryPort: 45454
  controlPort: 45455
  dataPort: 45456
  heartbeatMs: 2000
  coordinatorOfflineMs: 10000
  maxConcurrentTransfers: 2
sync:
  debounceMs: 400
  rescanIntervalMs: 30000
  metadataReconcileMs: 15000
  applyMode: REVIEW
  maxFileBytes: 10485760
  maxMergeBytes: 1048576
  quotaBytes: 1073741824
storage:
  journalMode: WAL
  synchronous: FULL
```

YAML là cách diễn đạt schema cho người đọc; implementation có thể chọn JSON để tránh thêm parser nếu chưa cần YAML. Cấu hình không chứa private key, token hoặc đường dẫn credential để log. Mọi giá trị phải validate trước khởi động; không auto mở firewall hoặc expose listener ra Internet.

### 17.2. Threading và backpressure

Một coordinator command queue tuần tự, một SQLite writer queue mỗi process, executor I/O có giới hạn, CPU pool cho hash/merge và scheduler cho heartbeat/debounce. Per-path serializer bảo đảm hai apply của PeerCode không chạy cùng lúc. Không giữ transaction SQLite trong lúc chờ socket hoặc người dùng giải quyết conflict.

Queue đầy → trạng thái `BACKPRESSURE` và giữ draft trên disk; ưu tiên heartbeat/control ngắn, tránh transfer làm coordinator mất liveness. Cancellation không xóa accepted metadata hoặc backup; chỉ ngừng phần việc chưa hoàn thành.

### 17.3. Durability và migration

SQLite WAL đặt trên local filesystem; không truyền file `.db`, `-wal`, `-shm` qua P2P. Backup database đang mở dùng cơ chế backup phù hợp, không copy riêng `.db` rồi tưởng đủ state. Dùng WAL + `synchronous=FULL` cho accepted metadata; ACK sau commit. Xem [SQLite WAL](https://www.sqlite.org/wal.html) và [synchronous pragma](https://www.sqlite.org/pragma.html#pragma_synchronous).

Database có `schema_version`, migration đánh số và kiểm tra tương thích khi mở. Nếu migration thất bại thì giữ bản backup, không xóa và tạo DB mới. Protocol version và DB schema version là hai khái niệm khác nhau.

### 17.4. Headless harness

Thiết kế entry point phục vụ integration test có các option riêng: `--profile`, `--project`, `--data-port`, `--control-port`, `--discovery-port`, `--headless`, `--join-address`. Không dùng chung app profile/identity/database cho các peer test.

Harness chuẩn bị fixture repository sạch, inject identity trust và thao tác user approval trong test qua adapter; production không có backdoor auto-approve. Mỗi process xuất event JSON đã redact để harness đợi một trạng thái, không dùng sleep dài cố định. Các option và command thật phải được bổ sung vào README sau khi implement.

<a id="s18"></a>
## 18. Roadmap và thứ tự triển khai

### 18.1. Thứ tự phụ thuộc

```text
M0 Skeleton và hợp đồng
  → M1 Domain, snapshot, persistence
  → M2 Direct TLS transfer hai peer
  → M3 Coordinator, membership, discovery, CAS
  → M4 Watcher + publish + Inbox + apply
  → M5 Merge + ownership + Conflict Center
  → M6 Recovery + reconnect + UI đầy đủ
  → M7 Demo ba máy + packaging + báo cáo
```

Làm một UI shell từ M0 rồi nối từng chức năng thật; không đợi cuối kỳ mới bắt đầu JavaFX, cũng không làm đẹp dashboard trước khi đường truyền có dữ liệu thật.

### 18.2. Deliverable và exit criteria từng milestone

| Mốc | Công việc | Điều kiện hoàn thành |
|---|---|---|
| M0 | Maven Wrapper, pin toolchain/dependencies, JavaFX shell, domain DTO, protocol schema, fixture Git, ADR | Build/test smoke chạy bằng một lệnh; GUI mở/đóng; version được ghi lại |
| M1 | Blob store, SHA-256, state DB migration, baseline manifest, path/ignore policy, local state model | Raw bytes round-trip đúng; restart không mất metadata; path nguy hiểm bị từ chối |
| M2 | TLS identity/pinning, length-prefixed codec, direct BLOB_GET, bounded I/O, hash verification | Hai process truyền file trực tiếp; cert sai, hash sai, truncated frame đều fail đúng |
| M3 | Fixed coordinator, join approval, registry, policy, UDP discovery/manual join, durable CAS, event replay | Hai proposal cùng revision chỉ một accept; lost ACK retry không nhân revision; join sai nền bị từ chối |
| M4 | Watcher recursive, debounce/rescan, outbox/inbox, full snapshot create/modify/delete, apply journal | Save ở B tạo accepted metadata; C tải trực tiếp từ B và apply sau review; không có echo loop |
| M5 | JGit merge adapter, stale handling, quyền theo module, Conflict Center | Merge khác hunk sạch; cùng hunk giữ đủ 3 bản; dùng local vẫn phải CAS/quyền |
| M6 | Crash/rejoin, anti-entropy, blob holder fallback, recovery UI, activity/metrics, status chính xác | Vượt fault scenarios trọng yếu, không lost update do logic PeerCode; giới hạn external IDE được ghi rõ |
| M7 | Package Windows, demo 3–5 peer, benchmark, README, kịch bản báo cáo | Máy sạch chạy gói; demo được luồng P2P, quyền, conflict, offline; có bằng chứng đo thật |

Mốc **M4** là nguyên mẫu đồng bộ đầu tiên, không phải MVP nghiệm thu cuối. MVP đầy đủ cần M0–M7 và checklist ở cuối tài liệu. Nếu thời gian thiếu, cắt P1/P2, theme, animation và tối ưu patch; không cắt revision, quyền, hash, backup và xử lý conflict.

### 18.3. Lịch tham khảo

Với nhóm sinh viên đã biết Java, có thể dùng kế hoạch 6–8 tuần làm điểm xuất phát: tuần 1 M0–M1; tuần 2 M2; tuần 3 M3; tuần 4 M4; tuần 5 M5; tuần 6 M6; tuần 7–8 M7 và sửa lỗi. Đây là ước lượng tổ chức, không phải cam kết thời gian; cần điều chỉnh sau vertical slice đầu.

### 18.4. Chia việc trong nhóm

| Vai trò phát triển | Phạm vi | Hợp đồng với phần còn lại |
|---|---|---|
| Network/Protocol | TLS, codec, discovery, transfer | DTO đã chốt, error code và cancellation |
| Sync/Storage | watcher, snapshots, state machine, apply/recovery | Repository interfaces, path/hash model |
| Conflict/Policy | 3-way merge, ownership, CAS rules | MergeOutcome, ProposalOutcome, fixture cases |
| UI/Integration | viewmodels, demo harness, metrics, packaging | Application services, không đi tắt vào SQL/files |

Nếu chỉ 1–2 người, triển khai tuần tự theo milestone và kiểm thử headless sớm. Trong nhóm nhiều người, một người chịu trách nhiệm schema/protocol; thay hợp đồng cần cập nhật DTO, docs và test cùng lúc.

<a id="s19"></a>
## 19. Kế hoạch kiểm thử

### 19.1. Chiến lược

Unit test tập trung quyết định domain, framing, merge và path policy. Integration test dùng thư mục tạm, Git fixture, database thật và socket loopback. End-to-end chạy ba process với ba project/profile/identity độc lập; cuối cùng kiểm tra trên ba máy LAN thật để bao phủ firewall, network interface và filesystem Windows.

Không chỉ test các hàm được gọi; phải kiểm tra bytes cuối, revision, outbox/inbox, backup, event log và trạng thái UI. Fault injection qua adapter trong test để cắt kết nối/kill process ở ranh giới commit, ACK và apply.

### 19.2. Ma trận test bắt buộc

| ID | Kịch bản | Kết quả cần kiểm chứng |
|---|---|---|
| T01 | Snapshot file rỗng, UTF-8 tiếng Việt, CRLF/LF, thiếu newline cuối | Hash và bytes round-trip chính xác |
| T02 | Path `../`, absolute, UNC, ADS, reserved names, symlink/junction ancestor | Bị từ chối; không đọc/ghi ra ngoài root |
| T03 | `Foo.java`/`foo.java`, Unicode collision, file-vs-directory | Lỗi rõ ràng, không ghi đè nhầm |
| T04 | TCP header/body chia nhỏ và nhiều frame dính liền | Decoder đọc đúng; EOF giữa frame không accepted |
| T05 | Frame quá cỡ, JSON sâu, unknown type/version, size âm | Từ chối có giới hạn tài nguyên |
| T06 | Cert không được duyệt hoặc `senderPeerId` giả | Không join/data access; không có source bytes bị gửi |
| T07 | Discovery lỗi, nhiều NIC, discovery bị chặn | Manual join hoạt động khi đường TCP thật sự thông |
| T08 | Join khác HEAD hoặc cùng HEAD nhưng baseline bytes khác | Bị từ chối với path/chẩn đoán, không reset |
| T09 | Baseline revision 0 rồi workspace thay đổi | Blob base vẫn còn và dùng được cho merge |
| T10 | Hai proposal đồng thời cùng path/revision | Chính xác một accept; còn lại stale |
| T11 | Proposal baseRevision sai nhưng hash trùng | Reject; không vượt CAS bằng hash |
| T12 | Mất ACK rồi retry cùng proposal | Một revision/event duy nhất, trả kết quả cũ |
| T13 | Cùng proposalId nhưng payload/author khác | `PROPOSAL_ID_REUSED` hoặc unauthorized |
| T14 | Crash coordinator trước commit / sau commit trước ACK | Không accepted giả; outcome sau commit truy xuất được |
| T15 | Metadata duplicate/gap; snapshot phân trang đồng thời có publish | Không mất event; cursor đúng, không rollback head |
| T16 | Watcher duplicate, atomic-save, create thư mục lồng nhau | Phát hiện đúng nội dung, không bắn proposal lặp |
| T17 | Watcher overflow hoặc key invalid | Rescan tìm được thay đổi còn thiếu |
| T18 | PeerCode apply rồi người dùng Save ngay sau đó | Không echo own-write; save mới không bị suppress |
| T19 | Người dùng lưu lần hai khi proposal lần một đang chờ | Draft mới không mất, không đánh dấu clean sai |
| T20 | B gửi thay đổi, C tải trực tiếp từ B | Blob byte counter B→C tăng; control chỉ có metadata |
| T21 | Blob truncated/sai hash; holder mất mạng giữa transfer | Không apply `.part`; retry/fallback hoặc pending |
| T22 | Author offline trước khi có replica | `CONTENT_UNAVAILABLE`; head còn nguyên, không suy ra delete |
| T23 | Một holder khác còn blob | Peer nhận tải được từ holder đó sau access check |
| T24 | Local clean + incoming mới | Review/apply đúng; applied base chỉ tiến sau tích hợp |
| T25 | Local dirty, remote đổi hunk khác từ cùng base | Merge candidate có cả hai thay đổi, giữ provenance |
| T26 | Local/remote đổi cùng hunk | Conflict; local source nguyên vẹn, đủ B/L/R |
| T27 | Head tiến trong lúc resolve hoặc publish merge | CAS stale; giữ kết quả thủ công và rebase tiếp |
| T28 | Áp dụng M trước accept | base=R, working=M dirty; chỉ accepted M mới thành base |
| T29 | Add/add, delete/modify, delete/delete, delete rồi recreate | Phân loại đúng; revision tombstone không reset |
| T30 | A→B→A cùng hash cuối | Không bỏ qua revision/ABA |
| T31 | Binary, encoding lạ, file lớn hơn merge limit | Chọn phiên bản/manual, không line-merge |
| T32 | Sai owner, Observer publish, Admin không có code rule | Publish reject dù UI bị bỏ qua |
| T33 | Đổi policy khi proposal đang chờ | Transaction order xác định; draft không bị xóa |
| T34 | Member bị revoke khi đang online | New transfer bị chặn; connection đóng khi nhận notice |
| T35 | `.env` tracked, `.git/`, `.peercode/`, key profile | Không xuất hiện trong manifest/blob transfer |
| T36 | HEAD/branch/index/rebase state đổi trong session | Pause và rescan; không phát hàng loạt thay đổi vô ý |
| T37 | File bị OS lock, permissions sai, disk full, quota đầy | Pending/error có backup; không truncate source |
| T38 | Crash tại từng bước apply/journal | Recovery khớp old/new/unknown hash; không ghi đè bản lạ |
| T39 | External writer ghi giữa precheck và replace | Ghi nhận giới hạn race; không tuyên bố test chứng minh lossless |
| T40 | Unsaved IDE buffer khi có incoming | Không auto-write ở REVIEW mode; UI hướng dẫn save/pause |
| T41 | Coordinator offline/restart, peer rejoin còn dirty | Queue còn, authority không phân nhánh, reconcile đúng |
| T42 | 3 peer create/modify/delete khác module rồi resolve shared conflict | Tất cả applied manifest khớp sau xử lý hết pending |
| T43 | Merge text sạch nhưng test project hỏng | UI không gọi đó là đã bảo đảm đúng nghiệp vụ |
| T44 | Đóng app khi đang transfer/hash | Lifecycle đóng sạch, restart xử lý `.part`/journal đúng |

### 19.3. Các thuộc tính nên kiểm tra bằng nhiều hoán vị

- Một proposal accepted nhiều lần qua retry vẫn chỉ có một revision.
- Revision của path không giảm; replay event cũ không rollback head.
- Khi mọi peer đã apply cùng manifest và không còn dirty/pending, hash file của từng peer bằng hash manifest.
- Thay đổi thứ tự nhận message hoặc ngắt/reconnect không làm nội dung chưa được chọn biến mất khỏi snapshot/backup.
- Unauthorized proposal không thay đổi authoritative head.
- `.part` chưa verify không bao giờ được coi là blob hoàn chỉnh.

### 19.4. Phạm vi test filesystem

Ưu tiên NTFS trên Windows theo môi trường demo; ghi rõ hệ điều hành/JDK/filesystem trong báo cáo. Kiểm tra Linux/macOS nếu tuyên bố hỗ trợ. Không suy rộng một test rename thành bảo đảm mọi filesystem hoặc mọi IDE. Power-loss durability cần thiết bị/quy trình test phù hợp; kill process chỉ kiểm tra crash process, không mô phỏng đầy đủ mất điện.

### 19.5. Gate trước đóng gói

Chạy test unit và integration qua Maven `verify`, rồi end-to-end nhiều process. Chỉ test đã chạy thật mới đánh dấu PASS; ghi SKIPPED/BLOCKED kèm lý do cụ thể. Không chạy lặp lại toàn bộ suite khi không có thay đổi hay dấu hiệu mới; tập trung sửa thất bại và chạy lại phần bị tác động trước gate cuối.

<a id="s20"></a>
## 20. Demo, đo lường và báo cáo

### 20.1. Chuẩn bị demo

Ba máy A/B/C cùng LAN, mỗi máy repository clone riêng ở cùng commit, policy giống nhau, app profile và identity khác nhau. A là coordinator; B phụ trách frontend; C backend; B/C cùng có quyền `shared/`. Chuẩn bị file UTF-8 nhỏ, file binary và một file shared có các hunk cách xa nhau. Mở Activity/Network để thấy dữ liệu thật.

Nếu dùng ba process trên một laptop, phải nói rõ đó là mô phỏng nhiều peer trên một host, chưa thay cho kiểm chứng LAN ba máy. Đổi ports và profile để không xung đột; mỗi process vẫn có socket và state riêng.

### 20.2. Kịch bản demo 8–12 phút

| Bước | Thao tác | Bằng chứng |
|---|---|---|
| 1 | A tạo, B/C discover và join | UDP discovery, admin approval, peers online |
| 2 | B lưu file frontend | Proposal → CAS accepted → C tải từ B; xem địa chỉ/counter |
| 3 | C review/apply | Diff chính xác, hash khớp, trạng thái applied |
| 4 | C sửa trái quyền frontend | Local file giữ nguyên, publish bị chặn, owner hiển thị |
| 5 | B/C cùng sửa shared từ cùng base ở hunk khác | Một stale proposal, three-way merge sạch, revision mới |
| 6 | B/C sửa cùng hunk | Conflict Center có B/L/R, resolve và CAS lại |
| 7 | Một peer offline rồi quay lại | Replay/manifest + tải blob, local edits còn nguyên |
| 8 | Tắt coordinator ngắn hạn | Publish queued; không tự xuất hiện leader khác; restart phục hồi |
| 9 | Tất cả xử lý pending | Applied manifests khớp, Ready for checkpoint |

Chủ động tạo concurrency bằng fixture có barrier hoặc tạm pause publish ở cả hai peer, sửa và Save rồi resume. Chỉ sửa lần lượt sau khi đã apply head mới sẽ không tạo conflict như mong đợi.

### 20.3. Chỉ số cần đo

| Chỉ số | Cách đo |
|---|---|
| Save → detected | Đồng hồ đơn điệu trên author; tách debounce |
| Propose → accepted | RTT trên cùng process, không trừ timestamp khác máy |
| Head notification → verified blob | Đồng hồ receiver, loại thời gian chờ người dùng Apply |
| Apply duration | Từ bắt đầu thao tác đến ledger complete |
| Băng thông | Counter blob/control bytes theo từng cặp peer |
| Convergence | Số peer có applied manifest khớp sau khi pending được xử lý |
| Retry/recovery | Số retry, thời gian từ reconnect đến metadata catch-up |
| Tài nguyên | CPU, heap, số socket, số file, blob/backup disk usage |

Thử file 1 KiB, 100 KiB, 1 MiB và 10 MiB; 3 và 5 peer; ít nhất 30 lần mỗi ca đo chính nếu thời gian cho phép. Báo median/p95 cùng môi trường. Mục tiêu ban đầu có thể là **head→blob verified p95 dưới 2 giây cho file ≤100 KiB trên LAN ổn định**, nhưng chỉ gọi là mục tiêu, không ghi thành kết quả trước khi đo. Không đưa thời gian người dùng xem diff vào network latency.

### 20.4. Dàn ý báo cáo môn học

1. Bài toán và nhu cầu cộng tác trên workspace độc lập.
2. P2P thuần so với Hybrid P2P; lý do chọn coordinator metadata.
3. Use case, yêu cầu chức năng và các giới hạn.
4. Kiến trúc, phân lớp, mô hình dữ liệu và trust model.
5. UDP discovery, TLS handshake, message framing, direct blob transfer.
6. Versioning/CAS, event replay, snapshot và eventual convergence có điều kiện.
7. Ownership, merge 3 chiều, conflict và bảo vệ local work.
8. Hiện thực Java/JavaFX, lưu trữ và các màn hình.
9. Thử nghiệm, packet/byte evidence, benchmark và fault recovery.
10. Đánh giá hạn chế, semantic conflict, leader election và hướng phát triển.

Nêu đóng góp ở phần tích hợp P2P + ownership + working-tree conflict; không tuyên bố phát minh thuật toán merge hoặc consensus. Git dùng cho lịch sử lâu dài, PeerCode dùng cho phối hợp trước commit. Tránh so sánh quá mức với sản phẩm khác nếu chưa kiểm chứng hành vi hiện tại của chúng.

<a id="s21"></a>
## 21. Rủi ro và hướng mở rộng

### 21.1. Rủi ro chính

| Rủi ro | Cách xử lý trong MVP |
|---|---|
| Scope lớn hơn thời gian đồ án | Chốt full snapshots, 3–5 peers, REVIEW mode, không Internet/CRDT |
| Mất local edits | Immutable snapshots, preimage backup, recheck, journal; công khai giới hạn IDE |
| Coordinator hỏng | Queue offline, restore cùng state; không failover giả |
| Author rời mạng trước replication | Pending `CONTENT_UNAVAILABLE`, tải từ holder khác khi có |
| Trùng/thiếu watcher events | Debounce + hash + recursive rescan + reconciliation |
| False sense of conflict safety | Ghi rõ textual merge không bảo đảm build/logic |
| Cross-platform path/EOL | Portable path policy, baseline manifest, test byte-level |
| Dữ liệu nhạy cảm trong LAN | TLS pinning, join approval, scope preview, ignore, không log source |
| Tồn kho snapshots quá lớn | Quota, status rõ ràng, GC sau session có tham chiếu |
| UI báo synced sai | Tách known/applied/working và các loại ACK |

### 21.2. P1 — sau MVP

- Patch/delta transport: chỉ áp dụng lên blob base hash chính xác; kết quả verify SHA-256; thiếu base thì tải full snapshot. Patch áp dụng trong staging, không trên dirty working tree.
- Pre-replication một holder trước accept, có admission ticket và durable receipt; tăng availability khi author rời mạng.
- Advisory editing reservations theo file/module và thông báo ai lưu gần đây.
- Checkpoint barrier, xác nhận cùng manifest, kết nối quy trình Git có thao tác người dùng rõ ràng.
- Diff viewer tốt hơn, lịch sử phiên, conflict search, metrics dashboard.
- Auto-apply opt-in cho workspace dành riêng nhận đồng bộ; không hứa giải quyết unsaved buffer.

### 21.3. P2 — nghiên cứu mở rộng

- Leader election/replicated coordinator cần quorum, durable replicated log và fencing; phải thiết kế cả partition/recovery, không chỉ thêm thuật toán chọn ID.
- Pure P2P có thể cần vector clocks hoặc DAG để biểu diễn concurrent versions; không bỏ coordinator rồi giữ nguyên scalar counter.
- IDE extension qua local IPC để biết dirty buffer, selection/presence và offer apply đúng thời điểm. Extension là giao diện phụ của core.
- AST/LSP và dependency analysis để cảnh báo đổi signature/API; vẫn cần test nghiệp vụ.
- CRDT/OT cho editor tích hợp là một sản phẩm mở rộng khác về mô hình dữ liệu; không trộn CRDT từng ký tự vào protocol file hiện tại một cách tùy tiện.
- Internet P2P cần identity, discovery, NAT traversal và relay policy riêng; không coi LAN broadcast là giải pháp Internet.
- QUIC, chunk resume, block dedup và adaptive peer selection sau khi có số đo chứng minh cần tối ưu.

<a id="s22"></a>
## 22. Kế hoạch thực thi dành cho Codex

### 22.1. Cách dùng tài liệu

Lưu file này vào repository dưới `docs/blueprint.md`, mở repository trong Codex và dùng prompt ở mục 23. Tài liệu đủ để bắt đầu một phiên làm việc triển khai có thứ tự; hoàn thành ứng dụng có thể cần nhiều lượt/phiên tùy môi trường và thời gian kiểm thử. Không đánh đồng blueprint dài với lời hứa tạo MVP hoàn chỉnh trong một lần chạy.

Trước khi viết code, Codex đọc hướng dẫn repository hiện có, kiểm tra project structure, Java/Maven/Git và file người dùng đang sửa. Nếu repository đã có implementation, đối chiếu rồi kế thừa; không scaffold đè lên. Không yêu cầu đổi stack chỉ vì agent quen ngôn ngữ khác.

### 22.2. Backlog triển khai cụ thể

| Task | Phụ thuộc | Output chính | Acceptance test |
|---|---|---|---|
| PC-001 | Không | Skeleton, wrapper, version pin, JavaFX shell | GUI mở/đóng; build bằng wrapper |
| PC-002 | PC-001 | Domain DTO, proposal/state transitions, ADR | T10/T11 có thể chạy trên authority in-memory |
| PC-003 | PC-002 | Path/ignore/baseline rules | T01–T03, T08 |
| PC-004 | PC-002/003 | SQLite repositories, migrations, blob store | T09, restart persistence |
| PC-005 | PC-002 | Codec, errors, limits, protocol docs | T04/T05 |
| PC-006 | PC-004/005 | Identity enrollment, TLS control/data | T06 và certificate pin test |
| PC-007 | PC-006 | Direct blob transfer có access policy | T20/T21, byte-level round-trip |
| PC-008 | PC-004/005/006 | Coordinator CAS và outcome persistence | T10–T14, T30 |
| PC-009 | PC-008 | Discovery, join, member registry, ACL | T07/T08/T32/T33 |
| PC-010 | PC-004/008/009 | Event replay, snapshot pages, reconnect | T15/T41 |
| PC-011 | PC-003/004 | Recursive watcher, debounce, rescan | T16/T17 |
| PC-012 | PC-007–011 | Outbox/inbox, full-file sync, status model | T18/T19/T22/T23/T24 |
| PC-013 | PC-004/012 | Backup, journal, apply, recovery | T37–T40 |
| PC-014 | PC-002/004/012/013 | JGit merge adapter và resolver workflow | T25–T31 |
| PC-015 | PC-009/012–014 | JavaFX flows, Git guard, activity/metrics | T32–T36, thao tác UI thực |
| PC-016 | PC-010–015 | Three-peer harness, faults, packaging, docs | T41–T44, demo LAN và checklist |

Dependencies của PC-007 cho phép static membership fixture ở đầu để test transport; production access check/membership hoàn chỉnh được nối khi PC-008/009 xong. Không đánh dấu PC-007 đã production-ready nếu vẫn dùng stub trust.

### 22.3. Hợp đồng làm việc của Codex

1. Đọc phần bất biến, model state và protocol trước khi chọn implementation chi tiết.
2. Viết/điều chỉnh ADR ngắn cho quyết định còn mở; dùng default trong tài liệu khi không có ràng buộc khác.
3. Chia thành increment chạy được; mỗi increment có mục tiêu, thay đổi, test và trạng thái cập nhật.
4. Ưu tiên headless functional path trước visual polish; UI hiển thị dữ liệu từ service thật.
5. Không thêm leader election, cloud relay, CRDT, plugin IDE hoặc semantic analysis vào MVP.
6. Không giả kết quả test, benchmark, peer connections hay screenshots.
7. Không sửa/xóa dữ liệu thật để làm test; dùng fixture/thư mục tạm tách profile.
8. Không auto reset Git, push, publish installer hoặc mở firewall. Các thay đổi môi trường phải nằm trong yêu cầu được ủy quyền.
9. Cập nhật README và `docs/progress.md` để phiên tiếp theo tiếp tục được từ trạng thái thực.
10. Nếu gặp blocker môi trường, hoàn thành phần độc lập có thể làm và ghi rõ thao tác/check chưa chạy; không che bằng mock rồi báo xong.

### 22.4. Checkpoint cho phiên dài

`docs/progress.md` nên chứa: milestone/task hiện tại, version đã pin, files/area đã xong, lệnh đã chạy và kết quả, known issues, test chưa chạy, thay đổi thiết kế, bước kế tiếp cụ thể. Chỉ một vài dòng về từng mục; không cần dump toàn bộ hội thoại.

Cuối mỗi milestone, báo:

```text
Hoàn thành: PC-...
Hành vi chạy được: ...
Đã kiểm thử: lệnh và kết quả thật
Chưa kiểm thử / giới hạn: ...
Quyết định khác blueprint: lý do và ADR
Bước kế tiếp: PC-...
```

### 22.5. Lệnh mục tiêu khi project đã được scaffold

```powershell
# Windows; chỉ hợp lệ sau khi wrapper/pom đã được tạo
.\mvnw.cmd verify
.\mvnw.cmd javafx:run
```

```sh
# Linux/macOS
./mvnw verify
./mvnw javafx:run
```

Chưa giả định có `-Pdemo`, `-Ppackage` hoặc script cụ thể chưa implement. Codex phải tạo và tài liệu hóa command thật cho three-peer test và packaging trước khi trích chúng làm hướng dẫn chạy. Installer kiểm thử trên máy/profile sạch sau build.

<a id="s23"></a>
## 23. Prompt khởi động có thể sao chép

```text
Hãy triển khai PeerCode theo docs/blueprint.md trong repository này.

Bối cảnh:
- Đây là đồ án môn học về P2P/Hybrid P2P trong LAN.
- Sản phẩm là desktop app Java 21 + JavaFX, build bằng Maven Wrapper.
- Mỗi người có IDE và workspace Git riêng; đồng bộ thay đổi đã Save.
- Coordinator chỉ giữ metadata; source bytes truyền trực tiếp peer-to-peer qua TLS.
- Chọn full-file snapshots trước, patch ở giai đoạn sau.
- Git quản lý lịch sử dài hạn; không đồng bộ .git và không tự commit/push/reset.

Đọc hướng dẫn repository và toàn bộ blueprint, đặc biệt mục 6–14.
Kiểm tra hiện trạng code và môi trường rồi bắt đầu làm, kế thừa những gì đã có.
Nếu chưa có project, scaffold trong repository hiện tại; không ghi đè file người dùng.

Các yêu cầu không được bỏ:
1. Tách knownHead, appliedBase và workingSnapshot.
2. Coordinator cấp revision bằng durable CAS; proposal retry idempotent.
3. Giữ immutable base/local/remote snapshot; merge 3 chiều bằng JGit.
4. Review/Inbox là apply mode mặc định; không ghi đè local dirty hoặc giả định
   WatchService biết buffer chưa lưu trong IDE.
5. Quyền module kiểm ở coordinator; không chỉ chặn nút UI.
6. TLS với identity pinning; không trust-all.
7. Path safety, ignore secrets, size/quota limit, hash verification.
8. Backup + apply journal + recovery; xử lý delete bằng tombstone.
9. Mất coordinator thì queue local và ngừng publish; không auto leader election.
10. Chứng minh được B tải source trực tiếp từ C bằng transfer log/counter thật.

Thực hiện tuần tự M0–M7 và PC-001–PC-016, mỗi increment phải chạy/kiểm thử được.
Bắt đầu với skeleton, domain/state, blob store, codec và đường truyền hai peer;
sau đó nối coordinator, watcher, Inbox, merge, UI, recovery và demo ba peer.
Không dừng ở bản mô tả hoặc UI mock khi phần triển khai còn có thể tiếp tục.
Không tự mở rộng sang Internet, CRDT, AST/LSP hoặc extension IDE.

Pin phiên bản dependency tương thích, ghi ADR cho khác biệt với blueprint.
Chạy test phù hợp sau mỗi thay đổi có hành vi; dùng fixture riêng cho các peer.
Không tuyên bố PASS nếu chưa chạy. Nếu có hạn chế môi trường, ghi rõ và tiếp tục
phần độc lập làm được. Cập nhật docs/progress.md và README trong quá trình làm.

Kết quả mong muốn:
- Source code desktop app có thể build/run.
- Test domain, protocol, storage, sync/merge và three-peer integration.
- Hướng dẫn chạy, demo LAN, đóng gói, giới hạn và kết quả kiểm chứng thực tế.
- Báo cáo cuối ngắn gọn: phần hoàn thành, test đã chạy, lỗi/hạn chế còn lại,
  command chạy và bước tiếp theo nếu chưa đạt đủ MVP.
```

Prompt tiếp tục phiên sau:

```text
Đọc docs/blueprint.md, docs/progress.md, README và hướng dẫn repository.
Tiếp tục từ task chưa hoàn thành đầu tiên, kiểm tra code thực tế trước khi sửa.
Giữ các bất biến và phạm vi MVP đã chốt. Không làm lại phần đã chạy đúng.
Thực hiện task tiếp theo, kiểm thử phần bị tác động, cập nhật progress và báo
trạng thái thật. Nếu phát hiện thiết kế/code mâu thuẫn, sửa nguyên nhân và ADR.
```

<a id="s24"></a>
## 24. Checklist nghiệm thu

### Sản phẩm và mạng

- [ ] App desktop độc lập, hoạt động cùng ít nhất hai IDE khác nhau trong demo.
- [ ] Ba peer thật hoặc ba process độc lập có workspace/profile riêng.
- [ ] Create/join, discovery và manual endpoint đều có luồng hoạt động.
- [ ] TLS/auth không dùng bypass; member chưa duyệt không lấy được source.
- [ ] B và C truyền blob trực tiếp; coordinator protocol không chở source.
- [ ] Coordinator offline làm publish pending; restart phục hồi đúng authority.

### Đồng bộ và nhất quán

- [ ] Create/modify/delete, recursive folder, hash verify và byte preservation.
- [ ] Revision tăng, tombstone tồn tại, proposal retry idempotent.
- [ ] Known/applied/working được phân biệt trong DB, engine và UI.
- [ ] Base snapshots không mất khi file thay đổi.
- [ ] Event replay/snapshot không bỏ sót update.
- [ ] Author/holder offline không khiến file bị xóa hoặc accepted giả.
- [ ] Own-write không tạo vòng lặp; save tiếp theo vẫn được nhận.

### Quyền, conflict và an toàn

- [ ] Sai ownership không publish; local file được giữ lại.
- [ ] Merge sạch, merge conflict, add/add, delete/modify, binary đều được demo/test.
- [ ] Resolve vẫn kiểm quyền/CAS; head tiến không bị ghi đè.
- [ ] REVIEW mode không tự apply; giới hạn unsaved IDE buffer được giải thích.
- [ ] Path traversal, symlink/junction, case collision bị chặn.
- [ ] `.git`, `.peercode`, secrets theo policy không được chia sẻ.
- [ ] Apply/delete có backup, journal, crash recovery đã kiểm thử.
- [ ] Git state đổi làm pause/reconcile, không phát hành nhầm một checkout.

### Chất lượng và báo cáo

- [ ] Build và test chạy được bằng wrapper; dependencies được pin.
- [ ] README có command thật, policy semantics và recovery guide.
- [ ] Có demo script, log/counter P2P và số đo thực với môi trường ghi rõ.
- [ ] Không có số benchmark, ảnh UI hoặc test result được dựng giả.
- [ ] Gói Windows chạy trên môi trường sạch hoặc ghi rõ phần packaging chưa kiểm chứng.
- [ ] Hạn chế về semantic correctness, authority availability và external editor được nêu đúng.

<a id="s25"></a>
## 25. Tài liệu kỹ thuật tham khảo

Các nguồn dưới đây hỗ trợ đặc tính API/nền tảng. Protocol, giá trị timeout, quota, scope và state machine trong blueprint là quyết định thiết kế của PeerCode; chúng không phải bảo đảm do các thư viện cung cấp. Tra cứu cho tài liệu ngày 02/10/2026.

| Nguồn chính thức | Dùng cho phần nào |
|---|---|
| [Oracle Java 21 — WatchService](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/WatchService.html) | Event trùng/mất, overflow, khác biệt nền tảng và writer chưa hoàn tất |
| [Oracle — Watching a Directory for Changes](https://docs.oracle.com/javase/tutorial/essential/io/notification.html) | Đăng ký directory, reset key, ví dụ recursive watcher; tutorial JDK 8 cần đối chiếu API hiện dùng |
| [OpenJDK — JavaFX 21 release notes](https://github.com/openjdk/jfx/blob/master/doc-files/release-notes-21.md) | JavaFX 21 yêu cầu JDK 17 trở lên, phù hợp lựa chọn JDK 21 |
| [Eclipse JGit — MergeAlgorithm](https://archive.eclipse.org/jgit/site/5.12.0.202106070339-r/org.eclipse.jgit/apidocs/org/eclipse/jgit/merge/MergeAlgorithm.html) | Merge base/ours/theirs; tài liệu API lưu trữ, không phải pin dependency |
| [Eclipse JGit — RawText](https://download.eclipse.org/jgit/site/6.4.0.202211300538-r/org.eclipse.jgit/apidocs/org.eclipse.jgit/org/eclipse/jgit/diff/RawText.html) | Mô hình text byte/line và heuristic binary |
| [Oracle Java 21 — JSSE Reference Guide](https://docs.oracle.com/en/java/javase/21/security/java-secure-socket-extension-jsse-reference-guide.html) | TLS, KeyManager/TrustManager và xác minh danh tính ở raw socket |
| [Oracle Java 21 — Files.move](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html#move(java.nio.file.Path,java.nio.file.Path,java.nio.file.CopyOption...)) | Giới hạn ATOMIC_MOVE và replacement theo provider |
| [SQLite — Write-Ahead Logging](https://www.sqlite.org/wal.html) | WAL cục bộ, không dùng DB trên network filesystem và yêu cầu backup đúng state |
| [SQLite — synchronous pragma](https://www.sqlite.org/pragma.html#pragma_synchronous) | Độ bền transaction và lựa chọn FULL/NORMAL |
| [Apache Maven — Dependency Mechanism](https://maven.apache.org/guides/introduction/introduction-to-dependency-mechanism.html) | Quản lý phiên bản dependency; plugin versions cần quản lý riêng |

Khi hiện thực, kiểm lại tài liệu đúng phiên bản JGit/JavaFX/Jackson/SQLite JDBC đã chọn và lưu dependency tree. Blueprint giữ giao thức v1 ổn định; thay thư viện không tự cho phép thay đổi semantics của revision, quyền hoặc apply.
