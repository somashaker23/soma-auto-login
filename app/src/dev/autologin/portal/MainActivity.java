package dev.autologin.portal;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.Filter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** One screen: credentials, Wi-Fi name, on/off switch, "Sign in now" and the last result. */
public class MainActivity extends Activity {
    private EditText domain, portal, username, password;
    private AutoCompleteTextView ssid;
    private Switch enabled;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs p = new Prefs(this);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        col.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Office Wi-Fi Login");
        title.setTextSize(24);
        col.addView(title);

        TextView about = new TextView(this);
        about.setText("Signs in to a Sophos/Cyberoam captive portal automatically when you join the Wi-Fi below. "
                + "Your password is stored encrypted on this phone only.");
        about.setPadding(0, dp(6), 0, dp(14));
        col.addView(about);

        username = field(col, "Username", p.username(), InputType.TYPE_CLASS_TEXT);
        password = field(col, p.hasPassword() ? "Password (saved, leave blank to keep)" : "Password", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ssid = ssidField(col, p.ssid());
        domain = field(col, "Fallback: network domain (optional, used if Wi-Fi name is hidden)", p.domain(),
                InputType.TYPE_CLASS_TEXT);
        portal = field(col, "Portal address", p.portal(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        enabled = new Switch(this);
        enabled.setText("Sign in automatically");
        enabled.setChecked(p.enabled());
        enabled.setPadding(0, dp(10), 0, dp(10));
        col.addView(enabled);

        Button save = new Button(this);
        save.setText("Save");
        save.setOnClickListener(v -> save());
        col.addView(save);

        Button now = new Button(this);
        now.setText("Sign in now");
        now.setOnClickListener(v -> signInNow());
        col.addView(now);

        status = new TextView(this);
        status.setPadding(0, dp(16), 0, 0);
        col.addView(status);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        // Android 15+ draws edge-to-edge; keep content clear of the status/navigation bars.
        sv.setOnApplyWindowInsetsListener((View v, WindowInsets insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(sv);

        AutoLogin.register(this);
        askPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void save() {
        if (username.getText().toString().trim().isEmpty() || ssid.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Enter the Wi-Fi name and your username", Toast.LENGTH_SHORT).show();
            return;
        }
        new Prefs(this).saveSettings(ssid.getText().toString(), domain.getText().toString(),
                portal.getText().toString(), username.getText().toString(), password.getText().toString(), enabled.isChecked());
        password.setText("");
        password.setHint("Password (saved, leave blank to keep)");
        AutoLogin.register(this);
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        refreshStatus();
    }

    private void signInNow() {
        status.setText("Signing in…");
        new Thread(() -> {
            Network n = AutoLogin.findOfficeNetwork(this);
            final String msg;
            if (n == null) {
                msg = "Not connected to the office Wi-Fi (or the Wi-Fi name is hidden: allow Location).";
            } else {
                PortalClient.Result r = AutoLogin.login(this, n);
                msg = (r.ok ? "✓ " : "✗ ") + r.message;
            }
            runOnUiThread(() -> {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                refreshStatus();
            });
        }).start();
    }

    private void refreshStatus() {
        Prefs p = new Prefs(this);
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network active = null;
        for (Network n : cm.getAllNetworks()) {
            if (AutoLogin.isOffice(this, n)) { active = n; break; }
        }
        StringBuilder s = new StringBuilder();
        s.append("Office Wi-Fi connected: ").append(active != null ? "yes" : "no").append('\n');
        boolean loc = checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
        s.append("Background location (to read Wi-Fi name): ").append(loc ? "allowed" : "NOT allowed").append('\n');
        s.append("Last result: ").append(p.lastStatus());
        if (p.lastAttempt() > 0) {
            s.append(" (").append(DateUtils.getRelativeTimeSpanString(p.lastAttempt())).append(')');
        }
        status.setText(s);
    }

    private void askPermissions() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    /** Wi-Fi name: a dropdown of the connected + nearby networks, but still typeable. */
    private AutoCompleteTextView ssidField(LinearLayout parent, String value) {
        TextView label = new TextView(this);
        label.setText("Wi-Fi name (tap to pick)");
        label.setPadding(0, dp(8), 0, 0);
        parent.addView(label);
        AutoCompleteTextView e = new AutoCompleteTextView(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint("Choose your Wi-Fi");
        e.setThreshold(0);
        e.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, android.R.drawable.arrow_down_float, 0);
        View.OnClickListener open = v -> {
            e.setAdapter(new AllItemsAdapter(nearbySsids()));
            e.showDropDown();
        };
        e.setOnClickListener(open);
        e.setOnFocusChangeListener((v, has) -> { if (has) open.onClick(v); });
        parent.addView(e);
        return e;
    }

    /** Connected Wi-Fi first, then nearby networks by signal strength. */
    @SuppressWarnings("deprecation")
    private List<String> nearbySsids() {
        Set<String> names = new LinkedHashSet<>();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                String s = AutoLogin.currentSsid(this, caps);
                if (s != null) names.add(s);
            }
        }
        WifiManager wm = getSystemService(WifiManager.class);
        try {
            wm.startScan(); // refresh for next time; Android may throttle this
            List<ScanResult> results = new ArrayList<>(wm.getScanResults());
            results.sort((a, b) -> Integer.compare(b.level, a.level));
            for (ScanResult r : results) {
                if (r.SSID != null && !r.SSID.isEmpty()) names.add(r.SSID);
            }
        } catch (SecurityException ignored) {
            // no location permission: only the typed value is available
        }
        if (names.isEmpty()) names.add(ssid != null ? ssid.getText().toString() : "");
        names.remove("");
        return new ArrayList<>(names);
    }

    /** Adapter that always shows every item, not just ones matching the typed text. */
    private final class AllItemsAdapter extends ArrayAdapter<String> {
        private final List<String> items;

        AllItemsAdapter(List<String> items) {
            super(MainActivity.this, android.R.layout.simple_dropdown_item_1line, new ArrayList<>(items));
            this.items = items;
        }

        @Override
        public Filter getFilter() {
            return new Filter() {
                @Override
                protected FilterResults performFiltering(CharSequence c) {
                    FilterResults r = new FilterResults();
                    r.values = items;
                    r.count = items.size();
                    return r;
                }

                @Override
                protected void publishResults(CharSequence c, FilterResults r) {
                    notifyDataSetChanged();
                }
            };
        }
    }

    private EditText field(LinearLayout parent, String hint, String value, int type) {
        TextView label = new TextView(this);
        label.setText(hint);
        label.setPadding(0, dp(8), 0, 0);
        parent.addView(label);
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setText(value);
        e.setSingleLine(true);
        parent.addView(e);
        return e;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
