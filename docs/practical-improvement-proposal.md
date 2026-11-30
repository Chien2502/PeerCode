# PeerCode — đề xuất cải tiến khả năng sử dụng thực tế

Ngày: 14/10/2026. Trạng thái: đề xuất ban đầu đã được dùng làm căn cứ triển khai các cải tiến ưu tiên; trạng thái và kết quả cuối được ghi tại [báo cáo triển khai](practical-improvement-implementation.md). Những ý chưa thực hiện vẫn được nêu rõ ở mục giới hạn. Phạm vi: ứng dụng desktop Hybrid P2P LAN phục vụ nhóm lập trình nhỏ; nhận diện repository/nhánh, chia sẻ code đã Save, tích hợp trong vùng riêng và xử lý conflict.

## 1. Đánh giá hiện trạng

Những lần kiểm thử trước tập trung vào tính đúng đắn và phục hồi: kết nối, checkpoint, merge, bảo toàn source/index, lỗi mạng và đóng tài nguyên. Trải nghiệm đọc kết quả, ra quyết định và tra cứu vẫn cần một vòng thiết kế riêng. Phản hồi về conflict, lịch sử và log phù hợp với cách UI/runtime hiện đang triển khai.

| Quan sát trực tiếp từ source | Hệ quả khi sử dụng |
|---|---|
| `PeerCodeApplication.branchResolution()` dùng bốn tab TextArea: Kết quả, Đã ghép, Nguồn, Mốc chung; text có wrap, không diff highlight hoặc số dòng | Người dùng phải nhớ nội dung khi đổi tab; khó tìm chính xác đoạn xung đột |
| `ConflictPreview` chỉ chứa run ID, path và bytes, không có tên peer/nhánh, loại conflict, vùng dòng | Nút giữ một bên thiếu ngữ cảnh; “Đã ghép” thực tế có thể là kết quả của nhiều nguồn |
| Kiểm tra marker xảy ra sau `dialog.showAndWait()` trả về | Khi bấm lưu với marker chưa xử lý, dialog đã đóng; nội dung đang chỉnh không có bản nháp bền vững để mở lại |
| `afterTick()` tự tạo lượt mới khi checkpoint/nguồn được chọn thay đổi; `resolve()` từ chối stale run | Peer tiếp tục Save có thể làm lượt đổi trong lúc head đọc/chỉnh conflict; người dùng có nguy cơ phải làm lại thao tác |
| Đầu vào tích hợp lọc cả `selected()` và `active()` | Nguồn đã chọn bị loại tạm thời khi offline; kết quả mới có thể CLEAN trên ít nguồn hơn kỳ vọng |
| `RunSummary.toString()` hiện generation/status/Instant UTC/UUID; lịch sử chỉ mở report text | Khó nhận biết lượt nào liên quan đến file, nhánh hoặc thao tác cần tìm; không có so sánh giữa lượt |
| History trả tối đa 10 lượt; run repository cũ được prune | Save thường xuyên có thể đẩy lượt đáng quan tâm khỏi lịch sử nhanh; thiếu chính sách giữ mốc quan trọng |
| Branch activity là deque 100 chuỗi, không timestamp và không lưu bền vững; workspace mode có log text riêng, 300 dòng trong RAM và rotation | Khó tra cứu sau restart; hai chế độ có trải nghiệm log khác nhau; lỗi lặp chiếm danh sách |
| Report Markdown được đưa nguyên vào TextArea | Dữ liệu có trong báo cáo nhưng người dùng phải đọc cú pháp bảng/ID/hash dài; thiếu liên kết từ sự kiện đến file |
| Preflight cặp nhánh là chuỗi mô tả; conflict paths hiển thị bị giới hạn | Khó dùng bộ lọc theo nguồn/file hoặc phân trang đầy đủ; cần mô hình dữ liệu có cấu trúc |
| Kết quả sạch mở repository trong cache; chưa có thao tác xuất nhánh vào Git đang làm việc | Người dùng xem được kết quả nhưng chưa có bước thuận tiện để đưa nó vào quy trình Git hằng ngày |
| UI chưa lưu danh sách dự án gần đây/cấu hình phiên làm việc của người dùng | Lặp lại việc chọn folder/điền thông tin ở các lần mở app |

