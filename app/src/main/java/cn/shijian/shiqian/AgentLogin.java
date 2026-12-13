package cn.shijian.shiqian;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/** A fresh sign-in is the daily action at AgentRouter. Never import or export web sessions. */
final class AgentLogin implements Runnable {
    final int id;
    private final AgentAccount account;
    private final String page;
    private final String origin;
    private final MainActivity owner;
    private volatile boolean cancelled;
    private volatile boolean submitted;

    boolean submitted() { return submitted; }
    void record(String result) { account.result(result, submitted); }
    private volatile boolean paused;
    private volatile HttpsURLConnection pending;

    AgentLogin(int id, MainActivity owner, AgentAccount account, String page) {
        this.id = id;
        this.owner = owner;
        this.account = account;
        this.page = page;
        this.origin = AgentAccount.originFor(page);
    }

    @Override public void run() {
        final String result = attempt();
        if (!cancelled) owner.runOnUiThread(() -> owner.finishLogin(this, result));
    }

    void pause() { paused = true; }

    void cancel() {
        cancelled = true;
        HttpsURLConnection current = pending;
        if (current != null) new Thread(current::disconnect, "stop-signin").start();
    }

    private String attempt() {
        try {
            if (!account.eligible(page)) return "needsRelogin";
            JSONObject info = request(null);
            String gate = preflight(info);
            if (gate != null) return gate;
            if (cancelled || paused) return "needsRelogin";
            byte[] body;
            try {
                body = account.loginBody(page);
            } catch (Exception unavailable) {
                account.block();
                return "accountError";
            }
            try {
                if (cancelled || paused || !account.reserve(page)) return "needsRelogin";
                submitted = true;
                String result = outcome(request(body));
                if ("accountError".equals(result)) account.block();
                return result;
            } finally {
                Arrays.fill(body, (byte) 0);
            }
        } catch (HttpError e) {
            if (e.status == 429) return "limited";
            if (e.status == 403 || e.status == 412 || e.status == 428) return "verify";
            if (submitted && e.status == 401) {
                account.block();
                return "accountError";
            }
            return submitted ? "loginUnknown" : "network";
        } catch (Exception unavailable) {
            return submitted ? "loginUnknown" : "network";
        }
    }

    static String preflight(JSONObject settings) {
        JSONObject data = settings.optJSONObject("data");
        if (!Boolean.TRUE.equals(settings.opt("success")) || data == null) return "needsRelogin";
        if (!Boolean.FALSE.equals(data.opt("turnstile_check"))) return "verify";
        if (Boolean.FALSE.equals(data.opt("password_login")) ||
                Boolean.FALSE.equals(data.opt("password_login_enabled"))) return "needsRelogin";
        return null;
    }

    static String outcome(JSONObject response) {
        JSONObject data = response.optJSONObject("data");
        String msg = response.optString("message", "").toLowerCase(Locale.ROOT);
        if ((data != null && (data.optBoolean("require_2fa") || data.optBoolean("requires_2fa")
                || data.optBoolean("two_factor_required") || data.optBoolean("mfa_required"))) ||
                msg.matches("(?s).*(验证|captcha|turnstile|2fa|two.factor|challenge|otp|mfa).*")) return "verify";
        if (msg.contains("频繁") || msg.contains("too many")) return "limited";
        if (Boolean.FALSE.equals(response.opt("success"))) return "accountError";
        if (!Boolean.TRUE.equals(response.opt("success")) || data == null ||
                data.optLong("id", 0) <= 0 || data.optString("username", "").isEmpty()) return "loginUnknown";
        return Boolean.TRUE.equals(data.opt("checked_in")) ? "done" : "loggedIn";
    }

    private static final class HttpError extends IOException {
        final int status;
        HttpError(int code) { status = code; }
    }

    private JSONObject request(byte[] body) throws Exception {
        URL url = new URL(origin + (body == null ? "/api/status" : "/api/user/login"));
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        pending = conn;
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(5500);
            conn.setReadTimeout(6500);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json");
            if (cancelled || paused) throw new IOException();
            if (body != null) {
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(body.length);
                conn.setDoOutput(true);
                try (OutputStream output = conn.getOutputStream()) {
                    if (cancelled || paused) throw new IOException();
                    output.write(body);
                }
            }
            int code = conn.getResponseCode();
            if (code != 200) throw new HttpError(code);
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int count;
                while ((count = in.read(buf)) != -1) {
                    if (cancelled || bytes.size() + count > 524288) throw new IOException();
                    bytes.write(buf, 0, count);
                }
                String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
                if (text.startsWith("<")) throw new HttpError(403);
                return new JSONObject(text);
            }
        } finally {
            pending = null;
            conn.disconnect();
        }
    }
}
