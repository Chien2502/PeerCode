# Dependency và công cụ

JDK/build release 21; máy kiểm chứng Temurin 21.0.4+7. Maven Wrapper 3.9.9. JavaFX 21.0.4, SQLite JDBC 3.53.4.0, JGit 7.7.0.202606012155-r, JUnit Jupiter 5.10.2 được pin trong pom.xml. Maven compiler 3.13.0, Surefire 3.2.5, jar 3.4.1, dependency 3.8.1, javafx plugin 0.0.8.

App-image Windows đóng gói dependencies và JDK runtime; SQLite/JavaFX native libraries đi theo artifact Maven Windows. Package tạo trên Windows và chỉ là bản Windows x64 tương ứng runtime hiện tại. Dependency updates cần chạy lại gate; không dùng version range.

scripts/package-windows.ps1 chạy verify trước jlink/jpackage. Demo fixture dùng JGit để tạo Git repositories riêng; không sửa Git history của source project.

