package cn.shijian.shiqian;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One opt-in account bound to one explicitly selected origin, including across upgrades. */
final class AgentAccount {
    private static final String PRIMARY = "https://agentrouter.org";
    private static final String ALTERNATE = "https://ps.air-outer.com";
    static final String PAGE = PRIMARY + "/login";
    static final String ALT_PAGE = ALTERNATE + "/login";
    static boolean isPage(String page) { return PAGE.equals(page) || ALT_PAGE.equals(page); }
    static String originFor(String page) {
        if (PAGE.equals(page)) return PRIMARY;
        if (ALT_PAGE.equals(page)) return ALTERNATE;
        throw new IllegalArgumentException("Unsupported AgentRouter domain");
    }
    private static final String KEY = "cn.shijian.shiqian.agent.login.v1";
    private static final String STORE = "AndroidKeyStore";
    private final SharedPreferences prefs;

    AgentAccount(Context context) {
        prefs = context.getSharedPreferences("agent_account", Context.MODE_PRIVATE);
    }

    String boundPage() {
        if (!prefs.contains("payload")) return "";
        // The 1.2 and 1.3.0 vaults could only have been created for the original domain.
        return prefs.getString("bound_page", PAGE);
    }

    boolean eligible(String page) {
        return isPage(page) && page.equals(boundPage()) && "ready".equals(state());
    }

    private static String day() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new Date());
    }

    String state() {
        if (!prefs.contains("payload")) return "off";
        if (prefs.getBoolean("blocked", false)) return "blocked";
        return day().equals(prefs.getString("attempt", "")) ? "used" : "ready";
    }

    // Keep the daily limit across an account change or removal.
    boolean reserve(String page) {
        synchronized (AgentAccount.class) {
            return eligible(page) && prefs.edit().putString("attempt", day()).commit();
        }
    }

    void block() {
        prefs.edit().putBoolean("blocked", true).commit();
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        if (store.containsAlias(KEY)) return (SecretKey) store.getKey(KEY, null);
        if (!create) throw new IllegalStateException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    private void save(String page, String name, String password) throws Exception {
        if (!isPage(page)) throw new IllegalArgumentException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(page.getBytes(StandardCharsets.UTF_8));
        byte[] bytes = new JSONObject().put("username", name).put("password", password)
                .toString().getBytes(StandardCharsets.UTF_8);
        try {
            String encrypted = Base64.encodeToString(cipher.doFinal(bytes), Base64.NO_WRAP);
            if (!prefs.edit().putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                    .putString("payload", encrypted).putString("bound_page", page)
                    .remove("blocked").commit()) throw new IllegalStateException();
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    byte[] loginBody(String page) throws Exception {
        if (!isPage(page) || !page.equals(boundPage())) throw new IllegalStateException();
        byte[] iv = Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(page.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(Base64.decode(prefs.getString("payload", ""), Base64.NO_WRAP));
    }

    boolean forget(String page) {
        if (!isPage(page) || !page.equals(boundPage())) return false;
        boolean cleared = prefs.edit().remove("payload").remove("iv").remove("bound_page").remove("blocked").commit();
        try {
            KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            store.deleteEntry(KEY);
            return true;
        } catch (Exception unavailable) {
            return cleared;
        }
    }

    private EditText input(Activity owner, String hint, int kind, int max) {
        EditText field = new EditText(owner);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | kind | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setSaveEnabled(false);
        field.setFilters(new InputFilter[] { new InputFilter.LengthFilter(max) });
        if (Build.VERSION.SDK_INT >= 26) {
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setImeOptions(field.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        return field;
    }

    AlertDialog settings(Activity owner, String page, Runnable changed) {
        String destination = originFor(page);
        boolean enrolled = page.equals(boundPage());
        boolean replacing = !enrolled && !boundPage().isEmpty();
        int pad = (int) (owner.getResources().getDisplayMetrics().density * 22);
        LinearLayout body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, pad / 2, pad, 0);
        TextView note = new TextView(owner);
        note.setTextSize(14);
        note.setLineSpacing(0, 1.16f);
        String reason = enrolled && "blocked".equals(state()) ? "自动重登已暂停，请重新设置。\n" :
                day().equals(prefs.getString("attempt", "")) ? "今天已尝试，修改后明天生效。\n" : "";
        note.setText("登录到 " + destination + "\n" + reason
                + (ALT_PAGE.equals(page) ? "这是备用域名。请确认你信任该地址，再填写本站账号。\n" : "")
                + (replacing ? "保存将关闭原域名的自动重登并替换本机登录信息，原密码不会转用。\n" : "")
                + "账号密码在本机加密保存，只提交给上面的地址。一键签到或每日首开时无需再次确认，两个入口合计每天最多一次。"
                + (enrolled ? "\n关闭会删除已保存的登录信息。" : ""));
        body.addView(note);
        EditText name = input(owner, "邮箱或用户名", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 254);
        EditText password = input(owner, "AgentRouter 密码", InputType.TYPE_TEXT_VARIATION_PASSWORD, 512);
        body.addView(name);
        body.addView(password);
        ScrollView scroller = new ScrollView(owner);
        scroller.addView(body);
        AlertDialog.Builder builder = new AlertDialog.Builder(owner)
                .setTitle("AgentRouter 自动重登")
                .setView(scroller)
                .setNegativeButton("取消", null)
                .setPositiveButton(enrolled ? "更新账号" : replacing ? "替换并开启" : "保存并开启", null);
        if (enrolled) builder.setNeutralButton("关闭并删除", null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.setOnDismissListener(ignored -> {
            name.getText().clear();
            password.getText().clear();
        });
        dialog.show();
        if (enrolled) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (!forget(page)) {
                Toast.makeText(owner, "删除失败，请重试", Toast.LENGTH_LONG).show();
                return;
            }
            dialog.dismiss();
            changed.run();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String id = name.getText().toString().trim();
            if (id.isEmpty()) { name.setError("请填写邮箱或用户名"); return; }
            if (password.length() == 0) { password.setError("请填写密码"); return; }
            try {
                save(page, id, password.getText().toString());
                dialog.dismiss();
                changed.run();
            } catch (Exception unavailable) {
                Toast.makeText(owner, "本机加密保存失败，请使用手动登录", Toast.LENGTH_LONG).show();
            }
        });
        return dialog;
    }
}
