# Báo cáo kiểm thử đa máy & các kịch bản vật lý/mạng — PeerCode 1.5.0

Ngày thực hiện: **28/11/2026**  
Phiên bản kiểm thử: **PeerCode `1.5.0`** (đóng gói `target/dist/PeerCode`, không sửa đổi mã nguồn ứng dụng trong quá trình đánh giá theo Phương án `[1]`).

---

## 1. Phạm vi & hạ tầng kiểm thử trung thực

Trên máy thực thi hiện tại (`Chieens-PC`, Windows 11 NT 10.0.26300.0) chỉ có **1 máy tính vật lý**, không có kết nối SSH tới 2–4 laptop vật lý rời trên Wi-Fi/router ngoài. Do đó, quá trình kiểm thử đa máy được triển khai trên **hai lớp cô lập mạng/hệ điều hành thật** ở mức cao nhất khả dụng trên máy, đồng thời đóng gói sẵn công cụ chạy tay trên nhiều laptop thật:

1. **Cụm Cross-OS Windows 11 ↔ Linux WSL 2 (qua Hyper-V Virtual Switch thật):**
   - **Windows 11 Node (`Chieens-PC`):** dùng JRE 21 đóng gói sẵn `target/dist/PeerCode/runtime/bin/java.exe`, các giao diện thật `Wi-Fi (192.168.1.10/24)` và `vEthernet (WSL) (172.20.48.1/20)`.
   - **WSL 2 Ubuntu Node (`Linux 6.18.58.1`):** dùng Eclipse Temurin JRE `21.0.13.1`, IP `172.20.49.102/20` với biến `HOME`, thư mục repo Git và định danh chứng chỉ TLS tách biệt hoàn toàn.
2. **Cụm 4 Node cô lập L2 Switch trong Linux (`ip netns` + Bridge `pcbr0`):**
   - Bốn network namespace độc lập `pc-node-a` (`10.42.0.11/24`), `pc-node-b` (`10.42.0.12/24`), `pc-node-c` (`10.42.0.13/24`), `pc-node-d` (`10.42.0.14/24`) nối qua switch L2 nhân Linux `pcbr0`, mỗi node có cặp `veth`, giao diện `eth0` riêng (`multicast on`, `brd 10.42.0.255`), route `224.0.0.0/4`, `HOME` riêng và quy tắc tường lửa `iptables` / `tc netem` độc lập theo từng namespace.
   - Sau khi kết thúc, toàn bộ namespace và bridge `pcbr0` được dọn sạch (`Device "pcbr0" does not exist`).

> **Giới hạn công bố:** Các kết quả dưới đây kiểm chứng **đa hệ điều hành thật** và **cô lập tầng L2/L3/tường lửa/suy hao gói của nhân hệ điều hành**, nhưng **không thay thế** kiểm chứng thực địa qua Wi-Fi AP isolation, switch cứng hoặc Windows Defender Public profile giữa 2–4 laptop vật lý rời (cần chạy bằng [physical-lan-laptop-kit.ps1](../scripts/multi-node-lab/physical-lan-laptop-kit.ps1)).

---

## 2. Bảng tổng hợp 10 Test Case Vật Lý / Mạng

