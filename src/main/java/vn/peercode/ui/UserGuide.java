package vn.peercode.ui;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/** Offline, task-oriented help shared by the desktop help view and its search. */
public final class UserGuide {
    public enum Destination { SESSION, RESULTS, LAN, SETTINGS }
    public record Section(String title, String text) {}
    public record Topic(String id, String title, String summary, List<Section> sections,
                        String actionLabel, Destination destination) {
        public Topic { sections = List.copyOf(sections); }
        @Override public String toString() { return title; }
    }
    private static Section section(String title, String text) { return new Section(title, text); }
    private static final List<Topic> TOPICS = List.of(
        new Topic("start", "Bắt đầu trong 4 bước", "Dành cho lần đầu sử dụng. Nên giữ chế độ Tích hợp các nhánh.", List.of(
            section("1. Chuẩn bị dự án", "Mỗi người dùng một bản Git checkout riêng của cùng dự án và kết nối cùng mạng LAN. Bạn có thể giữ nhánh riêng và code đang sửa chưa commit. PeerCode chạy cạnh IDE; không thay thế Git."),
            section("2. Mở hoặc tham gia phiên", "Người mở đầu tiên: ở Phiên làm việc, bấm Chọn thư mục, kiểm tra URL GitHub được điền từ origin, rồi Mở phiên. Ứng dụng tự nhận nhánh và thiết lập mạng. Thành viên khác: chọn Phiên trong LAN → chọn phiên → Tham gia → chọn thư mục Git đang code của mình."),
            section("3. Code và Save như bình thường", "Tiếp tục dùng IDE yêu thích và lưu file. PeerCode kiểm tra thay đổi đã lưu khoảng mỗi 2 giây, tạo checkpoint riêng rồi gửi cho máy điều phối. Không cần bấm đồng bộ sau mỗi lần Save. Nội dung chưa Save trong IDE chưa được chia sẻ."),
            section("4. Xem Kết quả", "Mở trang Kết quả. Nếu sạch, dùng Mở bản tích hợp để xem code đã ghép. Nếu có conflict, máy điều phối chọn file → Giải quyết file. Khi muốn kết thúc, quay về Phiên làm việc → Rời phiên. Trong chế độ Tích hợp các nhánh từ 3 máy trở lên, nếu máy điều phối mất kết nối quá vài giây, nhóm tự bầu máy điều phối mới để tiếp tục làm việc.")
        ), "Đi tới Phiên làm việc", Destination.SESSION),
        new Topic("join", "Tham gia phiên LAN", "Không cần nhập IP hay cổng trong luồng thông thường.", List.of(
            section("Trên máy điều phối", "Mở PeerCode, chọn thư mục dự án và URL GitHub, giữ Tích hợp các nhánh rồi Mở phiên. Máy mở đầu tiên điều phối việc tổng hợp nguồn và merge. Bạn có thể chuyển quyền qua Tùy chọn → Chuyển quyền điều phối…; nếu máy điều phối rớt mạng trong phiên từ 3 máy trở lên, nhóm sẽ tự bầu máy điều phối mới."),
            section("Trên máy thành viên", "Bấm Phiên trong LAN, chọn đúng dự án và người mở phiên, rồi Tham gia. Chọn Git checkout hiện có với origin khớp dự án; được phép khác nhánh hoặc HEAD. Trong chế độ Tích hợp các nhánh, không chọn thư mục trống."),
            section("Làm sao biết đã vào phiên?", "Nút chính đổi thành Rời phiên; danh sách Nhánh đang hoạt động hiển thị nguồn code. Chỉ máy điều phối được đánh dấu nguồn sẽ tham gia tích hợp. Các máy khác xem kết quả mà không thay đổi lựa chọn này."),
            section("Không thấy phiên?", "Giữ cả hai ứng dụng mở trên cùng mạng LAN và đợi vài giây. Nếu vẫn trống, xem mục Kết nối và sự cố. Nếu có nhiều phiên cùng dự án, chọn rõ phiên trong danh sách thay vì bấm Mở phiên.")
        ), "Mở Phiên trong LAN", Destination.LAN),
        new Topic("branches", "Code và tích hợp nhánh", "Đây là chế độ mặc định cho nhóm đang phát triển trên các nhánh riêng.", List.of(
            section("Điều gì được chia sẻ?", "Checkpoint biểu diễn code đã Save và lịch sử Git cần cho merge, kể cả nội dung chưa commit trong phạm vi chia sẻ. Có thể kiểm tra Tùy chọn → Phạm vi file chia sẻ trước khi cộng tác. Bộ lọc draft không loại lịch sử commit đã có trong Git bundle."),
            section("Thao tác thường ngày", "Sau khi kết nối, chỉ cần code và Save. Bạn vẫn đổi nhánh hoặc commit bằng IDE/Git; PeerCode chờ trạng thái Git ổn định rồi cập nhật nguồn. Máy điều phối chọn nguồn bằng ô đánh dấu ở Phiên làm việc; kết quả được cập nhật tự động."),
            section("Đọc trạng thái kết quả", "Đang tích hợp: chờ hoàn tất. CLEAN: Git ghép sạch các nguồn đã chọn. CONFLICT: có file cần xử lý. WAITING_ARTIFACT: đang thiếu bundle của nguồn; giữ máy đó online. BLOCKED: đọc nguyên nhân trong Kết quả hoặc báo cáo. INTERRUPTED: lượt trước bị gián đoạn; xem lịch sử và chờ lượt mới."),
            section("Bảo toàn code đang làm", "Quá trình capture và merge không tự checkout, stage, reset, commit hay push repository đang code. Kết quả nằm trong vùng riêng. CLEAN chỉ xác nhận phép merge Git; bạn vẫn cần tự chạy chương trình và kiểm thử.")
        ), "Xem Kết quả", Destination.RESULTS),
        new Topic("conflicts", "Giải quyết conflict", "Chọn nội dung cuối cùng khi hai nguồn sửa cùng một phần của file.", List.of(
            section("1. Mở đúng file", "Ở Kết quả, tìm đường dẫn, chọn file rồi Giải quyết file. Bạn cũng có thể nhấp đúp hoặc nhấn Enter. Chỉ máy điều phối thực hiện bước này. Khi kết quả đang cũ hoặc đang tích hợp, hãy đợi lượt mới ổn định."),
            section("2. Hiểu các vùng so sánh", "ĐÃ GHÉP là kết quả của các nguồn đã được ghép trước đó, có thể gồm nhiều người; không nhất thiết là code của bạn. ĐANG THÊM là nguồn đang gây conflict. Mốc chung là phiên bản tổ tiên để đối chiếu. KẾT QUẢ là nội dung sẽ được lưu trong bản tích hợp."),
            section("3. Chọn theo từng vùng", "Dùng Vùng trước / Vùng tiếp theo để di chuyển, rồi Dùng đoạn đã ghép hoặc Dùng đoạn nguồn mới. Có thể sửa trực tiếp KẾT QUẢ để kết hợp cả hai. Chọn cả file dùng khi muốn lấy nguyên một phía hoặc xóa file khỏi kết quả. File nhị phân, quá lớn hoặc không phải UTF-8 cần chọn nguyên phiên bản."),
            section("4. Hoàn tất hoặc lưu nháp", "Kiểm tra nội dung cuối rồi Hoàn tất file. Phải xử lý hết các dấu <<<<<<<, =======, >>>>>>> còn lại. Nếu chưa quyết định, chọn Lưu nháp và đóng để quay lại. Nháp chỉ khôi phục cho đúng phiên bản file. Giữ nguyên lượt đang review; code mới được xử lý sau khi đóng cửa sổ. Lặp lại với các file còn conflict, rồi kiểm tra Kết quả.")
        ), "Đi tới Kết quả", Destination.RESULTS),
        new Topic("results", "Dùng kết quả sạch", "Mở bản tích hợp để kiểm tra trước khi đưa vào quy trình Git của bạn.", List.of(
            section("Mở bản tích hợp", "Khi kết quả CLEAN và ứng dụng không đang tích hợp, bấm Mở bản tích hợp ngay trên trang Kết quả. Máy điều phối mở repository trong vùng riêng; thành viên tải bản sạch về cache. Mở folder này bằng IDE để chạy và kiểm tra. Nếu có code mới đang chờ, bản xem trước vẫn có thể thuộc lượt trước."),
            section("Tạo nhánh Git mới", "Máy điều phối dùng Xuất nhánh sạch khi lượt CLEAN còn mới. Nhập tên branch mới và xác nhận. PeerCode tạo nhánh trong repository đang chọn nhưng không chuyển bạn sang nhánh đó, không ghi đè nhánh đã tồn tại và không push GitHub. Snapshot có thể chứa code đã Save chưa commit."),
            section("Sau khi xuất", "Tự review và test nhánh mới bằng IDE/Git, sau đó merge hoặc push theo quy trình của nhóm. Xuất nhánh không đồng nghĩa với việc nhánh đang làm đã thay đổi. Mỗi lượt tích hợp chỉ phản ánh các nguồn được chọn trong lượt đó.")
        ), "Xem Kết quả", Destination.RESULTS),
        new Topic("history", "Lịch sử, báo cáo và nhật ký", "Chọn công cụ theo câu hỏi bạn muốn trả lời.", List.of(
            section("Muốn biết lượt nào có vấn đề?", "Mở Tùy chọn → Lịch sử tích hợp. Tìm theo peer, nhánh, trạng thái, file hoặc mã lượt. Chọn một lượt → Chi tiết lượt để đọc nguồn, tiến độ và file conflict. Lượt cũ giữ tóm tắt ngay cả khi snapshot trong cache đã được dọn."),
            section("Muốn biết code thay đổi giữa hai lượt?", "Trong lịch sử, giữ Ctrl và chọn đúng 2 lượt CLEAN còn snapshot, rồi So sánh 2 lượt. Thao tác này dành cho máy điều phối. Kết quả liệt kê file thêm, sửa, xóa hoặc đổi tên."),
            section("Muốn lưu hoặc gửi báo cáo?", "Tùy chọn → Xem báo cáo đọc lượt hiện tại. Xuất báo cáo cho phép lưu HTML mở offline hoặc Markdown. HTML thuận tiện để đọc bằng trình duyệt; Markdown phù hợp để đính kèm tài liệu dự án."),
            section("Muốn tìm nguyên nhân kết nối hoặc lỗi nền?", "Mở Tùy chọn → Nhật ký phiên, nhập peer, đường dẫn hoặc từ khóa lỗi và chọn một sự kiện để đọc đầy đủ. Xuất nhật ký lưu các sự kiện đang khớp bộ lọc; xóa ô tìm kiếm trước khi xuất nếu cần toàn bộ nhật ký còn lưu.")
        ), "Đi tới Kết quả", Destination.RESULTS),
        new Topic("workspace", "Khi nào dùng Đồng bộ workspace?", "Chỉ chọn khi cả nhóm muốn xem và áp dụng thay đổi vào thư mục làm việc.", List.of(
            section("Khác với tích hợp nhánh", "Tích hợp các nhánh giữ mỗi người trên nhánh riêng và ghép ở vùng riêng. Đồng bộ workspace dùng baseline chung và cho phép áp dụng file nhận được vào source của bạn. Nhóm phát triển trên các nhánh tính năng riêng nên dùng chế độ mặc định."),
            section("Mở và tham gia", "Máy điều phối chuẩn bị clone Git sạch và chọn Đồng bộ workspace. Thành viên có thể chọn thư mục trống để nhận dự án từ máy điều phối hoặc checkout tương thích. Trong phiên này cần giữ baseline; muốn đổi nhánh/HEAD thì kết thúc phiên và chuẩn bị phiên mới."),
            section("Nhận thay đổi", "Sau Save, file mới nhận xuất hiện ở Kết quả. Chọn file → Xem và xử lý, đối chiếu rồi nhận hoặc giải quyết conflict. Lưu/đóng buffer IDE trước khi áp dụng để tránh IDE ghi đè nội dung vừa nhận. Chỉ áp dụng khi đã xem và xác nhận; có backup để phục hồi."),
            section("Các tùy chọn riêng", "Quyền thành viên và module do người điều phối quản lý. Tạm dừng / Tiếp tục đồng bộ và Mở bản sao lưu nằm trong Tùy chọn. Chế độ này thay đổi file làm việc khi bạn xác nhận Apply hoặc resolve; đừng nhầm với vùng tích hợp riêng.")
        ), "Đi tới Phiên làm việc", Destination.SESSION),
        new Topic("troubleshooting", "Kết nối và sự cố thường gặp", "Bắt đầu bằng thông báo hiện tại; không cần tự đoán IP hoặc cổng.", List.of(
            section("Không thấy peer hoặc bị mất kết nối", "Kiểm tra hai máy cùng LAN, ứng dụng trên máy điều phối còn mở và máy không ngủ. Cửa sổ LAN tự cập nhật. Vào Tùy chọn → Kết nối và cấu hình → Kiểm tra kết nối LAN. Nếu Windows chặn, dùng Thiết lập LAN trên Windows khi cần; Windows có thể yêu cầu quyền quản trị. Mạng Wi-Fi có chế độ cô lập thiết bị có thể ngăn kết nối."),
            section("Thư mục hoặc URL không được chấp nhận", "Với Tích hợp các nhánh, chọn Git checkout hiện có của đúng dự án, không phải file ZIP giải nén hoặc folder trống. Kiểm tra origin và URL GitHub. Nếu Git đang merge/rebase hoặc có conflict ở chính checkout, xử lý bằng IDE/Git trước rồi thử lại. Không xóa metadata để sửa lỗi."),
            section("Không thấy code vừa sửa", "Save trong IDE rồi chờ vài giây. Kiểm tra đúng folder, nhánh, phạm vi chia sẻ và nguồn có được máy điều phối chọn không. File chưa Save hoặc ngoài phạm vi draft không xuất hiện. Nếu nguồn ngoại tuyến, kiểm tra lại kết nối; app không âm thầm loại nguồn đã chọn."),
            section("Nút giải quyết hoặc xuất nhánh bị mờ", "Giải quyết file cần chọn file conflict và thao tác trên máy điều phối, với lượt còn mới và không đang chạy. Xuất nhánh sạch cần CLEAN và không có code mới đang chờ. Đọc dòng trạng thái ở Kết quả; CLEAN không có nghĩa mọi nút đều áp dụng cho thành viên."),
            section("Cần kiểm tra thêm", "Mở Nhật ký phiên, tìm lỗi rồi Xuất nhật ký để giữ thông tin chẩn đoán. Giữ repository nguồn của bạn; thao tác Rời phiên hoặc đóng ứng dụng không tự commit hay push. Khi máy điều phối khởi động lại đúng phiên, nếu chưa có máy điều phối mới thì các peer tìm lại kết nối cũ; nếu nhóm đã bầu máy điều phối ở nhiệm kỳ cao hơn, máy cũ tự chuyển thành thành viên.")
        ), "Mở Kết nối và cấu hình", Destination.SETTINGS),
        new Topic("terms", "Thuật ngữ dễ hiểu", "Một vài tên gọi xuất hiện trong giao diện.", List.of(
            section("Máy điều phối / Head", "Máy đang giữ vai trò tổng hợp và merge. Trong Tích hợp các nhánh, nhóm từ 3 máy có thể tự bầu máy điều phối mới (theo đa số quorum và nhiệm kỳ tăng dần) khi máy điều phối mất kết nối, hoặc chuyển quyền chủ động bằng Tùy chọn → Chuyển quyền điều phối…. Riêng chế độ Đồng bộ workspace vẫn dùng máy điều phối cố định."),
            section("Peer, nguồn và checkpoint", "Peer là máy tham gia. Nguồn là bản code của một workspace trong phiên. Checkpoint là ảnh chụp code đã lưu để trao đổi; không phải thao tác commit vào nhánh Git đang làm."),
            section("Lượt tích hợp và kết quả cũ", "Mỗi lượt ghép một tập checkpoint đã cố định. Khi có checkpoint mới, kết quả cũ chưa phản ánh code mới nhất. Trong lúc review conflict, lượt được giữ ổn định để quyết định của bạn không áp vào sai phiên bản."),
            section("Conflict và vùng conflict", "Conflict là chỗ Git chưa thể tự chọn nội dung. Một file có thể có nhiều vùng (hunk). Cần xem từng vùng và quyết định nội dung cuối; có thể kết hợp ý của cả hai phía."),
            section("CLEAN, snapshot và baseline", "CLEAN là merge Git sạch, chưa kiểm tra build hay logic. Snapshot là dữ liệu của một lượt trong cache. Baseline là mốc chung; workspace mode yêu cầu giữ baseline của phiên. GitHub là remote của dự án, không phải nơi nhận code sau mỗi lần Save.")
        ), "Quay lại các bước bắt đầu", Destination.SESSION)
    );
    private UserGuide() {}
    public static List<Topic> topics() { return TOPICS; }
    public static Topic topic(String id) { return TOPICS.stream().filter(t -> t.id().equals(id)).findFirst().orElse(TOPICS.getFirst()); }
    public static List<Topic> search(String query) {
        String normalized = normalize(query);
        if (normalized.isBlank()) return TOPICS;
        List<String> words = List.of(normalized.split("\\s+"));
        return TOPICS.stream().filter(topic -> {
            String content = normalize(topic.title() + " " + topic.summary() + " " + topic.sections().stream()
                .map(s -> s.title() + " " + s.text()).collect(java.util.stream.Collectors.joining(" ")));
            return words.stream().allMatch(content::contains);
        }).toList();
    }
    private static String normalize(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replace('đ', 'd').strip();
    }
}