Tham chiếu source: [UI conflict/lịch sử](D:/Users/BT/N3_K1/DACS4/PeerCode/src/main/java/vn/peercode/PeerCodeApplication.java:320), [runtime và lịch sử](D:/Users/BT/N3_K1/DACS4/PeerCode/src/main/java/vn/peercode/runtime/BranchIntegrationRuntime.java:197), [merge engine](D:/Users/BT/N3_K1/DACS4/PeerCode/src/main/java/vn/peercode/integration/RepositoryIntegrationEngine.java:23), [report](D:/Users/BT/N3_K1/DACS4/PeerCode/src/main/java/vn/peercode/integration/IntegrationRun.java:48).

## 2. Luồng sử dụng nên đạt được

1. Chọn dự án gần đây hoặc folder Git, mở/tham gia phiên LAN.
2. Thấy từng peer/nhánh, checkpoint đã nhận, số file đổi và thời điểm cập nhật.
3. Trang Kết quả nói rõ đã ghép bao nhiêu nguồn đã chọn, có nguồn cũ/thiếu hay không.
4. Bấm file conflict để thấy hai bên và kết quả cùng lúc; xử lý từng vùng, lưu nháp, hoàn tất file.
5. Khi merge sạch, mở bằng IDE hoặc xuất thành nhánh Git riêng để review và sử dụng.
6. Khi cần tra cứu, tìm lịch sử theo file/peer và mở diff; khi có lỗi, bấm sự kiện để thấy nguyên nhân và thao tác khắc phục.

Mô hình desktop tiếp tục có hai trang chính: **Phiên làm việc** và **Kết quả**. Lịch sử nằm trong ngăn của Kết quả, nhật ký là panel có thể đóng/mở; resolver là cửa sổ rộng theo ngữ cảnh.

## 3. Ưu tiên P0 — conflict phải đọc được và xử lý ổn định

### 3.1. Resolver ba vùng và thông tin nguồn rõ ràng

Thay các tab code luân phiên bằng layout:

```text
AuthService.java · 3 vùng chưa xử lý · Lượt #42
Đã ghép: An/main + Bình/feature-auth | Đang thêm: Chi/feature-login

┌─────────────────────────┬─────────────────────────┐
│ Kết quả đã ghép          │ Chi / feature-login     │
│ số dòng + phần khác nhau │ số dòng + phần khác nhau│
└─────────────────────────┴─────────────────────────┘
┌───────────────────────────────────────────────────┐
│ Kết quả chỉnh sửa · vùng 1/3                       │
│ chọn bên trái / bên phải hoặc chỉnh nội dung       │
└───────────────────────────────────────────────────┘
Mốc so sánh ▸                Lưu nháp · Hoàn tất file
```

- Số dòng, tô phần thêm/xóa/sửa/xung đột, dấu chỉ vùng trên thanh cuộn, cuộn đồng bộ và không wrap code mặc định.
- Điều hướng conflict trước/sau và số vùng chưa xử lý. Người dùng không phải tự tìm marker trong file dài.
- Hành động cạnh từng vùng để chọn bên trái hoặc bên phải; chỉnh kết quả trực tiếp, có Undo/Redo.
- Giữ toàn bộ một phiên bản nằm trong menu phụ và hiển thị tác dụng rõ; tránh đặt ngang với thao tác xử lý từng vùng.
- Mốc so sánh mở rộng khi cần. Với merge nhiều nguồn, base của file ở bước merge hiện tại lấy từ Git index stage 1; mốc này có thể khác mốc bắt đầu toàn bộ run.
- Nhãn bên trái là **kết quả đã ghép của các nguồn trước**, không mặc định gọi “bản của tôi”. Không gán tác giả từng dòng khi dữ liệu chưa chứng minh được.
- Phân biệt modify/modify, add/add, modify/delete, binary và rename/path conflict. File bị xóa hiển thị đúng là không tồn tại; binary hiển thị thông tin hai phiên bản và cho chọn giữ/xóa.
- Danh sách conflict có tìm kiếm, trạng thái đã/chưa xử lý, tổng số thực và phân trang. Ví dụ “Đang xem 1–50 / 350 file”, không buộc resolve nhóm đầu mới được biết các file phía sau.

