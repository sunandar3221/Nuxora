# Changelog Nuxora

## v1.7.2
### Perbaikan Kritis Crash Bionic `PT_TLS` (`nuxora-shizuku`) pada ARM64 & ARM32
- **Perataan Segmen TLS 64-Byte (`proot-patch/nuxora_shizuku.c`)**: Mengatasi error `executable's TLS segment is underaligned: alignment is 8 (skew 0), needs to be at least 64 for ARM64 Bionic (Aborted)` (dan batas 32-byte pada ARM32) saat membuka `/sdcard/Android/data` atau `/sdcard/Android/obb` melalui Shizuku. Menambahkan seksi `SHF_TLS` (`.tdata.nuxora_align`) ber-alignment 64 byte sehingga linker menghasilkan segmen `PT_TLS` dengan `p_align >= 64` dan `skew == 0`.
- **Verifikasi Ketat ELF `PT_TLS` & Tes QEMU 4-ABI di CI (`build-proot.sh` & `build-apk.yml`)**: Mengganti pengecekan lama yang hanya menguji `x86_64` menjadi verifikasi header ELF `PT_TLS` (`p_align >= 64`, `skew == 0`, `p_vaddr % 64 == 0`, tanpa `PT_INTERP`) serta tes eksekusi nyata dan E2E protokol `NXSZ` v1 di seluruh 4 arsitektur (`arm64-v8a` via `qemu-aarch64`, `armeabi-v7a` via `qemu-arm`, `x86_64` native, dan `x86` via `qemu-i386`).
- **Upgrade Binary Atomik & Fallback Otomatis ke Python (`ScriptGenerator.java`)**: Menyalin `nuxora-shizuku` secara atomik melalui file sementara (`.tmp` + `renameTo`) saat ukuran atau waktu modifikasi berbeda agar aman dari pembaruan versi, serta otomatis beralih ke `nuxora_shizuku_client.py` jika eksekusi binary gagal dengan kode `126`, `127`, atau `>= 128` (selain `SIGINT` `130` dan `SIGPIPE` `141`).
- **Hardening `PATH` pada `ShizukuBridgeServer.java`**: Memastikan eksekusi perintah Shizuku (`MODE_EXEC`) selalu mengekspor `PATH="/system/bin:/system/xbin:/vendor/bin:/sbin:$PATH"` lewat `/system/bin/sh -c` agar kompatibel di ROM OEM dengan `PATH` minimal.
- **Auto-Upgrade Komponen PRoot (`v1.7.2-nuxora-guard`)**: Aplikasi otomatis memperbarui binary PRoot dan `nuxora-shizuku` saat terminal dibuka.

## v1.7.1
### Perbaikan Kritis Izin Shizuku (`Android/data`, `Android/obb` & Folder Terbatas)
- **Shizuku Bridge IPC Terautentikasi (`ShizukuBridgeServer` + `nuxora-shizuku`)**: Mengatasi error `Permission denied` saat membuka `/sdcard/Android/data`, `/sdcard/Android/obb`, dan folder lain yang dibatasi Scoped Storage Android 11–16 meskipun izin Shizuku sudah diberikan. Permintaan file diteruskan secara aman lewat socket loopback (`127.0.0.1`) bertoken acak ke proses Shizuku (`UID 2000` ADB shell atau `UID 0` root) tanpa menabrak isolasi SELinux MCS rootfs.
- **Client Statis Zero-Dependency (`proot-patch/nuxora_shizuku.c`)**: Dikompilasi secara statis (`-static`, tanpa `PT_INTERP`) untuk 4 arsitektur (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) agar berjalan mulus di semua distro Linux (glibc maupun musl), lengkap dengan fallback client Python (`nuxora_shizuku_client.py`).
- **Navigasi & Perintah Terminal Transparan**:
  - Mendukung `cd` & `pwd` virtual ke `/sdcard/Android/data`, `/sdcard/Android/obb`, `/data/local/tmp`, dan folder terbatas Shizuku lainnya (dengan indikator `[shizuku]` di prompt).
  - Menambahkan wrapper otomatis di `/usr/local/bin/` untuk `ls`, `cat`, `head`, `tail`, `cp` (lintas batas Linux ↔ Shizuku termasuk `-r`/`tar`), `mkdir`, `touch`, `stat`, `du`, `chmod`, `nano`, `vi`, `vim`, serta perintah langsung **`shizuku`** dan **`rish`**.
  - Mengintegrasikan fallback Shizuku pada `rm`, `rmdir`, `unlink`, `mv`, dan `find` **tanpa melemahkan proteksi hapus `/sdcard`** (pengecekan whitelist & bypass auto-expire 3 hari tetap dijalankan pertama kali, termasuk path relatif di dalam `NUXORA_SHIZUKU_PWD`).
  - Memastikan `NUXORA_SHIZUKU_PORT` tidak diekspor pada mode Root (Chroot) agar proteksi mount `ro,bind` kernel tetap utuh.