| Mã | Tên kịch bản | Mục đích & Chức năng kiểm thử | Lỗi / Tác động vật lý bơm vào | Kết quả (bản `1.5.0`) |
|---|---|---|---|---|
| **TC-01A / TC-01B** | **Cross-OS Windows 11 ↔ Linux** | Kiểm tra khả năng khám phá UDP `45454`, bắt tay TLS 1.3 mTLS, ghép nhánh Git khác quy ước dòng (`CRLF`/`LF`) và tải preview bundle qua ranh giới hai HĐH thật (cả chiều Windows làm Head ↔ Linux làm Guest). | Ranh giới HĐH Windows 11 (`172.20.48.1` / `192.168.1.10`) ↔ Linux WSL 2 (`172.20.49.102`) qua Hyper-V vSwitch; tệp Windows `CRLF` ghép cùng tệp Linux `LF`. | **PASS** (cả **TC-01A** và **TC-01B**) |
| **TC-02** | **L2 Switch 4-Node Auto-Discovery & Merge** | Kiểm tra 4 máy riêng trên cùng subnet L2 tự tìm thấy nhau qua UDP multicast/broadcast mà không cần nhập IP/port, thu thập bản nháp chưa commit (`draft-*.txt`), tạo `CLEAN 4/4` và giữ nguyên Git `HEAD`/index gốc. | 4 network namespace tách biệt (`10.42.0.11`–`.14`) qua L2 bridge `pcbr0`; mỗi node có commit nhánh riêng + file saved draft chưa commit. | **PASS** |
| **TC-03** | **Rút dây mạng vật lý Head (NIC Down, JVM sống)** | Khác với tắt process, kịch bản ngắt hẳn card mạng của Head A khi tiến trình JVM vẫn đang chạy; kiểm tra 3 node còn lại đạt quorum `3/4` tự bầu đúng 1 Head mới ở nhiệm kỳ `term #2`, bỏ chọn Head cũ và tích hợp `CLEAN 3/3`. | `ip netns exec pc-node-a ip link set eth0 down` (Head A mất toàn bộ liên kết vật lý, JVM vẫn sống; `-Dpeercode.failover.timeoutMs=3000`). | **PASS** |
| **TC-04** | **Cắm lại dây mạng Head cũ còn sống (Fencing)** | Kiểm tra Head cũ còn sống khi cắm lại dây mạng vào LAN có tự phát hiện Head mới nhiệm kỳ cao hơn (`term #2`), thu hồi beacon cũ, hạ vai trò về `GUEST` (tránh hai Head) và đồng bộ lại lên `CLEAN 4/4`. | `ip netns exec pc-node-a ip link set eth0 up` + khôi phục multicast route trên tiến trình Head A đang chạy dở ở TC-03. | **PASS** |
| **TC-05** | **Chia cắt mạng đối xứng 2-vs-2** | Kiểm tra tính an toàn chống **split-brain** khi mạng bị đứt đôi thành 2 cụm ngang nhau (`{A, B}` và `{C, D}`): cụm `{C, D}` chỉ có `2/4 < quorum 3` nên **tuyệt đối không được tự phong Head**. Sau khi nối lại mạng, kiểm tra hội tụ về 1 Head duy nhất `CLEAN 4/4`. | `iptables` hai chiều giữa `{.11, .12}` và `{.13, .14}` trong `8,5s` (`> failoverTimeoutMs=3s`), sau đó gỡ tường lửa chờ `25s` để hội tụ. | **FAIL (một phần)** *(Chống split-brain: **PASS**; Hội tụ sau nối mạng: **FAIL** — xem mục 3)* |
| **TC-06** | **Mạng LAN suy hao & trễ cao (`tc netem`)** | Kiểm tra độ ổn định của UDP discovery, TLS handshake, chuyển Git bundle mTLS và logic retry tích hợp dưới điều kiện mạng Wi-Fi kém/nghẽn thật. | Kernel Linux `tc qdisc add dev eth0 root netem delay 80ms 25ms loss 5%` trên cả 4 node (ghi nhận thực tế `68` gói bị drop trên `1.317` gói). | **PASS** (`64,5s`) |
| **TC-07** | **Tường lửa chặn UDP `45454` & Manual Join** | Kiểm tra hành vi khi firewall chặn cổng discovery UDP `45454`: quá trình tự tìm kiếm phải thoát lỗi sạch (không treo/crash), chế độ `WORKSPACE_SYNC` nối tay bằng `--host`/`--pin` vẫn đồng bộ được bất chấp chặn UDP, và tự tìm lại bình thường khi mở cổng. | `iptables` DROP toàn bộ UDP `45454` (`INPUT`/`OUTPUT`) trên node D; thử `auto-join`, nối tay `join --host --pin`, sau đó `iptables -F` và chạy `branch-join`. | **PASS** |
| **TC-08** | **Đổi IPv4 của Head giữa phiên** | Kiểm tra khả năng `NetworkEnvironmentService` + `AppDiscoveryService` phát hiện đổi địa chỉ IP ngay lúc đang chạy phiên (VD: đổi adapter/DHCP cấp lại IP) mà không phải tắt phiên tạo lại. | `ip addr add 10.42.0.21/24` + `ip addr del 10.42.0.11/24` ngay trên `pc-node-a` khi Head A đang phục vụ B và C. | **PASS** |
| **TC-09** | **Chuyển quyền 2 node (`HANDOFF`) & Rút cáp ngay** | Kiểm tra cơ chế bàn giao điều phối chủ động `HANDOFF` ở phiên chỉ có 2 máy (vốn không cho phép tự bầu khi sập đột ngột), rút dây mạng Head cũ ngay sau khi bàn giao rồi cắm lại để đồng bộ `CLEAN 2/2`. | Lệnh `handoff <PinB>` từ A → B (`term #2`), lập tức `eth0 down` trên A, chỉnh sửa ở B, sau đó `eth0 up` trên A. | **PASS** |
| **TC-10** | **Xung đột nhiều máy & Tải nhị phân `5 MiB` SHA-256** | Kiểm tra quy trình phát hiện `CONFLICT` khi 2 máy sửa cùng dòng tệp `shared.txt`, Head giải quyết conflict bằng `resolve`, đồng thời xác minh tính toàn vẹn từng byte của tệp nhị phân `5 MiB` truyền qua switch L2 bằng mã băm `SHA-256`. | Node B & C sửa xung đột `shared.txt`; Node A chèn tệp nhị phân tất định `5.242.880` bytes; Guest B tải preview qua TLS. | **PASS** (`227,9 ms`, SHA-256 khớp) |

