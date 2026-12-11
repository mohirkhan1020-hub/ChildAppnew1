package com.example.childapp.activities;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.childapp.R;
import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PermissionHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.workers.ReportUploadWorker;
import com.example.childapp.workers.TimeLimitWorker;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

import java.util.Map;

public class ChildAuthActivity extends AppCompatActivity {

    private TextView tvTitle, tvToggleMode;
    private TextInputEditText etEmail, etPassword;
    private MaterialButton btnSubmit, btnUseCode;
    private ProgressBar progressBar;

    private boolean isSignUpMode = true;
    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_child_auth);

        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);

        if (prefsHelper.isDeviceLinked()) {
            routeAfterAuth();
            return;
        }

        tvTitle = findViewById(R.id.tvChildAuthTitle);
        tvToggleMode = findViewById(R.id.tvToggleAuthMode);
        etEmail = findViewById(R.id.etChildEmail);
        etPassword = findViewById(R.id.etChildPassword);
        btnSubmit = findViewById(R.id.btnChildAuthSubmit);
        btnUseCode = findViewById(R.id.btnUseLinkCode);
        progressBar = findViewById(R.id.progressChildAuth);

        tvToggleMode.setOnClickListener(v -> {
            isSignUpMode = !isSignUpMode;
            tvTitle.setText(isSignUpMode ? "Create Account" : "Sign In");
            btnSubmit.setText(isSignUpMode ? "Create Account" : "Sign In");
            tvToggleMode.setText(isSignUpMode
                    ? "Already have an account? Sign In"
                    : "Don't have an account? Create Account");
        });

        btnSubmit.setOnClickListener(v -> attemptEmailAuth());

        btnUseCode.setOnClickListener(v -> startActivity(new Intent(this, LinkDeviceActivity.class)));
    }

    private void attemptEmailAuth() {
        String email = etEmail.getText() != null ? etEmail.getText().toString().trim() : "";
        String pass = etPassword.getText() != null ? etPassword.getText().toString().trim() : "";

        if (TextUtils.isEmpty(email) || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            etEmail.setError("Enter a valid Gmail / Email");
            return;
        }
        if (pass.length() < 6) {
            etPassword.setError("Password must be at least 6 characters");
            return;
        }

        setLoading(true);
        firebaseHelper.signUpOrSignInWithEmail(isSignUpMode, email, pass, AppInfoHelper.getDeviceName(),
                new FirebaseHelper.LinkCallback() {
                    @Override
                    public void onSuccess(String deviceId) {
                        prefsHelper.setDeviceId(deviceId);
                        prefsHelper.setOnboardingDone(true);
                        prefsHelper.setLastSyncTime(System.currentTimeMillis());

                        new Thread(() -> {
                            Map<String, String> apps = AppInfoHelper.getInstalledApps(getApplicationContext());
                            firebaseHelper.uploadInstalledApps(deviceId, apps);
                        }).start();

                        Intent linkedIntent = new Intent(LinkDeviceActivity.ACTION_DEVICE_LINKED);
                        linkedIntent.setPackage(getPackageName());
                        sendBroadcast(linkedIntent);

                        FirebaseCommandService.startService(getApplicationContext());
                        TimeLimitWorker.schedule(getApplicationContext());
                        ReportUploadWorker.schedule(getApplicationContext());

                        if (isFinishing() || isDestroyed()) return;
                        setLoading(false);
                        Toast.makeText(ChildAuthActivity.this, "Account ready!", Toast.LENGTH_SHORT).show();
                        routeAfterAuth();
                    }

                    @Override
                    public void onFailure(String errorMessage) {
                        if (isFinishing() || isDestroyed()) return;
                        setLoading(false);
                        Toast.makeText(ChildAuthActivity.this, errorMessage, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void routeAfterAuth() {
        Intent next = PermissionHelper.hasAllPermissions(this)
                ? new Intent(this, YouTubePlayerActivity.class)
                : new Intent(this, PermissionsActivity.class);
        next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(next);
        finish();
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnSubmit.setEnabled(!loading);
        btnUseCode.setEnabled(!loading);
    }
}
