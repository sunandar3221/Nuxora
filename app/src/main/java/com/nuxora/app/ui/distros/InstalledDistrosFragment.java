package com.nuxora.app.ui.distros;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.nuxora.app.R;
import com.nuxora.app.core.ChrootManager;
import com.nuxora.app.core.ScriptGenerator;
import com.nuxora.app.data.database.DistroDatabaseHelper;
import com.nuxora.app.data.model.ExecutionMode;
import com.nuxora.app.data.model.InstalledDistro;
import com.nuxora.app.service.LinuxService;
import com.nuxora.app.ui.MainActivity;
import com.nuxora.app.ui.custom.AddCustomDistroDialog;
import com.nuxora.app.ui.terminal.TerminalActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class InstalledDistrosFragment extends Fragment implements InstalledDistrosAdapter.OnDistroActionListener {

    private RecyclerView recyclerView;
    private LinearLayout emptyStateLayout;
    private ExtendedFloatingActionButton fabAddDistro;
    private MaterialButton btnExploreCatalog;
    private com.google.android.material.card.MaterialCardView cardActiveInstall;
    private TextView tvActiveInstallTitle;
    private TextView tvActiveInstallStatus;
    private com.google.android.material.progressindicator.LinearProgressIndicator progressActiveInstall;

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadDistros();
        }
    };
    private InstalledDistrosAdapter adapter;
    private final List<InstalledDistro> distrosList = new ArrayList<>();
    private DistroDatabaseHelper dbHelper;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_installed, container, false);

        recyclerView = view.findViewById(R.id.recyclerViewDistros);
        emptyStateLayout = view.findViewById(R.id.emptyStateLayout);
        fabAddDistro = view.findViewById(R.id.fabAddDistro);
        btnExploreCatalog = view.findViewById(R.id.btnExploreCatalog);
        cardActiveInstall = view.findViewById(R.id.cardActiveInstall);
        tvActiveInstallTitle = view.findViewById(R.id.tvActiveInstallTitle);
        tvActiveInstallStatus = view.findViewById(R.id.tvActiveInstallStatus);
        progressActiveInstall = view.findViewById(R.id.progressActiveInstall);

        cardActiveInstall.setOnClickListener(v -> {
            Intent intent = new Intent(requireContext(), com.nuxora.app.ui.install.InstallWizardActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(intent);
        });

        dbHelper = DistroDatabaseHelper.getInstance(requireContext());
        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new InstalledDistrosAdapter(requireContext(), distrosList, this);
        recyclerView.setAdapter(adapter);

        fabAddDistro.setOnClickListener(v -> {
            AddCustomDistroDialog dialog = new AddCustomDistroDialog();
            dialog.show(getParentFragmentManager(), "AddCustomDistro");
        });

        btnExploreCatalog.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).navigateToCatalog();
            }
        });

        loadDistros();
        return view;
    }

    @Override
    public void onStart() {
        super.onStart();
        try {
            IntentFilter filter = new IntentFilter(LinuxService.ACTION_STOP_TERMINAL);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requireContext().registerReceiver(stopReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                requireContext().registerReceiver(stopReceiver, filter);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onStop() {
        super.onStop();
        try {
            requireContext().unregisterReceiver(stopReceiver);
        } catch (Exception ignored) {}
    }

    @Override
    public void onResume() {
        super.onResume();
        loadDistros();
        checkActiveInstallStatus();
    }

    private void checkActiveInstallStatus() {
        if (cardActiveInstall == null) return;
        com.nuxora.app.core.InstallManager manager = com.nuxora.app.core.InstallManager.getInstance();
        if (manager.isInstalling()) {
            cardActiveInstall.setVisibility(View.VISIBLE);
            tvActiveInstallTitle.setText("Menginstal " + manager.getDistroDisplayName() + "…");
            tvActiveInstallStatus.setText(manager.getCurrentStatus());
            progressActiveInstall.setIndeterminate(manager.isCurrentIndeterminate());
            if (!manager.isCurrentIndeterminate()) {
                progressActiveInstall.setProgress(manager.getCurrentProgress());
            }
        } else {
            cardActiveInstall.setVisibility(View.GONE);
        }
    }

    public void loadDistros() {
        if (dbHelper == null) return;
        distrosList.clear();
        distrosList.addAll(dbHelper.getAllInstalledDistros());
        adapter.notifyDataSetChanged();

        checkActiveInstallStatus();

        if (distrosList.isEmpty()) {
            emptyStateLayout.setVisibility(View.VISIBLE);
            recyclerView.setVisibility(View.GONE);
        } else {
            emptyStateLayout.setVisibility(View.GONE);
            recyclerView.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onOpenTerminal(InstalledDistro distro) {
        boolean hasPermission = com.nuxora.app.utils.StoragePermissionHelper.hasStoragePermission(requireContext())
                || com.nuxora.app.utils.ShizukuHelper.hasShizukuPermission();
        if (distro.isMountSdcard() && !hasPermission) {
            new AlertDialog.Builder(requireContext())
                    .setTitle("Izin Penyimpanan Dibutuhkan")
                    .setMessage("Distro ini mengaktifkan 'Mount SD Card', tetapi izin akses penyimpanan belum diberikan. Folder /sdcard tidak dapat dibaca tanpa izin ini.")
                    .setPositiveButton("Beri Izin", (dialog, which) -> {
                        com.nuxora.app.utils.StoragePermissionHelper.requestStoragePermission(requireActivity());
                    })
                    .setNegativeButton("Buka Terminal Saja", (dialog, which) -> {
                        openTerminalInternal(distro);
                    })
                    .show();
            return;
        }
        openTerminalInternal(distro);
    }

    private void openTerminalInternal(InstalledDistro distro) {
        Intent intent = new Intent(requireContext(), TerminalActivity.class);
        intent.putExtra(TerminalActivity.EXTRA_DISTRO_ID, distro.getId());
        startActivity(intent);
    }

    @Override
    public void onToggleStartStop(InstalledDistro distro) {
        boolean willRun = !distro.isRunning();
        distro.setRunning(willRun);
        dbHelper.updateRunningStatus(distro.getId(), willRun);

        if (willRun) {
            LinuxService.startTerminal(requireContext(), distro.getId(), distro.getName());
            Toast.makeText(requireContext(), distro.getName() + " dimulai.", Toast.LENGTH_SHORT).show();
        } else {
            if (distro.getExecutionMode() == ExecutionMode.ROOT) {
                final Context appCtx = requireContext().getApplicationContext();
                new Thread(() -> new ChrootManager(appCtx).stopChroot(distro)).start();
            }
            LinuxService.stopTerminal(requireContext());
            Toast.makeText(requireContext(), distro.getName() + " dihentikan.", Toast.LENGTH_SHORT).show();
        }
        adapter.notifyDataSetChanged();
    }

    @Override
    public void onOpenDistroSettings(InstalledDistro distro) {
        Context ctx = requireContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);
        int padSm = (int) (12 * density);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, padSm, pad, padSm);

        // Info subtitle
        TextView tvInfo = new TextView(ctx);
        tvInfo.setText("Mode: " + distro.getExecutionMode().getDisplayName() + " • User: " + distro.getDefaultUser());
        tvInfo.setTextSize(13f);
        tvInfo.setTextColor(Color.parseColor("#64748B"));
        tvInfo.setPadding(0, 0, 0, padSm);
        root.addView(tvInfo);

        // 1. Mount /sdcard row
        LinearLayout mountRow = new LinearLayout(ctx);
        mountRow.setOrientation(LinearLayout.HORIZONTAL);
        mountRow.setGravity(Gravity.CENTER_VERTICAL);
        mountRow.setPadding(0, (int) (6 * density), 0, padSm);

        LinearLayout mountTextCol = new LinearLayout(ctx);
        mountTextCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams flexParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mountTextCol.setLayoutParams(flexParams);

        TextView tvMountTitle = new TextView(ctx);
        tvMountTitle.setText("Mount Penyimpanan Internal (/sdcard)");
        tvMountTitle.setTextSize(14f);
        tvMountTitle.setTypeface(null, Typeface.BOLD);
        mountTextCol.addView(tvMountTitle);

        TextView tvMountDesc = new TextView(ctx);
        tvMountDesc.setText("Akses file memori internal Android dari dalam distro.");
        tvMountDesc.setTextSize(12f);
        tvMountDesc.setTextColor(Color.parseColor("#64748B"));
        mountTextCol.addView(tvMountDesc);

        MaterialSwitch switchMount = new MaterialSwitch(ctx);
        switchMount.setChecked(distro.isMountSdcard());
        switchMount.setOnCheckedChangeListener((buttonView, isChecked) -> {
            distro.setMountSdcard(isChecked);
            dbHelper.updateMountSdcard(distro.getId(), isChecked);
            adapter.notifyDataSetChanged();
        });

        mountRow.addView(mountTextCol);
        mountRow.addView(switchMount);
        root.addView(mountRow);

        // 2. Danger Zone Card: Bypass Perlindungan Hapus /sdcard
        LinearLayout dangerBox = new LinearLayout(ctx);
        dangerBox.setOrientation(LinearLayout.VERTICAL);
        dangerBox.setPadding(padSm, padSm, padSm, padSm);
        GradientDrawable dangerBg = new GradientDrawable();
        dangerBg.setColor(Color.parseColor("#14DC2626"));
        dangerBg.setCornerRadius(12 * density);
        dangerBg.setStroke((int) (1.5f * density), Color.parseColor("#DC2626"));
        dangerBox.setBackground(dangerBg);

        LinearLayout dangerHeader = new LinearLayout(ctx);
        dangerHeader.setOrientation(LinearLayout.HORIZONTAL);
        dangerHeader.setGravity(Gravity.CENTER_VERTICAL);

        ImageView ivWarn = new ImageView(ctx);
        ivWarn.setImageResource(R.drawable.ic_warning_red);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams((int) (26 * density), (int) (26 * density));
        iconParams.setMarginEnd((int) (8 * density));
        ivWarn.setLayoutParams(iconParams);
        dangerHeader.addView(ivWarn);

        TextView tvDangerTitle = new TextView(ctx);
        tvDangerTitle.setText("ZONA BERBAHAYA");
        tvDangerTitle.setTextColor(Color.parseColor("#DC2626"));
        tvDangerTitle.setTextSize(13f);
        tvDangerTitle.setTypeface(null, Typeface.BOLD);
        dangerHeader.addView(tvDangerTitle);
        dangerBox.addView(dangerHeader);

        LinearLayout bypassRow = new LinearLayout(ctx);
        bypassRow.setOrientation(LinearLayout.HORIZONTAL);
        bypassRow.setGravity(Gravity.CENTER_VERTICAL);
        bypassRow.setPadding(0, (int) (8 * density), 0, 0);

        LinearLayout bypassTextCol = new LinearLayout(ctx);
        bypassTextCol.setOrientation(LinearLayout.VERTICAL);
        bypassTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvBypassTitle = new TextView(ctx);
        tvBypassTitle.setText("Bypass Izin Hapus /sdcard");
        tvBypassTitle.setTextSize(14f);
        tvBypassTitle.setTypeface(null, Typeface.BOLD);
        tvBypassTitle.setTextColor(Color.parseColor("#DC2626"));
        bypassTextCol.addView(tvBypassTitle);

        TextView tvBypassDesc = new TextView(ctx);
        tvBypassDesc.setText("Matikan perlindungan rm, rmdir, unlink, find, rsync, & Python agar dapat menghapus /sdcard secara langsung. SANGAT BERBAHAYA!");
        tvBypassDesc.setTextSize(12f);
        tvBypassDesc.setTextColor(Color.parseColor("#991B1B"));
        bypassTextCol.addView(tvBypassDesc);

        final MaterialSwitch switchBypass = new MaterialSwitch(ctx);
        switchBypass.setChecked(distro.isBypassSdcardProtection());
        final boolean[] programmaticChange = {false};

        switchBypass.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (programmaticChange[0]) return;
            if (isChecked) {
                // Revert immediately until user passes all 3 danger warnings
                programmaticChange[0] = true;
                switchBypass.setChecked(false);
                programmaticChange[0] = false;
                showBypassWarningStep1(distro, switchBypass, programmaticChange);
            } else {
                distro.setBypassSdcardProtection(false);
                dbHelper.updateBypassSdcardProtection(distro.getId(), false);
                ScriptGenerator.setSdcardDeleteBypass(new File(distro.getRootfsPath()), false);
                adapter.notifyDataSetChanged();
                Toast.makeText(ctx, "Perlindungan hapus /sdcard diaktifkan kembali.", Toast.LENGTH_SHORT).show();
            }
        });

        bypassRow.addView(bypassTextCol);
        bypassRow.addView(switchBypass);
        dangerBox.addView(bypassRow);
        root.addView(dangerBox);

        new MaterialAlertDialogBuilder(ctx)
                .setTitle("Pengaturan Distro: " + distro.getName())
                .setView(root)
                .setPositiveButton("Selesai", null)
                .show();
    }

    private LinearLayout buildRedWarningHeader(Context ctx, String title) {
        float density = ctx.getResources().getDisplayMetrics().density;
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding((int) (20 * density), (int) (18 * density), (int) (20 * density), (int) (8 * density));

        ImageView iv = new ImageView(ctx);
        iv.setImageResource(R.drawable.ic_warning_red);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (36 * density), (int) (36 * density));
        lp.setMarginEnd((int) (12 * density));
        iv.setLayoutParams(lp);
        header.addView(iv);

        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextColor(Color.parseColor("#DC2626"));
        tv.setTextSize(17f);
        tv.setTypeface(null, Typeface.BOLD);
        header.addView(tv);
        return header;
    }

    private void showBypassWarningStep1(InstalledDistro distro, MaterialSwitch switchBypass, boolean[] programmaticChange) {
        Context ctx = requireContext();
        new MaterialAlertDialogBuilder(ctx)
                .setCustomTitle(buildRedWarningHeader(ctx, "PERINGATAN BAHAYA (1/3)"))
                .setMessage("Anda akan MENONAKTIFKAN perlindungan penghapusan penyimpanan Android (/sdcard) untuk distro \"" + distro.getName() + "\".\n\n" +
                        "BAHAYA:\n" +
                        "• Perintah rm, rmdir, unlink, find -delete, rsync --delete, dan skrip Python di dalam Linux akan DIIZINKAN menghapus folder /sdcard dan seluruh isinya.\n" +
                        "• Kesalahan ketik kecil seperti 'rm -rf ~/*' atau 'rm -rf /sdcard' akan langsung menghapus data HP Anda.\n\n" +
                        "Apakah Anda benar-benar yakin ingin melanjutkan?")
                .setNegativeButton("Batal (Aman)", null)
                .setPositiveButton("Lanjutkan (1/3)", (d, w) -> showBypassWarningStep2(distro, switchBypass, programmaticChange))
                .show();
    }

    private void showBypassWarningStep2(InstalledDistro distro, MaterialSwitch switchBypass, boolean[] programmaticChange) {
        Context ctx = requireContext();
        new MaterialAlertDialogBuilder(ctx)
                .setCustomTitle(buildRedWarningHeader(ctx, "RISIKO DATA HILANG PERMANEN (2/3)"))
                .setMessage("PERHATIAN SERIUS!\n\n" +
                        "Penyimpanan internal Android (/sdcard) TIDAK memiliki Recycle Bin / Trash!\n\n" +
                        "Jika perintah hapus berjalan pada /sdcard, semua data berikut akan HILANG SELAMANYA dan TIDAK DAPAT DIKEMBALIKAN:\n" +
                        "• Semua Foto & Video galeri (DCIM, Pictures, Movies)\n" +
                        "• Semua Dokumen, PDF, dan file Download\n" +
                        "• Data WhatsApp, Telegram, musik, dan backup aplikasi\n\n" +
                        "Sangat disarankan untuk TETAP MENYALAKAN perlindungan ini. Tetap lanjutkan?")
                .setNegativeButton("Batalkan & Jaga Keamanan", null)
                .setPositiveButton("Saya Mengerti, Lanjut (2/3)", (d, w) -> showBypassWarningStep3(distro, switchBypass, programmaticChange))
                .show();
    }

    private void showBypassWarningStep3(InstalledDistro distro, MaterialSwitch switchBypass, boolean[] programmaticChange) {
        Context ctx = requireContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, (int) (8 * density), pad, (int) (8 * density));

        TextView tvMsg = new TextView(ctx);
        tvMsg.setText("KONFIRMASI TERAKHIR!\n\n" +
                "Dengan mengaktifkan Bypass Izin Hapus /sdcard pada \"" + distro.getName() + "\", Nuxora TIDAK LAGI memblokir penghapusan /sdcard atau direktori root.\n\n" +
                "Centang kotak di bawah ini jika Anda siap menanggung risiko penuh:");
        tvMsg.setTextSize(14f);
        container.addView(tvMsg);

        CheckBox cbConfirm = new CheckBox(ctx);
        cbConfirm.setText("Saya sadar penuh bahwa seluruh data /sdcard Android dapat terhapus permanen dan saya bertanggung jawab penuh.");
        cbConfirm.setTextColor(Color.parseColor("#DC2626"));
        cbConfirm.setPadding(0, (int) (12 * density), 0, 0);
        container.addView(cbConfirm);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setCustomTitle(buildRedWarningHeader(ctx, "KONFIRMASI AKHIR (3/3)"))
                .setView(container)
                .setNegativeButton("Batal (Aman)", null)
                .setPositiveButton("AKTIFKAN BYPASS (BERBAHAYA)", (d, w) -> {
                    distro.setBypassSdcardProtection(true);
                    dbHelper.updateBypassSdcardProtection(distro.getId(), true);
                    ScriptGenerator.setSdcardDeleteBypass(new File(distro.getRootfsPath()), true);
                    programmaticChange[0] = true;
                    switchBypass.setChecked(true);
                    programmaticChange[0] = false;
                    adapter.notifyDataSetChanged();
                    Toast.makeText(ctx, "PERINGATAN: Bypass izin hapus /sdcard AKTIF untuk " + distro.getName() + "!", Toast.LENGTH_LONG).show();
                })
                .create();

        dialog.setOnShowListener(d -> {
            android.widget.Button posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            posBtn.setEnabled(false);
            posBtn.setTextColor(Color.parseColor("#94A3B8"));
            cbConfirm.setOnCheckedChangeListener((buttonView, isChecked) -> {
                posBtn.setEnabled(isChecked);
                posBtn.setTextColor(isChecked ? Color.parseColor("#DC2626") : Color.parseColor("#94A3B8"));
            });
        });
        dialog.show();
    }

    @Override
    public void onDelete(InstalledDistro distro) {
        new AlertDialog.Builder(requireContext())
                .setTitle("Hapus " + distro.getName() + "?")
                .setMessage("Semua berkas dan data di dalam instalasi distro ini akan dihapus secara permanen.")
                .setPositiveButton("Hapus", (dialog, which) -> {
                    final Context appCtx = requireContext().getApplicationContext();
                    if (distro.isRunning()) {
                        distro.setRunning(false);
                        dbHelper.updateRunningStatus(distro.getId(), false);
                        LinuxService.stopTerminal(appCtx);
                    }
                    // Unmount chroot (if ROOT) then delete rootfs safely without following symlinks
                    new Thread(() -> {
                        if (distro.getExecutionMode() == ExecutionMode.ROOT) {
                            new ChrootManager(appCtx).stopChroot(distro);
                        }
                        deleteRecursive(new File(distro.getRootfsPath()));
                    }).start();

                    dbHelper.deleteDistro(distro.getId());
                    loadDistros();
                    Toast.makeText(requireContext(), "Distro berhasil dihapus.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void deleteRecursive(File fileOrDirectory) {
        if (fileOrDirectory == null) return;
        // CRITICAL: Never follow symbolic links (e.g., /root/sdcard -> /sdcard) to avoid deleting Android storage
        try {
            if (java.nio.file.Files.isSymbolicLink(fileOrDirectory.toPath())) {
                fileOrDirectory.delete();
                return;
            }
        } catch (Exception ignored) {}

        if (fileOrDirectory.isDirectory()) {
            File[] files = fileOrDirectory.listFiles();
            if (files != null) {
                for (File child : files) {
                    deleteRecursive(child);
                }
            }
        }
        fileOrDirectory.delete();
    }
}
