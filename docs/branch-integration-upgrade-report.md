# Báo cáo nâng cấp PeerCode: nhận diện nhánh và tích hợp code nhiều peer

> Tài liệu lịch sử của đề xuất ban đầu. Bản 1.2 đã triển khai phạm vi rút gọn, bỏ kiểm tra tương thích API và build dự án theo yêu cầu người dùng. Xem [kế hoạch đã triển khai](branch-integration-implementation.md), [hướng dẫn](branch-integration-quickstart.md) và [kiểm thử](branch-integration-test-report.md) để biết hành vi hiện tại; các mục API trong tài liệu này không thuộc tính năng được phát hành.

**Ngày:** 03/10/2026  
**Dự án:** PeerCode — ứng dụng desktop cộng tác lập trình Hybrid P2P trong LAN  
**Nền hiện tại:** Java 21, JavaFX, JGit, SQLite; MVP và nâng cấp LAN 1.1  
**Trạng thái tài liệu:** Đề xuất kiến trúc và kế hoạch triển khai; các tính năng trong báo cáo này chưa được implement.  
**Phạm vi:** Người dùng chọn thư mục đang code, xác nhận repository GitHub, ứng dụng nhận diện nhánh, tập hợp các nguồn đang hoạt động, thử tích hợp và phát hiện lỗi tương thích.

## 1. Kết luận và hướng nâng cấp được đề xuất

**Nên thực hiện hướng này.** Nó phù hợp với một công cụ hỗ trợ nhóm phát triển tính năng trên các nhánh độc lập và có giá trị rõ ràng cho đồ án Hybrid P2P: mỗi peer giữ workspace của mình, trao đổi phiên bản qua LAN, còn head peer điều phối một khu vực thử tích hợp.

Luồng chính được đề xuất:

1. Chọn **thư mục Git đang code hiện có** bằng hộp chọn thư mục.
2. Nhập URL GitHub khi tạo phiên; người tham gia nhận URL từ lời mời và chỉ cần chọn thư mục của mình.
3. PeerCode đọc repository, nhánh hiện tại, commit, upstream và trạng thái thay đổi.
4. Mỗi peer công bố nguồn code riêng; các peer không cần cùng nhánh hoặc cùng commit.
5. Head peer nhận những phiên bản đã xác định rõ nội dung, tạo nhánh tích hợp **trong repository riêng của ứng dụng**.
6. Thử merge, kiểm tra build, kiểm tra hợp đồng API và hiển thị kết quả cho các thành viên.
7. Khi có thay đổi mới, ứng dụng lên lịch một lượt phân tích mới và ghi rõ lượt cũ đã hết cập nhật.

Ví dụ bốn người:

| Thành viên | Nhánh đang code | Trách nhiệm ví dụ | Code được đưa vào lượt phân tích |
|---|---|---|---|
| An | feature/auth | Xác thực, backend | Commit của nhánh và bản thay đổi đã lưu |
| Bình | feature/user-ui | Màn hình người dùng | Commit của nhánh và bản thay đổi đã lưu |
| Chiến | feature/user-api | API và DTO | Commit của nhánh và bản thay đổi đã lưu |
| Dũng | feature/tests | Test và tích hợp | Commit của nhánh và bản thay đổi đã lưu |

Nhánh tích hợp giúp trả lời: **“Nếu ghép các phiên bản này lại ngay lúc này thì chuyện gì xảy ra?”** Kết quả gắn với một tập phiên bản cụ thể; nó không bảo đảm mọi thay đổi sau đó cũng hợp lệ.

Quyết định trọng tâm:

- Giữ chế độ đồng bộ workspace hiện có để các phiên cũ tiếp tục hoạt động.
- Bổ sung **chế độ tích hợp nhiều nhánh**, dùng mô hình dữ liệu và vòng đời riêng.
- Không sửa điều kiện “cùng base” rồi cho tất cả nhánh ghi vào một bảng file chung.
- Ưu tiên kiểm tra Java/Maven và OpenAPI có giới hạn rõ ràng trước khi mở rộng sang nhiều ngôn ngữ.
- Không tự merge vào main, push GitHub hoặc thay đổi nhánh đang checkout trong thư mục người dùng.

## 2. Vì sao đây là thay đổi kiến trúc

Đã đối chiếu báo cáo với source hiện tại, đặc biệt GitRepositoryInspector, GitInspection, PeerRuntime và docs/architecture.md.

| Thành phần hiện tại | Hành vi đã có | Nâng cấp cần thiết |
|---|---|---|
| GitRepositoryInspector / GitInspection | Tìm Git root, đọc HEAD commit, trạng thái sạch và merge/rebase | Thêm nhánh symbolic, upstream, trạng thái index/worktree, workspace identity |
| PeerRuntime khi tạo/tham gia phiên | Dùng một base commit cố định; kiểm tra baseline và scope | Phiên tích hợp cho phép mỗi nguồn có HEAD riêng |
| Git guard khi runtime chạy | HEAD, nhánh hoặc index đổi có thể làm phiên pause | Theo dõi thay đổi thành thế hệ nguồn mới trong chế độ tích hợp |
| CoordinatorStore | Một chuỗi revision được chấp nhận cho mỗi đường dẫn | Thêm registry nguồn nhánh và checkpoint; không dùng chung file head cho nhiều nhánh |
| Conflict Center | Conflict khi đồng bộ file, merge text ba chiều | Bổ sung conflict của repository và lịch sử một lượt tích hợp |
| ArtifactTransferService / BootstrapService | Bundle tại frozen base và artifact phục vụ onboarding | Thêm bundle/checkpoint theo từng nguồn, phiên bản và quyền tải |
| LAN discovery / lời mời | Tìm head và tự thiết lập endpoint | Tái sử dụng; thêm capability và mode của phiên |
| JavaFX | Chọn thư mục/GitHub, mở phiên, lời mời, Review/Apply | Thêm nhánh hoạt động, tích hợp, kết quả build/API và phạm vi kiểm tra |

Nếu bốn nhánh đều sửa UserService.java, bốn phiên bản đó đều có thể là dữ liệu hợp lệ trên các nhánh khác nhau. Cơ chế “một head cho mỗi file” sẽ đánh đồng khác biệt giữa các nhánh với xung đột đồng bộ.

Vì vậy, mô hình mới phải phân biệt:

- **Source workspace:** thư mục thật của một thành viên.
- **Branch source:** nhánh/commit đang được công bố từ workspace đó.
- **Checkpoint:** một phiên bản nội dung đã đóng băng.
- **Integration run:** một lần tích hợp một tập checkpoint.
- **Integration result:** kết quả merge và các phép kiểm tra của lượt đó.

“Head peer” là máy điều phối phiên. “Git HEAD” là con trỏ Git trong một repository. UI cần dùng từ “Máy điều phối” và “Commit hiện tại” để tránh nhầm hai khái niệm.

## 3. Chọn thư mục hiện có và tự nhận diện Git

### 3.1. Luồng tạo phiên

Màn hình chính chỉ cần:

- **Thư mục đang code:** nút “Chọn thư mục”.
- **Repository GitHub:** trường URL.
- **Tên phiên:** mặc định lấy từ tên repository.
- **Mở phiên cộng tác:** hành động chính.

Sau khi chọn thư mục, hiển thị một thẻ tự nhận diện:

~~~text
Repository: team/user-management
Thư mục: D:/Projects/UserManagement
Nhánh hiện tại: feature/auth
Commit: a12bc34
Theo dõi: origin/feature/auth
Thay đổi đã lưu: 5 file sửa, 1 file mới
Chế độ: Tích hợp các nhánh
~~~

Nhánh được đọc từ Git trong thư mục, không suy ra từ URL GitHub. URL dùng để xác định dự án và đối chiếu remote; nó không cho biết người dùng đang checkout nhánh nào.

Bản nâng cấp có thể lấy chế độ tích hợp làm mặc định cho phiên mới. Chế độ “Đồng bộ workspace” hiện tại nằm trong phần tùy chọn và giữ nguyên hành vi tương thích.

### 3.2. Dữ liệu phải đọc

| Dữ liệu | Mục đích |
|---|---|
| Repository root, git directory, common directory nếu có | Xác định đúng repository và hỗ trợ trường hợp .git là file |
| Symbolic HEAD / full ref | Nhận diện nhánh đang checkout |
| Commit object ID và object format | Xác định chính xác phiên bản; không coi tên nhánh là phiên bản |
| Upstream, remote URL | Hiển thị nhánh theo dõi và đối chiếu GitHub |
| Staged / unstaged / untracked / deleted | Thể hiện trạng thái thật và tạo bản code đã lưu |
| Unmerged index, merge/rebase/cherry-pick đang diễn ra | Tránh lấy một trạng thái Git chưa hoàn chỉnh |
| Workspace ID, source generation | Phân biệt nhiều checkout và các lần đổi nhánh |

Dùng nhánh local hiện tại làm nguồn. Không tự đổi sang upstream và không tự fetch/pull chỉ để “đồng bộ” nhánh với GitHub.

### 3.3. Các trường hợp đặc biệt

