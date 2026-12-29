<div align="center">

# Nuxora

### Run Linux on Android — Seamlessly, Privately, and Without Root

[![Latest Release](https://img.shields.io/github/v/release/sunandar3221/Nuxora?color=blue&label=Latest%20Version&logo=github)](https://github.com/sunandar3221/Nuxora/releases/latest)
[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B-green.svg)](https://github.com/sunandar3221/Nuxora)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://www.gnu.org/licenses/gpl-3.0)
[![Architecture](https://img.shields.io/badge/Architecture-ARM64%20%7C%20ARMv7%20%7C%20x86__64-orange.svg)](https://github.com/sunandar3221/Nuxora)

[**Download Signed APK (v1.7.1)**](https://github.com/sunandar3221/Nuxora/releases/download/v1.7.1/Nuxora-v1.7.1-signed.apk) • [**Changelog**](CHANGELOG.md) • [**Semua Rilis**](https://github.com/sunandar3221/Nuxora/releases)

---

</div>

## 📖 Tentang Nuxora

**Nuxora** adalah aplikasi Android open-source yang memungkinkan Anda menginstal dan menjalankan distribusi Linux lengkap (Ubuntu, Debian, Kali Linux, Parrot OS, Alpine Linux, Arch Linux, Fedora, openSUSE, Void Linux, dan CentOS Stream) langsung di perangkat Android tanpa memerlukan akses **ROOT**.

Nuxora dirilis secara terbuka di bawah lisensi **GNU General Public License v3 (GPLv3)**.

---

## ✨ Fitur Utama

- 🚀 **Tanpa Akses Root (PRoot)**: Jalankan distro Linux di Android 7.0 hingga Android 14+ dengan hak akses root tersimulasi secara penuh.
- ⚡ **Dukungan Root Mode (Chroot)**: Untuk perangkat yang sudah di-root, tersedia mode Chroot native berkecepatan tinggi.
- 📱 **Sidebar Panel Ala Termux**:
  - Geser dari kiri ke kanan untuk membuka drawer menu terminal.
  - Buat dan beralih antarsesi distro dengan cepat (*multi-session*).
  - Kelola sesi terminal aktif secara independen.
- 🔍 **Terminal Fleksibel**:
  - Tombol keyboard tambahan (ESC, TAB, CTRL, ALT, tombol panah, dll.).
  - Tombol pembersih layar (*Clear Terminal*) lengkap dengan pembersihan buffer transcript.
  - Pengaturan ukuran font langsung (Pinch-to-zoom atau melalui drawer).
  - Navigasi kembali ke beranda aplikasi tanpa menghentikan proses Linux di latar belakang.
- 📁 **Akses Penyimpanan Luas, Proteksi `/sdcard` & Shizuku Bridge**:
  - Mount otomatis direktori `/sdcard` dengan proteksi penuh terhadap penghapusan `/sdcard` beserta seluruh subfoldernya (`rm`, `rmdir`, `unlink`, `find -delete`, `rsync --delete`, dan Python).
  - **Whitelist Folder `/sdcard`** per distro di Pengaturan Distro untuk memilih folder tertentu yang boleh dihapus.
  - **Bypass Izin Hapus `/sdcard`** dengan peringatan 3 tahap (cooldown 15 detik/tahap) dan **Auto-Expire 3 hari** jika tidak ada aktivitas hapus `/sdcard`.
  - **Shizuku Bridge Otomatis** untuk mengakses `/sdcard/Android/data`, `/sdcard/Android/obb`, dan folder terbatas Shizuku langsung dari terminal Linux (`cd`, `ls`, `cat`, `cp`, `mv`, `nano`, `shizuku`, `rish`, dll.) maupun pemilih folder di Pengaturan Distro pada Android 11–16.
- 👋 **Onboarding Pertama Kali (3 Tab)**: Halaman perkenalan penuh, Syarat & Ketentuan (ToS), serta informasi Lisensi GPLv3 & Pengembang saat pertama kali membuka aplikasi.
- 🔔 **Background Service & Notifikasi**: Sesi terminal dan proses instalasi tetap berjalan di latar belakang tanpa terbunuh oleh sistem Android.
- 🛠️ **Dukungan Distro Lengkap**: Ubuntu, Debian, Kali Linux, Parrot OS, Alpine Linux, Arch Linux, Fedora, openSUSE, Void Linux, dan CentOS Stream.

---

## 📥 Unduh & Instalasi

Unduh rilis APK terbaru (**v1.7.1**) melalui GitHub Releases (lihat rincian perubahan di [CHANGELOG.md](CHANGELOG.md)):

| Berkas | Versi | Status | Lisensi | Tautan Unduh |
| :--- | :--- | :--- | :--- | :--- |
| **Nuxora-v1.7.1-signed.apk** | `1.7.1` | Signed (Rekomendasi, Siap Pasang) | GPLv3 | [Download Signed APK](https://github.com/sunandar3221/Nuxora/releases/download/v1.7.1/Nuxora-v1.7.1-signed.apk) |
| **Nuxora-v1.7.1-debug.apk** | `1.7.1` | Debug | GPLv3 | [Download Debug APK](https://github.com/sunandar3221/Nuxora/releases/download/v1.7.1/Nuxora-v1.7.1-debug.apk) |
| **Nuxora-v1.7.1-unsigned.apk** | `1.7.1` | Unsigned | GPLv3 | [Download Unsigned APK](https://github.com/sunandar3221/Nuxora/releases/download/v1.7.1/Nuxora-v1.7.1-unsigned.apk) |

### Cara Pasang:
1. Unduh file `.apk` di atas.
2. Buka berkas APK di HP Android Anda dan izinkan instalasi dari sumber tidak dikenal (*Unknown Sources*).
3. Buka **Nuxora**, pilih distro favorit Anda, lalu klik **Pasang Distro**.
4. Sesi terminal siap digunakan!

---

## 🛡️ Lisensi & Keterangan Open Source

Nuxora adalah proyek perangkat lunak bebas dan sumber terbuka (*Free and Open Source Software*):

- **Nuxora Application**: Berlisensi di bawah **GNU General Public License v3.0 (GPLv3)**. Silakan baca file [LICENSE](LICENSE) untuk ketentuan lengkapnya.
- **Terminal Emulator Component**: Diadaptasi dari proyek Termux berlisensi **Apache License 2.0**.
- **Shizuku Integration**: Berlisensi di bawah **Apache License 2.0** (Kredit: Rikka / Shizuku Project).
- **PRoot Backend**: Berlisensi di bawah **GNU General Public License v2.0+ (GPL-2.0-or-later)**.

---

## 👥 Pengembang / Credits

- **sunandar3221** ([GitHub](https://github.com/sunandar3221))
- **wellkops** ([GitHub](https://github.com/wellkops))

---

<div align="center">
<sub>Dikembangkan dengan ❤️ untuk komunitas Linux & Android Open Source.</sub>
</div>
