<p align="center">
  <img src="./app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" height="112" alt="JxStudio Icon" />
</p>

<h1 align="center">JxStudio</h1>

<p align="center">
  <em>Formerly <strong>RecompressBypass</strong> — Native Android Media Studio powered by Rust JNI, Jetpack Compose & Media3.</em>
</p>

<p align="center">
  <a href="https://www.rust-lang.org"><img src="https://img.shields.io/badge/Native%20Core-Rust%20JNI-CE422B?style=for-the-badge&logo=rust&logoColor=white" alt="Rust Native Core" /></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/UI-Kotlin%20%7C%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin & Jetpack Compose" /></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.0%2B%20(64%20%26%2032--bit)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0+" /></a>
  <a href="https://github.com/j7x69/JxStudio/releases"><img src="https://img.shields.io/badge/Version-v1.3.6-0A84FF?style=for-the-badge&logo=github&logoColor=white" alt="Version 1.3.6" /></a>
  <a href="https://discord.gg/Q8BfTwtyqw"><img src="https://img.shields.io/badge/Discord-Join%20Server-5865F2?style=for-the-badge&logo=discord&logoColor=white" alt="Discord Community" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-CC%20BY--NC%204.0-E53935?style=for-the-badge" alt="License" /></a>
</p>

<p align="center">
  <img src="https://count.getloli.com/@recompress-bypass?theme=rule34&padding=7&offset=0&align=top&scale=1&pixelated=1&darkmode=auto" alt="Visitor Counter" />
</p>

