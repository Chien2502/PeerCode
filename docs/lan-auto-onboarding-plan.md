# Kế hoạch nâng cấp PeerCode: tự thiết lập LAN và tham gia phiên bằng một thao tác

Ngày: 03/10/2026  
Trạng thái: kế hoạch thiết kế đã được dùng để triển khai chặng 8–13. Kết quả và giới hạn kiểm chứng xem [báo cáo nâng cấp](lan-upgrade-test-report.md).
Áp dụng trên MVP chặng 1–7 tại D:\Users\BT\N3_K1\DACS4\PeerCode.  
Mục tiêu: tiếp tục mô hình Hybrid P2P; giảm thao tác mạng và chuẩn bị Git cho người dùng cá nhân.

## 1. Trải nghiệm đích

### Người mở phiên đầu tiên

1. Mở PeerCode; ứng dụng tự khởi động dịch vụ LAN.
2. Chọn thư mục làm việc và dán URL GitHub.
3. Bấm **Mở phiên**.
4. Nếu thư mục trống, ứng dụng clone repository; nếu đã có repository phù hợp thì dùng repository hiện tại.
5. Ứng dụng tự mở listener, chọn cổng và phát thông báo phiên định kỳ trong LAN.
6. Người tạo trở thành **Head peer**, đồng thời là ADMIN và coordinator của phiên.

Tên peer lấy mặc định từ tên máy; tên phiên từ tên repository. IP, port, fingerprint và các tùy chọn kỹ thuật nằm trong phần Nâng cao.

“Đầu tiên” là người **tạo phiên thành công**, không phải người mở ứng dụng sớm nhất. Khởi động app chỉ bắt đầu tìm phiên; không tự tạo coordinator.

### Người tham gia

1. Mở PeerCode; app tự tìm phiên đang mở.
2. Cửa sổ **Phiên trong LAN** hiện: “Máy A đang mở phiên dự án ChatApp”.
3. Bấm **Tham gia** (hành động Apply yêu cầu kết nối).
4. Chọn thư mục đích.
5. App nhận repository và Git history từ head, kiểm tra baseline, đồng bộ trạng thái phiên rồi mở workspace.

Người tham gia không cần nhập IP, port, fingerprint hoặc URL GitHub; cũng không phải clone thủ công.

Thông báo là lời mời phiên qua LAN. App chưa kết nối và ghi repository cho đến khi người dùng chọn tham gia. Nút Apply trong Inbox tiếp tục có nghĩa áp dụng thay đổi file; tránh dùng cùng nhãn cho hai thao tác.

### Mặc định cho phiên cá nhân

- Head bật chế độ **Cho phép tham gia trong LAN** khi tạo phiên.
- Sau khi người nhận chấp nhận phiên, enrollment tự hoàn tất; head nhận thông báo peer mới, không cần duyệt từng người lần nữa.
- Peer mới có role DEVELOPER; root có rule shared-write rõ ràng cho developer. Head có thể đổi ownership sau đó.
- Role ADMIN không tự vượt write rule; CAS/conflict vẫn giữ nguyên.
- Phiên cũ tiếp tục giữ membership/policy của nó. Không tự đổi một phiên đang dùng manual approval sang open mode.
- TLS và hash verification chạy tự động; không có màn hình bắt người dùng chép certificate pin trong luồng thông thường.

## 2. Hiện trạng đã kiểm tra trong source

| Thành phần | Hiện có | Cần nâng cấp |
|---|---|---|
| LanDiscovery | UDP beacon, cache hết hạn | Dịch vụ app luôn chạy; query/reply; nhiều interface; UI tự cập nhật |
| PeerRuntime.create | Listener có thể dùng port 0 | Tách bind/advertised endpoint; session description; tự chọn network |
| PeerRuntime.join | Cần Git clone cùng commit/digest/scope | Provisioning trước JOIN, tải Git/base và catch-up |
| PeerCodeApplication | Form IP/control/data/pin, nút tìm LAN nghe 4 giây | Hai luồng Mở phiên/Tham gia; cửa sổ phiên LAN |
| CoordinatorStore | Pending/manual approval, roles/CAS | Open enrollment tùy phiên, bootstrap grants, trạng thái provisioning |
| BlobTransferServer | Snapshot tối đa 10 MiB | Artifact stream riêng cho Git bundle, không tăng cap snapshot code |
| Git/JGit | Inspect, demo clone, merge | URL/repository onboarding, bundle import/export |
| Identity/binding | Identity và binding theo project | Identity tạm khi onboarding; resume endpoint động theo session/pin |

