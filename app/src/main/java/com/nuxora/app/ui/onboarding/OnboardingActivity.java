package com.nuxora.app.ui.onboarding;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.nuxora.app.R;
import com.nuxora.app.ui.MainActivity;
import com.nuxora.app.ui.settings.SettingsFragment;

public class OnboardingActivity extends AppCompatActivity {

    public static final String PREF_ONBOARDING_DONE = "onboarding_completed";

    private int currentTab = 0; // 0 = Intro, 1 = ToS, 2 = License & Dev

    private TextView tvStepIndicator;
    private View stepBar1;
    private View stepBar2;
    private View stepBar3;

    private ScrollView tabIntro;
    private ScrollView tabTos;
    private ScrollView tabLicense;

    private CheckBox cbAgreeTos;
    private MaterialButton btnBack;
    private MaterialButton btnNext;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_onboarding);

        tvStepIndicator = findViewById(R.id.tvStepIndicator);
        stepBar1 = findViewById(R.id.stepBar1);
        stepBar2 = findViewById(R.id.stepBar2);
        stepBar3 = findViewById(R.id.stepBar3);

        tabIntro = findViewById(R.id.tabIntro);
        tabTos = findViewById(R.id.tabTos);
        tabLicense = findViewById(R.id.tabLicense);

        cbAgreeTos = findViewById(R.id.cbAgreeTos);
        btnBack = findViewById(R.id.btnOnboardingBack);
        btnNext = findViewById(R.id.btnOnboardingNext);

        MaterialButton btnOpenLicenseUrl = findViewById(R.id.btnOpenLicenseUrl);
        MaterialButton btnOpenGithubProfile = findViewById(R.id.btnOpenGithubProfile);
        MaterialButton btnOpenRepoUrl = findViewById(R.id.btnOpenRepoUrl);

        btnOpenLicenseUrl.setOnClickListener(v -> openUrl("https://www.gnu.org/licenses/gpl-3.0.html"));
        btnOpenGithubProfile.setOnClickListener(v -> openUrl("https://github.com/sunandar3221"));
        btnOpenRepoUrl.setOnClickListener(v -> openUrl("https://github.com/sunandar3221/Nuxora"));

        cbAgreeTos.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currentTab == 1) {
                btnNext.setEnabled(isChecked);
            }
        });

        btnBack.setOnClickListener(v -> {
            if (currentTab > 0) {
                currentTab--;
                updateTabUi();
            }
        });

        btnNext.setOnClickListener(v -> {
            if (currentTab == 0) {
                currentTab = 1;
                updateTabUi();
            } else if (currentTab == 1) {
                if (!cbAgreeTos.isChecked()) {
                    Toast.makeText(this, "Harap centang persetujuan Syarat & Ketentuan terlebih dahulu.", Toast.LENGTH_SHORT).show();
                    return;
                }
                currentTab = 2;
                updateTabUi();
            } else {
                completeOnboarding();
            }
        });

        updateTabUi();
    }

    private void updateTabUi() {
        tabIntro.setVisibility(currentTab == 0 ? View.VISIBLE : View.GONE);
        tabTos.setVisibility(currentTab == 1 ? View.VISIBLE : View.GONE);
        tabLicense.setVisibility(currentTab == 2 ? View.VISIBLE : View.GONE);

        tvStepIndicator.setText("Langkah " + (currentTab + 1) + " / 3");

        int activeColor = resolveThemeColor(com.google.android.material.R.attr.colorPrimary);
        int inactiveColor = resolveThemeColor(com.google.android.material.R.attr.colorOutlineVariant);

        stepBar1.setBackgroundColor(activeColor);
        stepBar2.setBackgroundColor(currentTab >= 1 ? activeColor : inactiveColor);
        stepBar3.setBackgroundColor(currentTab >= 2 ? activeColor : inactiveColor);

        btnBack.setVisibility(currentTab == 0 ? View.INVISIBLE : View.VISIBLE);

        if (currentTab == 0) {
            btnNext.setText("Selanjutnya");
            btnNext.setEnabled(true);
        } else if (currentTab == 1) {
            btnNext.setText("Selanjutnya");
            btnNext.setEnabled(cbAgreeTos.isChecked());
        } else {
            btnNext.setText("Mulai Gunakan Nuxora");
            btnNext.setEnabled(true);
        }
    }

    private int resolveThemeColor(int attrRes) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attrRes, tv, true);
        return tv.data;
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "Tidak dapat membuka browser: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void completeOnboarding() {
        SharedPreferences prefs = getSharedPreferences(SettingsFragment.PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putBoolean(PREF_ONBOARDING_DONE, true).apply();

        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        finish();
    }

    @Override
    public void onBackPressed() {
        if (currentTab > 0) {
            currentTab--;
            updateTabUi();
        } else {
            super.onBackPressed();
        }
    }
}
