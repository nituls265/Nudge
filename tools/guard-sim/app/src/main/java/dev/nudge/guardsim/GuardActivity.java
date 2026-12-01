package dev.nudge.guardsim;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * A stand-in for a banking app that refuses to run while a third-party
 * accessibility service is enabled, like the HDFC and IRCTC screens. It does
 * nothing else. Use it to see whether Nudge steps aside in time.
 *
 * The check can run at three moments, to cover how real apps differ:
 *   LAUNCH   once, when the screen is created
 *   RESUME   every time the screen comes to the front
 *   PERIODIC once a second while the screen is in front
 * Pick one with the buttons, or launch with:  --es mode LAUNCH|RESUME|PERIODIC
 * Every check is written to logcat (tag GuardSim) and to files/checks.log.
 */
public class GuardActivity extends Activity {

    private static final String TAG = "GuardSim";
    private static final String PREFS = "guard";

    private enum Mode { LAUNCH, RESUME, PERIODIC }

    private Mode mode = Mode.RESUME;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView history;
    private AlertDialog blockDialog;
    private boolean resumed;
    private int blocked, allowed;

    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            if (mode == Mode.PERIODIC) check("periodic");
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String requested = getIntent().getStringExtra("mode");
        if (requested != null) {
            try { mode = Mode.valueOf(requested.toUpperCase(Locale.US)); } catch (IllegalArgumentException ignored) { }
        } else {
            String saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString("mode", null);
            if (saved != null) mode = Mode.valueOf(saved);
        }

        buildUi();
        if (mode == Mode.LAUNCH) check("launch");
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (mode == Mode.RESUME) check("resume");
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, 1000);
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(periodic);
        super.onPause();
    }

    // ── The check ─────────────────────────────────────────────────────────────

    /** Third-party (non-system) accessibility services that are switched on. */
    private List<String> thirdPartyServices() {
        List<String> found = new ArrayList<>();
        AccessibilityManager am = (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
        PackageManager pm = getPackageManager();
        for (AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            ApplicationInfo app = info.getResolveInfo().serviceInfo.applicationInfo;
            boolean system = (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            if (!system) found.add(String.valueOf(app.loadLabel(pm)));
        }
        return found;
    }

    private void check(String why) {
        List<String> services = thirdPartyServices();
        boolean blockedNow = !services.isEmpty();
        if (blockedNow) blocked++; else allowed++;

        String raw = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String line = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date())
                + "  " + why + "  mode=" + mode
                + "  " + (blockedNow ? "BLOCKED by " + services : "allowed")
                + "  (enabled list: " + (raw == null || raw.isEmpty() ? "none" : raw) + ")";
        Log.i(TAG, line);
        try (FileOutputStream out = openFileOutput("checks.log", MODE_APPEND)) {
            out.write((line + "\n").getBytes());
        } catch (Exception e) {
            Log.w(TAG, "could not write log", e);
        }

        status.setText(blockedNow ? "BLOCKED by " + services : "Allowed: no third-party accessibility service");
        history.append(line + "\n");
        refreshCounts();

        if (blockedNow) showBlock(services.get(0)); else dismissBlock();
    }

    private void showBlock(String serviceApp) {
        if (blockDialog != null && blockDialog.isShowing()) return;
        blockDialog = new AlertDialog.Builder(this)
                .setTitle("Third party accessibility services enabled")
                .setMessage("Third party accessibility services can be insecure, please uninstall app "
                        + serviceApp + " to continue")
                .setCancelable(false)
                .setPositiveButton("Open Settings", (d, w) ->
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("Close App", (d, w) -> finish())
                .show();
    }

    private void dismissBlock() {
        if (blockDialog != null && blockDialog.isShowing()) blockDialog.dismiss();
    }

    // ── Screen ────────────────────────────────────────────────────────────────

    private void refreshCounts() {
        setTitle("Guard Sim: blocked " + blocked + ", allowed " + allowed);
    }

    private void buildUi() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText("Guard Sim (pretend bank)");
        title.setTextSize(22);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(16);
        status.setText("Not checked yet");
        status.setPadding(0, pad, 0, pad);
        root.addView(status);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        for (Mode m : Mode.values()) {
            Button b = new Button(this);
            b.setText(m.name());
            b.setOnClickListener((View v) -> {
                mode = m;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("mode", m.name()).apply();
                history.append("-- check timing set to " + m + "\n");
            });
            buttons.addView(b);
        }
        root.addView(buttons);

        Button now = new Button(this);
        now.setText("Check now");
        now.setOnClickListener(v -> check("manual"));
        root.addView(now);

        history = new TextView(this);
        history.setTextSize(11);
        history.setTypeface(android.graphics.Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(history);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }
}