| Trạng thái | Xử lý đề xuất |
|---|---|
| Người dùng chọn một thư mục con | Tìm Git root, hiển thị root thực tế và dùng root làm phạm vi phân tích |
| Không có repository Git | Báo “Thư mục chưa phải dự án Git”; không tự init repository |
| Repository chưa có commit | Báo chưa có phiên bản Git để tích hợp; không tự tạo commit trong source |
| Detached HEAD | Hiển thị commit và nhãn “Không checkout nhánh”; không đặt tên nhánh giả |
| Merge/rebase hoặc unmerged index | Giữ nguồn ở trạng thái chờ; tiếp tục hiển thị phiên bản hợp lệ gần nhất |
| Thư mục dirty nhưng Git ở trạng thái bình thường | Cho tham gia chế độ tích hợp; tạo checkpoint từ các file đã lưu |
| URL khác origin hiện có | Hiển thị không khớp dự án, không tự sửa remote |
| Không có origin | Ghi nhận URL do người dùng cung cấp; xác minh quan hệ lịch sử khi trao đổi commit |
| Không có Internet | Tích hợp qua LAN từ object đã có; ghi rõ xác minh GitHub trực tuyến chưa thực hiện |
| Linked worktree | Nhận diện riêng workspace; support phải qua kiểm chứng adapter trước khi công bố |
| Submodule, sparse checkout, LFS chưa materialize | Giữ ngoài phạm vi đầu tiên; báo chưa hỗ trợ, không giả định đã lấy đủ code |

Nếu một thư mục đã có code, ứng dụng không chạy quy trình bootstrap vào thư mục đó. Quy trình “tải dự án vào thư mục trống” hiện có vẫn là lựa chọn riêng cho người chưa có repository.

## 4. Thế nào là “nhánh đang hoạt động”?

**Nhánh hoạt động là nguồn được một peer đang tham gia phiên công bố từ workspace đang checkout.** Nó không phải mọi nhánh local hoặc mọi nhánh trên GitHub.

Khóa nhận diện nguồn nên là:

~~~text
sessionId + peerIdentity + workspaceId + sourceGeneration
~~~

Tên nhánh là thuộc tính hiển thị. Những trường hợp cần xử lý:

- Hai người cùng ở feature/auth nhưng có commit hoặc draft khác nhau: hai nguồn khác nhau.
- Hai người có cùng commit và cùng nội dung draft: có thể khử trùng lặp nội dung, vẫn giữ cả hai người công bố.
- Một người mở hai worktree: hai workspace, không gộp theo tên máy.
- Người dùng switch branch: đóng thế hệ nguồn cũ, đăng ký thế hệ mới.
- Rename branch nhưng nội dung không đổi: cập nhật nhãn và provenance; không nhất thiết chạy lại build.
- Commit, amend hoặc rebase: tạo checkpoint mới; không sửa nội dung checkpoint đã công bố.

Trạng thái nguồn:

| Trạng thái | Ý nghĩa |
|---|---|
| ACTIVE | Peer đang kết nối và có checkpoint hợp lệ |
| CAPTURING | Đang chụp thay đổi mới |
| WAITING_GIT | Git đang ở thao tác chưa hoàn tất |
| STALE | Peer còn được nhận diện nhưng phiên bản không còn mới hoặc chưa chuyển đủ artifact |
| OFFLINE | Không còn kết nối |
| UNSUPPORTED | Không thể phân tích đầy đủ với profile hiện tại |

Tái sử dụng heartbeat/presence của phiên; TTL discovery chỉ dùng tìm endpoint, không làm bằng chứng rằng một nhánh có checkpoint hợp lệ.

Mặc định lượt mới dùng những nguồn ACTIVE đã chọn. Nguồn offline không tự được đưa vào lượt mới; UI có tùy chọn “Dùng checkpoint cuối” với thời gian cụ thể. Nguồn đã nằm trong một lượt đóng băng vẫn được giữ trong lịch sử của lượt đó dù peer rời mạng.

## 5. Lấy cả code đã lưu nhưng chưa commit

### 5.1. Tại sao chỉ lấy branch tip chưa đủ?

Nếu An đã sửa hàm nhưng chưa commit, branch tip của An vẫn là phiên bản cũ. Chỉ merge các branch tip sẽ bỏ qua vấn đề mà người dùng muốn phát hiện trong lúc code.

Do đó mỗi nguồn có hai lớp:

1. **Committed tip:** commit thật tại Git HEAD.
2. **Saved draft:** thay đổi trên đĩa so với committed tip, trong phạm vi chia sẻ được hỗ trợ.

Bản đầu của pipeline có thể kiểm chứng với commit-only trước. Tuy nhiên bản nâng cấp hoàn chỉnh phải hỗ trợ saved draft để đáp ứng tình huống đang phát triển tính năng.

### 5.2. Checkpoint tổng hợp

Ứng dụng tạo một repository/cache riêng, nhập object Git cần thiết, rồi tạo một **commit tổng hợp nội bộ**:

~~~text
Parent: HEAD thật của thành viên
Tree: tree của HEAD + các thay đổi đã lưu được phép chia sẻ
Metadata: tác giả nguồn, workspace, generation, manifest
~~~

Commit này chỉ tồn tại trong vùng ứng dụng và artifact trao đổi. Nó không tạo commit, stage, reset hoặc stash trong repository người dùng.

Quy ước:

- Với file đã lưu khác index, dùng nội dung đang nằm trên đĩa.
- Phân biệt staged/unstaged để hiển thị; không thay đổi index.
- File mới được đưa vào khi nằm trong scope và không thuộc nhóm loại trừ.
- Xóa file được biểu diễn trong tree tổng hợp.
- File chưa Save trong IDE chưa tồn tại trong bản chụp; UI phải nói rõ “Code đã lưu”.
- File ngoài scope nhưng có thay đổi có thể ảnh hưởng build: báo thiếu phạm vi; không kết luận đã tích hợp toàn bộ workspace.
- Toàn bộ committed tree cần cho build vẫn được lấy từ Git; ignore của draft không có nghĩa Git history bị lọc.

Giữ cả SHA-256 của manifest/raw bytes và object ID của Git tree/commit. Chúng có vai trò khác nhau, không thay thế lẫn nhau.

### 5.3. Tính ổn định khi chụp

Quy trình capture đề xuất:

1. Đọc HEAD, symbolic ref, index fingerprint và source generation.
2. Đợi khoảng yên ngắn từ watcher, chụp các file liên quan.
3. Kiểm tra hash và trạng thái file; đọc lại HEAD/index/generation.
4. Nếu đổi nhánh, đổi index hoặc file tiếp tục đổi trong khi chụp, bỏ bản chưa công bố và thử lại có giới hạn.
5. Chỉ công bố checkpoint sau khi artifact và manifest đã hoàn chỉnh.

Đây là bản chụp các file đã lưu với kiểm tra ổn định, không phải giao dịch nguyên tử giữa tất cả file của một IDE. Một lần refactor đang lưu nhiều file có thể tạo trạng thái trung gian; vì thế cần debounce và hiển thị thời điểm capture.

Thuộc tính Git, CRLF/LF, encoding và file mode phải được xử lý nhất quán giữa capture và materialization. Chỉ công bố hỗ trợ profile Git thông thường sau khi test; custom clean filters hoặc LFS không được tự coi tương đương. Không chuyển đổi raw bytes tùy tiện để làm mất dấu vết phiên bản thật.

## 6. Kiến trúc Hybrid P2P mới

~~~mermaid
flowchart LR
  A["Peer A: nhánh auth"] -->|Metadata + checkpoint qua LAN| H
  B["Peer B: nhánh UI"] -->|Metadata + checkpoint qua LAN| H
  C["Peer C: nhánh API"] -->|Metadata + checkpoint qua LAN| H
  D["Peer D: nhánh tests"] -->|Metadata + checkpoint qua LAN| H
  H["Head peer: registry + scheduler"] --> I["Repository tích hợp riêng"]
  I --> M["Merge / build / kiểm tra API"]
  M --> R["Báo cáo gắn với run và checkpoint"]
  R --> A
  R --> B
  R --> C
  R --> D
~~~

Vai trò head peer:

- Điều phối membership, danh sách nguồn và các lượt phân tích.
- Đóng băng tập checkpoint, xác định mốc tích hợp và thứ tự merge.
- Tải artifact trên data plane rồi chạy pipeline ở khu vực riêng.
- Công bố báo cáo và phiên bản tích hợp xem trước.

Vai trò peer thường:

- Đọc Git và theo dõi workspace của mình.
- Tạo/công bố checkpoint.
- Phục vụ artifact trực tiếp qua LAN cho thành viên được phép.
- Nhận kết quả, xem conflict và sửa code bằng IDE bình thường.

Control plane tiếp tục chỉ mang metadata. Head nhận code **với vai trò peer phân tích qua artifact/data plane**, không nhét bundle vào control RPC. Việc một peer có vai trò điều phối/tích hợp vẫn phù hợp mô hình Hybrid P2P.

Không cần GitHub làm server trung gian cho mỗi lần Save. GitHub giúp xác định dự án và là remote lịch sử tùy cách nhóm sử dụng; trao đổi chưa push vẫn chạy qua LAN.

Khi head tắt, draft và checkpoint local vẫn được giữ. Không chạy lượt tích hợp mới đến khi head quay lại. Leader election không cần đưa vào đợt nâng cấp này.

## 7. Repository tích hợp và bảo toàn workspace

### 7.1. Chọn repository riêng

Khuyến nghị dùng cache/repository riêng, ví dụ:

~~~text
%LOCALAPPDATA%/PeerCode/integration/<repository-id>/
  source-cache/
  runs/<run-id>/repository/
  runs/<run-id>/logs/
  runs/<run-id>/report/
~~~