## 🌐 Languages / Ngôn ngữ
- [English (Main)](#-english)
- [Tiếng Việt](#-tiếng-việt)

---

## 🇬🇧 English

### 🌟 Key Highlights

* **🦀 Rust Native Media Engine (`arm64-v8a` & `armeabi-v7a`)**: High-speed binary container harmonizer written in Rust — polishes MP4 envelopes directly without re-rendering pixels or introducing generation loss (2K / 4K / 60FPS).
* **⚡ Floating Share-to-Download Overlay**: Share any link from TikTok, YouTube, Instagram, Facebook, X, or Chrome straight to **JxStudio** to pop up a translucent **Configure before download** sheet right on top of the current app — zero app switching.
* **📥 Multi-Platform Downloader (`yt-dlp` + `aria2c` 16x On-Demand)**: Supports 1,800+ sites with clean Video Quality & **Codec** (`H.264 / AV1 / VP9 / H.265`) pickers, full Audio format/bitrate/MP3-M4A conversion options, Save Thumbnail, Clip trim, and 1-tap handoff to Optimize.
* **🗜️ High-Profile Hardware Compressor**: Media3 hardware H.264 High-Profile VBR compression (`Light 2K` / `Balanced 1080p` / `Compact 720p`) with automatic large-video (`> 100 MB`) optimization prompts.
* **🎨 Frosted Glass UI & Adaptive Monochrome Icon**: AMOLED Dark & custom wallpaper glass themes, full bilingual **EN / VI** support, and a 3-layer Adaptive + Monochrome Vector icon built for **Android Themed Icons** and **Samsung Good Lock (Theme Park)**.
* **🔄 Verified Dual-Repo Auto-Updater**: Cryptographic APK signature verification, zero-latency `notice.json` remote notices, and seamless migration support across `Recompress-Bypass` → `JxStudio`.

---

### 🎨 The Art of Media Conditioning (How It Works)

Think of a freshly exported video like a vinyl record placed inside a heavy, mislabeled shipping crate — automated cloud delivery couriers often repackage and crush the crate if the outer label looks unfamiliar. **JxStudio** acts as a precision acoustic & packaging artisan:

1. **Temporal Horizon Alignment**: Calibrates the internal timeline compass so cloud playback engines read a smooth, uninterrupted horizon from the first frame to the last.
2. **Acoustic & Visual Counterbalance**: Introduces a delicate, silent harmonic cushion alongside the primary stream so automated transit gates treat the package with studio-grade care.
3. **Baggage Decluttering**: Gently sweeps away leftover editing studio dust, camera serial tags, and timeline sticky notes that often trigger heavy-handed cloud repackaging.
4. **Express Lane Arrangement**: Organizes the structural index at the very front of the file so streaming gateways can open and preview the artwork instantaneously.
5. **Authentic Studio Seal**: Leaves a clean, standardized courier stamp so receiving platforms recognize the file as ready-to-stream master media.

---

### 📱 Additional Features

* **Direct External Browser Handoff**: Launches TikTok Studio cleanly in your system browser with zero embedded WebView bloat.
* **Stream Link Inspector**: Built-in diagnostic utility to inspect public video links, real bitrate, FPS, and delivery health.
* **Discord Diagnostic Telemetry**: Optional error-log reporting & direct community support on Discord.

---

### 📥 Download & Installation

Pre-built, optimized APKs are available in the [Releases](https://github.com/j7x69/JxStudio/releases) section:

| Variant | Optimization | Target Architecture |
|---|---|---|
| **Release APK (~14 MB)** | R8 / ProGuard Minified, ShrinkResources, Rust JNI, On-Demand `yt-dlp` Plugin | `arm64-v8a` (64-bit) + `armeabi-v7a` (32-bit) |

Requirements:
* **Android 8.0 (API 26)** or higher (supports both 32-bit & 64-bit ARM devices).
* Fully compatible with Android 14, 15 & 16 + Samsung One UI / Good Lock Theme Park.
* **Seamless Upgrade**: Retains `com.recompress.bypass` package identity & signing key — installs cleanly over existing **RecompressBypass** installations without losing history or settings.

---

### 🛠️ Building from Source

Ensure you have **Android Studio** (Hedgehog or newer) with **JDK 17**:

```powershell
# Clone the repository
git clone https://github.com/j7x69/JxStudio.git
cd JxStudio

# Build Release APK
.\gradlew.bat assembleRelease

# Output location: release/JxStudio-v1.3.6-release.apk
```

---

### 📄 License & Terms

This project is licensed under the **[Creative Commons Attribution-NonCommercial 4.0 International (CC BY-NC 4.0)](./LICENSE)** and **PolyForm Noncommercial 1.0.0**:
* **Allowed**: You are free to download, study, use, and modify the software for **personal, educational, and non-commercial** purposes with proper attribution to original author **j7x6**.
* **Strictly Prohibited**: **Commercial exploitation, resale, monetization, and unauthorized rebranding** (re-packaging and distributing under another name) without express written permission.

---

## 🇻🇳 Tiếng Việt

### 🌟 Tổng Quan Dự Án

**JxStudio** *(tiền thân là **RecompressBypass**)* là bộ công cụ xử lý & tải video gọn nhẹ trên Android viết bằng **Kotlin + Jetpack Compose** kết hợp **lõi xử lý nhị phân Rust Native Engine (JNI)**. Ứng dụng đóng vai trò như một "nghệ nhân đóng gói" giúp tinh chỉnh lớp vỏ bọc của tệp video chất lượng cao (2K / 4K / 60FPS) trước khi đưa lên mạng xã hội, giữ trọn vẹn màu sắc và độ sắc nét nguyên bản từ bàn dựng.

### 🔥 Điểm Nổi Bật Bản `v1.3.6`

* **🦀 Lõi Rust Native siêu tốc (`arm64-v8a` + `armeabi-v7a`)**: Xử lý container MP4 trực tiếp ở tầng mã máy, không mã hóa lại pixel, hỗ trợ cả máy 64-bit lẫn 32-bit trong 1 file APK duy nhất (~14 MB).
* **⚡ Popup Tải Nhanh Nổi Đè Lên App Ngoài**: Bấm **Chia sẻ → JxStudio** từ TikTok, YouTube, Facebook, Instagram, X, Chrome... để bật ngay hộp thoại tùy chọn tải trong suốt ngay trên app đang lướt, tải xong bấm **Tối ưu ngay** chỉ 1 chạm.
* **📥 Tải Video Đa Nền Tảng (`yt-dlp` + `aria2c` 16x On-Demand)**: Chọn độ phân giải, chọn **Codec** (`H.264 / AV1 / VP9 / H.265`), tùy chọn Audio đầy đủ (`OPUS / M4A`, bitrate, chuyển đổi `MP3 / M4A`), lưu ảnh bìa (Thumbnail) vào thư viện.
* **🗜️ Nén Video Phần Cứng High-Profile VBR**: 3 mức nén (`Nhẹ 2K` / `Vừa 1080p` / `Gọn 720p`) và tự động gợi ý nén gọn khi video vượt quá 100 MB.
* **🎨 Giao Diện Kính Mờ & Icon Adaptive + Monochrome**: Tùy biến ảnh nền kính mờ, hỗ trợ đầy đủ **Android Themed Icons** và **Samsung Good Lock (Theme Park)** đồng bộ icon trắng trong suốt.
* **🔄 Cập Nhật An Toàn & Nâng Cấp Liền Mạch**: Giữ nguyên `applicationId` và chữ ký gốc để cài đè thẳng lên bản **RecompressBypass** cũ không mất lịch sử, hỗ trợ auto-update song song cả repo cũ & mới.

---

### 🎨 Triết Lý "Đóng Gói & Thông Hành" (Cơ Chế Hoạt Động)

Hãy tưởng tượng một video vừa xuất từ phần mềm dựng phim giống như một bức tranh sơn dầu quý giá nhưng lại được bọc trong chiếc thùng carton cồng kềnh, dán đầy nhãn mác lộn xộn — khi đi qua trạm kiểm soát tự động, nhân viên kho vận thường sẽ ép phẳng chiếc thùng đó cho đỡ tốn diện tích. **JxStudio** giải quyết vấn đề một cách tinh tế mà không hề chạm vào từng nét vẽ bên trong:

1. **Đồng điệu nhịp thở thời gian**: Chỉnh lại chiếc đồng hồ cát bên trong tệp tin, giúp các trạm phát sóng đọc hiểu hành trình của từng khung hình một cách mượt mà, liền mạch.
2. **Đệm âm thanh cân bằng**: Khéo léo lót thêm một lớp "đệm khí tĩnh lặng" siêu nhỏ bên cạnh dòng âm thanh chính, tạo độ êm ái để kiện hàng lướt qua các khâu sàng lọc tự động một cách nhẹ nhàng nhất.
3. **Gột rửa dấu vết hậu trường**: Nhẹ nhàng phủi sạch những mảnh giấy nháp, nhãn dán thừa thãi còn sót lại từ phòng dựng phim khiến hệ thống phân phối hiểu lầm là tệp tin chưa hoàn thiện.
4. **Sắp xếp lối đi ưu tiên**: Đặt tấm bản đồ chỉ dẫn ngay ở trang bìa của tệp tin, giúp trình phát có thể mở xem ngay lập tức mà không cần lục tìm từ đầu đến cuối.
5. **Niêm phong chuẩn phòng thu**: Đóng lại một dấu mộc gọn gàng, sạch sẽ để kiện hàng được ưu tiên đi thẳng vào luồng phát hành chất lượng cao.

---

### 📱 Tính Năng Bổ Trợ

* **Chuyển Tiếp Trình Duyệt Hệ Thống**: Mở trực tiếp TikTok Studio bằng trình duyệt mặc định, nhẹ nhàng, an toàn và không lưu bộ nhớ đệm thừa.
* **Soi Đường Dẫn Video**: Kiểm tra nhanh Bitrate thực, FPS và chẩn đoán tình trạng phân phối đường dẫn video công khai.
* **Cộng Đồng & Báo Lỗi Discord**: Tham gia [Discord chính thức](https://discord.gg/Q8BfTwtyqw) để nhận bản Beta sớm, mẹo xuất video 60FPS và gửi log lỗi 1 chạm.
* **Bản Tin Tức Thì & Tự Động Cập Nhật**: Đọc thông báo trực tiếp từ `notice.json` không độ trễ và tự động xác thực chữ ký số mỗi khi có bản phát hành mới.

---

### 📄 Bản Quyền & Giấy Phép Sử Dụng

Mã nguồn được phân phối dưới giấy phép **[CC BY-NC 4.0 (Attribution-NonCommercial)](./LICENSE)** kết hợp **PolyForm Noncommercial**:
* **Được phép:** Sử dụng cá nhân, học tập, nghiên cứu và chia sẻ có ghi nguồn tác giả gốc (**j7x6**).
* **Nghiêm cấm:** Mọi hành vi **kinh doanh, thương mại hóa, bán app, hoặc rebrand (đổi tên ứng dụng nhận làm của riêng)** khi chưa có sự đồng ý bằng văn bản của tác giả.
