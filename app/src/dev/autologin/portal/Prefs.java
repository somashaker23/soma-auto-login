package dev.autologin.portal;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Settings storage. The password is encrypted with a key kept in the Android Keystore. */
final class Prefs {
    static final String DEFAULT_SSID = "";
    static final String DEFAULT_DOMAIN = "";
    /** Default address of the Sophos/Cyberoam captive portal. */
    static final String DEFAULT_PORTAL = "http://172.16.16.16:8090";

    private static final String FILE = "settings";
    private static final String KEY_ALIAS = "portal_password_key";

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    String ssid() { return sp.getString("ssid", DEFAULT_SSID); }
    String domain() { return sp.getString("domain", DEFAULT_DOMAIN); }
    String portal() { return sp.getString("portal", DEFAULT_PORTAL); }
    String username() { return sp.getString("username", ""); }
    boolean enabled() { return sp.getBoolean("enabled", true); }

    String lastStatus() { return sp.getString("last_status", "Not run yet"); }
    long lastAttempt() { return sp.getLong("last_attempt", 0); }
    boolean lastOk() { return sp.getBoolean("last_ok", false); }

    void saveSettings(String ssid, String domain, String portal, String username, String password, boolean enabled) {
        SharedPreferences.Editor e = sp.edit()
                .putString("ssid", ssid.trim())
                .putString("portal", portal.trim().isEmpty() ? DEFAULT_PORTAL : portal.trim())
                .putString("domain", domain.trim())
                .putString("username", username.trim())
                .putBoolean("enabled", enabled);
        if (password != null && !password.isEmpty()) {
            e.putString("password_enc", encrypt(password));
        }
        e.apply();
    }

    boolean hasPassword() { return sp.contains("password_enc"); }

    String password() {
        String enc = sp.getString("password_enc", null);
        return enc == null ? "" : decrypt(enc);
    }

    void recordResult(boolean ok, String status) {
        sp.edit().putBoolean("last_ok", ok)
                .putString("last_status", status)
                .putLong("last_attempt", System.currentTimeMillis())
                .apply();
    }

    // ---- Keystore-backed AES-GCM ----

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return kg.generateKey();
    }

    private static String encrypt(String plain) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException("Could not encrypt password", e);
        }
    }

    private static String decrypt(String enc) {
        try {
            String[] parts = enc.split(":", 2);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
