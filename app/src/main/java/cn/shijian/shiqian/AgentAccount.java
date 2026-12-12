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

/** A single opt-in native account for one fixed origin. No getter is exposed to a WebView. */
final class AgentAccount {
    static final String PAGE = "https://agentrouter.org/login";
    private static final String KEY = "cn.shijian.shiqian.agent.login.v1";
    private static final String STORE = "AndroidKeyStore";
    private final SharedPreferences prefs;

    AgentAccount(Context context) {
        prefs = context.getSharedPreferences("agent_account", Context.MODE_PRIVATE);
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
    boolean reserve() {
        synchronized (AgentAccount.class) {
            return "ready".equals(state()) && prefs.edit().putString("attempt", day()).commit();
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

    private void save(String name, String password) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(PAGE.getBytes(StandardCharsets.UTF_8));
        byte[] bytes = new JSONObject().put("username", name).put("password", password)
                .toString().getBytes(StandardCharsets.UTF_8);
        try {
            String encrypted = Base64.encodeToString(cipher.doFinal(bytes), Base64.NO_WRAP);
            if (!prefs.edit().putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                    .putString("payload", encrypted).remove("blocked").commit()) throw new IllegalStateException();
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    byte[] loginBody() throws Exception {
        byte[] iv = Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(PAGE.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(Base64.decode(prefs.getString("payload", ""), Base64.NO_WRAP));
    }

    boolean forget() {
        boolean cleared = prefs.edit().remove("payload").remove("iv").remove("blocked").commit();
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

    AlertDialog settings(Activity owner, Runnable changed) {
        boolean enrolled = !"off".equals(state());
        int pad = (int) (owner.getResources().getDisplayMetrics().density * 22);
        LinearLayout body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, pad / 2, pad, 0);
        TextView note = new TextView(owner);
        note.setTextSize(14);
        note.setLineSpacing(0, 1.16f);
        String reason = "blocked".equals(state()) ? "自动重登已暂停，请重新设置。\n" :
                "used".equals(state()) ? "今天已尝试，修改后明天生效。\n" : "";
        note.setText(reason + "只用于你在 agentrouter.org 的一个账号。邮箱或用户名和密码会加密保存在这台手机上。"
                + "一键签到或每日首开时，拾签可在无需解锁确认的情况下登录，每天最多一次。遇到验证需你本人完成。"
                + (enrolled ? "\n重新填写可替换账号。关闭会删除保存的登录信息。" : ""));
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
                .setPositiveButton(enrolled ? "更新账号" : "保存并开启", null);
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
            if (!forget()) {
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
                save(id, password.getText().toString());
                dialog.dismiss();
                changed.run();
            } catch (Exception unavailable) {
                Toast.makeText(owner, "本机加密保存失败，请使用手动登录", Toast.LENGTH_LONG).show();
            }
        });
        return dialog;
    }
}