MVP cũ là nền cần tái sử dụng. Không viết lại watcher, conflict engine, safe apply hoặc authority CAS.

## 3. Kiến trúc mới

```mermaid
flowchart LR
    GH[GitHub] -->|Clone lần đầu nếu cần| A[Head peer A]
    A -->|LAN announce / reply| D[Discovery trên B và C]
    D --> J[Chọn phiên và thư mục]
    A -->|Git bundle + baseline qua TLS data| B[Workspace B]
    A -->|Git bundle + baseline qua TLS data| C[Workspace C]
    B <-->|Snapshot trực tiếp P2P| C
    A <-->|Metadata / membership / CAS| B
    A <-->|Metadata / membership / CAS| C
```

Head vẫn là một peer có workspace, và thêm vai trò điều phối. Control plane chỉ chở metadata. Git bundle, baseline blobs và snapshot đi qua data plane; coordinator không trở thành đường relay bắt buộc cho thay đổi B↔C.

GitHub cung cấp origin/nguồn clone ban đầu; **head là nguồn baseline của phiên**. Guest không lấy nhánh GitHub mới nhất rồi giả định nó trùng head.

## 4. Tự nhận diện mạng và cổng

### 4.1. Nhận diện interface

Thêm NetworkEnvironmentService:

- Liệt kê interface đang up, IPv4 và địa chỉ broadcast tương ứng.
- Loại loopback khỏi danh sách quảng bá LAN; loopback vẫn có chế độ test.
- Ưu tiên interface có khả năng LAN; giảm ưu tiên tunnel/VPN/adapter máy ảo bằng thông tin interface và heuristic tên, không chỉ isVirtual().
- Không quyết định bằng “IP đầu tiên”. Một máy có Ethernet, Wi-Fi và VPN vẫn có thể có nhiều đường hợp lệ.
- Mặc định quảng bá trên các interface LAN hợp lệ; guest chọn endpoint kết nối được, giữ lại các candidate còn lại.
- Khi truy cập head, dùng địa chỉ local của socket đã kết nối để xác định đường trả về/data endpoint phù hợp.
- Poll thay đổi interface 3 giây một lần; debounce 1 giây khi danh sách IP đổi.
- Khi không có LAN, vẫn cho chọn/chuẩn bị repository; hiển thị “Chưa có kết nối LAN”, phát phiên khi mạng xuất hiện.

Java 21 có API liệt kê interface/IP và trạng thái mạng trong [NetworkInterface](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/NetworkInterface.html). Đây là cơ sở cho thiết kế; heuristic ưu tiên adapter là logic riêng của PeerCode.

### 4.2. Cổng tự động

- Control TCP và data TCP bind port 0; OS cấp cổng thật.
- Giữ listener sau bind và lấy actual port; không dùng cách tìm cổng trống rồi đóng socket trước khi mở server.
- Bind listener IPv4 wildcard ở chế độ tự động; tách danh sách địa chỉ quảng bá khỏi bind address. Không quảng bá 0.0.0.0.
- Head dùng loopback để gọi authority trên chính máy; không phụ thuộc lựa chọn IP LAN.
- Discovery dùng cổng rendezvous UDP 45454 cố định, được ẩn khỏi UI.
- Cho override interface/cổng trong Nâng cao để chẩn đoán và demo đặc biệt.

[ServerSocket](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/ServerSocket.html) hỗ trợ cấp cổng tự động khi port = 0. Cổng discovery cần thống nhất giữa các app để tìm nhau; cổng TCP được gửi trong mô tả phiên.

### 4.3. Nhiều địa chỉ và đổi IP

SessionAdvertisement mang endpoint candidates. Member endpoint update có version/generation, tránh event trễ ghi đè địa chỉ mới. Coordinator lấy IP quan sát trên kết nối làm candidate ưu tiên; peer không phải nhập IP.

Khi Wi-Fi/IP thay đổi: refresh advertisement → tìm lại head theo sessionId + certificate pin → update member endpoint → dựng lại data client cache → catch-up. Không tạo session mới chỉ vì đổi địa chỉ.