Tham khảo: VS Code có bố cục ba vùng với hai đầu vào và kết quả, cùng hành động theo vùng. Đây là căn cứ cho kiểu tương tác; nhãn và quy trình cụ thể ở trên là đề xuất cho PeerCode. [Tài liệu merge editor của VS Code](https://code.visualstudio.com/docs/sourcecontrol/merge-conflicts).

### 3.2. Không mất công chỉnh sửa

- Validation diễn ra trước khi dialog được đóng. Marker chưa xử lý hoặc dữ liệu không hợp lệ được báo ngay tại editor, con trỏ tới vị trí lỗi.
- Lưu draft resolver theo `session/run/path/baseHash/leftHash/rightHash`, ở cache riêng; phục hồi sau đóng cửa sổ/restart nếu đầu vào vẫn khớp.
- Phân biệt **Lưu nháp** và **Hoàn tất file**: lưu nháp không stage/commit hay tuyên bố conflict đã được xử lý.
- Lưu được quyết định theo file; có bước xem diff kết quả trước khi hoàn tất. Undo các quyết định trong vùng tích hợp riêng.
- Khi lượt thay đổi, giữ nháp cũ để tra cứu. Không tự gán nháp hoặc quyết định của lượt cũ cho lượt mới chỉ vì cùng path.

### 3.3. Giữ ổn định lượt đang được xử lý

Khi head mở resolver, giữ bộ checkpoint của lượt đó cho đến khi hoàn tất hoặc rời quy trình xử lý. Peer tiếp tục Save và truyền checkpoint bình thường; checkpoint mới nằm trong hàng chờ latest-only, UI hiện “Có 3 cập nhật đang chờ”. Kết quả đang sửa được ghi nhận theo run đã đóng băng; sau đó chạy lượt tiếp theo.

Không giữ worker lock trong suốt thời gian người dùng ngồi đọc. Cần trạng thái/lease xử lý theo run, phục hồi khi app đóng bất thường và timeout hợp lý. Nếu người dùng chuyển sang lượt mới, nháp cũ vẫn giữ; bước apply phải kiểm tra chính xác run/checkpoint.

Một tính năng bổ trợ hữu ích là gợi ý dùng lại resolution khi cùng base/left/right fingerprint. Chỉ gợi ý khi khớp và cho review; thay đổi đầu vào phải quay lại so sánh. Git có cơ chế `rerere` để ghi nhớ và tái sử dụng resolution phù hợp, nhưng PeerCode dùng JGit nên cần thiết kế tích hợp hoặc cơ chế riêng thay vì giả định có sẵn. [Git rerere](https://git-scm.com/docs/git-rerere).

### 3.4. Offline không được làm kết quả gây hiểu nhầm

Tách **được chọn tham gia** khỏi **đang online**. Nguồn offline vẫn xuất hiện trong kế hoạch tích hợp. Có thể dùng checkpoint cuối đã tải và xác minh nếu chính sách phiên cho phép, nhưng phải hiện tuổi checkpoint và nhãn dữ liệu cũ; thiếu artifact thì chờ hoặc đề nghị loại nguồn một cách chủ động.

Thể hiện rõ “3/4 nguồn được chọn đã có dữ liệu”, “4/4 đã ghép, 1 nguồn dùng checkpoint cũ”, hoặc “1 nguồn — chưa có phép ghép giữa các peer”. CLEAN của một tập đầu vào không thay thế việc thông báo phạm vi tập đó.

## 4. Ưu tiên P1 — lịch sử có thể tra cứu và so sánh

### 4.1. Timeline theo ý nghĩa

Mỗi dòng lịch sử nên hiển thị giờ địa phương, kết quả dễ hiểu, số nguồn/file/conflict và nguyên nhân tạo lượt. Ví dụ:

> 14:32 · Có xung đột · 4 nguồn · 2 file · Chi cập nhật feature-login

Chọn dòng mở chi tiết ngay cạnh: nguồn/nhánh/checkpoint, thứ tự merge, file thay đổi và quyết định resolution. Bộ lọc theo khoảng thời gian, peer, nhánh, trạng thái và đường dẫn. Hash/UUID nằm trong chi tiết kỹ thuật.

### 4.2. So sánh được các mốc

- Chọn hai lượt để xem file thêm/xóa/sửa/đổi tên và diff theo file.
- So checkpoint của một nguồn với checkpoint trước để trả lời “Bình vừa thay đổi gì?”.
- Hiện khác biệt giữa lần sạch gần nhất và lượt hiện tại, gồm thay đổi nguồn được chọn/loại.
- Ghim/đặt tên các mốc như “Demo tuần 5”; hiển thị nguồn đầy đủ và trạng thái khả dụng của snapshot.

Tài liệu lịch sử VS Code cho thấy giá trị của tra cứu theo repository/file và so sánh mốc; PeerCode nên tập trung vào lịch sử **lượt tích hợp/checkpoint**, gắn với các nhánh thực đang cộng tác. [VS Code history](https://code.visualstudio.com/docs/sourcecontrol/history).

### 4.3. Tách metadata lịch sử khỏi cache đầy đủ

Giữ summary/event trong SQLite lâu hơn full repository. Đề xuất mặc định: metadata 30 ngày với giới hạn số bản ghi; full run giữ gần 10 lượt và các mốc ghim trong budget. Đây là giá trị khởi đầu để đánh giá qua sử dụng, không phải quota cố định bắt buộc.

Nếu dữ liệu của lượt cũ đã dọn, UI hiện “Còn tóm tắt, snapshot đã được dọn” và không cho nút diff tải một dữ liệu không tồn tại. Các run mở resolver/được ghim phải được bảo vệ khỏi cleanup. Thông tin dung lượng cache và thao tác dọn an toàn cần có trong Tùy chọn.

## 5. Ưu tiên P1 — báo cáo và nhật ký dùng ngay trong app

### 5.1. Report thành màn hình chi tiết

Từ structured run data, dựng card tóm tắt → bảng nguồn → danh sách file → các sự kiện resolution. Ví dụ phần đầu: “Đã ghép 4/4 nguồn; đã xử lý 2 file conflict; còn 0; checkpoint nhận lúc 14:32”. Trạng thái thiếu/cũ và lý do BLOCKED có vị trí rõ.

Click file mở diff/resolver, click peer đi tới nguồn, click sự kiện tới lượt liên quan. Người đọc không cần giải mã Markdown hoặc tìm UUID thủ công.

Xuất **HTML mở offline và in được** cùng Markdown. Cả UI và export dùng cùng mô hình dữ liệu; không parse lại chuỗi report cũ làm nguồn sự thật. Nội dung code/tên file được escape khi render. CSV/JSON có thể để sau khi phát sinh nhu cầu; chưa cần PDF generator riêng.

### 5.2. Nhật ký sự kiện có cấu trúc và lưu bền vững

Một event gồm thời gian, mức độ, peer, loại thao tác, run/checkpoint/path liên quan, mã lỗi, thông điệp cho người dùng và chi tiết kỹ thuật. Đồng nhất cả hai mode.

- Mặc định hiện sự kiện cần quan tâm: peer tham gia/rời, cập nhật checkpoint, tích hợp kết thúc, conflict được xử lý và lỗi chưa phục hồi.
- Tìm/lọc theo peer/file/lượt, mức độ và khoảng thời gian.
- Lỗi reconnect lặp được gom thành một mục có số lần, thời điểm đầu/cuối và kết quả phục hồi; không đẩy các sự kiện khác khỏi danh sách.
- UI dùng giờ địa phương, lưu timestamp chuẩn và event ID; thứ tự trên head dựa vào thời điểm tiếp nhận/sequence, không giả định đồng hồ các máy giống nhau.
- Tóm tắt lỗi kèm hành động phù hợp: thử lại, kiểm tra mạng, mở folder liên quan hoặc đổi nguồn. Raw exception đặt trong “Chi tiết kỹ thuật”.
- Tồn tại sau restart, rotation/retention có giới hạn. Có nút mở vị trí dữ liệu và xuất gói chẩn đoán chứa phiên bản app, sự kiện, trạng thái mạng và thống kê; log code/blob không phải mặc định.

Ví dụ thông điệp: “Chưa nhận được checkpoint của Chi; kết nối tới máy Chi bị gián đoạn. Đang thử lại. Lần nhận cuối: 14:28”, với nút mở nguồn liên quan. Thông tin `WAITING_ARTIFACT` và exception nằm ở chi tiết.

## 6. Tính năng bổ sung có giá trị sử dụng rõ

| Đề xuất | Giá trị | Ưu tiên |
|---|---|---|
| Xem file thay đổi theo peer/checkpoint | Biết ai vừa đổi file nào, phạm vi chia sẻ đầy đủ hay một phần | P1 |
| Xuất nhánh tích hợp vào repository người dùng | Có bước dùng kết quả sau khi CLEAN thay vì chỉ xem cache | P1 |
| Mở snapshot/nhánh tích hợp bằng IDE hoặc merge tool bên ngoài | Dùng công cụ quen thuộc cho code dài, syntax và conflict phức tạp | P1, công cụ ngoài là tùy chọn |
| Ghi nhớ dự án gần đây, URL và tên máy | Giảm thao tác thiết lập mỗi ngày | P1 |
| Gộp burst Save thành lượt có ý nghĩa, vẫn cập nhật trạng thái nhận nhanh | Giảm merge liên tục và history nhiễu; hiển thị rõ cập nhật đang chờ | P1 |
| Chọn mốc nền từ nhánh đã có, với gợi ý tự động hiện rõ | Nhóm biết đang tích hợp trên nền nào; đóng băng OID và kiểm tra quan hệ lịch sử | P2 sau resolver/history |
| Guest xem diff/conflict chỉ đọc | Thành viên hiểu vấn đề mà không phải hỏi head về các tab code | P1 |
| Guest gửi đề xuất resolution cho head duyệt | Phân phối công việc theo người hiểu module; cần kiểm tra run/checkpoint và quyền | P2 |
| Gợi ý dùng lại resolution chính xác | Giảm xử lý lại conflict giống nhau ở các lượt sau | P2 |

### Xuất nhánh tích hợp nên hoạt động thế nào

Người dùng bấm “Xuất nhánh tích hợp”, app hiển thị run, nguồn/checkpoint và tên nhánh mới. Sau xác nhận, nhập bundle sạch vào Git object database và tạo ref mới, ví dụ `peercode/integration/demo-01`; không cần checkout nhánh đang dùng. Nhánh tồn tại thì yêu cầu chọn tên khác. Chỉ xuất snapshot CLEAN đã xác minh; kiểm tra repository đích đúng dự án. Dirty working tree vẫn được giữ nguyên vì thao tác không ghi vào source/index.

Nhánh này chứa cả synthetic snapshot nếu nguồn có saved draft chưa commit, nên phần xác nhận phải thể hiện điều đó. Người dùng review/merge/push bằng quy trình Git quen thuộc. Các kiểm thử cần chứng minh bytes source, index và HEAD hiện tại không bị đổi.

Với merge tool ngoài, PeerCode tạo bộ file tạm thuộc cache cho base/left/right/result, chờ công cụ kết thúc rồi kiểm tra bytes và exact run trước khi áp dụng. File absent/binary xử lý rõ và có fallback nếu công cụ chưa cài. VS Code hỗ trợ gọi merge editor qua CLI; đây là lựa chọn tăng khả năng xử lý, không phải điều kiện bắt buộc để app chạy. [VS Code merge tool](https://code.visualstudio.com/docs/sourcecontrol/merge-conflicts#configure-vs-code-as-default-merge-tool).

## 7. Bố cục tổng thể

**Phiên làm việc:** dự án, trạng thái mạng, nguồn đang tham gia; chọn nguồn mở phần thay đổi của nguồn đó. Cấu hình thủ công/module nâng cao nằm trong Tùy chọn.

**Kết quả:** khu vực nội dung chuyển giữa lượt hiện tại và lịch sử bằng thanh chọn nhỏ; summary luôn có phạm vi nguồn. Chọn file mở diff/resolver; panel nhật ký nằm bên dưới có thể thu gọn. Báo cáo là chi tiết của lượt, nút export ở menu của lượt.

Resolver rộng, resizable, có danh sách file cạnh editor; chỉ một hành động hoàn tất chính cho file hiện tại. Cho dùng bàn phím tìm và đi tới vùng tiếp theo. Màu có nhãn/icon, không để người dùng phải phân biệt chỉ bằng đỏ/xanh.

## 8. Dữ liệu và cấu trúc triển khai đề xuất

Không chỉ sửa TextArea hoặc CSS. Cần thêm mô hình để UI có dữ liệu đáng tin:

- `ConflictDescriptor`: run, bước merge, path, loại conflict, base/left/right object IDs, danh sách nguồn đã ghép và incoming source.
- `ConflictHunk` và `ResolutionDraft`: vùng dòng, quyết định, bytes kết quả, fingerprint và thời điểm lưu.
- `IntegrationSummary`/`InputSummary`/`FileChangeSummary`: trạng thái nguồn, số file/vùng conflict, reason và thông tin snapshot khả dụng.
- `SessionEvent`: timestamp, severity, type, actor, run/checkpoint/path, errorCode và detail.
- RPC phân trang cho conflict/history/events/file changes; payload vẫn bounded. Guest xem bằng metadata+artifact đã xác minh, không nhận path cache tuyệt đối làm địa chỉ có thể mở trên máy mình.
- UI tách `ConflictResolverView`, `HistoryPane`, `RunDetailsView`, `EventLogPane` khỏi `PeerCodeApplication`; runtime trả DTO và sự kiện, không trả chuỗi dùng trực tiếp làm giao diện.
- SQLite migration có version; đọc được run 1.3 để tạo summary cơ bản. Dữ liệu cũ thiếu thông tin mới được đánh dấu chưa có, không suy ra giả.

## 9. Lộ trình ưu tiên và điều kiện nghiệm thu

| Chặng | Phạm vi | Điều kiện nghiệm thu thực tế |
|---|---|---|
| 1 | Metadata conflict, resolver có diff/số dòng, validation trước đóng, draft | File có ba vùng: giữ trái vùng 1, phải vùng 2, sửa vùng 3; kiểm bytes kết quả. Không mất draft khi marker lỗi/đóng/restart. Xử lý modify/delete, binary, tiếng Việt, CRLF |
| 2 | Giữ run khi xử lý, queue cập nhật, nguồn offline rõ phạm vi | Một người chỉnh resolver trong khi ba peer Save liên tục; draft không bị thay thế, inputs của resolution không đổi. Offline không âm thầm cho kết quả như đã đủ nguồn |
| 3 | History structured, diff hai mốc, event log bền vững, report HTML | Tìm được một file qua nhiều lượt; xem hai mốc, tra sự kiện sau restart; metadata còn khi full cache bị dọn; export và UI thống nhất |
| 4 | Xuất nhánh, mở IDE, recent projects, cache cleanup; guest xem chỉ đọc | Xuất kết quả sạch vào repo đang dirty nhưng source/index/HEAD không đổi. Tên trùng không ghi đè. Dọn cache giữ run đang mở/được ghim. Chạy 2–4 máy thật ở LAN |

Đánh giá usability bằng các nhiệm vụ cụ thể: người chưa biết app có xác định được hai phía của conflict, xử lý ba vùng, tìm nguyên nhân của lượt lỗi và xuất kết quả mà không nhờ giải thích không? Theo dõi số bước, thời gian và chỗ người dùng chọn nhầm; chỉnh UI từ dữ liệu đó.

Mỗi chặng cần regression/fault tests phù hợp, rồi thực hành demo trước chặng kế tiếp. Hiện vật nghiệm thu gồm video/ảnh luồng, input/output bytes và log cùng run ID; số lượng test tự động chỉ là một phần của nghiệm thu.

## 10. Phạm vi nên giữ nhỏ

Trong vòng nâng cấp này, ưu tiên conflict ổn định → history/report/log dễ hiểu → dùng được nhánh kết quả. Chưa cần thêm chat, board quản lý công việc, IDE tích hợp đầy đủ, CRDT, AI tự merge, Internet relay hay bộ kiểm tra API/build. Các hướng đó làm tăng phạm vi nhưng không trực tiếp giải quyết phản hồi hiện tại.

Chế độ tích hợp nhánh là luồng mặc định. Đồng bộ workspace tiếp tục là công cụ theo nhu cầu, trình bày rõ tác dụng để người dùng không nhầm với xuất nhánh tích hợp. Phân quyền nâng cao và cấu hình mạng thủ công giữ ở lớp Tùy chọn.
