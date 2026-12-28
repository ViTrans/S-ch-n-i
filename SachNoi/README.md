# Sách Nói

App Android đọc sách tiếng Việt bằng giọng có sẵn trên máy.

## Cài lên điện thoại

1. Cài Android Studio, giải nén thư mục `SachNoi`, chọn **Open** và mở thư mục đó.
2. Chờ Gradle đồng bộ xong (cần mạng ở lần đầu). Nếu Android Studio đề nghị nâng cấp Gradle plugin, có thể bỏ qua.
3. Trên điện thoại: bật **Tùy chọn nhà phát triển** và **Gỡ lỗi USB**, rồi cắm cáp.
4. Bấm **Run**. Muốn lấy file APK: menu **Build** → mục tạo APK; file nằm trong `app/build/outputs/apk/debug/`.

Yêu cầu Android 8.0 trở lên.

## Cách dùng

- Thêm sách bằng **PDF / TXT**, **Dán chữ**, **Link**, hoặc bấm Chia sẻ từ trình duyệt rồi chọn Sách Nói.
- Bấm vào một câu để nghe từ câu đó. Giữ lâu một cuốn trong danh sách để xóa.
- Để giọng hay hơn: cài **Speech Recognition & Synthesis** (Google) từ CH Play, bấm **Tải giọng** để tải tiếng Việt, rồi thử từng giọng trong **Chọn giọng**. Tốc độ khoảng 1.0–1.15x thường nghe tự nhiên.

## Giới hạn

- PDF dạng ảnh scan không đọc được (cần OCR).
- TXT phải là UTF-8 hoặc UTF-16.
- Một số trang web (cần đăng nhập, hoặc tải nội dung bằng JavaScript) sẽ không lấy được bài.