## 5. Discovery liên tục ngay khi mở app

### 5.1. Vòng đời

AppDiscoveryService khởi động cùng JavaFX Application, độc lập với folder/project. Việc đóng phiên không dừng tìm phiên LAN; thoát app mới đóng discovery.

Đề xuất dùng custom discovery V2, tái sử dụng bounded codec:

- IPv4 multicast group 239.255.42.99, UDP 45454, TTL 1; join theo từng interface hợp lệ.
- Directed broadcast theo từng interface là fallback khi multicast không hiệu quả.
- DISCOVER query ngay khi app mở, khi mạng đổi và khi người dùng refresh.
- Head trả OFFER unicast về source address/port của query, ngoài beacon định kỳ.
- Beacon ANNOUNCE mỗi 2 giây; hết hạn sau 10 giây.
- HEAD_CLOSED là hint giúp cập nhật nhanh; TTL vẫn là cơ chế chính khi head crash.
- Dedup theo sessionId + head identity; hợp nhất candidate endpoints từ nhiều interface.
- Giới hạn packet 1.200 bytes/cache 64 sessions; mô tả dài lấy sau qua control.
- Với nhiều instance trên cùng máy, kiểm tra multicast reuse/fan-out trên Windows. Có app-local discovery broker fallback nếu OS không phân phối packet cho mọi instance; không giả định SO_REUSEADDR đủ.

Không thêm Bonjour/mDNS daemon vào app-image ở nâng cấp này. Multicast/broadcast/query là cơ chế được đề xuất và phải kiểm chứng trên mạng thực.

### 5.2. Advertisement

Các trường tối thiểu:

- protocolVersion, capabilities, sessionId, headId/fingerprint;
- repositoryKey, repoDisplayName, headDisplayName;
- controlPort, dataPort, endpointGeneration;
- joinMode, baselineCommit, lifecycleState.

Không nhét Git history, danh sách file hoặc credentials vào UDP. GitHub URL đầy đủ và scope lấy qua SESSION_DESCRIPTION. repositoryKey dùng URL đã chuẩn hóa, bỏ credential/query; repository cùng URL có thể có nhiều session UUID độc lập.

Fingerprint tự lấy từ phiên người dùng chọn, pin vào kết nối TLS và lưu lại sau khi chấp nhận. Đây là trust-on-first-use trong LAN cá nhân; lần sau kiểm tra pin đã lưu. Beacon không tự chứng minh danh tính con người; phát hiện pin đổi phải báo thay vì silently overwrite.

### 5.3. UI lời mời

Một cửa sổ riêng “Phiên trong LAN”, không mở popup mới mỗi 2 giây.

- Hiện danh sách/card: tên dự án, máy host, Head peer, trạng thái, số peer.
- Một phiên mới tạo một thông báo; beacon tiếp theo chỉ cập nhật card.
- Nút Tham gia, Bỏ qua; có thể bỏ qua một session đến hết lần chạy app.
- Không tự chọn nếu có nhiều phiên.
- Khi đang làm việc trong một phiên, thông báo mới không làm gián đoạn thao tác file/merge.
- Khi host offline, card mờ và nút join tạm disabled; có thể online lại với cùng session UUID.

## 6. Chuẩn bị Git cho head

RepositorySetupService nhận folder + URL GitHub.

### Thư mục trống hoặc chưa tồn tại

Clone bằng JGit vào staging cùng volume, chọn default branch, kiểm tra HEAD/scope/manifest rồi promote vào target. Có progress và cancel. Không yêu cầu cài Git CLI cho app-image.

URL công khai là luồng clone mới mặc định. Repository private có thể mở từ clone đã xác thực có sẵn; onboarding GitHub OAuth là phần mở rộng riêng, không biến guest thành nơi phải đăng nhập GitHub.

### Thư mục đã có Git

Dùng repository hiện tại nếu origin và URL nhập vào tương ứng. Không tự pull nhánh mới nhất khi mở phiên. Branch/HEAD hiện tại trở thành base của phiên.

Nếu shared working tree chưa sạch, giữ file và báo cần commit/chuẩn bị baseline trước khi mở phiên mới. Không tự commit, reset hoặc xóa source. Resume phiên cũ vẫn giữ draft/outbox như hiện nay.