**Tổng kết thực thi sạch lần cuối (`run-cross-os-test.py` + `run-wsl-multinode-lab.py`):** **10/11 tình huống con (9/10 bộ TC) ĐẠT**, **1/10 bộ TC không đạt hoàn toàn (TC-05 — chỉ không hội tụ lại sau khi hết chia cắt trong ngưỡng 25s, phần chống split-brain vẫn đạt)**.

---

## 3. Chi tiết bằng chứng & Phân tích lỗi thực tế phát hiện được ở TC-05

### 3.1 Bằng chứng các ca PASS tiêu biểu
- **TC-01A / TC-01B:** Giao tiếp chéo Windows 11 (`192.168.1.10:59048` / `172.20.48.1:59048`) và WSL 2 Linux (`172.20.49.102:46057`) khám phá và tích hợp thành công `CLEAN 2/2`, Guest cả hai phía đều tải được preview bundle qua TLS 1.3.
- **TC-03 / TC-04:** Sau khi `ip link set eth0 down` trên Head A, 3 máy sống sót bầu ra duy nhất **Node B** ở `term #2`, bỏ chọn `feature/a` và đạt `CLEAN 3/3`. Khi cắm lại dây `eth0 up`, tiến trình Head A vẫn còn sống tự phát hiện `term #2` của B và tự hạ vai trò xuống `GUEST (term #2)` (`NETWORK ACTIVE`), sau đó ghép lại `CLEAN 4/4`.
- **TC-06:** Bộ đếm qdisc hạt nhân xác nhận `Sent 476175 bytes 1317 pkt (dropped 68, overlimits 0 requeues 0)` dưới cấu hình `delay 80ms 25ms loss 5%`; toàn bộ 4 node vẫn hoàn thành discovery, trao đổi bundle mTLS và tải preview `CLEAN 4/4` sau `64,5 giây`.
- **TC-08:** Ngay sau khi Head A đổi IP từ `10.42.0.11` sang `10.42.0.21`, B và C nhận diện địa chỉ mới trong beacon UDP và tiếp tục đồng bộ với Head A ở `term #1` tới `CLEAN 3/3`.
- **TC-10:** Guest B tải bản preview chứa `5.242.880` bytes dữ liệu nhị phân + bản sửa xung đột `shared.txt` qua TLS mTLS hết `227,9 ms`, khớp 100% mã SHA-256 `7e9a0c8ceb46ea2a...`.

