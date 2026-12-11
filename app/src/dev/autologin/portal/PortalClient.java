package dev.autologin.portal;

import android.net.Network;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Talks to the Sophos/Cyberoam captive portal, mirroring what httpclient.js does:
 *   login:      POST /login.xml   mode=191&username=..&password=..&a=<ms>&producttype=2
 *   keep-alive: GET  /live?mode=192&username=..&a=<ms>&producttype=2
 * Every request is sent on the given Wi-Fi Network, never over mobile data.
 */
final class PortalClient {
    private static final String PRODUCT_TYPE_ANDROID = "2";
    private static final int TIMEOUT_MS = 6000;

    static final class Result {
        final boolean ok;
        final String status;   // e.g. LIVE, LOGIN, CHALLENGE, ack, nack, ERROR
        final String message;  // human readable

        Result(boolean ok, String status, String message) {
            this.ok = ok;
            this.status = status;
            this.message = message;
        }
    }

    private final Network network;
    private final String base;

    PortalClient(Network network, String portalBase) {
        this.network = network;
        this.base = portalBase.endsWith("/") ? portalBase.substring(0, portalBase.length() - 1) : portalBase;
    }

    Result login(String username, String password) {
        // The portal page doubles single quotes in the username before sending.
        String user = username.replace("'", "''");
        String body = "mode=191"
                + "&username=" + enc(user)
                + "&password=" + enc(password)
                + "&a=" + System.currentTimeMillis()
                + "&producttype=" + PRODUCT_TYPE_ANDROID;
        try {
            String xml = request("POST", base + "/login.xml", body);
            String status = tag(xml, "status");
            String message = tag(xml, "message");
            if (message != null) message = message.replace("{username}", username);
            if ("LIVE".equals(status)) {
                return new Result(true, status, message != null ? message : "Signed in");
            }
            if ("CHALLENGE".equals(status)) {
                return new Result(false, status, "Portal asked for an extra step (CHALLENGE); sign in manually once");
            }
            return new Result(false, status == null ? "UNKNOWN" : status,
                    message != null ? message : "Unexpected reply from portal");
        } catch (IOException e) {
            return new Result(false, "ERROR", "Could not reach portal: " + e.getMessage());
        }
    }

    /** Returns ok=true when the firewall still considers us signed in. */
    Result live(String username) {
        String url = base + "/live?mode=192"
                + "&username=" + enc(username.toLowerCase())
                + "&a=" + System.currentTimeMillis()
                + "&producttype=" + PRODUCT_TYPE_ANDROID;
        try {
            String xml = request("GET", url, null);
            String ack = tag(xml, "ack");
            if ("ack".equals(ack)) return new Result(true, ack, "Still signed in");
            if ("live_off".equals(ack)) return new Result(true, ack, "Keep-alive not required by portal");
            return new Result(false, ack == null ? "UNKNOWN" : ack, "Session ended");
        } catch (IOException e) {
            return new Result(false, "ERROR", "Could not reach portal: " + e.getMessage());
        }
    }

    private String request(String method, String url, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) network.openConnection(new URL(url));
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            if (code >= 400) throw new IOException("HTTP " + code);
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    /** Value of the first <name>…</name> element, with CDATA unwrapped. */
    static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<" + name + ">\\s*(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?\\s*</" + name + ">",
                Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }
}