### Thư mục không trống nhưng không phải repo phù hợp

Không ghi đè. Cho chọn target mới hoặc thư mục con tên dự án; báo lỗi cụ thể nếu URL/origin khác nhau. Không coi cùng tên folder là cùng repository.

## 7. Guest nhận Git từ head

### 7.1. Dùng Git bundle

Đề xuất xuất **self-contained Git bundle** từ frozen base commit và ref của phiên, truyền qua TLS data plane rồi import bằng JGit. JGit đang pin trong project đã có BundleWriter/TransportBundleFile, được xác nhận từ JAR hiện tại.

Bundle chứa history reachable tới base và ref cần checkout, không đóng gói cả thư mục .git đang chạy. Origin của guest được đặt về URL GitHub của phiên, không phải đường dẫn staging/bundle.

Git hỗ trợ clone/fetch từ bundle, và bundle tự chứa có thể dùng cho repository trống: [tài liệu git-bundle](https://git-scm.com/docs/git-bundle). Đó là cơ sở lựa chọn transport; luồng staging/verification sau đây là thiết kế của PeerCode.

### 7.2. Không áp dụng cap snapshot 10 MiB cho bundle

Thêm artifact type GIT_BUNDLE với streaming file, hash/size verification và progress, riêng với SOURCE_BLOB.

Mặc định đề xuất:

- Bundle tối đa 256 MiB; bootstrap gồm unpack + staging budget 2 GiB.
- Kiểm tra dung lượng đĩa trước/sau unpack; abort nếu vượt cap hoặc thiếu đĩa.
- Hai bootstrap transfer đồng thời tại head, queue các yêu cầu còn lại.
- Không đọc toàn bundle vào byte[] hoặc đưa Git bundle vào active code blob store 512 MiB.
- Cap snapshot 10 MiB, 10.000 shared files và các caps code hiện tại giữ nguyên.
- Cleanup chỉ xóa staging do chính attempt tạo; giữ target có sẵn.
- Cache bundle theo sessionId/baseCommit; không regenerate mỗi beacon hoặc mỗi người join.

Repo vượt giới hạn báo rõ và cho tăng budget trong Nâng cao; không âm thầm chuyển guest sang clone GitHub.

### 7.3. Hai pha enrollment

JOIN hiện yêu cầu baseline đã tồn tại, nên không thể dùng nguyên trạng để tải Git cho guest mới.

Thêm:

1. BEGIN_JOIN: guest identity + session UUID + yêu cầu onboarding.
2. Head cấp provisioning grant bound với peer identity/session/baseline, hạn 10 phút; open mode auto cấp, manual mode vẫn chờ duyệt.
3. Provisioning chỉ được SESSION_DESCRIPTION, paged BASE_MANIFEST và tải bundle/base blobs của grant.
4. Guest dựng repository và xác minh baseCommit/scope/manifest.
5. COMPLETE_JOIN: head kiểm baseline/grant, chuyển member sang APPROVED; guest mở data listener và báo actual endpoint.
6. Guest catch-up tới event sequence đã chọn; chỉ sau đó mới bật publish/watch workflow bình thường.

Provisioning không được gửi proposal hoặc lấy mọi snapshot trong phiên. Grant không đặt trong beacon. Retry cùng attempt ID phải idempotent; head/guest restart có thể xin grant mới cho staging verified còn giữ.

### 7.4. Raw bytes và phiên đang thay đổi

Git checkout có thể khác raw bytes do newline/attributes. Vì vậy bootstrap có hai thành phần:

- Git history + checkout đúng frozen base commit;
- manifest scope và raw baseline snapshots của head, được materialize/verify để digest khớp.

Scope rules được truyền nguyên dữ liệu cần thiết, không chỉ fingerprint. Manifest phân trang, không nhét 10.000 entry vào một control frame.

Sau COMPLETE_JOIN, lấy snapshot heads nhất quán tại sequence S, tải accepted blobs, xử lý create/modify/delete và apply initial state vào workspace mới. Head có thể đang có unpublished draft; draft đó không vào bootstrap. Sau sequence S, replay events mới theo luồng hiện tại; thay đổi phát sinh sau thời điểm sẵn sàng xuất hiện trong Inbox.

Initial materialization được cho phép bởi lần chọn Tham gia và target trống; không mở lại hộp xác nhận Apply cho từng file. Với repo có sẵn, chỉ auto reuse nếu đúng base, raw baseline và sạch; repo dirty/binding cũ đi theo resume và Review/Apply, không initial overwrite.

## 8. Trạng thái onboarding và resume

```text
APP_START → DETECTING_LAN → LISTENING

HEAD:
FOLDER_SELECTED → PREPARING_REPO → OPENING_LISTENERS
→ SESSION_OPEN → ANNOUNCING

GUEST:
SESSION_SELECTED → FOLDER_SELECTED → BEGIN_JOIN
→ RECEIVING_BUNDLE → IMPORTING_GIT → VERIFYING_BASE
→ COMPLETE_JOIN → CATCHING_UP → ACTIVE

Bất kỳ bước I/O:
→ RETRYABLE_ERROR hoặc CANCELLED
Resume:
→ REDISCOVER_SAME_SESSION → RECONNECT → CATCHING_UP → ACTIVE
```

Identity trong onboarding được tạo trong attempt staging rồi di chuyển cùng project; không tạo fingerprint mới ở giữa BEGIN_JOIN và COMPLETE_JOIN. AppDiscoveryService không cần project identity để nghe beacon.

Lưu bootstrap journal: attemptId, target/staging, session/pin, base/scope/digests, phase, verified artifacts và sequence. Chỉ promote vào target sau kiểm tra; filesystem không hỗ trợ atomic directory move thì cần promote journal/recovery. Khóa target để hai thao tác join không cùng ghi.

Khi cancel hoặc crash, không coi folder dở dang là workspace hợp lệ; cho tiếp tục attempt hoặc dọn staging. Dừng head thì guest chưa hoàn tất vẫn pending/retry, không được ACTIVE giả.

## 9. Head cố định và mở nhiều phiên

- Người tạo phiên là head đến khi phiên đóng.
- Đóng head: các peer giữ draft/outbox và chờ cùng head trở lại.
- Head restart giữ identity, database/session UUID; ports có thể đổi và được tìm lại bằng discovery.
- Không triển khai leader election trong nâng cấp này.
- Trước tạo phiên mới, app tìm phiên cùng repositoryKey khoảng 2 giây và ưu tiên mời tham gia phiên đã có.
- Hai máy tạo đồng thời hoặc bị chia mạng vẫn có thể tạo hai session. Hiển thị hai phiên độc lập, không tự nhập dữ liệu hoặc coi chúng là một authority.
- Yêu cầu “chỉ một head toàn LAN bất kể partition” cần thêm giao thức đồng thuận; không đưa bảo đảm đó vào bản này.

## 10. UI đề xuất

Màn hình chính có hai khu vực:

**Mở phiên**
- Thư mục làm việc.
- Link GitHub.
- Nút Mở phiên.
- Thanh trạng thái: đang chuẩn bị dự án / đang mở phiên / đang chờ peer.
- Tên peer/tên phiên tự điền, có thể sửa ở Nâng cao.

**Phiên trong LAN**
- Card phiên phát hiện được, cập nhật realtime.
- Tham gia → chọn thư mục → progress theo bước → vào Dashboard.
- Không có form IP/port/pin trong luồng bình thường.

Sau khi vào phiên, giữ các tab Dashboard, Peers & quyền, Files, Inbox, Conflict Center, Activity và Settings. Dashboard ghi rõ Head peer và trạng thái LAN; các địa chỉ kỹ thuật xem qua “Chi tiết kết nối”. Tiến trình clone/download không chạy trên JavaFX thread.

## 11. Windows firewall và giới hạn mạng thực

IP/cổng/discovery có thể tự xử lý trong app, nhưng Windows firewall hoặc router vẫn quyết định máy khác có kết nối được không. [Microsoft mô tả](https://learn.microsoft.com/en-us/windows/security/operating-system-security/network-security/windows-firewall/rules) app cần inbound exceptions và có thể cần quyền quản trị để cấu hình.

Đề xuất NetworkDiagnosticsService:

- Kiểm tra listener/local connectivity/interface, thử endpoint được khám phá.
- Không suy ra “firewall đã mở” chỉ từ self-connect thành công.
- Nút “Thiết lập kết nối LAN” chạy helper tạo rule riêng cho executable thực tế của app trên Private LAN; hỗ trợ UDP discovery/TCP cổng động bằng application rule.
- OS có thể hiện quyền quản trị một lần. Đây là quyền Windows cho cấu hình mạng, không phải quy trình duyệt trong ChatGPT.
- Rule theo path app thực tế; portable app đổi path cần cập nhật rule. Không mở inbound cho toàn bộ Java trên máy.
- Nếu bị explicit block/router client isolation, báo hướng dẫn cụ thể; không hứa app tự sửa mọi router.
- Không quét toàn subnet hoặc yêu cầu Internet để tìm peer. Fallback advanced cho endpoint thủ công vẫn được giữ.

## 12. Phân chặng triển khai

Tiếp nối roadmap cũ bằng chặng 8–13. **Mỗi chặng phải qua test gate rồi mới triển khai chặng kế.**

| Chặng | Phần triển khai | Gate bắt buộc |
|---|---|---|
| 8 — Network tự động | Interface discovery, bind/advertise tách biệt, cổng 0, endpoint candidates; test injection | Không LAN; một/nhiều adapter; cổng đang bận; port thực; regression Maven verify |
| 9 — Discovery thường trực | AppDiscoveryService, V2 announce/query/reply, cache, dedup/expiry, listeners trước chọn folder | 3 JVM tìm nhau tự động; head mở trước/sau guest; nhiều instance một máy; không popup lặp; UDP malformed |
| 10 — Git/bootstrap | Head repository setup, bundle stream, baseline manifest, grants, staging/cancel/recovery, COMPLETE_JOIN | Target trống nhận history/base; origin đúng; CRLF; corrupt/oversize bundle; cancel/restart; mismatch không promote |
| 11 — Luồng UI đơn giản | Mở phiên folder+URL; cửa sổ lời mời; chọn folder/progress; open enrollment/shared policy | Desktop smoke và E2E không nhập IP/port/pin; 3 peer vào phiên và save/conflict/apply |
| 12 — Reconnect/chẩn đoán | IP/port generation, head restart endpoint mới, network diagnostics, firewall helper | Draft không mất; rediscovery đúng session/pin; no ACTIVE giả; đa adapter/LAN thật; helper idempotent và lỗi quyền |
| 13 — Đóng gói/nghiệm thu | Native package, quickstart, migration, benchmark, evidence | verify + stress + discovery/bootstrap E2E; app-image runtime; 2–3 máy LAN thực nếu có môi trường |

Các gate dùng deterministic interface providers/fake clock cho unit tests và mạng/process thật cho integration. Test cần multicast/LAN vật lý phải ghi SKIPPED với lý do nếu môi trường không có; không thay thế bằng kết quả loopback.

## 13. Source cần thêm hoặc sửa

```text
vn/peercode/
  network/
    NetworkEnvironmentService.java
    NetworkAdapter.java
    EndpointCandidate.java
    NetworkDiagnosticsService.java
  session/
    AppDiscoveryService.java
    DiscoveryProtocol.java
    SessionAdvertisement.java
    SessionDescription.java
  bootstrap/
    RepositorySetupService.java
    GitBundleService.java
    BootstrapClient.java
    BootstrapService.java
    BootstrapJournal.java
    BootstrapGrant.java
    WorkspaceMaterializer.java
  transfer/
    ArtifactTransferService.java
  runtime/
    PeerRuntime.java                 # auto endpoint, bootstrap, resume
  PeerCodeApplication.java          # startup discovery, invitation flow
```

LanDiscovery có thể được refactor thành adapter phía dưới AppDiscoveryService. Artifact transfer phải chia operation/limits với BlobTransferServer rõ ràng; dùng chung TLS data listener hoặc dispatcher, không chở bundle trong control map.

CoordinatorStore migrations thêm repo identity/description/joinMode, grants/provisioning, endpoint generation. Không reset schema hoặc mất session cũ. Protocol capability negotiation phân biệt guest có bootstrap hay chỉ manual join.

PeerCodeCli thêm auto create/join-by-session để test đường đi thật; flags cũ được giữ cho debug và fixtures. scripts/package-windows.ps1 cập nhật nếu thêm module/runtime dependency; ưu tiên JGit hiện có thay Git CLI ngoại bộ.

## 14. Acceptance tests tối thiểu

| ID | Tình huống | Kết quả |
|---|---|---|
| L01 | App mở, chưa chọn folder | Discovery đã nghe; không tạo repository/phiên |
| L02 | Head mở trước guest | Guest tự thấy card trong điều kiện LAN bình thường |
| L03 | Guest mở trước head | Card tự hiện sau khi head bắt đầu phát |
| L04 | Nhiều adapter/VPN | Không quảng bá loopback/wildcard; chọn endpoint reachable |
| L05 | Control/data port cũ đang bận | Dùng cổng tự cấp, advertisement chứa cổng thật |
| L06 | 3 instance cùng máy | Cả hai guest đều nhận discovery, không phụ thuộc UDP reuse may rủi |
| L07 | Nhiều beacon cùng session | Một card, không nhiều popup |
| L08 | Hai session cùng URL | Hai authority riêng; người dùng chọn đúng phiên |
| L09 | Cancel lời mời | Không clone, không ghi target, không JOIN hoàn tất |
| L10 | Head folder trống + public URL | Clone/prepare/create tự động |
| L11 | Head repo có sẵn, GitHub không reachable | Có thể mở baseline local; không tự pull |
| L12 | Target có dữ liệu không phù hợp | Không overwrite, báo chọn target khác |
| L13 | Guest target trống | Nhận Git history, đúng HEAD, origin và raw baseline |
| L14 | GitHub offline sau head mở | Guest vẫn nhận từ head và tham gia |
| L15 | Raw CRLF/LF/attributes khác | Baseline bytes theo head, digest match |
| L16 | Head có accepted revisions khi guest tải | Catch-up tại S; no lost update; events sau S thành Inbox |
| L17 | Head có unpublished draft | Draft không vào accepted initial state của guest |
| L18 | Bundle hỏng/quá lớn/disk đầy | Không promote; target nguyên vẹn; cleanup có journal |
| L19 | Guest cancel/restart giữa transfer/import | Retry hoặc cleanup attempt owned; identity nhất quán |
| L20 | Provisioning chưa COMPLETE_JOIN | Không publish/nhận full member privileges |
| L21 | Open enrollment | Một lần chọn join ở guest; head thấy peer, không phải duyệt lần nữa |
| L22 | New guest chỉnh shared module | Publish được theo root shared rule; CAS vẫn hoạt động |
| L23 | Head restart với port mới | Cùng UUID/pin; rediscovery và outbox retry đúng một lần |
| L24 | Head/IP thay đổi | Endpoint update không rollback bởi event trễ |
| L25 | Discovery mất/head đóng | Card hết hạn; không báo ACTIVE giả |
| L26 | Existing dirty workspace resume | Không clone/reset/overwrite local draft |
| L27 | B→C code sau onboarding | Truyền direct P2P; authority metadata-only |
| L28 | Old manual session/schema | Resume được; không đổi policy hoặc approval mode |
| L29 | Windows firewall deny/no admin | Lỗi actionable; helper không báo thành công giả |
| L30 | Native runtime trên LAN | Discovery, clone-from-head, save/apply và reconnect dùng app-image |

Mục tiêu đo: thời gian mở app tới thấy phiên, thời gian bootstrap từng kích thước repository, peak memory, số beacon/giây, cleanup sau cancel và bytes head→guest/B→C. Mốc discovery mục tiêu ≤ 5 giây trong LAN thử nghiệm khỏe; phải đo mới ghi đạt.

## 15. Điều kiện hoàn thành nâng cấp

- Host chỉ cần folder + URL + Mở phiên.
- Guest chỉ cần chọn lời mời + folder.
- IP/port/fingerprint tự xử lý; nâng cao chỉ phục vụ debug.
- Guest có repository thật và đúng baseline từ head, không phụ thuộc GitHub online.
- Open enrollment hoạt động cùng write policy; không join được rồi bị deny toàn bộ publish mặc định.
- Membership/CAS/Inbox/conflict/recovery cũ không regression.
- Có package, quickstart và evidence từ tests thực đã chạy.
- Những giới hạn firewall/router/physical LAN chưa kiểm chứng được ghi cụ thể.

Không triển khai code chỉ vì tài liệu này được tạo. Đây là đầu vào để thực hiện nâng cấp theo chặng, với toàn bộ quyết định mặc định đã nêu để không phải hỏi lại lựa chọn kỹ thuật thường lệ.