- **Browser Folder `/sdcard` di Pengaturan Distro**: `InstalledDistrosFragment` kini otomatis memakai Shizuku di background thread untuk menampilkan isi subfolder `/sdcard/Android/data` dan `/sdcard/Android/obb` saat `listFiles()` diblokir Android.
- **Peningkatan Info & Optimasi `ShizukuHelper`**: Menjalankan `chmod /data/media/0` hanya jika Shizuku berstatus Root (`UID 0`), menampilkan status UID Shizuku (`Root UID 0` / `ADB Shell UID 2000`) & status Shizuku Bridge di halaman Pengaturan.
- **Auto-Upgrade Komponen PRoot (`v1.7.1-nuxora-guard`)**: Aplikasi otomatis memperbarui paket PRoot saat terminal dibuka untuk menyertakan binary `nuxora-shizuku`.

## v1.7.0
### Tanda Tangan APK Permanen & CI/CD
- **Signing APK Otomatis via GitHub Secrets**: Menambahkan keystore rilis RSA 4096-bit (PKCS12) di GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) agar semua rilis APK berikutnya memakai tanda tangan yang konsisten dan bisa diperbarui tanpa uninstall.
- **Verifikasi & Keamanan Workflow GitHub Actions**: Memperkeras `.github/workflows/build-apk.yml` dengan `concurrency`, pewarisan secret lewat `env:`, penandatanganan skema **v1/v2/v3**, fail-fast jika secret rilis hilang, cleanup keystore otomatis (`trap`), serta verifikasi `apksigner verify --print-certs`.
- **Bersihkan `local.properties` dari Repositori**: Menghapus `local.properties` yang sebelumnya ikut ter-track di git agar build selalu memakai `$ANDROID_HOME`.

### Perbaikan Bug Kritis & Stabilitas
- **Kompatibilitas Android 7.0–7.1 (API 24–25)**: Mengganti seluruh penggunaan `java.nio.file.Files`/`Paths` dengan helper `android.system.Os` di `DeviceUtils`, `ExtractionHelper`, `PRootManager`, `ScriptGenerator`, `InstallManager`, `InstalledDistrosFragment`, dan `SettingsFragment`, serta mengganti atribut XML API 26 (`paddingHorizontal`/`layout_marginVertical`).
- **Perbaikan `ExtractionHelper`**: Menutup kebocoran stream saat gagal mendeteksi kompresi, mengaktifkan multi-stream gzip, memperbaiki pengecekan Zip-Slip leksikal tanpa mengikuti symlink rootfs, serta memperbaiki fallback hardlink menjadi copy file atau symlink relatif (bukan path absolut host).
- **Perbaikan Alur Instalasi & Wizard**: Mereset status `InstallManager` saat membuka wizard distro baru atau setelah masuk terminal, mengaktifkan kembali seluruh kontrol saat error, menyimpan status sukses `install-extras` hanya jika exit code `0`, menghapus sisa file rootfs/arsip saat instalasi gagal, serta menghapus skrip sementara `setup-user` yang menyimpan password plaintext.
- **Perbaikan Pengaturan Mount `/sdcard` & UI**: Tidak lagi memaksa `mountSdcard` aktif saat pengguna sudah mematikannya, memperbaiki pembaruan teks status auto-expire bypass secara real-time, menangani `listFiles() == null`, memeriksa `NO_POSITION` pada adapter, meneruskan izin URI persisten pada distro kustom, dan membungkus fallback browser VNC dengan `try-catch`.
- **Pencegahan ANR & Crash Layanan**: Memindahkan `DeviceUtils.isRootAvailable()`, pembersihan cache, dan `ChrootManager.stopChroot()` ke background thread, menambahkan timeout 5 detik pada eksekusi `su` & Shizuku (dengan redirection output), mengubah `LinuxService` ke `START_NOT_STICKY`, membungkus `startForegroundService`, serta menambahkan izin `VIBRATE`.
- **Keamanan & Kompatibilitas Distro**: Mencegah distro bawaan mengunduh rootfs arsitektur yang salah, mem-parsing `ExecutionMode` secara aman, menambahkan fallback deteksi `/bin/env` dan unmount whitelist subfolder pada mode Chroot, melakukan `shellSingleQuote` pada `USERNAME`/`PASSWORD`/`GROUPS`, memperbaiki exit code `rm` campuran, menambahkan guard destinasi `rename` pada Node.js & Python, serta menambahkan auto-expire 3 hari pada guard Perl.
- **Hardening PRoot (`v1.7.0-nuxora-guard`)**: Menambahkan perlindungan `/data/media/0`, pencegatan syscall `PR_creat`, `PR_ftruncate`, dan `PR_ftruncate64` via `/proc/<pid>/fd/<fd>`, serta memakai timestamp 64-bit (`long long`) yang aman untuk arsitektur 32-bit.
- **Sinkronisasi PRoot & User-Agent**: Menyinkronkan `PRootManager.ensureProotBinary()` agar tidak terjadi unduhan ganda bersamaan dan memperbarui `User-Agent` dinamis sesuai `BuildConfig.VERSION_NAME`.