Tên thư mục do ứng dụng sinh từ ID hợp lệ, không ghép trực tiếp tên branch hoặc tên peer thành đường dẫn.

Không đặt thư mục build thử bên trong project đang được watcher theo dõi. Không dùng object store hoặc index của source như vùng ghi cho pipeline.

Git hỗ trợ nhiều worktree; tuy nhiên linked worktree vẫn chia sẻ nhiều dữ liệu với repository gốc, trong khi HEAD/index có phần riêng. Vì yêu cầu giữ nguyên source, đề xuất dùng private clone/cache trước; nếu tối ưu bằng linked worktree thì tạo nó bên trong repository riêng của ứng dụng. [Tài liệu Git worktree](https://git-scm.com/docs/git-worktree).

### 7.2. Những thao tác chỉ diễn ra trong vùng tích hợp

- Import bundle/object.
- Checkout target và các tree thử nghiệm.
- Tạo commit tổng hợp, merge commit và nhánh xem trước.
- Chạy build/test, tạo file sinh ra từ build.
- Giữ conflict index/worktree để giải quyết trong màn hình tích hợp.
- Thu dọn những run do ứng dụng quản lý.

Workspace của thành viên chỉ được đọc để nhận diện và capture. Không tự checkout nhánh tích hợp vào source, không tự chạy pull/reset/stash/commit trong source.

Không áp dụng incoming file của chế độ đồng bộ cũ lên các workspace khác nhánh. Một workspace chỉ chạy một mode có quyền xử lý source tại một thời điểm trong bản đầu.

### 7.3. JGit và Git native

Source hiện dùng JGit, nhưng adapter merge text từng file không phải engine merge cả repository.

Cần thêm RepositoryMergeEngine với interface độc lập:

- Bản đầu ưu tiên JGit để giữ tính đóng gói.
- Kiểm chứng ancestry, rename, delete/modify, file/directory conflict và merge nhiều base trên đúng phiên bản JGit đang dùng.
- Case chưa xử lý đúng phải trả UNSUPPORTED, không chọn một base tùy ý.
- Nếu cần tính năng của Git native, bổ sung adapter có kiểm tra phiên bản và khả năng; không giả định máy người dùng đã cài Git CLI.

Git native có git merge-tree dùng để tính kết quả merge mà không sửa working tree/index, hữu ích cho preflight. Đây là lựa chọn adapter cần thử nghiệm; không phải tính năng đã có trong PeerCode. [Tài liệu git merge-tree](https://git-scm.com/docs/git-merge-tree).

## 8. Quy trình tích hợp bốn nhánh

### 8.1. Chọn mốc tích hợp

“Mốc tích hợp” là commit bắt đầu của run, khác với merge base do engine tính cho từng bước.

Thứ tự chọn tự động đề xuất:

1. Target ref đã được cấu hình cho phiên, nếu còn hợp lệ.
2. Default branch đọc được từ metadata Git local, chẳng hạn origin/HEAD; giải resolve đến commit thực tế.
3. Nếu chưa biết default branch, dùng tổ tiên chung hợp lệ của tập committed tip được chọn, ghi rõ đây là mốc suy ra.
4. Nếu không có đủ lịch sử hoặc có tình huống nhiều mốc chưa được adapter hỗ trợ, báo chưa xác định được mốc; không ép ghép lịch sử không liên quan.

Không mặc định tên main hoặc master. Khi offline, default branch lấy từ cache được ghi rõ là dữ liệu local. Không âm thầm fetch vào repository người dùng để cập nhật mốc.

Lượt phân tích lưu targetCommit cụ thể; thay đổi ref sau đó không làm đổi đầu vào của lượt đang chạy. Nếu mốc tự suy ra thay đổi theo tập nguồn, run mới ghi nhận thay đổi đó.

Git có thể có nhiều merge base; phép tìm base cho nhiều commit cũng cần đúng ngữ nghĩa. Vì vậy không lấy tùy tiện kết quả đầu tiên từ một lệnh merge-base nhiều đối số. [Tài liệu Git merge-base](https://git-scm.com/docs/git-merge-base).

### 8.2. Đóng băng đầu vào

Một IntegrationRunManifest chứa:

- Session/repository identity, run ID, generation.
- Target commit và cách chọn target.
- Danh sách peer/workspace, nhánh hiển thị, real HEAD, effective checkpoint commit.
- Hash manifest, scope và các phần chưa bao phủ.
- Thời điểm checkpoint của từng nguồn.
- Thứ tự merge, engine/version, cấu hình phân tích và phiên bản công cụ.

Các checkpoint không cần được tạo đúng cùng một giây. UI phải hiển thị từng thời điểm; “bốn nguồn mới nhất đã xác nhận” không đồng nghĩa “ảnh chụp đồng thời cả LAN”.

Trong khi run chạy, Save hoặc commit mới chỉ tạo đầu vào cho run sau. Run hiện tại có thể hoàn thành nhưng được gắn nhãn “Đã có thay đổi mới”.

### 8.3. Hai lớp kiểm tra merge

**Lớp A — preflight từng cặp:** với bốn nguồn có sáu cặp. Phân tích độc lập giúp tìm các cặp có nguy cơ, kể cả khi lượt tích hợp chung dừng sớm. Chi phí tăng theo N × (N − 1) / 2; bản đầu nên giới hạn số nguồn và hàng đợi.

**Lớp B — tích hợp toàn bộ:** bắt đầu từ target commit, lần lượt merge checkpoint theo thứ tự cố định đã lưu trong manifest.

Ví dụ:

~~~text
target → merge auth → merge user-ui → merge user-api → merge tests
~~~

Thứ tự không dựa vào thời điểm packet đến. Có thể dùng thứ tự nguồn ổn định hoặc thứ tự người dùng đã lưu trong cấu hình phiên. Hai run có cùng đầu vào và engine/cấu hình phải cho cùng kết quả tree và báo cáo; commit ID còn phụ thuộc metadata commit, nên cache nội dung phải dùng khóa đầu vào phù hợp.

Không triển khai mặc định bằng một lệnh merge cả bốn nhánh cùng lúc. Chiến lược octopus của Git từ chối các merge phức tạp cần giải quyết thủ công; nó không đáp ứng đầy đủ màn hình conflict mong muốn. [Tài liệu Git merge — octopus](https://git-scm.com/docs/git-merge).

### 8.4. Khi gặp conflict

Giả sử merge auth và user-ui xong, nhưng user-api conflict:

- Lưu checkpoint đầu vào và hai bước đã ghép.
- Giữ commit cuối sạch cùng conflict state trong repository riêng.
- Hiển thị nguồn gây conflict, các file và base/ours/theirs tương ứng.
- Đánh dấu tests là “Chưa được tích hợp trong lượt chung”.
- Tiếp tục cung cấp kết quả preflight từng cặp nếu có.
- Chưa chạy build toàn bộ trên một tree có conflict chưa xử lý.

**Lúc này chưa tồn tại một commit hợp lệ chứa đầy đủ code của cả bốn nhánh.** Có một nhánh đang trỏ tới phần đã ghép và một trạng thái merge chưa hoàn tất. UI không được gọi đó là “Đã merge tất cả”.

Sáu cặp merge sạch cũng không chứng minh tổ hợp bốn nhánh sẽ build hoặc chạy đúng.

### 8.5. Giải quyết và xuất kết quả

Cho phép chỉnh kết quả trong vùng tích hợp hoặc sửa trực tiếp nhánh nguồn bằng IDE rồi công bố checkpoint mới.

Nếu giải quyết tại vùng tích hợp:

1. Ghi resolution gắn với exact parent/checkpoint và file version.
2. Tạo resolution commit nội bộ.
3. Tiếp tục các bước merge còn thiếu.
4. Chạy lại build/API trên tree hoàn chỉnh.
5. Không áp dụng resolution cũ lên đầu vào mới nếu chưa xác minh preimage.

Nhánh xem trước có tên dạng peercode/integration/<session-short>/<run-id>. Có thể xuất bundle/report để xem tiếp. Chỉ cập nhật nhãn “Lượt được xác nhận gần nhất” khi các phép kiểm tra bắt buộc hoàn thành và đạt.

Push lên GitHub hoặc đưa thay đổi vào main là thao tác riêng của người dùng, không thuộc tự động phân tích.

## 9. Phát hiện “vi phạm tham số API” đến mức nào?

### 9.1. Tách bốn loại vấn đề

| Loại | Ví dụ | Bằng chứng phù hợp |
|---|---|---|
| Git conflict | Hai nhánh sửa cùng đoạn; delete/modify | Repository merge engine |
| Lỗi chữ ký hàm / kiểu dữ liệu | Gọi thiếu argument, sai kiểu, method bị xóa | Compiler/type checker |
| Không tương thích hợp đồng HTTP | Thêm trường request bắt buộc; đổi vị trí query sang body | OpenAPI diff, consumer contract, contract test |
| Sai hành vi nghiệp vụ | Hai tham số cùng kiểu bị đảo nghĩa; giá sai đơn vị | Test, assertion nghiệp vụ, kiểm chứng khi chạy |

Không thể phát hiện đầy đủ mọi vi phạm API của một dự án bất kỳ chỉ bằng Git hoặc regex. Cần dữ liệu hợp đồng và công cụ phù hợp với ngôn ngữ/framework.

PeerCode nên hiển thị riêng:

~~~text
Merge: Sạch
Build Java: Lỗi
HTTP contract: Chưa được cấu hình
Test hành vi: Chưa chạy
~~~

Không gom thành một đèn xanh “Không có conflict/API lỗi” khi mới kiểm tra merge.

### 9.2. API ở cấp mã nguồn Java

Ví dụ An đổi UserService:

~~~java
User createUser(String email, String role)
~~~

Bình thêm một caller ở file khác:

~~~java
userService.createUser(email);
~~~

Hai file có thể merge sạch nhưng compile bản tích hợp sẽ lỗi vì caller không khớp chữ ký. Compiler có thể cung cấp file, dòng và thông báo để tạo finding.

Nếu hai tham số đều String và bị đảo ý nghĩa, compiler có thể vẫn chấp nhận. PeerCode chỉ xác nhận lỗi khi test hoặc quy tắc hợp đồng thực sự chứng minh được; không kết luận từ tên biến.

Đề xuất dùng compiler/build tool thật của project trước khi tự viết hệ thống phân tích AST đa ngôn ngữ. javac là công cụ biên dịch Java, còn Maven cung cấp các pha compile, test và verify để tổ chức các phép kiểm tra. [Tài liệu javac Java 21](https://docs.oracle.com/en/java/javase/21/docs/specs/man/javac.html), [Maven build lifecycle](https://maven.apache.org/guides/introduction/introduction-to-the-lifecycle.html).

### 9.3. API HTTP và OpenAPI

Ví dụ:

- Nhánh user-api sửa POST /users, yêu cầu thêm email trong JSON body.
- Nhánh user-ui vẫn gửi fullname và không có email.
- Git không có conflict; build frontend có thể vẫn đạt.
- OpenAPI diff có thể phát hiện hợp đồng request đã trở nên chặt hơn.
- Để kết luận caller cụ thể gửi sai, cần consumer contract, payload mẫu có kiểm chứng, typed client phù hợp hoặc contract test.

OpenAPI mô tả parameter, request body, response và schema. Đây là nguồn dữ liệu thích hợp cho engine kiểm tra hợp đồng; riêng tài liệu OpenAPI không chứng minh code thực thi hay mọi caller tuân theo nó. [OpenAPI Specification 3.1.1](https://spec.openapis.org/oas/v3.1.1.html).

Các quy tắc dưới đây là **thiết kế kiểm tra được đề xuất**, cần kiểm chứng bằng fixture. Không dùng so sánh JSON/YAML thuần túy để suy ra tương thích.

| Thay đổi | Kết quả đề xuất | Điều kiện/giới hạn |
|---|---|---|
| Xóa endpoint hoặc method đang được dùng | Breaking contract | Phải ánh xạ đúng method + path |
| Thêm request field/parameter bắt buộc | Nguy cơ làm caller cũ không hợp lệ | Xét schema và dữ liệu caller |
| Đổi query parameter thành body/header | Nguy cơ phá caller | Xét location, serialization, content type |
| Thu hẹp kiểu/range/enum của request | Có thể từ chối input trước đây hợp lệ | Chỉ kết luận với ràng buộc engine hiểu |
| Mở rộng enum của request | Thường không phá input cũ | Không tự áp quy tắc này cho response |
| Xóa/đổi tên response field caller cần | Có thể phá consumer | Cần mô tả yêu cầu/typed model của consumer |
| Mở rộng enum hoặc đổi kiểu response | Có thể phá consumer cũ | Kiểm tra tập giá trị consumer chấp nhận |
| Thay đổi auth, trạng thái lỗi, semantics | Cần kiểm tra thêm | Không coi schema body là đủ |

Nguyên tắc kiểm tra hướng dữ liệu:

- Với **request**, input mà consumer tạo phải thuộc tập input provider chấp nhận.
- Với **response**, output provider có thể tạo phải thuộc tập output consumer chấp nhận.
- Đánh giá thay đổi backward compatibility so với hợp đồng cũ là một phép kiểm tra.
- Chứng minh một consumer trong nhánh đang tham gia bị ảnh hưởng là một phép kiểm tra khác.

Phạm vi engine đầu tiên nên được giới hạn:

- OpenAPI 3.1 với schema/keyword đã có fixture kiểm chứng; công bố rõ phiên bản và phần hỗ trợ.
- Parameter, request body, response, required, type, enum và các ràng buộc đơn giản.
- Resolve local reference trong tree phân tích, có cơ chế visited để không lặp vô hạn.
- allOf/oneOf/anyOf, recursive schema, dialect lạ hoặc external reference không xử lý đầy đủ trả PARTIAL/UNKNOWN.
- Không tự tải reference từ Internet trong một run mà không đóng băng nội dung và digest.
- Không tuyên bố đã hỗ trợ toàn bộ JSON Schema hoặc mọi framework REST.

Tài liệu API có thể lỗi thời so với implementation. Kết quả diff phải ghi nguồn bằng chứng là “hợp đồng”, còn kiểm tra provider thực thi hợp đồng cần test riêng.

### 9.4. Baseline, từng nguồn và bản tích hợp

Để tránh gán mọi lỗi cho việc ghép nhánh, cần phân biệt:

1. Target baseline đã lỗi từ trước.
2. Một checkpoint riêng đã lỗi.
3. Các checkpoint riêng đạt nhưng bản tích hợp lỗi.
4. Môi trường phân tích thiếu công cụ/dependency nên chưa kiểm tra được.

Kiểm tra target và từng checkpoint nên cache theo tree/config/toolchain. Đối với bốn nguồn, không cần chạy lại năm build nền ở mọi lần Save nếu nội dung tương ứng không đổi.

Lỗi của một checkpoint vẫn hiển thị cho người công bố. Nếu baseline chưa đạt, không khẳng định lỗi mới của bản tích hợp chỉ bằng exit code; so sánh findings hoặc đánh dấu cần phân tích thêm.

Trong dự án nhiều module/ngôn ngữ, “Java compile đạt” chỉ xác nhận phần Java đã kiểm tra. UI phải liệt kê module chưa được kiểm tra, kể cả nếu Git đã ghép toàn bộ tree.

### 9.5. Trạng thái kết quả

| Trạng thái | Ý nghĩa |
|---|---|
| PASS | Phép kiểm tra đã chạy thành công trong phạm vi đã công bố |
| FAIL | Có bằng chứng lỗi của phép kiểm tra |
| BLOCKED | Bước trước không hoàn tất, ví dụ merge conflict |
| NOT_CONFIGURED | Chưa có contract/profile cho phép kiểm tra |
| UNSUPPORTED | Format hoặc tính năng vượt phạm vi adapter |
| ENVIRONMENT_ERROR | Thiếu công cụ, dependency, cấu hình chạy hoặc timeout tài nguyên |
| PARTIAL / UNKNOWN | Chỉ kiểm tra được một phần hoặc chưa đủ bằng chứng |
| STALE | Có input mới hơn; kết quả vẫn đúng với run cũ |

STALE là thuộc tính độ mới bên cạnh kết quả phép kiểm tra, không phải thay thế PASS/FAIL. Merge sạch nhưng API NOT_CONFIGURED có thể mang trạng thái tổng “Tích hợp được, chưa xác nhận API”.

Một run chỉ mang nhãn “Đạt bộ kiểm tra đã cấu hình” khi các check bắt buộc PASS, phạm vi đủ và input chưa cũ. Nhãn này không có nghĩa phần mềm không còn mọi lỗi nghiệp vụ.

## 10. Finding, conflict và quy trách nhiệm

Một finding cần chứa:

- run ID, target/checkpoint ID và source generation.
- Category: GIT_CONFLICT, BUILD_SIGNATURE, HTTP_CONTRACT, TEST_FAILURE hoặc POLICY.
- Severity, mức chắc chắn và loại bằng chứng.
- File/dòng nếu công cụ cung cấp, symbol hoặc method + endpoint.
- Giá trị mong đợi/thực tế, hoặc hợp đồng cũ/mới.
- Các nguồn liên quan và phạm vi chưa được kiểm tra.
- Công cụ/version, exit status, log có giới hạn.
- Hướng xử lý được giải thích bằng ngôn ngữ dễ hiểu.

Ví dụ:

~~~text
POST /users: thiếu trường email bắt buộc
Provider: Chiến / feature/user-api / checkpoint C-18
Consumer: Bình / feature/user-ui / checkpoint B-09
Bằng chứng: consumer contract test thất bại
File contract: contracts/user-ui/create-user.json
Gợi ý: cập nhật payload ở caller hoặc giữ tương thích phía provider
~~~

Nếu mới có diff OpenAPI:

~~~text
POST /users: hợp đồng mới yêu cầu email
Bằng chứng: thay đổi schema request so với target
Ảnh hưởng tới consumer cụ thể: chưa xác minh
~~~

Không tự quy lỗi cho “người sửa cuối”. Một lỗi thường do sự kết hợp của hai hoặc nhiều nhánh. Chỉ gắn nguồn theo provenance thực tế. Có thể bổ sung chạy subset để khoanh vùng ở giai đoạn sau, nhưng không chạy mọi tổ hợp build mặc định vì chi phí tăng nhanh.

Conflict mới dùng loại record riêng. Không biến conflict Git repository thành revision CAS của đồng bộ file và không lẫn resolution của hai mode.

## 11. Quyền, ownership và phạm vi chia sẻ

Mô hình đề xuất:

| Vai trò | Quyền trong chế độ tích hợp |
|---|---|
| Head / ADMIN | Quản lý phiên, nguồn được chọn, cấu hình và chạy tích hợp; vẫn có nguồn code riêng |
| DEVELOPER | Công bố checkpoint của workspace mình, xem kết quả, sửa nhánh nguồn |
| OBSERVER | Xem danh sách nguồn, báo cáo và artifact được phép; không công bố thay developer |

Ownership module được tái sử dụng như thông tin trách nhiệm:

- Có thể đặt auth/ thuộc An, ui/ thuộc Bình, api/ thuộc Chiến.
- Sửa ngoài module phụ trách tạo cảnh báo POLICY riêng.
- Mặc định chế độ tích hợp dùng ownership để thông báo và giải thích phạm vi, cho phép các nhánh thử thay đổi cùng file.
- Nếu phiên chọn chính sách chặn publish ngoài scope, áp dụng rõ trong mode này.
- Chính sách của phiên đồng bộ cũ vẫn giữ nguyên; không tự chuyển từ deny sang advisory.

Quyền công bố checkpoint không đồng nghĩa được đổi membership, cấu hình build của phiên hoặc giả danh nguồn khác.

Bundle Git có thể chứa lịch sử committed ngoài phạm vi draft ignore. Đây là đặc điểm của artifact lịch sử và cần ghi rõ trong thông tin phiên; không hứa bộ lọc file draft cũng lọc lịch sử Git.

## 12. Protocol và mô hình dữ liệu bổ sung

### 12.1. Capability và tương thích

Phiên mới công bố:

~~~text
mode = BRANCH_INTEGRATION
capabilities = branch-checkpoint-v1, integration-report-v1
~~~

Mode cũ giữ WORKSPACE_SYNC. Phiên lưu mode bền vững và không đổi mode chỉ vì một peer cập nhật ứng dụng.

Peer không hỗ trợ capability sẽ được báo “Phiên dùng tích hợp nhánh; cần phiên bản phù hợp”, không bị cho tham gia với điều kiện cùng base đã bỏ qua.

### 12.2. Nhóm thông điệp đề xuất

Tên dưới đây là contract thiết kế, chưa phải API đã có:

| Thông điệp | Mục đích |
|---|---|
| BRANCH_REGISTER / BRANCH_UPDATE | Đăng ký workspace, nhánh, real HEAD và thế hệ nguồn |
| CHECKPOINT_ADVERTISE | Công bố metadata checkpoint hoàn chỉnh |
| CHECKPOINT_ACK | Head xác nhận tiếp nhận metadata và trạng thái artifact |
| CHECKPOINT_ARTIFACT_REQUEST | Yêu cầu bundle/blob cần thiết qua artifact plane |
| BRANCH_LIST / BRANCH_EVENT | Snapshot và cập nhật registry |
| INTEGRATION_REQUEST | Yêu cầu phân tích ngay hoặc thay đổi tập nguồn |
| INTEGRATION_EVENT | Tiến độ và trạng thái của run |
| INTEGRATION_REPORT_REQUEST | Tải báo cáo/finding theo run |
| SOURCE_SUSPEND / SOURCE_CLOSE | Chuyển nhánh, thao tác Git chưa xong hoặc rời phiên |

Metadata luôn gắn session, repository identity, peer/workspace và generation. Event cập nhật cũ không được làm lùi nguồn mới.

Quy tắc idempotency:

- Cùng checkpoint ID và cùng payload: ACK/retry được.
- Cùng ID nhưng payload khác: từ chối.
- Import đủ artifact/hash trước khi đánh dấu nguồn sẵn sàng cho merge.
- Checkpoint mới không xóa checkpoint đang được run sử dụng.
- Không so độ mới bằng thứ tự từ điển của commit SHA.

### 12.3. Artifact Git

Bundle cần mang object graph đủ để đọc checkpoint và tính merge base. Có thể dùng incremental bundle khi bên nhận xác nhận đã có prerequisite; nếu thiếu thì lấy graph bổ sung hoặc bundle đầy đủ.

Không thay việc truyền lịch sử bằng zip file của branch tip rồi giả vờ còn ancestry.

Data authorization hiện dựa vào revision được chấp nhận/frozen base. Cần mở rộng có chủ đích cho checkpoint:

- Grant gắn peer identity, session, repository và artifact/checkpoint.
- Chỉ artifact đã công bố hợp lệ được phục vụ.
- Bundle trên listener artifact, không qua frame metadata.
- Kiểm tra size/digest, ghi vào staging, verify trước import.
- Giới hạn bundle hiện tại 256 MiB là điểm khởi đầu, không tự bỏ giới hạn khi repository lớn.
- Dự án vượt budget phải báo chưa đủ khả năng, không cắt bớt lịch sử rồi báo merge hoàn chỉnh.

Các thay đổi này bổ sung contract của artifact plane; không mở rộng vô điều kiện quyền đọc blob của chế độ đồng bộ cũ.

### 12.4. Schema lưu trữ

Giữ các bảng đồng bộ hiện tại. Bổ sung riêng:

| Bảng/model | Dữ liệu chính |
|---|---|
| branch_sources | peer, workspace, branch label, generation, presence, checkpoint mới nhất |
| checkpoints | real tip, effective tip, tree/manifest hash, coverage, timestamp |
| checkpoint_artifacts | bundle/blob, holders, prerequisite, size, state |
| integration_runs | target, input manifest, order, versions, lifecycle, freshness |
| integration_steps | từng merge step, output commit/tree, conflict state |
| integration_findings | loại lỗi, nguồn liên quan, evidence, file/symbol |
| analysis_results | build/contract/test status và coverage |
| integration_resolutions | resolution và exact input provenance |

Một run đã đóng băng không sửa input manifest. Có thể cập nhật tiến độ hoặc thuộc tính stale nhưng vẫn truy xuất được đầu vào gốc.

Schema có version/migration và recovery journal. Không đổi cấu trúc heads(session, path) thành một bảng nhiều nhánh bằng cách thêm cột tùy tiện rồi giữ nguyên CAS.

## 13. Scheduler, hiệu năng và recovery

Các giá trị sau là **mặc định đề xuất để thử nghiệm**, chưa phải kết quả benchmark:

| Hạng mục | Mặc định khởi đầu |
|---|---|
| Debounce capture sau Save | 2 giây yên; chờ tối đa khoảng 15 giây trước một lần thử capture |
| Merge pipeline | Một run đang chạy trên head; hàng đợi giữ yêu cầu mới nhất |
| Build tự động | Giới hạn khởi động lượt nặng, ví dụ ít nhất 20 giây giữa hai lần; “Phân tích ngay” được ưu tiên |
| Baseline/source check | Cache theo tree + config + toolchain |
| Timeout build | 180 giây, cho điều chỉnh theo project |
| Log một check | Tối đa 10 MiB, có dấu đã cắt bớt |
| Số nguồn | Mục tiêu nghiệm thu 4; cap đầu tiên 8 sau khi đo |
| Lịch sử run | Giữ ít nhất 10 lượt theo budget |
| Cache integration | Budget riêng, khởi điểm 5 GiB; không dùng quota state 1 GiB hiện tại làm tổng budget Git/build |

Cache build và repository lớn cần đo thực tế; budget ứng dụng không phải cam kết quota của hệ điều hành. Dừng nhận run mới khi không đủ chỗ, thu dọn run không được pin và không còn được tham chiếu.

Lập lịch:

1. Capture mới được xác nhận làm phiên bản trước stale.
2. Hàng đợi gộp nhiều Save; không chạy compiler cho từng event watcher.
3. Không liên tục hủy build đang chạy vì Save mới gây starvation.
4. Run kết thúc vẫn có báo cáo của input cũ; scheduler chạy tập mới nhất tiếp theo.
5. Run generation thấp hoàn thành muộn không được thay nhãn kết quả mới nhất.
6. Không retry vô hạn với cùng input và lỗi môi trường không đổi.

Build chạy trong repository của run, với working directory, timeout và môi trường công cụ xác định. Hủy phải xử lý cây process để không để Maven/test còn chạy nền. Build script có thể dùng mạng hoặc service ngoài; nếu dependency, database hay toolchain chưa sẵn sàng thì kết quả là lỗi môi trường/phạm vi, không giả định source sai.

Runtime Java đóng gói với PeerCode không đồng nghĩa có javac hoặc Maven để build dự án người dùng. Head cần toolchain phù hợp với project; không ép mọi project dùng Java 21 chỉ vì PeerCode dùng Java 21. Profile phải nhận diện JDK, Maven/Maven Wrapper và cấu hình project, rồi báo khả năng chạy check trước khi phân tích.

Private repository tách các thao tác Git của PeerCode khỏi source; nó không phải sandbox hệ điều hành cho mọi build script. Phạm vi bảo toàn được kiểm chứng trước hết là thao tác của ứng dụng và các profile/fixture hỗ trợ. Không tuyên bố build plugin bất kỳ đã được cô lập hoàn toàn chỉ vì working directory nằm trong cache.

Recovery:

- Lưu manifest và journal trước các bước import/merge/build.
- Restart kiểm tra artifact đã verify và bước đã hoàn tất.
- Run bị dừng giữa chừng chuyển INTERRUPTED rồi tái tạo từ checkpoint.
- Không phục hồi bằng thao tác trên repository thật của người dùng.
- Head giữ session identity khi restart; peer rediscover endpoint như LAN 1.1.
- Nếu checkpoint holder offline và head chưa nhận đủ object, báo WAITING_ARTIFACT; không dùng một phiên bản khác dưới cùng ID.

## 14. Giao diện được đề xuất

### 14.1. Kết nối

Giữ luồng đơn giản:

~~~text
[Chọn thư mục đang code]
[URL GitHub]
Nhánh tự nhận diện: feature/auth
Trạng thái: 6 thay đổi đã lưu
[Mở phiên cộng tác]
~~~

Peer khác mở ứng dụng thấy cửa sổ lời mời LAN:

~~~text
An đang mở phiên UserManagement
Repository: team/user-management
Chế độ: Tích hợp các nhánh
[Tham gia] → Chọn thư mục Git hiện có
Nhánh tự nhận diện: feature/user-ui
~~~

Không hỏi người tham gia nhập lại IP/port hay đoán nhánh. Guest nhận repository URL/mode từ phiên và ứng dụng đối chiếu thư mục.

### 14.2. Các màn hình chính

| Màn hình | Nội dung |
|---|---|
| Tổng quan | Máy điều phối, repo, nhánh của tôi, trạng thái LAN, phiên bản đang công bố |
| Nhánh hoạt động | Peer, branch, real commit, draft badge, checkpoint time, coverage, chọn đưa vào run |
| Tích hợp | Target, tập input đóng băng, thứ tự và tiến độ merge, prefix đã ghép, phần còn thiếu |
| Conflict | Source contributors, base/ours/theirs, phương án sửa trong vùng tích hợp |
| Build và API | Check status, findings, evidence, module chưa kiểm tra |
| Lịch sử | Run cũ, thay đổi input, stale badge, report/export |

Ví dụ tổng quan kết quả:

~~~text
Lượt #42 — 4 nguồn đã chọn
Merge: Dừng ở bước 3/4
Git conflict: 2 file
Build: Chưa chạy vì chưa có tree tích hợp hoàn chỉnh
API contract: Đã kiểm tra riêng 2 thay đổi, chưa kiểm tra tổ hợp
Độ mới: Bình có checkpoint mới sau khi lượt bắt đầu
~~~

Các thao tác chính: “Phân tích ngay”, “Xem lỗi”, “Mở file nguồn”, “Xem bản tích hợp”, “Xuất báo cáo”.

Nút “Mở file nguồn” dẫn tới file thật để người dùng sửa bằng IDE. Nút “Sửa bản tích hợp” phải ghi rõ đó là vùng thử nghiệm. Không đặt một nút Apply chung dễ khiến người dùng ghi toàn bộ bản tích hợp đè lên nhánh tính năng.

## 15. Cấu trúc source và cấu hình đề xuất

Tên dưới đây là cấu trúc dự kiến, không phải danh sách file đã tồn tại:

~~~text
src/main/java/vn/peercode/
  git/
    GitRepositoryInspector.java          # Mở rộng kết quả inspect
    BranchWorkspaceState.java
    RepositoryIdentityResolver.java
  branch/
    BranchSource.java
    BranchRegistry.java
    BranchTrackingService.java
    BranchCheckpoint.java
    SavedDraftCaptureService.java
    CheckpointGitWriter.java
    CheckpointTransferService.java
  integration/
    IntegrationRunManifest.java
    IntegrationScheduler.java
    PrivateIntegrationRepository.java
    RepositoryMergeEngine.java
    JGitRepositoryMergeEngine.java
    IntegrationPipeline.java
    IntegrationRecoveryService.java
    IntegrationReportExporter.java
  analysis/
    AnalysisProfileDetector.java
    AnalysisResult.java
    AnalysisFinding.java
    BuildRunner.java
    MavenAnalysisAdapter.java
    ContractDescriptorLoader.java
    OpenApiCompatibilityAnalyzer.java
    ConsumerContractValidator.java
  storage/
    BranchCheckpointStore.java
    IntegrationRunStore.java
  runtime/
    BranchIntegrationRuntime.java
    # Giữ runtime của WORKSPACE_SYNC với invariant hiện tại
  ui/
    BranchesView.java
    IntegrationView.java
    AnalysisFindingsView.java
~~~

Không nhất thiết tạo mọi class ngay chặng đầu. Tách những contract cốt lõi trước, bổ sung khi có hành vi cần kiểm chứng; tránh tạo một framework plugin lớn trước khi có pipeline chạy được.

### 15.1. Profile phân tích

Tự nhận diện pom.xml, build.gradle, package.json và file OpenAPI để đề xuất profile. **Nhận diện có file build không đồng nghĩa adapter đã hỗ trợ build đó.** Đợt đầu chỉ chạy những adapter đã kiểm chứng, còn lại liệt kê là chưa hỗ trợ.

Cấu hình project có thể lưu ở .peercode-analysis.yaml tại root để nhóm version hóa nếu muốn. Khi chưa có file, ứng dụng tạo profile tự nhận diện trong app state; không tự ghi thêm file vào source.

Ví dụ thiết kế cấu hình:

~~~yaml
version: 1
mode: branch-integration

git:
  target: auto
  includeSavedDrafts: true
  requireRelatedHistory: true

analysis:
  buildProfile: java-maven
  requiredChecks:
    - merge
    - java-compile
    - openapi-contract
  openapi:
    descriptors:
      - backend/src/main/resources/openapi.yaml
    consumerContracts:
      - contracts/consumers/*.json

scheduler:
  captureQuietMillis: 2000
  heavyRunMinIntervalSeconds: 20
  buildTimeoutSeconds: 180
~~~

Schema cấu hình, tên check và format consumer contract phải được đặc tả trước khi implement. Ví dụ này không phải file cấu hình hợp lệ của ứng dụng hiện tại.

Nếu openapi-contract được yêu cầu nhưng không có descriptor, kết quả là NOT_CONFIGURED/INCOMPLETE. Không tự bỏ check khỏi danh sách bắt buộc rồi đánh dấu đạt.

Mỗi run đóng băng cấu hình thực sự dùng và digest. Điều chỉnh cấu hình trên head áp dụng cho lượt mới, không thay cách giải thích lượt cũ.

### 15.2. Report xuất ra

Markdown report của một run cần có:

- Thời gian, repo, target, run ID và độ mới.
- Bảng bốn nguồn với branch, commit và saved-draft checkpoint.
- Các bước merge, nguồn đã ghép và nguồn chưa ghép.
- Git conflict và các lựa chọn resolution.
- Build/API/test status, coverage và findings.
- Baseline/source failures đã biết.
- Những giới hạn khiến kết quả chưa đầy đủ.
- Công cụ/version, hash input manifest, log/artifact liên quan.

Có thể thêm JSON report dùng cho test/UI, nhưng Markdown là artifact chính cho báo cáo môn học.

## 16. Roadmap nâng cấp: chặng 14–20

Các chặng 1–13 là nền đã thực hiện. Các chặng dưới đây là **đề xuất mới**, mỗi chặng phải có kết quả chạy được và qua test gate trước khi tiếp tục. UI tối thiểu đi cùng từng chặng; chặng 20 hoàn thiện trải nghiệm và đóng gói.

### Chặng 14 — Nhận diện workspace và nhánh

**Mục tiêu:** chọn thư mục đang code và biết trạng thái Git chính xác.

Triển khai:

- Mở rộng Git inspection: branch/ref, commit, upstream, staged/unstaged/untracked.
- Nhận diện Git root, .git dạng file, detached HEAD và unborn branch.
- Đối chiếu URL GitHub với repository; không sửa origin.
- Thẻ trạng thái nhánh và khả năng tham gia.
- Giữ mode đồng bộ hiện có nguyên invariant.

**Test gate:** inspect read-only; fixture sạch/dirty/staged/detached/unborn/merge-in-progress; source HEAD, index và ref không đổi sau inspect. Linked worktree chỉ đánh dấu được hỗ trợ khi fixture tương ứng đạt.

### Chặng 15 — Phiên nhiều nguồn và truyền commit qua P2P

**Mục tiêu:** bốn peer ở bốn commit/nhánh khác nhau tham gia một phiên tích hợp.

Triển khai:

- Mode/capability negotiation.
- Registry nguồn theo peer + workspace + generation.
- BRANCH_REGISTER/UPDATE và committed checkpoint.
- Bundle/object transfer riêng cho checkpoint, kiểm tra prerequisite và digest.
- Persistence, retry/idempotency và reconnect.
- UI danh sách nguồn và commit-only badge.

**Test gate:** ít nhất bốn process trao checkpoint qua artifact plane; hai nguồn cùng tên nhánh vẫn được phân biệt; retry không trùng dữ liệu; peer cũ không tham gia nhầm mode; không bỏ BASE/SCOPE gate của WORKSPACE_SYNC.

### Chặng 16 — Repository tích hợp và Git conflict

**Mục tiêu:** ghép bốn committed checkpoint trong vùng riêng và báo conflict đúng.

Triển khai:

- PrivateIntegrationRepository và RepositoryMergeEngine.
- Target resolution, ancestry validation, run manifest.
- Pairwise preflight và sequential merge có thứ tự.
- Conflict state/prefix/pending sources.
- Branch xem trước, report merge, recovery khi head restart.

**Test gate:** bốn nhánh sạch; conflict add/add, delete/modify, rename và file/directory; missing history/unrelated history; thứ tự cố định; không ghi source HEAD/index/refs. Case adapter không hỗ trợ phải có trạng thái rõ.

### Chặng 17 — Saved draft và chuyển nhánh

**Mục tiêu:** phát hiện vấn đề trong code đã lưu mà chưa commit.

Triển khai:

- Snapshot ổn định theo source generation.
- Effective tree và synthetic checkpoint commit trong cache riêng.
- Tracked modifications/deletions, allowed untracked, staged-versus-disk.
- CRLF/attributes/profile constraints và coverage.
- Commit, amend, rebase hoàn tất, đổi nhánh làm cập nhật nguồn.
- Stale result và queue latest.

**Test gate:** draft không tạo commit/stash/stage trong source; Save khi capture không công bố manifest thiếu; switch branch khi capture không trộn hai thế hệ; staged content giữ nguyên; file ngoài scope báo coverage.

### Chặng 18 — Build và API cấp mã nguồn

**Mục tiêu:** tìm lỗi chữ ký/kiểu phát sinh sau tích hợp.

Triển khai:

- Profile Java/Maven, kiểm tra toolchain/dependency.
- BuildRunner trong thư mục run, timeout/cancel/log budget.
- Compile findings có file/dòng/symbol khi nhận được.
- Baseline và từng nguồn để phân biệt lỗi sẵn có với lỗi tổ hợp.
- Cache kết quả theo tree/config/toolchain.

**Test gate:** merge sạch nhưng caller thiếu tham số làm build lỗi; từng nguồn đạt nhưng tổ hợp lỗi; baseline đã lỗi không bị gán nhầm; thiếu dependency/JDK là ENVIRONMENT_ERROR; hủy/restart không để process mồ côi.

### Chặng 19 — Hợp đồng HTTP/OpenAPI và consumer

**Mục tiêu:** nhận diện thay đổi API mà text merge và compiler không thấy.

Triển khai:

- Descriptor discovery và schema loading có giới hạn.
- Bounded compatibility rules cho profile OpenAPI đã chọn.
- Phân biệt provider contract change với consumer violation.
- Consumer contract/payload validation.
- Fixture provider contract test để kiểm tra hành vi thật khi profile có hỗ trợ.
- UNKNOWN/PARTIAL và coverage cho schema chưa hỗ trợ.
- Findings gắn endpoint, branch/checkpoint và loại bằng chứng.

**Test gate:** required field, type/enum, query/body, response requirement, local reference; valid recursive/unsupported complex schema không làm treo; contract thiếu không báo PASS; trường hợp runtime/contract khác nhau được ghi rõ.

### Chặng 20 — UI, stress test và bản desktop

**Mục tiêu:** trải nghiệm mở phiên → thấy nhánh → xem tích hợp/API phù hợp người dùng cá nhân.

Triển khai:

- Các view nguồn, run, conflict, build/API và lịch sử.
- Report exporter.
- Quota/cleanup giữ run đang được pin hoặc sử dụng.
- Harness bốn peer, stress/fault/restart.
- Đóng gói Windows và hướng dẫn demo.
- Cập nhật architecture/ADR, protocol và test report theo behavior thực tế.

**Test gate:** chạy end-to-end bốn JVM; test native app; kiểm tra source nguyên vẹn; ghi rõ những kiểm chứng chỉ dùng một máy và phần chưa thử trên nhiều máy LAN thật.

**Ưu tiên thực hiện:** chặng 14 → 15 → 16 tạo vertical slice commit-only; sau đó 17 → 18 → 19 bổ sung việc đang code và API; chặng 20 hoàn thiện. Không bắt đầu AST đa ngôn ngữ, leader election, distributed build hoặc auto-push trước khi các gate này đạt.

Không đưa thời gian hoàn thành hoặc mức hiệu năng thành cam kết trước khi đo prototype; phần tốn công nhất là checkpoint draft và merge repository đúng ngữ nghĩa, không phải hộp chọn thư mục.

## 17. Ma trận kiểm thử và stress test

### 17.1. Kiểm thử chức năng và invariant

| ID | Tình huống | Kết quả bắt buộc |
|---|---|---|
| G01 | Chọn root và thư mục con | Nhận diện cùng root; không chọn nhánh từ URL |
| G02 | HEAD ở nhánh local có upstream | Hiển thị đúng cả local ref và upstream |
| G03 | Detached / chưa có commit | Trạng thái riêng, không đặt branch giả |
| G04 | Origin khác URL phiên | Báo không khớp; không sửa remote |
| G05 | Merge/rebase chưa xong | Không capture một trạng thái Git xung đột |
| G06 | Linked worktree | Nhận diện đúng hoặc báo adapter chưa hỗ trợ |
| B01 | Bốn peer ở bốn nhánh khác HEAD | Tham gia được BRANCH_INTEGRATION |
| B02 | Hai peer cùng tên branch khác commit | Hai source records riêng |
| B03 | Hai source cùng nội dung | Dedup nội dung, giữ attribution |
| B04 | Đổi branch trong lúc capture | Checkpoint cũ bị bỏ; generation mới không trộn bytes |
| B05 | Commit/amend/rebase hoàn tất | Registry cập nhật, checkpoint cũ giữ immutable |
| D01 | Staged version khác disk version | Preview dùng disk đã lưu; index giữ nguyên |
| D02 | Tạo/xóa file, untracked và ignore | Tree đúng theo phạm vi và coverage |
| D03 | CRLF/LF, attributes, non-ASCII path | Không tạo khác biệt giả hoặc bỏ mất path |
| D04 | Nhiều Save khi capture | Không công bố artifact dở; retry bounded |
| D05 | IDE chưa Save | Không nói bản chưa lưu đã được đưa vào run |
| M01 | Bốn nhánh không text conflict | Tạo tree tích hợp và lưu đủ provenance |
| M02 | Add/add, delete/modify | Có conflict đúng cặp/version |
| M03 | Rename, directory/file, binary | Không dùng text merge tùy tiện |
| M04 | Bước 3 conflict | Bước 4 pending; không báo đã merge cả bốn |
| M05 | Sáu pairwise sạch, tổ hợp lỗi | Vẫn chạy kiểm tra tree tích hợp, không suy ra PASS toàn bộ |
| M06 | Thiếu object / khác lịch sử | WAITING_ARTIFACT hoặc BLOCKED; không force unrelated histories |
| M07 | Nhiều merge base | Adapter xử lý được hoặc UNSUPPORTED, không chọn base tùy ý |
| M08 | Cùng manifest chạy lại | Tree/check status tái lập trong cùng profile |
| A01 | Caller thiếu/sai kiểu argument | Compile finding có evidence |
| A02 | Đảo hai String cùng kiểu | Không tự khẳng định compiler phát hiện; test có thể bắt |
| A03 | API thêm body field required | Contract change được phát hiện |
| A04 | Consumer gửi payload cũ | Chỉ báo violation khi có bằng chứng contract/test |
| A05 | Query chuyển body / request enum thu hẹp | Áp đúng hướng request và location |
| A06 | Response field/enum đổi | Xét yêu cầu consumer; không dùng quy tắc request máy móc |
| A07 | Local refs / valid recursive schema | Không lặp vô hạn; coverage đúng |
| A08 | Thiếu contract / unsupported schema | NOT_CONFIGURED hoặc PARTIAL, không false green |
| A09 | Baseline lỗi / source riêng lỗi | Phân biệt nguồn lỗi sẵn có với lỗi tổ hợp |
| A10 | Thiếu JDK/dependency/service | ENVIRONMENT_ERROR, không quy thành vi phạm API |
| R01 | Head restart giữa import/merge/build | Run interrupted/recovered; source không đổi |
| R02 | Peer offline khi chưa đủ bundle | Chờ artifact; không thay checkpoint bằng bytes khác |
| R03 | Retry metadata/artifact | Idempotent, hash/size/identity đúng |
| R04 | Run cũ kết thúc sau run mới | Không đè current result |
| R05 | Input đổi sau resolution | Resolution cũ không tự áp sai preimage |
| R06 | Quota, timeout, cancel | Dừng có báo cáo, không orphan process hoặc xóa run đang dùng |
| I01 | So sánh source trước/sau toàn pipeline | HEAD/index/refs và nội dung code không đổi do pipeline |
| I02 | Mode cũ chạy lại regression | Không mất BASE/SCOPE/Git guard và Review/Apply behavior |
| I03 | Xem/xuất nhánh tích hợp | Không tự push, checkout hoặc merge vào source |

Đối với I01, fixture không có người/IDE sửa đồng thời trong lúc đo để so sánh chính xác tác động của ứng dụng. Metadata riêng do PeerCode quản lý được kiểm tra theo contract; không nhầm nó với thay đổi code/Git của người dùng.

### 17.2. Fixture demo chính

Tạo một repository mẫu có lịch sử chung và bốn nhánh:

- auth: đổi một method signature và cập nhật caller thuộc nhánh đó.
- user-ui: thêm caller mới dựa trên signature cũ.
- user-api: thêm trường request bắt buộc trong descriptor/provider.
- tests: thêm consumer contract/test và một thay đổi đụng file để có Git conflict ở lượt riêng.

Dùng nhiều lượt demo tách bạch:

1. Bốn nhánh ghép sạch và các check đạt.
2. Git conflict xuất hiện, build toàn bộ bị BLOCKED.
3. Git merge sạch nhưng Java compile thất bại.
4. Build đạt nhưng HTTP consumer contract thất bại.
5. Sửa nhánh nguồn, checkpoint mới làm lượt cũ stale và lượt mới đạt.

Không gộp mọi lỗi vào một lượt khiến Git conflict chặn build/API, rồi hứa pipeline đã kiểm chứng các lỗi phía sau.

### 17.3. Stress/fault session

Dùng tối thiểu bốn JVM độc lập với fixture và seed tái lập:

- Burst Save ở nhiều nguồn; assert queue không tăng vô hạn.
- Branch switch xen capture, commit và reconnect.
- Mất kết nối/retry artifact, transfer bị ngắt giữa chừng.
- Head restart ở các phase import, merge, analysis và publish report.
- Artifact stale/duplicate; run finish out of order.
- Bundle gần giới hạn và cache gần quota.
- Build chậm, lỗi, timeout và cancellation.

Chỉ tiêu cần **đo**, không bịa kết quả:

- Save → checkpoint ready và checkpoint set → report.
- Bytes thực truyền, tỷ lệ cache hit, bundle prerequisites.
- CPU/RAM/disk của head, số process và run pending.
- Số false conflict/false green trên fixture có ground truth.
- Source mutation count phải bằng 0 cho code/HEAD/index/refs do pipeline.
- Phạm vi test LAN nhiều máy thật, firewall và thiết bị mạng được ghi riêng.

Loopback bốn process chứng minh process/network flow và recovery; nó không thay thế nghiệm thu nhiều máy vật lý trong LAN.

## 18. Rủi ro và phương án xử lý

| Rủi ro | Ảnh hưởng | Quyết định thiết kế |
|---|---|---|
| Bỏ cùng-base gate nhưng giữ bảng file chung | Ghi đè và false conflict giữa nhánh | Mode + registry/checkpoint riêng |
| Chỉ merge committed tip | Bỏ sót code đang viết | Saved-draft synthetic checkpoint |
| Merge trực tiếp trong folder user | Đụng index, branch, draft | Repository tích hợp riêng |
| Nhánh tên giống nhau bị gộp | Mất attribution/phiên bản | Identity theo peer/workspace/generation |
| Merge sạch bị coi API đúng | False green | Check status và coverage tách biệt |
| Tự suy đoán API bằng regex | Bỏ lỗi hoặc báo sai | Compiler, contract và test có evidence |
| Conflict làm không có tree hoàn chỉnh | Không chạy được build toàn bộ | Prefix/pending rõ ràng, pairwise bổ trợ |
| Save liên tục kích hoạt quá nhiều build | Head quá tải | Debounce, cache, latest queue, rate limit |
| Bundle thiếu ancestry | Merge sai hoặc không thể merge | Object/prerequisite validation |
| Git attributes/filter khác nhau | Diff giả và mất nội dung đúng | Profile được kiểm chứng, raw provenance |
| Checkpoint mới đến khi run đang chạy | Kết quả cũ trông như hiện tại | Frozen manifest + stale tracking |
| Thiếu dependency/network/service | Lẫn source lỗi với môi trường lỗi | ENVIRONMENT_ERROR và coverage |
| Head tắt | Không có kết quả tích hợp mới | Persist local checkpoint, fixed-head recovery |
| Tối ưu worktree quá sớm | Source refs/object store bị tác động | Private cache trước, adapter sau |

Hướng nâng cấp làm phạm vi dự án lớn hơn nhưng vẫn có thể kiểm soát nếu chốt một hệ sinh thái build và một profile hợp đồng API đầu tiên.

Điểm nghiên cứu nên nhấn mạnh trong báo cáo môn học:

- Phát hiện nguồn và discovery trong LAN.
- Trao đổi immutable checkpoint giữa peer.
- Hybrid P2P control/data separation.
- Tích hợp đa nhánh có provenance và đầu vào tái lập.
- Phát hiện xung đột sớm ở cấp Git, build và contract.
- Xử lý stale input, mất peer và head restart.
- Đánh giá mức bao phủ và giới hạn thay vì chỉ đo “merge thành công”.

## 19. Tiêu chí hoàn thành nâng cấp

Bản nâng cấp được xem là hoàn thành khi:

1. Chọn thư mục Git hiện có và URL là đủ cho luồng bình thường; nhánh được tự nhận diện.
2. Bốn peer với bốn nhánh/HEAD khác nhau tham gia qua LAN.
3. Phiên bản đã Save chưa commit được đưa vào run khi bật saved draft.
4. Mỗi run có target và danh sách checkpoint đóng băng, truy xuất lại được.
5. Nhánh tích hợp nằm trong vùng ứng dụng; source code, HEAD, index và refs người dùng giữ nguyên.
6. Git conflict có provenance; nguồn chưa được tích hợp không bị báo đã hoàn tất.
7. Java/Maven phát hiện fixture lỗi chữ ký sau merge.
8. OpenAPI/consumer contract phát hiện fixture vi phạm tham số HTTP đã nêu.
9. Các phần thiếu dữ liệu hoặc không hỗ trợ có trạng thái rõ; không false green.
10. Chuyển nhánh, reconnect, head restart và stale run qua test.
11. Report Markdown đủ phục vụ demo và báo cáo môn học.
12. Regression của WORKSPACE_SYNC và LAN onboarding hiện tại đạt.
13. Bản desktop chạy được; test report nêu rõ nền tảng và phạm vi LAN thực tế đã kiểm chứng.

## 20. Brief sẵn dùng cho phiên implement Codex

Có thể sử dụng nội dung sau làm yêu cầu triển khai:

~~~text
Triển khai nâng cấp PeerCode theo docs/branch-integration-upgrade-report.md,
bắt đầu chặng 14 và đi tuần tự đến chặng 20.

Repository dự án: D:/Users/BT/N3_K1/DACS4/PeerCode.
Giữ Java 21, JavaFX, JGit, SQLite và nền Hybrid P2P LAN hiện tại.

Mục tiêu:
- Chọn folder Git đang code; URL GitHub xác định dự án.
- Nhận diện nhánh/HEAD/index/worktree bằng read-only inspection.
- Chế độ BRANCH_INTEGRATION cho phép peer ở các nhánh và commit khác nhau.
- Nguồn khóa theo peer + workspace + generation, không theo tên branch đơn lẻ.
- Trao committed checkpoint và saved-draft checkpoint qua artifact plane.
- Chụp code đã Save, không lấy buffer chưa Save trong IDE.
- Synthetic checkpoint và merge chỉ ghi vào repository riêng của ứng dụng.
- Frozen run manifest, pairwise preflight, sequential repository merge,
  prefix/pending state khi conflict và stale tracking.
- Kiểm tra Java/Maven trước; bổ sung OpenAPI/consumer contract có coverage.
- Report không được coi merge sạch là API tương thích.

Bảo toàn:
- Không sửa source HEAD/index/refs, không stash/reset/checkout/pull/commit
  trong repository user để làm pipeline hoạt động.
- Không bỏ BASE/SCOPE/Git guard của WORKSPACE_SYNC.
- Không tự push GitHub hay merge vào main.
- Không dùng file-head CAS hiện tại để gộp source từ nhiều nhánh.
- Case unsupported hoặc thiếu môi trường phải có status riêng.

Cách làm:
- Mỗi chặng có vertical slice, UI tối thiểu và test gate như báo cáo.
- Qua test chặng hiện tại rồi mới triển khai chặng tiếp theo.
- Bổ sung regression khi thay shared network/storage/Git component.
- Cập nhật architecture/ADR/protocol/test report theo code thực tế.
- Khi xong, chạy demo bốn JVM, fault/stress tests và native app.
- Phân biệt kiểm chứng loopback với kiểm chứng nhiều máy LAN thật.
~~~

Brief này là nội dung chuẩn bị cho phiên implement tiếp theo, không phải thông báo các chặng 14–20 đã hoàn thành.

## 21. Căn cứ và tài liệu tham chiếu

### Tài liệu dự án đã đối chiếu

- docs/architecture.md — mô hình đồng bộ, Git guard, quota, control/data plane và LAN 1.1.
- docs/roadmap.md — chặng 1–13 và phạm vi MVP.
- docs/lan-auto-onboarding-plan.md — tự thiết lập LAN, Git onboarding và reconnect.
- src/main/java/vn/peercode/git/GitInspection.java.
- src/main/java/vn/peercode/git/GitRepositoryInspector.java.
- src/main/java/vn/peercode/runtime/PeerRuntime.java.

Các kết luận về hạn chế cùng base/nhánh/index được rút từ source hiện tại; các package, protocol và chặng 14–20 là đề xuất thiết kế trong báo cáo này.

### Nguồn kỹ thuật chính thức

- [Git worktree](https://git-scm.com/docs/git-worktree) — phạm vi chia sẻ dữ liệu giữa các worktree.
- [Git merge](https://git-scm.com/docs/git-merge) — merge strategy và giới hạn octopus.
- [Git merge-base](https://git-scm.com/docs/git-merge-base) — tổ tiên chung và nhiều merge base.
- [Git merge-tree](https://git-scm.com/docs/git-merge-tree) — preflight không ghi working tree/index.
- [OpenAPI Specification 3.1.1](https://spec.openapis.org/oas/v3.1.1.html) — cấu trúc hợp đồng HTTP/schema.
- [javac Java 21](https://docs.oracle.com/en/java/javase/21/docs/specs/man/javac.html) — công cụ biên dịch.
- [Maven build lifecycle](https://maven.apache.org/guides/introduction/introduction-to-the-lifecycle.html) — các pha build/test.

Nguồn kỹ thuật được kiểm tra ngày 03/10/2026. Những lựa chọn về scheduler, quota, source structure, compatibility rules và roadmap là đề xuất cho PeerCode; chúng cần được kiểm chứng trong các chặng triển khai.
