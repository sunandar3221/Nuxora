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
import android.os.CountDownTimer;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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
        List<InstalledDistro> all = dbHelper.getAllInstalledDistros();
        if (getContext() != null) {
            for (InstalledDistro d : all) {
                ScriptGenerator.syncAndExpireSdcardBypass(getContext(), d);
            }
        }
        distrosList.addAll(all);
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

        ScrollView scrollView = new ScrollView(ctx);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(true);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, padSm, pad, pad);
        scrollView.addView(root);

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
        mountTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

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

        // 2. Whitelist Folder /sdcard yang Diizinkan Hapus
        LinearLayout allowBox = new LinearLayout(ctx);
        allowBox.setOrientation(LinearLayout.VERTICAL);
        allowBox.setPadding(padSm, padSm, padSm, padSm);
        GradientDrawable allowBg = new GradientDrawable();
        allowBg.setColor(Color.parseColor("#0F0EA5E9"));
        allowBg.setCornerRadius(12 * density);
        allowBg.setStroke((int) (1 * density), Color.parseColor("#38BDF8"));
        allowBox.setBackground(allowBg);
        LinearLayout.LayoutParams allowBoxParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        allowBoxParams.bottomMargin = padSm;
        allowBox.setLayoutParams(allowBoxParams);

        TextView tvAllowTitle = new TextView(ctx);
        tvAllowTitle.setText("Folder /sdcard Diizinkan Hapus (Whitelist)");
        tvAllowTitle.setTextSize(14f);
        tvAllowTitle.setTypeface(null, Typeface.BOLD);
        allowBox.addView(tvAllowTitle);

        TextView tvAllowDesc = new TextView(ctx);
        tvAllowDesc.setText("Secara default seluruh /sdcard dan semua subfoldernya dilindungi dari penghapusan. Pilih folder tertentu di bawah ini yang boleh dihapus dari Linux.");
        tvAllowDesc.setTextSize(12f);
        tvAllowDesc.setTextColor(Color.parseColor("#64748B"));
        tvAllowDesc.setPadding(0, (int) (4 * density), 0, (int) (8 * density));
        allowBox.addView(tvAllowDesc);

        final LinearLayout allowedListContainer = new LinearLayout(ctx);
        allowedListContainer.setOrientation(LinearLayout.VERTICAL);
        allowBox.addView(allowedListContainer);

        final Runnable refreshAllowedList = new Runnable() {
            @Override
            public void run() {
                allowedListContainer.removeAllViews();
                List<String> folders = parseAllowedFolders(distro.getAllowedSdcardFolders());
                if (folders.isEmpty()) {
                    TextView tvEmpty = new TextView(ctx);
                    tvEmpty.setText("Belum ada folder yang diizinkan (Semua /sdcard & subfolder terlindungi).");
                    tvEmpty.setTextSize(12f);
                    tvEmpty.setTextColor(Color.parseColor("#64748B"));
                    tvEmpty.setPadding(0, (int) (4 * density), 0, (int) (8 * density));
                    allowedListContainer.addView(tvEmpty);
                } else {
                    for (String folder : folders) {
                        LinearLayout row = new LinearLayout(ctx);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding((int) (8 * density), (int) (4 * density), (int) (4 * density), (int) (4 * density));
                        GradientDrawable itemBg = new GradientDrawable();
                        itemBg.setColor(Color.parseColor("#1A38BDF8"));
                        itemBg.setCornerRadius(8 * density);
                        row.setBackground(itemBg);
                        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rowParams.bottomMargin = (int) (6 * density);
                        row.setLayoutParams(rowParams);

                        TextView tvPath = new TextView(ctx);
                        tvPath.setText("/sdcard/" + folder);
                        tvPath.setTextSize(13f);
                        tvPath.setTypeface(Typeface.MONOSPACE);
                        tvPath.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                        row.addView(tvPath);

                        MaterialButton btnRemove = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
                        btnRemove.setText("Hapus");
                        btnRemove.setTextSize(11f);
                        btnRemove.setTextColor(Color.parseColor("#DC2626"));
                        btnRemove.setPadding((int) (10 * density), 0, (int) (10 * density), 0);
                        btnRemove.setMinimumHeight((int) (32 * density));
                        btnRemove.setOnClickListener(v -> {
                            List<String> updated = parseAllowedFolders(distro.getAllowedSdcardFolders());
                            updated.remove(folder);
                            saveAllowedFolders(distro, updated);
                            this.run();
                        });
                        row.addView(btnRemove);
                        allowedListContainer.addView(row);
                    }
                }
            }
        };
        refreshAllowedList.run();

        LinearLayout allowBtnRow = new LinearLayout(ctx);
        allowBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        allowBtnRow.setPadding(0, (int) (6 * density), 0, 0);

        MaterialButton btnBrowseSdcard = new MaterialButton(ctx);
        btnBrowseSdcard.setText("Pilih Folder");
        btnBrowseSdcard.setTextSize(12f);
        LinearLayout.LayoutParams btnP1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btnP1.setMarginEnd((int) (6 * density));
        btnBrowseSdcard.setLayoutParams(btnP1);
        btnBrowseSdcard.setOnClickListener(v -> showSdcardFolderBrowser(distro, "", refreshAllowedList));
        allowBtnRow.addView(btnBrowseSdcard);

        MaterialButton btnAddManual = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btnAddManual.setText("+ Path Manual");
        btnAddManual.setTextSize(12f);
        btnAddManual.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnAddManual.setOnClickListener(v -> showAddManualSdcardFolderDialog(distro, refreshAllowedList));
        allowBtnRow.addView(btnAddManual);

        allowBox.addView(allowBtnRow);
        root.addView(allowBox);

        // 3. Danger Zone Card: Bypass Perlindungan Hapus /sdcard
        LinearLayout dangerBox = new LinearLayout(ctx);
        dangerBox.setOrientation(LinearLayout.VERTICAL);
        dangerBox.setPadding(padSm, padSm, padSm, padSm);
        GradientDrawable dangerBg = new GradientDrawable();
        dangerBg.setColor(Color.parseColor("#1ADC2626"));
        dangerBg.setCornerRadius(12 * density);
        dangerBg.setStroke((int) (2f * density), Color.parseColor("#DC2626"));
        dangerBox.setBackground(dangerBg);

        LinearLayout dangerHeader = new LinearLayout(ctx);
        dangerHeader.setOrientation(LinearLayout.HORIZONTAL);
        dangerHeader.setGravity(Gravity.CENTER_VERTICAL);

        ImageView ivWarn = new ImageView(ctx);
        ivWarn.setImageResource(R.drawable.ic_warning_red);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams((int) (28 * density), (int) (28 * density));
        iconParams.setMarginEnd((int) (8 * density));
        ivWarn.setLayoutParams(iconParams);
        dangerHeader.addView(ivWarn);

        TextView tvDangerTitle = new TextView(ctx);
        tvDangerTitle.setText("ZONA BERBAHAYA TINGKAT TINGGI");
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
        tvBypassTitle.setText("Bypass Total Izin Hapus /sdcard");
        tvBypassTitle.setTextSize(14f);
        tvBypassTitle.setTypeface(null, Typeface.BOLD);
        tvBypassTitle.setTextColor(Color.parseColor("#DC2626"));
        bypassTextCol.addView(tvBypassTitle);

        TextView tvBypassDesc = new TextView(ctx);
        tvBypassDesc.setText("Matikan SELURUH perlindungan rm, rmdir, unlink, find, rsync, & Python untuk seluruh /sdcard. Otomatis kedaluwarsa (mati sendiri) jika tidak ada aktivitas hapus /sdcard selama 3 hari.");
        tvBypassDesc.setTextSize(12f);
        tvBypassDesc.setTextColor(Color.parseColor("#B91C1C"));
        bypassTextCol.addView(tvBypassDesc);

        TextView tvBypassExpiry = new TextView(ctx);
        tvBypassExpiry.setTextSize(11.5f);
        tvBypassExpiry.setTypeface(null, Typeface.BOLD);
        tvBypassExpiry.setTextColor(Color.parseColor("#991B1B"));
        tvBypassExpiry.setPadding(0, (int) (4 * density), 0, 0);
        final Runnable refreshBypassExpiry = () -> {
            if (distro.isBypassSdcardProtection()) {
                long lastAct = distro.getBypassLastActivityAt() > 0 ? distro.getBypassLastActivityAt() : System.currentTimeMillis();
                long remainingMs = Math.max(0L, ScriptGenerator.BYPASS_EXPIRE_MILLIS - (System.currentTimeMillis() - lastAct));
                long remHours = remainingMs / (60L * 60L * 1000L);
                long remDays = remHours / 24L;
                long remH = remHours % 24L;
                tvBypassExpiry.setText("Status: AKTIF • Otomatis nonaktif dalam " + remDays + " hari " + remH + " jam jika idle.");
                tvBypassExpiry.setVisibility(View.VISIBLE);
            } else {
                tvBypassExpiry.setVisibility(View.GONE);
            }
        };
        refreshBypassExpiry.run();
        bypassTextCol.addView(tvBypassExpiry);

        final MaterialSwitch switchBypass = new MaterialSwitch(ctx);
        switchBypass.setChecked(distro.isBypassSdcardProtection());
        final boolean[] programmaticChange = {false};

        switchBypass.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (programmaticChange[0]) return;
            if (isChecked) {
                // Revert immediately until user passes all 3 danger warnings + 15s countdowns
                programmaticChange[0] = true;
                switchBypass.setChecked(false);
                programmaticChange[0] = false;
                showBypassWarningStep1(distro, switchBypass, programmaticChange, refreshBypassExpiry);
            } else {
                distro.setBypassSdcardProtection(false);
                distro.setBypassLastActivityAt(0L);
                dbHelper.updateBypassSdcardProtection(distro.getId(), false, 0L);
                ScriptGenerator.setSdcardDeleteBypass(new File(distro.getRootfsPath()), false);
                refreshBypassExpiry.run();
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
                .setView(scrollView)
                .setPositiveButton("Selesai", null)
                .show();
    }

    private List<String> parseAllowedFolders(String raw) {
        Set<String> set = new LinkedHashSet<>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String line : raw.split("\\r?\\n")) {
                String norm = ScriptGenerator.normalizeAllowedSdcardRelativePath(line);
                if (!norm.isEmpty()) {
                    set.add(norm);
                }
            }
        }
        return new ArrayList<>(set);
    }

    private void saveAllowedFolders(InstalledDistro distro, List<String> folders) {
        StringBuilder sb = new StringBuilder();
        for (String f : folders) {
            String norm = ScriptGenerator.normalizeAllowedSdcardRelativePath(f);
            if (!norm.isEmpty()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(norm);
            }
        }
        String serialized = sb.toString();
        distro.setAllowedSdcardFolders(serialized);
        dbHelper.updateAllowedSdcardFolders(distro.getId(), serialized);
        ScriptGenerator.setAllowedSdcardFolders(new File(distro.getRootfsPath()), serialized);
    }

    private boolean isShizukuRestrictedRelativePath(String relativeSubPath) {
        if (relativeSubPath == null || relativeSubPath.isEmpty()) {
            return false;
        }
        String lower = relativeSubPath.toLowerCase(java.util.Locale.ROOT);
        while (lower.startsWith("/")) lower = lower.substring(1);
        while (lower.endsWith("/")) lower = lower.substring(0, lower.length() - 1);
        return lower.equals("android/data") || lower.startsWith("android/data/")
                || lower.equals("android/obb") || lower.startsWith("android/obb/")
                || lower.equals("android/sandbox") || lower.startsWith("android/sandbox/");
    }

    private void showSdcardFolderBrowser(InstalledDistro distro, String relativeSubPath, Runnable onUpdated) {
        Context ctx = requireContext();
        File sdRoot = new File("/storage/emulated/0");
        if (!sdRoot.exists() || !sdRoot.canRead()) {
            sdRoot = new File("/sdcard");
        }
        final String safeRel = relativeSubPath == null ? "" : relativeSubPath;
        final File currentDir = safeRel.isEmpty() ? sdRoot : new File(sdRoot, safeRel);

        boolean shizukuReady = com.nuxora.app.utils.ShizukuHelper.hasShizukuPermission();
        boolean restricted = isShizukuRestrictedRelativePath(safeRel);
        File[] nativeChildren = null;
        boolean needShizuku = false;

        if (shizukuReady && (restricted || !currentDir.canRead())) {
            needShizuku = true;
        } else {
            nativeChildren = currentDir.listFiles();
            if (shizukuReady && nativeChildren == null) {
                needShizuku = true;
            }
        }

        if (needShizuku) {
            Toast.makeText(ctx, "Membaca folder via Shizuku…", Toast.LENGTH_SHORT).show();
            final String hostPath = currentDir.getAbsolutePath();
            final File[] fallbackChildren = nativeChildren;
            new Thread(() -> {
                List<String> shizukuDirs = com.nuxora.app.utils.ShizukuHelper.listSubdirectoriesViaShizuku(hostPath);
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    if (shizukuDirs != null) {
                        List<String> filtered = new ArrayList<>();
                        for (String name : shizukuDirs) {
                            if (!name.startsWith(".")) {
                                filtered.add(name);
                            }
                        }
                        showSdcardFolderBrowserDialog(distro, safeRel, filtered, true, onUpdated);
                    } else if (fallbackChildren != null) {
                        showSdcardFolderBrowserDialog(distro, safeRel, extractDirNames(fallbackChildren), false, onUpdated);
                    } else {
                        Toast.makeText(requireContext(),
                                "Tidak dapat membaca /sdcard/" + safeRel + " (termasuk via Shizuku). Pastikan izin Shizuku aktif atau gunakan '+ Path Manual'.",
                                Toast.LENGTH_LONG).show();
                        showAddManualSdcardFolderDialog(distro, onUpdated);
                    }
                });
            }).start();
            return;
        }

        if (nativeChildren == null) {
            String hint = restricted
                    ? "Folder ini dibatasi Android (Android/data & Android/obb). Aktifkan izin Shizuku di Pengaturan atau gunakan '+ Path Manual'."
                    : "Tidak dapat membaca /sdcard. Pastikan izin penyimpanan (atau Shizuku) sudah diberikan, atau gunakan '+ Path Manual'.";
            Toast.makeText(ctx, hint, Toast.LENGTH_LONG).show();
            showAddManualSdcardFolderDialog(distro, onUpdated);
            return;
        }

        showSdcardFolderBrowserDialog(distro, safeRel, extractDirNames(nativeChildren), false, onUpdated);
    }

    private List<String> extractDirNames(File[] children) {
        List<String> subDirs = new ArrayList<>();
        if (children != null) {
            for (File f : children) {
                if (f.isDirectory() && !f.getName().startsWith(".")) {
                    subDirs.add(f.getName());
                }
            }
            subDirs.sort(String::compareToIgnoreCase);
        }
        return subDirs;
    }

    private void showSdcardFolderBrowserDialog(InstalledDistro distro,
                                               String relativeSubPath,
                                               List<String> subDirNames,
                                               boolean viaShizuku,
                                               Runnable onUpdated) {
        Context ctx = requireContext();
        List<String> labels = new ArrayList<>();
        final boolean hasParent = relativeSubPath != null && !relativeSubPath.isEmpty();
        if (hasParent) {
            labels.add("⬅ Kembali ke folder induk");
        }
        for (String name : subDirNames) {
            labels.add("📁 " + name);
        }

        String displayTitle = hasParent ? "/sdcard/" + relativeSubPath : "Pilih Folder di /sdcard";
        if (viaShizuku) {
            displayTitle += " (Shizuku)";
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(ctx)
                .setTitle(displayTitle)
                .setNegativeButton("Tutup", null);

        if (hasParent) {
            builder.setPositiveButton("Izinkan Folder Ini", (d, w) -> {
                List<String> updated = parseAllowedFolders(distro.getAllowedSdcardFolders());
                if (!updated.contains(relativeSubPath)) {
                    updated.add(relativeSubPath);
                    saveAllowedFolders(distro, updated);
                    onUpdated.run();
                    Toast.makeText(ctx, "Folder /sdcard/" + relativeSubPath + " diizinkan untuk dihapus.", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(ctx, "Folder ini sudah ada di daftar izin.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (labels.isEmpty()) {
            builder.setMessage("Tidak ada subfolder di dalam direktori ini." + (hasParent ? "\nTekan 'Izinkan Folder Ini' untuk menambahkan /sdcard/" + relativeSubPath + "." : ""));
        } else {
            builder.setItems(labels.toArray(new String[0]), (d, which) -> {
                if (hasParent && which == 0) {
                    int idx = relativeSubPath.lastIndexOf('/');
                    String parentRel = idx > 0 ? relativeSubPath.substring(0, idx) : "";
                    showSdcardFolderBrowser(distro, parentRel, onUpdated);
                } else {
                    int dirIdx = hasParent ? (which - 1) : which;
                    String chosenName = subDirNames.get(dirIdx);
                    String nextRel = hasParent ? (relativeSubPath + "/" + chosenName) : chosenName;
                    showSdcardFolderBrowser(distro, nextRel, onUpdated);
                }
            });
        }
        builder.show();
    }

    private void showAddManualSdcardFolderDialog(InstalledDistro distro, Runnable onUpdated) {
        Context ctx = requireContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (20 * density), (int) (12 * density), (int) (20 * density), (int) (4 * density));

        TextView tvHint = new TextView(ctx);
        tvHint.setText("Masukkan nama folder/subfolder di dalam /sdcard yang ingin diizinkan hapus (contoh: Download/temp atau NuxoraWork):");
        tvHint.setTextSize(13f);
        box.addView(tvHint);

        EditText etPath = new EditText(ctx);
        etPath.setHint("Download/temp");
        etPath.setSingleLine(true);
        box.addView(etPath);

        new MaterialAlertDialogBuilder(ctx)
                .setTitle("Tambah Folder /sdcard Diizinkan")
                .setView(box)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Tambahkan", (d, w) -> {
                    String norm = ScriptGenerator.normalizeAllowedSdcardRelativePath(etPath.getText().toString());
                    if (norm.isEmpty()) {
                        Toast.makeText(ctx, "Path tidak valid. Masukkan nama subfolder di dalam /sdcard.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    List<String> updated = parseAllowedFolders(distro.getAllowedSdcardFolders());
                    if (!updated.contains(norm)) {
                        updated.add(norm);
                        saveAllowedFolders(distro, updated);
                        onUpdated.run();
                        Toast.makeText(ctx, "Folder /sdcard/" + norm + " diizinkan untuk dihapus.", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(ctx, "Folder /sdcard/" + norm + " sudah ada di daftar.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private LinearLayout buildHighAlertBanner(Context ctx, String stepBadge, String title, String subtitle) {
        float density = ctx.getResources().getDisplayMetrics().density;
        LinearLayout banner = new LinearLayout(ctx);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setGravity(Gravity.CENTER_HORIZONTAL);
        banner.setPadding((int) (20 * density), (int) (20 * density), (int) (20 * density), (int) (16 * density));

        GradientDrawable bannerBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#991B1B"), Color.parseColor("#DC2626")}
        );
        banner.setBackground(bannerBg);

        // Glowing circular badge with large Red Warning Triangle + Exclamation Mark
        LinearLayout iconCircle = new LinearLayout(ctx);
        iconCircle.setGravity(Gravity.CENTER);
        int circleSize = (int) (68 * density);
        iconCircle.setLayoutParams(new LinearLayout.LayoutParams(circleSize, circleSize));
        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setColor(Color.parseColor("#FEF2F2"));
        circleBg.setStroke((int) (3 * density), Color.parseColor("#FCA5A5"));
        iconCircle.setBackground(circleBg);

        ImageView iv = new ImageView(ctx);
        iv.setImageResource(R.drawable.ic_warning_red);
        int iconSize = (int) (46 * density);
        iv.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
        iconCircle.addView(iv);
        banner.addView(iconCircle);

        // Step pill
        TextView tvStep = new TextView(ctx);
        tvStep.setText(stepBadge);
        tvStep.setTextColor(Color.parseColor("#FEF2F2"));
        tvStep.setTextSize(11f);
        tvStep.setTypeface(null, Typeface.BOLD);
        tvStep.setPadding((int) (12 * density), (int) (4 * density), (int) (12 * density), (int) (4 * density));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#7F1D1D"));
        pillBg.setCornerRadius(20 * density);
        pillBg.setStroke((int) (1 * density), Color.parseColor("#FCA5A5"));
        tvStep.setBackground(pillBg);
        LinearLayout.LayoutParams stepLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stepLp.topMargin = (int) (10 * density);
        tvStep.setLayoutParams(stepLp);
        banner.addView(tvStep);

        // Bold uppercase title
        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = (int) (8 * density);
        tvTitle.setLayoutParams(titleLp);
        banner.addView(tvTitle);

        // Subtitle
        TextView tvSub = new TextView(ctx);
        tvSub.setText(subtitle);
        tvSub.setTextColor(Color.parseColor("#FEE2E2"));
        tvSub.setTextSize(12f);
        tvSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = (int) (4 * density);
        tvSub.setLayoutParams(subLp);
        banner.addView(tvSub);

        return banner;
    }

    private LinearLayout buildDangerBodyBox(Context ctx, String bodyText) {
        float density = ctx.getResources().getDisplayMetrics().density;
        LinearLayout wrapper = new LinearLayout(ctx);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setPadding((int) (18 * density), (int) (14 * density), (int) (18 * density), (int) (8 * density));

        LinearLayout callout = new LinearLayout(ctx);
        callout.setOrientation(LinearLayout.VERTICAL);
        callout.setPadding((int) (14 * density), (int) (12 * density), (int) (14 * density), (int) (12 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#18DC2626"));
        bg.setCornerRadius(10 * density);
        bg.setStroke((int) (1.5f * density), Color.parseColor("#EF4444"));
        callout.setBackground(bg);

        TextView tv = new TextView(ctx);
        tv.setText(bodyText);
        tv.setTextSize(13.5f);
        tv.setLineSpacing(0f, 1.28f);
        tv.setSingleLine(false);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        callout.addView(tv);
        wrapper.addView(callout);
        return wrapper;
    }

    private ScrollView wrapInScrollableWarningView(Context ctx, View content) {
        ScrollView sv = new ScrollView(ctx);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(true);
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private void attachBypassCountdown(androidx.appcompat.app.AlertDialog dialog,
                                       String readyButtonText,
                                       CheckBox optionalConfirmCheckBox) {
        final boolean[] countdownDone = {false};
        final CountDownTimer[] timerHolder = {null};

        Runnable syncButtonState = () -> {
            android.widget.Button posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (posBtn == null) return;
            boolean checkOk = (optionalConfirmCheckBox == null) || optionalConfirmCheckBox.isChecked();
            boolean canProceed = countdownDone[0] && checkOk;
            posBtn.setEnabled(canProceed);
            posBtn.setTextColor(canProceed ? Color.parseColor("#DC2626") : Color.parseColor("#94A3B8"));
            if (countdownDone[0]) {
                posBtn.setText(readyButtonText);
            }
        };

        dialog.setOnShowListener(d -> {
            android.widget.Button posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (posBtn == null) return;
            posBtn.setEnabled(false);
            posBtn.setTextColor(Color.parseColor("#94A3B8"));
            posBtn.setText("Tunggu 15 detik…");

            if (optionalConfirmCheckBox != null) {
                optionalConfirmCheckBox.setOnCheckedChangeListener((b, isChecked) -> syncButtonState.run());
            }

            timerHolder[0] = new CountDownTimer(15000, 1000) {
                @Override
                public void onTick(long millisUntilFinished) {
                    long sec = (millisUntilFinished + 999) / 1000;
                    posBtn.setText("Tunggu " + sec + " detik…");
                }

                @Override
                public void onFinish() {
                    countdownDone[0] = true;
                    syncButtonState.run();
                }
            }.start();
        });

        dialog.setOnDismissListener(d -> {
            if (timerHolder[0] != null) {
                timerHolder[0].cancel();
                timerHolder[0] = null;
            }
        });
    }

    private void showBypassWarningStep1(InstalledDistro distro, MaterialSwitch switchBypass, boolean[] programmaticChange, Runnable refreshBypassExpiry) {
        Context ctx = requireContext();
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(buildHighAlertBanner(
                ctx,
                "TAHAP 1 DARI 3 • PERINGATAN KRITIS",
                "BAHAYA PENGHAPUSAN STORAGE!",
                "Distro: " + distro.getName()
        ));
        content.addView(buildDangerBodyBox(ctx,
                "Anda akan MEMATIKAN SEMUA PERLINDUNGAN penghapusan penyimpanan Android (/sdcard)!\n\n" +
                "• Perintah rm, rmdir, unlink, find -delete, rsync --delete, dan skrip Python di Linux akan BEBAS menghapus /sdcard dan semua isinya.\n" +
                "• Satu kesalahan ketik kecil seperti 'rm -rf ~/*' atau 'rm -rf /sdcard' dan selamat—HP Anda mendadak punya ruang kosong 100% tanpa perlu beli memori baru.\n" +
                "• Jika Anda cuma ingin menghapus folder tertentu, pakai saja fitur 'Folder /sdcard Diizinkan Hapus (Whitelist)' biar hidup tetap tenang."
        ));

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setView(wrapInScrollableWarningView(ctx, content))
                .setCancelable(true)
                .setNegativeButton("Batal (Tetap Aman)", null)
                .setPositiveButton("Tunggu 15 detik…", (d, w) -> showBypassWarningStep2(distro, switchBypass, programmaticChange, refreshBypassExpiry))
                .create();

        attachBypassCountdown(dialog, "Lanjutkan (1/3)", null);
        dialog.show();
    }

    private void showBypassWarningStep2(InstalledDistro distro, MaterialSwitch switchBypass, boolean[] programmaticChange, Runnable refreshBypassExpiry) {
        Context ctx = requireContext();
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(buildHighAlertBanner(
                ctx,
                "TAHAP 2 DARI 3 • RISIKO KEHILANGAN PERMANEN",
                "DATA TIDAK BISA DIKEMBALIKAN!",
                "Tidak ada Recycle Bin / Trash di Android"
        ));
        content.addView(buildDangerBodyBox(ctx,
                "PERHATIAN SERIUS — BACA BAIK-BAIK!\n\n" +
                "Jika perintah hapus menyentuh /sdcard, semua ini akan langsung pulang ke rahmatullah secara digital dalam hitungan detik:\n\n" +
                "• Seluruh Foto & Video Galeri (DCIM, Pictures, Movies) — termasuk kenangan yang belum sempat di-backup.\n" +
                "• Semua Dokumen penting, PDF, tugas kuliah/kerja, dan folder Download.\n" +
                "• Chat, media WhatsApp / Telegram, stiker legendaris, musik, dan backup aplikasi.\n\n" +
                "Tidak ada tombol Ctrl+Z di dunia nyata. Sekali terhapus, Nuxora cuma bisa ikut berduka cita."
        ));

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setView(wrapInScrollableWarningView(ctx, content))
                .setCancelable(true)
                .setNegativeButton("Batalkan & Jaga Data", null)
                .setPositiveButton("Tunggu 15 detik…", (d, w) -> showBypassWarningStep3(distro, switchBypass, programmaticChange, refreshBypassExpiry))
                .create();

        attachBypassCountdown(dialog, "Saya Mengerti, Lanjut (2/3)", null);
        dialog.show();
    }

    private void showBypassWarningStep3(InstalledDistro distro, MaterialSwitch switchBypass, boolean[] programmaticChange, Runnable refreshBypassExpiry) {
        Context ctx = requireContext();
        float density = ctx.getResources().getDisplayMetrics().density;

        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(buildHighAlertBanner(
                ctx,
                "TAHAP 3 DARI 3 • KONFIRMASI TERAKHIR",
                "AKTIVASI MODE BERBAHAYA!",
                "Tanggung jawab penuh berada di tangan Anda"
        ));
        LinearLayout body = buildDangerBodyBox(ctx,
                "Dengan mengaktifkan Bypass Total Izin Hapus /sdcard pada \"" + distro.getName() + "\", Nuxora melepas rem pengaman sepenuhnya.\n\n" +
                "Kalau nanti seluruh file HP lenyap seketika, jangan nangis di pojokan sambil menyalahkan Nuxora—Anda sendiri yang rela menunggu 45 detik penuh demi mematikan rem ini.\n\n" +
                "Tunggu hitungan mundur 15 detik selesai DAN centang pernyataan di bawah ini:"
        );

        CheckBox cbConfirm = new CheckBox(ctx);
        cbConfirm.setText("SAYA SADAR PENUH bahwa seluruh data /sdcard HP saya bisa musnah permanen dan saya bertanggung jawab penuh (tidak menyalahkan Nuxora).");
        cbConfirm.setTextColor(Color.parseColor("#DC2626"));
        cbConfirm.setTypeface(null, Typeface.BOLD);
        cbConfirm.setTextSize(12.5f);
        cbConfirm.setSingleLine(false);
        cbConfirm.setPadding(0, (int) (12 * density), 0, (int) (6 * density));
        body.addView(cbConfirm);
        content.addView(body);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setView(wrapInScrollableWarningView(ctx, content))
                .setCancelable(true)
                .setNegativeButton("Batal (Aman)", null)
                .setPositiveButton("Tunggu 15 detik…", (d, w) -> {
                    long now = System.currentTimeMillis();
                    distro.setBypassSdcardProtection(true);
                    distro.setBypassLastActivityAt(now);
                    dbHelper.updateBypassSdcardProtection(distro.getId(), true, now);
                    ScriptGenerator.setSdcardDeleteBypass(new File(distro.getRootfsPath()), true, now);
                    programmaticChange[0] = true;
                    switchBypass.setChecked(true);
                    programmaticChange[0] = false;
                    if (refreshBypassExpiry != null) {
                        refreshBypassExpiry.run();
                    }
                    adapter.notifyDataSetChanged();
                    Toast.makeText(ctx, "PERINGATAN: Bypass total hapus /sdcard AKTIF (expired otomatis 3 hari jika tidak dipakai)!", Toast.LENGTH_LONG).show();
                })
                .create();

        attachBypassCountdown(dialog, "AKTIFKAN BYPASS (BERBAHAYA)", cbConfirm);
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
                    // Unmount chroot (if ROOT) then delete rootfs and launch scripts safely without following symlinks
                    new Thread(() -> {
                        if (distro.getExecutionMode() == ExecutionMode.ROOT) {
                            new ChrootManager(appCtx).stopChroot(distro);
                        }
                        com.nuxora.app.utils.DeviceUtils.deleteRecursive(new File(distro.getRootfsPath()));
                        File binDir = new File(appCtx.getFilesDir(), "bin");
                        File startProot = new File(binDir, "start_" + distro.getId() + ".sh");
                        if (startProot.exists()) startProot.delete();
                        File startRoot = new File(binDir, "start_root_" + distro.getId() + ".sh");
                        if (startRoot.exists()) startRoot.delete();
                    }).start();

                    dbHelper.deleteDistro(distro.getId());
                    loadDistros();
                    Toast.makeText(requireContext(), "Distro berhasil dihapus.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Batal", null)
                .show();
    }
}