## v1.6.6
### Tampilan & Katalog
- **Logo Resmi Distro Format WebP**: Mengganti seluruh 10 logo distro di katalog, daftar distro terpasang, wizard instalasi, dan drawer terminal menggunakan **logo resmi asli** masing-masing distro yang dikompresi ke format **WebP transparan (`192x192`)** agar tajam namun tetap super ringan (~2–5 KB per ikon).

## v1.6.5
### Tampilan & Katalog
- **Logo Khusus untuk Seluruh 10 Distro di Katalog**: Menambahkan ikon vektor khas masing-masing distro (**Ubuntu**, **Debian**, **Kali Linux**, **Alpine Linux**, **Arch Linux**, **Fedora Linux**, **openSUSE Leap**, **Parrot OS**, **Void Linux**, dan **CentOS Stream**) menggantikan ikon centang generik.
- **Tampil Konsisten di Semua Halaman**: Logo distro kini muncul di **Katalog Distro**, daftar **Distro Terpasang**, **Install Wizard**, serta **Drawer Terminal**.
- **Ikon Baru untuk Custom Distro (`ic_distro_generic`)**: Mengganti ikon centang lama menjadi ikon terminal Linux (`>_`) untuk distro kustom/lokal.

## v1.6.4
### Perbaikan Minor
- **Hilangkan Warning Linker Android (`unable to normalize "RIGIN"`)**: Menghapus flag `-Wl,-rpath,\$ORIGIN` yang sebelumnya terpotong oleh variabel `make` saat kompilasi PRoot (library `libtalloc.so.2` sudah dimuat lewat `LD_LIBRARY_PATH`), sehingga tampilan terminal saat dibuka kini 100% bersih tanpa warning linker.

## v1.6.3
### Proteksi Syscall-Level di Source Code PRoot (Anti-Bypass Total)
- **Patch Langsung di Source Code PRoot (`nuxora_sdcard_guard.c`)**: Memodifikasi `termux/proot` (`src/syscall/enter.c`) dan mengompilasinya otomatis lewat GitHub Actions (Android NDK) untuk seluruh arsitektur (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).
- **Blokir di Level `ptrace` / Syscall Sebelum Menyentuh Kernel**: Mencegat langsung syscall `unlink`, `unlinkat`, `rmdir`, `rename`, `renameat`, `renameat2`, `truncate`, `truncate64`, serta `open`/`openat`/`openat2` dengan flag `O_TRUNC` terhadap path host `/storage/emulated/0`, `/sdcard`, `/mnt/sdcard`, `/storage/self/primary`, dan `/storage/*` dengan mengembalikan `-EACCES`.
- **Mustahil Ditembus Metode Apa Pun**: Binary C/C++/Rust/Go statis, assembly syscall langsung, `rm`, `mv`, `dd`, `> file`, `truncate`, `busybox`, Python `-S`, Node.js, Perl, PHP, symlink, maupun path traversal `..` semuanya otomatis ditahan di level PRoot.
- **Tetap Mendukung Whitelist Folder & Auto-Expire Bypass 3 Hari**: PRoot membaca langsung `/etc/.nuxora_allowed_sdcard_paths` dan `/etc/.nuxora_bypass_sdcard_delete` beserta timer kedaluwarsa 3 hari.
- **Auto-Upgrade Binary PRoot**: Aplikasi otomatis memperbarui binary PRoot lama ke versi hardened `v1.6.3-nuxora-guard` saat terminal dibuka.