*(Toàn bộ JSON kết quả thô được lưu tại [cross-os-results.json](../target/multi-node-physical-evidence/cross-os-results.json) và [wsl-lab-results.json](../target/multi-node-physical-evidence/wsl-lab-results.json).)*

### 3.2 Nguyên nhân gốc phát hiện từ TC-05 (Term-Inflation Livelock khi chia cắt mạng đối xứng)
- **Hiện tượng quan sát được:**
  - Trong `8,5s` chia cắt `2-vs-2`, cụm thiểu số `{C, D}` **không** tự bầu thành split-brain (chỉ đạt tối đa 2/4 < 3/4 phiếu) — **chỉ số an toàn split-brain đạt**.
  - Tuy nhiên ở lần chạy thứ hai TC-05 hội tụ lại thành công (`single Head C CLEAN 4/4`), còn ở lần chạy tổng hợp thứ ba TC-05 ném `AssertionError('Cluster did not converge after healing 2-vs-2 partition')`.
- **Nguyên nhân gốc trong mã nguồn `PeerCode 1.5.0` (đối chiếu trực tiếp [BranchIntegrationRuntime.java](../src/main/java/vn/peercode/runtime/BranchIntegrationRuntime.java) và [HeadElectionCoordinator.java](../src/main/java/vn/peercode/branch/HeadElectionCoordinator.java)):**
  1. Khi bị cô lập ở nửa thiểu số `{C, D}`, mỗi lượt `attemptElection()` thất bại của C hoặc D vẫn tăng `election.term` cục bộ (`term #2, #3...`), trong khi Head `A` bên cụm `{A, B}` vẫn khỏe và giữ `term #1`.
  2. Sau khi gỡ tường lửa:
     - Khi `C`/`D` gửi `REGISTER(term=2+)` tới `A`, dòng `208–210` trên `A` thấy `peerTerm > election.term()` nên trả về `STALE_TERM (term=1)` mà **không mang `headPin`** và `A` cũng chưa tự hạ vai trò.
     - Trên `C`/`D`, `followHintedLeader(response)` (dòng `339`) không chuyển theo được vì `headPin` trống và nhiệm kỳ `1 < C.term`.
     - Khi `C`/`D` thử `attemptElection()`, `A` và `B` vẫn đang liên lạc bình thường nên từ chối phiếu với lý do `LEADER_ACTIVE (term=1, headPin=A)` — `onLeaderElected(A, 1)` trên `C`/`D` cũng từ chối vì `1 < C.term`!
  3. Hệ quả là hai nửa mạng rơi vào trạng thái **kẹt nhiệm kỳ bất đối xứng (term-inflation livelock)**: cụm thiểu số mang `term` cao hơn Head đương nhiệm hợp lệ nhưng không đủ phiếu để lật Head, còn Head ở `term = 1` từ chối yêu cầu `REGISTER` của chúng.
- **Đề xuất khắc phục cho bản vá tiếp theo (`1.5.1`):** Áp dụng pha **Pre-Vote** (chỉ tăng `term` thực sự khi thăm dò trước thấy đủ đa số node đồng ý bầu, tránh cụm thiểu số làm phình `term` vô ích khi mất kết nối) hoặc cho `follower` có thể khớp lại nhiệm kỳ của Head đang hoạt động khi nhận chứng thực `LEADER_ACTIVE` kèm số lượt chạy/nhiệm kỳ hợp lệ.

---

## 4. Hướng dẫn tái lập & Kit thử nghiệm trên 2–4 laptop vật lý thật

### Chạy lại bộ test Cross-OS & 4-node WSL 2 L2 Bridge
```powershell
cd d:\Users\BT\N3_K1\DACS4\PeerCode
python scripts/multi-node-lab/run-cross-os-test.py
wsl -d Ubuntu -- bash -c "sed 's/\r$//' /mnt/d/Users/BT/N3_K1/DACS4/PeerCode/scripts/multi-node-lab/run-wsl-multinode-lab.py | python3 -"
```

