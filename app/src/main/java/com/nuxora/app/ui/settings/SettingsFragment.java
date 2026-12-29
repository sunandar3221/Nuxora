package com.nuxora.app.ui.settings;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.nuxora.app.BuildConfig;
import com.nuxora.app.R;
import com.nuxora.app.utils.DeviceUtils;
import com.nuxora.app.utils.ShizukuHelper;
import com.nuxora.app.utils.StoragePermissionHelper;
import com.nuxora.app.utils.UpdateChecker;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import rikka.shizuku.Shizuku;

import java.io.File;

public class SettingsFragment extends Fragment {

    public static final String PREFS_NAME = "nuxora_prefs";
    public static final String PREF_WAKELOCK = "pref_wakelock";

    private TextView tvStorageStatus;
    private MaterialButton btnRequestStorage;
    private TextView tvShizukuStatus;
    private MaterialButton btnPairShizuku;
    private MaterialButton btnGrantStorageShizuku;

    private final Shizuku.OnBinderReceivedListener onBinderReceivedListener = () -> {
        if (isAdded()) {
            requireActivity().runOnUiThread(this::updateShizukuStatus);
        }
    };

    private final Shizuku.OnBinderDeadListener onBinderDeadListener = () -> {
        if (isAdded()) {
            requireActivity().runOnUiThread(this::updateShizukuStatus);
        }
    };

    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            (requestCode, grantResult) -> {
                if (requestCode == ShizukuHelper.SHIZUKU_PERMISSION_REQUEST_CODE) {
                    if (isAdded()) {
                        requireActivity().runOnUiThread(() -> {
                            updateShizukuStatus();
                            if (ShizukuHelper.hasShizukuPermission()) {
                                ShizukuHelper.grantStoragePermissionsViaShizukuAsync(requireContext(), (success, msg) -> {
                                    if (isAdded()) {
                                        requireActivity().runOnUiThread(this::updateStorageStatus);
                                    }
                                });
                            }
                        });
                    }
                }
            };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_settings, container, false);

        TextView tvSettingArch = view.findViewById(R.id.tvSettingArch);
        TextView tvSettingRoot = view.findViewById(R.id.tvSettingRoot);
        MaterialSwitch switchWakeLock = view.findViewById(R.id.switchWakeLock);
        MaterialButton btnClearCache = view.findViewById(R.id.btnClearCache);

        tvStorageStatus = view.findViewById(R.id.tvStorageStatus);
        btnRequestStorage = view.findViewById(R.id.btnRequestStorage);

        tvShizukuStatus = view.findViewById(R.id.tvShizukuStatus);
        btnPairShizuku = view.findViewById(R.id.btnPairShizuku);
        btnGrantStorageShizuku = view.findViewById(R.id.btnGrantStorageShizuku);

        String arch = DeviceUtils.getNormalizedArch();
        tvSettingArch.setText(getString(R.string.setting_device_arch, arch));

        tvSettingRoot.setText(getString(R.string.setting_root_status, "Memeriksa..."));
        new Thread(() -> {
            boolean rootAvailable = DeviceUtils.isRootAvailable();
            if (isAdded()) {
                requireActivity().runOnUiThread(() -> {
                    if (isAdded()) {
                        tvSettingRoot.setText(getString(R.string.setting_root_status,
                                rootAvailable ? getString(R.string.root_available) : getString(R.string.root_unavailable)));
                    }
                });
            }
        }).start();

        SharedPreferences prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        switchWakeLock.setChecked(prefs.getBoolean(PREF_WAKELOCK, true));
        switchWakeLock.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(PREF_WAKELOCK, isChecked).apply();
        });

        btnClearCache.setOnClickListener(v -> {
            final Context appCtx = requireContext().getApplicationContext();
            btnClearCache.setEnabled(false);
            new Thread(() -> {
                clearDirectory(appCtx.getCacheDir());
                File extCache = appCtx.getExternalCacheDir();
                if (extCache != null) clearDirectory(extCache);
                if (isAdded()) {
                    requireActivity().runOnUiThread(() -> {
                        if (isAdded()) {
                            btnClearCache.setEnabled(true);
                            Toast.makeText(requireContext(), "Berkas sementara berhasil dibersihkan.", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }).start();
        });

        btnRequestStorage.setOnClickListener(v -> {
            StoragePermissionHelper.requestStoragePermission(requireActivity());
        });

        btnPairShizuku.setOnClickListener(v -> {
            if (!ShizukuHelper.isShizukuInstalledAndRunning()) {
                Toast.makeText(requireContext(), "Layanan Shizuku tidak aktif atau belum terpasang di perangkat. Pastikan Shizuku berstatus 'Running' di aplikasi Shizuku.", Toast.LENGTH_LONG).show();
                return;
            }
            if (ShizukuHelper.hasShizukuPermission()) {
                Toast.makeText(requireContext(), "Shizuku sudah terhubung dan izin aktif!", Toast.LENGTH_SHORT).show();
            } else {
                ShizukuHelper.requestShizukuPermission();
            }
            updateShizukuStatus();
        });

        btnGrantStorageShizuku.setOnClickListener(v -> {
            if (!ShizukuHelper.hasShizukuPermission()) {
                Toast.makeText(requireContext(), "Izin Shizuku belum diberikan. Silakan hubungkan Shizuku terlebih dahulu.", Toast.LENGTH_LONG).show();
                return;
            }
            btnGrantStorageShizuku.setEnabled(false);
            Toast.makeText(requireContext(), "Menerapkan konfigurasi penyimpanan & Scoped Storage bypass via Shizuku...", Toast.LENGTH_SHORT).show();
            ShizukuHelper.grantStoragePermissionsViaShizukuAsync(requireContext(), (success, message) -> {
                if (isAdded()) {
                    requireActivity().runOnUiThread(() -> {
                        btnGrantStorageShizuku.setEnabled(true);
                        updateStorageStatus();
                        if (success) {
                            new MaterialAlertDialogBuilder(requireContext())
                                    .setTitle("Shizuku Bridge & Izin Aktif")
                                    .setMessage("Izin penyimpanan dan Shizuku Bridge berhasil diaktifkan!\n\nAkses ke /sdcard/Android/data, /sdcard/Android/obb, dan folder yang membutuhkan izin Shizuku kini berjalan otomatis di:\n• Terminal Linux (cd, ls, cat, head, tail, cp, mv, mkdir, touch, stat, du, find, chmod, nano, vi, vim, serta perintah shizuku / rish)\n• Pemilih folder /sdcard di Pengaturan Distro.\n\nCatatan: Jika sesi terminal sudah terbuka sebelum pembaruan ini, tutup lalu buka ulang terminal.")
                                    .setPositiveButton("Mengerti", null)
                                    .show();
                        } else {
                            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                        }
                    });
                }
            });
        });

        // About, Developers, License, Repo & Update Checker
        TextView tvAppVersion = view.findViewById(R.id.tvAppVersion);
        MaterialButton btnViewLicense = view.findViewById(R.id.btnViewLicense);
        MaterialButton btnOpenRepo = view.findViewById(R.id.btnOpenRepo);
        TextView tvUpdateStatus = view.findViewById(R.id.tvUpdateStatus);
        MaterialButton btnCheckUpdate = view.findViewById(R.id.btnCheckUpdate);

        if (tvAppVersion != null) {
            tvAppVersion.setText("Versi " + BuildConfig.VERSION_NAME + " (Material You)");
        }

        if (btnViewLicense != null) {
            btnViewLicense.setOnClickListener(v -> {
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Lisensi GNU General Public License v3")
                        .setMessage("Nuxora adalah Perangkat Lunak Bebas dan Sumber Terbuka (FOSS) di bawah lisensi GNU GPLv3.\n\n" +
                                "Hak Pengguna:\n" +
                                "• Bebas menjalankan aplikasi untuk tujuan apa pun.\n" +
                                "• Bebas mempelajari dan memodifikasi kode sumber.\n" +
                                "• Bebas mendistribusikan salinan kode sumber dan rilis aplikasi.\n\n" +
                                "Kredit Komponen:\n" +
                                "• Termux Terminal View & Emulator (Apache 2.0)\n" +
                                "• Shizuku API (Apache 2.0)\n" +
                                "• PRoot Backend Emulation (GPL-2.0+)\n\n" +
                                "Hak Cipta © Nuxora Contributors (sunandar3221 & wellkops).")
                        .setPositiveButton("Baca Teks Lisensi Lengkap", (dialog, which) -> {
                            try {
                                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.gnu.org/licenses/gpl-3.0.html"));
                                startActivity(intent);
                            } catch (Exception ignored) {}
                        })
                        .setNegativeButton("Tutup", null)
                        .show();
            });
        }

        if (btnOpenRepo != null) {
            btnOpenRepo.setOnClickListener(v -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/sunandar3221/Nuxora"));
                    startActivity(intent);
                } catch (Exception e) {
                    Toast.makeText(requireContext(), "Gagal membuka browser: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (btnCheckUpdate != null) {
            btnCheckUpdate.setOnClickListener(v -> {
                btnCheckUpdate.setEnabled(false);
                btnCheckUpdate.setText("Memeriksa Pembaruan...");
                if (tvUpdateStatus != null) {
                    tvUpdateStatus.setText("Menghubungi server GitHub API...");
                }

                UpdateChecker.check(requireContext(), new UpdateChecker.UpdateCallback() {
                    @Override
                    public void onUpdateAvailable(UpdateChecker.ReleaseInfo release) {
                        if (!isAdded()) return;
                        btnCheckUpdate.setEnabled(true);
                        btnCheckUpdate.setText("Periksa Pembaruan Aplikasi");
                        if (tvUpdateStatus != null) {
                            tvUpdateStatus.setText("Versi baru tersedia: " + release.tagName);
                        }

                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Pembaruan Tersedia: " + release.tagName)
                                .setMessage("Versi baru Nuxora telah dirilis di GitHub!\n\n" +
                                        "Versi Terpasang: v" + BuildConfig.VERSION_NAME + "\n" +
                                        "Versi Terbaru: " + release.tagName + "\n\n" +
                                        "Catatan Rilis:\n" + (release.body.isEmpty() ? "Tidak ada catatan rilis." : release.body))
                                .setPositiveButton("Unduh Pembaruan", (dialog, which) -> {
                                    try {
                                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl));
                                        startActivity(intent);
                                    } catch (Exception ignored) {}
                                })
                                .setNeutralButton("Halaman Rilis GitHub", (dialog, which) -> {
                                    try {
                                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl));
                                        startActivity(intent);
                                    } catch (Exception ignored) {}
                                })
                                .setNegativeButton("Nanti", null)
                                .show();
                    }

                    @Override
                    public void onAlreadyLatest(String currentVersion) {
                        if (!isAdded()) return;
                        btnCheckUpdate.setEnabled(true);
                        btnCheckUpdate.setText("Periksa Pembaruan Aplikasi");
                        if (tvUpdateStatus != null) {
                            tvUpdateStatus.setText("Aplikasi sudah menggunakan versi terbaru (v" + currentVersion + ").");
                        }
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Versi Terbaru")
                                .setMessage("Anda sudah menggunakan versi terbaru Nuxora (v" + currentVersion + "). Tidak ada pembaruan baru saat ini.")
                                .setPositiveButton("OK", null)
                                .show();
                    }

                    @Override
                    public void onError(String errorMessage) {
                        if (!isAdded()) return;
                        btnCheckUpdate.setEnabled(true);
                        btnCheckUpdate.setText("Periksa Pembaruan Aplikasi");
                        if (tvUpdateStatus != null) {
                            tvUpdateStatus.setText("Gagal memeriksa pembaruan.");
                        }
                        Toast.makeText(requireContext(), errorMessage, Toast.LENGTH_LONG).show();
                    }
                });
            });
        }

        try {
            Shizuku.addBinderReceivedListenerSticky(onBinderReceivedListener);
            Shizuku.addBinderDeadListener(onBinderDeadListener);
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);
        } catch (Throwable ignored) {}

        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateStorageStatus();
        updateShizukuStatus();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        try {
            Shizuku.removeBinderReceivedListener(onBinderReceivedListener);
            Shizuku.removeBinderDeadListener(onBinderDeadListener);
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener);
        } catch (Throwable ignored) {}
    }

    private void updateStorageStatus() {
        if (!isAdded() || tvStorageStatus == null) return;
        boolean hasPermission = StoragePermissionHelper.hasStoragePermission(requireContext());
        if (hasPermission) {
            tvStorageStatus.setText("Status: Akses Semua Berkas Diberikan (Penuh)");
            tvStorageStatus.setTextColor(Color.parseColor("#10B981")); // Green
            btnRequestStorage.setEnabled(false);
            btnRequestStorage.setText("Izin Sudah Aktif");
        } else {
            tvStorageStatus.setText("Status: Belum Diberikan (Akses Terbatas)");
            tvStorageStatus.setTextColor(Color.parseColor("#EF4444")); // Red
            btnRequestStorage.setEnabled(true);
            btnRequestStorage.setText("Beri Izin Penyimpanan");
        }
    }

    private void updateShizukuStatus() {
        if (!isAdded() || tvShizukuStatus == null) return;
        boolean running = ShizukuHelper.isShizukuInstalledAndRunning();
        if (!running) {
            tvShizukuStatus.setText("Status: Shizuku Tidak Berjalan / Belum Terpasang");
            tvShizukuStatus.setTextColor(Color.parseColor("#94A3B8"));
            btnPairShizuku.setEnabled(true);
            btnGrantStorageShizuku.setEnabled(false);
        } else {
            boolean hasPermission = ShizukuHelper.hasShizukuPermission();
            if (hasPermission) {
                int uid = ShizukuHelper.getShizukuUid();
                if (uid == 0) {
                    tvShizukuStatus.setText("Status: Terhubung (Root • UID 0) • Shizuku Bridge Aktif");
                } else if (uid > 0) {
                    tvShizukuStatus.setText("Status: Terhubung (ADB Shell • UID " + uid + ") • Shizuku Bridge Aktif");
                } else {
                    tvShizukuStatus.setText("Status: Terhubung (Izin Shizuku Diberikan) • Bridge Aktif");
                }
                tvShizukuStatus.setTextColor(Color.parseColor("#10B981"));
                btnPairShizuku.setEnabled(false);
                btnPairShizuku.setText("Terhubung");
                btnGrantStorageShizuku.setEnabled(true);
            } else {
                tvShizukuStatus.setText("Status: Shizuku Aktif (Menunggu Izin)");
                tvShizukuStatus.setTextColor(Color.parseColor("#F59E0B"));
                btnPairShizuku.setEnabled(true);
                btnPairShizuku.setText("Minta Izin Shizuku");
                btnGrantStorageShizuku.setEnabled(false);
            }
        }
    }

    private void clearDirectory(File dir) {
        if (dir == null) return;
        if (com.nuxora.app.utils.DeviceUtils.isSymbolicLink(dir)) {
            return;
        }
        if (dir.isDirectory()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    com.nuxora.app.utils.DeviceUtils.deleteRecursive(file);
                }
            }
        }
    }
}