## v1.6.2
### Perbaikan Keamanan Kritis (Anti-Bypass Hapus `/sdcard`)
- **Resolusi Path Kanonis (Anti Symlink & Traversal `..`)**: Proteksi kini meresolve `readlink -f` / `realpath` pada target dan parent directory, sehingga trik `ln -s /sdcard/DCIM /tmp/x && rm /tmp/x/foto.jpg`, `rm /tmp/../sdcard/file`, serta `/storage/self/primary/...` & `/storage/*` seluruhnya ikut diblokir.
- **Sembunyikan Binary Asli di Luar `PATH`**: Binary asli (`rm`, `rmdir`, `unlink`, `mv`, `find`, `rsync`, `shred`, `truncate`, `dd`) dipindahkan ke `/usr/lib/.nuxora_bin/` (dan memigrasikan `*.real` lama) agar tidak bisa dipanggil langsung lewat `/usr/bin/rm.real`.
- **Perluasan Proteksi CLI & BusyBox**: Menambahkan wrapper untuk **`mv`**, **`shred`**, **`truncate`**, **`dd`**, **`find -exec/-execdir/-ok`**, serta wrapper aman `/usr/local/bin/busybox` (memblokir `busybox rm/rmdir/unlink/mv/find/shred/truncate/dd` tanpa merusak `/bin/sh` Alpine).
- **Proteksi Runtime Bahasa Pemrograman**:
  - **Python**: Menggunakan `os.path.realpath`, menambah hook `os.truncate` & `pathlib.Path.unlink/rmdir`, serta wrapper `python`/`python3` yang mencegah flag `-S`/`-I`/`-E` melewati `sitecustomize.py`.
  - **Node.js**: Menambahkan preload guard `/usr/local/lib/nuxora_node/guard.js` yang memblokir `fs.unlink*`, `fs.rm*`, `fs.rmdir*`, `fs.rename*`, `fs.truncate*`, dan `fs.promises.*`.
  - **Perl**: Menambahkan modul `NuxoraGuard.pm` yang memblokir `CORE::GLOBAL::unlink/rmdir/rename`.
- **Kernel Read-Only Bind Mount (Mode Root / Chroot)**: Pada mode Chroot, `/sdcard` dan `/storage` kini di-mount **Read-Only (`remount,ro,bind`)** di level kernel Linux (mustahil dihapus dengan metode apa pun), dan hanya folder Whitelist yang di-mount Read-Write.

## v1.6.1
### Perbaikan & Peningkatan
- **Bersihkan `/root/install-extras.sh` Otomatis**: File `install-extras.sh` di `/root/` kini hanya muncul apabila opsi *Pasang Paket Tambahan Otomatis* tidak diaktifkan saat instalasi (dan otomatis dihapus setelah paket tambahan selesai dipasang).
- **Desain Logo Nuxora Baru (Bulat Modern)**: Logo Nuxora diubah dari bentuk kotak tajam menjadi bentuk lingkaran modern dengan ring cyan dan simbol terminal `>_`.
- **Cooldown Peringatan Bypass 15 Detik**: Hitung mundur keamanan pada setiap tahap peringatan Bypass `/sdcard` dinaikkan dari 5 detik menjadi **15 detik** per tahap (total 45 detik untuk 3 tahap).

## v1.6.0
### Fitur Baru
- **Halaman Perkenalan Pertama Kali (Onboarding 3 Tab)**: Saat pertama kali membuka Nuxora, pengguna disambut layar onboarding penuh (bukan popup) dengan tombol **Kembali** & **Selanjutnya**:
  - **Tab 1 — Perkenalan**: Pengenalan ekosistem Linux PRoot/Chroot, terminal PTY multi-sesi, dan proteksi `/sdcard`.
  - **Tab 2 — Syarat & Ketentuan (ToS)**: Penjelasan lengkap termasuk disclaimer bahwa Nuxora tidak bertanggung jawab atas kehilangan data jika Bypass `/sdcard` diaktifkan, kebijakan auto-expire 3 hari, dan etika penggunaan (dengan checkbox persetujuan wajib).
  - **Tab 3 — Lisensi & Pengembang**: Penjelasan lisensi **GNU GPL v3.0**, pengembang **sunandar3221**, link profil GitHub, serta link repositori resmi Nuxora.
- **Auto-Expire Bypass `/sdcard` Otomatis (3 Hari)**: Jika Bypass Izin Hapus `/sdcard` aktif namun tidak ada aktivitas penghapusan di `/sdcard` selama **3 hari berturut-turut**, bypass otomatis kedaluwarsa (mati sendiri) baik dari sisi Linux wrapper/Python maupun aplikasi Android, dan sisa waktu tampil di Pengaturan Distro.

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
