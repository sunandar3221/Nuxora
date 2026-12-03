# Changelog Nuxora

## v1.5.9
### Perbaikan & Peningkatan
- **Perbaikan Scroll & Teks Terpotong pada Dialog**: Seluruh dialog peringatan bahaya (Tahap 1–3) dan Pengaturan Distro kini dibungkus `ScrollView` agar bisa di-scroll dengan mulus di semua ukuran layar tanpa teks terpotong.
- **Perbaikan Scroll Log Instalasi**: Kotak log instalasi pada `InstallWizardActivity` kini tidak lagi bentrok dengan scroll halaman utama.
- **Peringatan Bahaya High-Alert + Dark Humor**: Teks peringatan Bypass `/sdcard` diperbarui dengan sentuhan dark humor, tetap dilengkapi banner merah high-alert, ikon segitiga merah tanda seru, dan hitung mundur 5 detik per tahap.
- **Catatan Rilis Otomatis di GitHub Release**: Workflow CI/CD kini otomatis menampilkan rincian log update pada setiap rilis GitHub.

## v1.5.8
### Fitur Baru & Keamanan
- **Proteksi Menyeluruh Subfolder `/sdcard`**: `rm`, `rmdir`, `unlink`, `find -delete`, `rsync --delete`, dan Python kini memblokir penghapusan `/sdcard` beserta seluruh subfolder dan file di dalamnya (termasuk anti path-traversal `..`).
- **Whitelist Folder `/sdcard` per Distro**: Di **Pengaturan Distro**, pengguna dapat memilih folder tertentu di dalam `/sdcard` yang diizinkan untuk dihapus (via browser folder maupun input path manual).
- **Dialog Peringatan High-Alert + Countdown 5 Detik**: Peringatan 3 tahap dengan banner merah gelap, ikon segitiga merah tanda seru, dan hitung mundur 5 detik di setiap tahap sebelum tombol lanjut aktif.

## v1.5.7
### Perbaikan & Fitur
- **Perbaikan Bug `rm` Hang**: Wrapper `rm`, `rmdir`, `unlink`, `find`, dan `rsync` ditulis ulang dengan pure POSIX `sh` tanpa subshell `sed`/`grep` sehingga langsung selesai dan menampilkan peringatan blokir dengan cepat.
- **Pengaturan Distro & Bypass Izin Hapus `/sdcard`**: Menambahkan tombol Pengaturan Distro (ikon gear) pada setiap kartu distro beserta fitur bypass dengan peringatan bahaya 3 tahap.

## v1.5.6
### Perbaikan PRoot & Terminal
- **Perbaikan Korupsi BusyBox**: Menghapus wrapper `busybox` yang merusak `/bin/sh` & `/usr/bin/env` pada Alpine/BusyBox, serta memulihkan otomatis dari `busybox.real`.
- **Perbaikan `PROOT_TMP_DIR` & Fallback Probe**: Memindahkan `PROOT_TMP_DIR` ke luar `$ROOTFS` dan menambahkan 3-tahap probe otomatis sebelum menjalankan `proot`.
- **Terminal Tetap Terbuka Saat Error**: Sesi terminal tidak langsung menutup jika proses berhenti dengan exit code non-zero agar pesan error dapat dibaca.

## v1.5.5
### Perbaikan Keamanan & Stabilitas
- **Perbaikan Kritis Hapus Distro**: `deleteRecursive()` tidak lagi mengikuti symlink `/root/sdcard -> /sdcard` saat menghapus distro.
- **Perbaikan Service, UI & Database**: Perbaikan tombol Start/Stop distro, manajemen foreground service & WakeLock, bounds-check `TerminalActivity`, perhitungan ukuran direktori rootfs, dan penutupan `Cursor` database.