### Chạy trên 2–4 laptop Windows thật qua Wi-Fi/Ethernet LAN
1. Giải nén [PeerCode-1.5.1-windows-x64.zip](../target/dist/PeerCode-1.5.1-windows-x64.zip) hoặc dùng trực tiếp thư mục repo đã build trên các laptop cùng mạng Wi-Fi (bật Private network profile & cho phép firewall UDP `45454`, TCP ephemeral).
2. Trên Laptop A (Head):
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/multi-node-lab/physical-lan-laptop-kit.ps1 -Role head -ProjectDir C:\work\demo-a -Name LaptopA -Url https://github.com/org/demo.git
   ```
3. Trên Laptop B, C, D (Guests):
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/multi-node-lab/physical-lan-laptop-kit.ps1 -Role guest -ProjectDir C:\work\demo-b -Name LaptopB -Url https://github.com/org/demo.git
   ```
4. Thực hiện kiểm tra trực tiếp các kịch bản: tắt Wi-Fi trên Laptop A (`TC-03`), bật lại Wi-Fi Laptop A (`TC-04`), gõ lệnh `handoff <pin>` trên A (`TC-09`), hoặc đổi SSID/cấp DHCP IP mới (`TC-08`).

---

## 5. Kết quả xác minh sau bản vá Pre-Vote — PeerCode 1.5.1

Sau khi bổ sung pha thăm dò `PRE_VOTE_REQUEST` và đối soát `leaderTerm` trong bản **PeerCode 1.5.1**, toàn bộ bài thử nghiệm trên Cross-OS và cụm 4 Node L2 Bridge đã được chạy lại trên bản JAR đóng gói mới:

- **Kiểm tra ổn định TC-05 (3 lần liên tiếp):** cả 3/3 lượt đều đạt (`termC=1, termD=1; healed -> single Head A CLEAN 4/4`), xác nhận hoàn toàn không còn hiện tượng phình nhiệm kỳ hay livelock sau khi gỡ tường lửa chia cắt 2-vs-2.
- **Toàn bộ bộ 10 kịch bản (11/11 tình huống con):**
  - `TC-01A` (Windows Head `192.168.1.10:50172` ↔ Linux Guest): **PASS**
  - `TC-01B` (Linux Head `172.20.49.102:38733` ↔ Windows Guest): **PASS**
  - `TC-02` (4-node L2 Bridge `pcbr0`, `A=10.42.0.11:40527`, `CLEAN 4/4`): **PASS**
  - `TC-03` (Rút dây `eth0 down` Head A → bầu `D` ở `term #2`, `CLEAN 3/3`): **PASS**
  - `TC-04` (Cắm lại `eth0 up` Head A → fencing tự hạ về `GUEST term #2`, `CLEAN 4/4`): **PASS**
  - `TC-05` (Chia cắt tường lửa 2-vs-2 `8,5s` → không split-brain, `termC=1, termD=1` → nối mạng hội tụ ngay Head `A`, `CLEAN 4/4`): **PASS**
  - `TC-06` (`tc netem delay 80ms 25ms loss 5%` → mất thật `61/1.419` gói, `CLEAN 4/4` sau `68,3s`): **PASS**
  - `TC-07` (Chặn UDP `45454` + `WORKSPACE_SYNC` manual join + mở UDP khôi phục `branch-join`): **PASS**
  - `TC-08` (Đổi IPv4 sống `10.42.0.11 → 10.42.0.21`, giữ Head A `term #1`, `CLEAN 3/3`): **PASS**
  - `TC-09` (2-node `HANDOFF A→B term #2` + rút/cắm lại cáp A, `CLEAN 2/2`): **PASS**
  - `TC-10` (Xung đột 3 node → `resolve` → `CLEAN 3/3` + truyền `5.242.880` bytes trong `258,2 ms` khớp SHA-256 `7e9a0c8ceb46ea2a...`): **PASS**
- **Tổng kết trên PeerCode 1.5.1:** **10/10 bộ test case vật lý/mạng (11/11 tình huống con) ĐẠT 100%**.
