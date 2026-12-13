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
import android.widget.Switch;
import org.json.JSONArray;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

/** One user-enrolled identity, bound to a slot and one exact HTTPS destination. */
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
    static final String LEGACY = "legacy";
    private final SharedPreferences prefs;
    final String slot;
    private final String prefix;

    AgentAccount(Context context) {
        this(context.getSharedPreferences("agent_account", Context.MODE_PRIVATE), LEGACY);
    }
    private AgentAccount(SharedPreferences store, String id) {
        if (!valid(id)) throw new IllegalArgumentException();
        prefs = store;
        slot = id;
        // In-place migration: 1.4.1's unprefixed keys, alias and AAD remain intact.
        prefix = LEGACY.equals(id) ? "" : id + ".";
    }
    static boolean valid(String id) {
        return LEGACY.equals(id) || (id != null && id.matches("[a-f0-9]{32}"));
    }
    AgentAccount select(String id) { return new AgentAccount(prefs, id); }
    private String keyName() { return prefix.isEmpty() ? KEY : KEY + "." + slot; }
    private String read(String field) { return prefs.getString(prefix + field, ""); }
    private boolean flag(String field) { return prefs.getBoolean(prefix + field, false); }
    String boundPage() {
        if (!prefs.contains(prefix + "payload")) return "";
        return prefs.getString(prefix + "bound_page", prefix.isEmpty() ? PAGE : "");
    }

    List<AgentAccount> accounts() {
        List<AgentAccount> list = new ArrayList<>();
        for (String name : prefs.getAll().keySet()) {
            if ("payload".equals(name)) list.add(select(LEGACY));
            else if (name.matches("[a-f0-9]{32}[.]payload")) list.add(select(name.substring(0,32)));
        }
        return list;
    }

    private static String day() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new Date());
    }

    boolean eligible(String page) {
        return isPage(page) && page.equals(boundPage()) && "ready".equals(state());
    }
    String state() {
        if (boundPage().isEmpty()) return "off";
        if (flag("paused")) return "paused";
        if (flag("blocked")) return "blocked";
        if (day().equals(prefs.getString("limitedDay",""))) return "held";
        if (day().equals(read("attempt"))) return "used";
        if (day().equals(read("resultDay")) && ("verify".equals(read("result")) ||
                "limited".equals(read("result")) || "needsRelogin".equals(read("result")))) return "held";
        return "ready";
    }

    // A local opaque marker prevents retrying the same identity by deleting and re-adding it.
    private String identity(String username) throws Exception {
        String salt = prefs.getString("salt", "");
        if (salt.isEmpty()) {
            salt = UUID.randomUUID().toString();
            if (!prefs.edit().putString("salt", salt).commit()) throw new IllegalStateException();
        }
        byte[] bytes = (salt + username.trim().toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8);
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes), Base64.NO_WRAP);
    }
    private static String masked(String name) {
        int at = name.lastIndexOf('@');
        String local = at < 0 ? name : name.substring(0,at);
        String start = local.substring(0, Math.min(local.length() > 4 ? 2 : 1, local.length()));
        String end = local.length() > 3 ? local.substring(local.length()-2) : "";
        return start + "***" + end + (at < 0 ? "" : name.substring(at));
    }
    private String username() throws Exception {
        byte[] bytes = loginBody(boundPage());
        try { return new JSONObject(new String(bytes, StandardCharsets.UTF_8)).getString("username"); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }
    private void indexLegacy() throws Exception {
        if (!read("identity").isEmpty()) return;
        String name = username(), tag = identity(name);
        SharedPreferences.Editor edit = prefs.edit().putString(prefix + "identity", tag)
                .putString(prefix + "hint", masked(name));
        if (day().equals(read("attempt"))) edit.putString("used." + tag, day());
        if (!edit.commit()) throw new IllegalStateException();
    }
    String summaries() {
        JSONArray items = new JSONArray();
        for (AgentAccount entry : accounts()) {
            if (!isPage(entry.boundPage())) continue;
            try { entry.indexLegacy(); } catch (Exception ignored) { entry.block(); }
            try {
                items.put(new JSONObject().put("id", entry.slot).put("page", entry.boundPage())
                        .put("mask", entry.read("hint")).put("state", entry.state())
                        .put("enabled", !entry.flag("paused")).put("day", entry.read("resultDay"))
                        .put("limited", day().equals(prefs.getString("limitedDay","")))
                        .put("status", entry.read("result")).put("lastLogin", entry.prefs.getLong(entry.prefix+"success",0)));
            } catch (org.json.JSONException ignored) { }
        }
        return items.toString();
    }
    boolean reserve(String page) {
        synchronized (AgentAccount.class) {
            if (!eligible(page)) return false;
            try { indexLegacy(); } catch (Exception e) { block(); return false; }
            String used = "used." + read("identity");
            String now = day();
            if (now.equals(prefs.getString(used, ""))) return false;
            return prefs.edit().putString(prefix + "attempt", now).putString(used, now)
                    .putString(prefix+"resultDay", now).putString(prefix+"result","loginUnknown").commit();
        }
    }
    void result(String status, boolean submitted) {
        if (!isPage(boundPage())) return;
        String date = read("attempt");
        SharedPreferences.Editor edit = prefs.edit().putString(prefix+"result",status)
                .putString(prefix+"resultDay",submitted && !date.isEmpty() ? date : day());
        if ("done".equals(status) || "loggedIn".equals(status)) edit.putLong(prefix+"success",System.currentTimeMillis());
        if ("accountError".equals(status)) edit.putBoolean(prefix+"blocked",true);
        if ("limited".equals(status)) edit.putString("limitedDay",day());
        edit.commit();
    }
    void block() { prefs.edit().putBoolean(prefix+"blocked",true).commit(); }
    boolean enable(String page, boolean on) {
        return isPage(page) && page.equals(boundPage()) && prefs.edit().putBoolean(prefix+"paused",!on).commit();
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        if (store.containsAlias(keyName())) return (SecretKey) store.getKey(keyName(), null);
        if (!create) throw new IllegalStateException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(keyName(),
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    void save(String page, String name, String password, boolean enabled) throws Exception {
        if (!isPage(page) || name.trim().isEmpty() || password.isEmpty()) throw new IllegalArgumentException();
        String tag = identity(name);
        boolean existing = !boundPage().isEmpty();
        if (existing && (!page.equals(boundPage()) || !tag.equals(read("identity")))) throw new IllegalArgumentException();
        for (AgentAccount other : accounts()) {
            if (slot.equals(other.slot)) continue;
            other.indexLegacy();
            if (tag.equals(other.read("identity"))) throw new IllegalArgumentException();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD((prefix+page).getBytes(StandardCharsets.UTF_8));
        byte[] bytes = new JSONObject().put("username",name).put("password",password).toString().getBytes(StandardCharsets.UTF_8);
        try {
            String encrypted = Base64.encodeToString(cipher.doFinal(bytes),Base64.NO_WRAP);
            SharedPreferences.Editor edit = prefs.edit().putString(prefix+"iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP))
                    .putString(prefix+"payload",encrypted).putString(prefix+"bound_page",page)
                    .putString(prefix+"identity",tag).putString(prefix+"hint",masked(name))
                    .putBoolean(prefix+"paused",!enabled).remove(prefix+"blocked");
            if (day().equals(prefs.getString("used."+tag,""))) edit.putString(prefix+"attempt",day());
            if (!edit.commit()) throw new IllegalStateException();
        } finally { Arrays.fill(bytes,(byte)0); }
    }
    byte[] loginBody(String page) throws Exception {
        if (!isPage(page) || !page.equals(boundPage())) throw new IllegalStateException();
        byte[] iv=Base64.decode(read("iv"),Base64.NO_WRAP);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,iv));
        cipher.updateAAD((prefix+page).getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(Base64.decode(read("payload"),Base64.NO_WRAP));
    }
    boolean forget(String page) {
        if (!isPage(page) || !page.equals(boundPage())) return false;
        SharedPreferences.Editor edit=prefs.edit();
        for (String field : new String[]{"payload","iv","bound_page","blocked","paused","hint","identity","result","resultDay","success"})
            edit.remove(prefix+field);
        if (!edit.commit()) return false;
        try {
            KeyStore store=KeyStore.getInstance(STORE);
            store.load(null);
            store.deleteEntry(keyName());
        } catch (Exception ignored) { /* ciphertext already removed */ }
        return true;
    }
    boolean forgetPage(String page) {
        if (!isPage(page)) return false;
        for (AgentAccount entry:accounts()) if (page.equals(entry.boundPage()) && !entry.forget(page)) return false;
        return true;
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
        boolean saved = page.equals(boundPage());
        if (!saved && !boundPage().isEmpty()) throw new IllegalArgumentException();
        String existing = "";
        if (saved) {
            try { indexLegacy(); existing = username(); }
            catch (Exception unavailable) { block(); }
        }
        boolean broken = saved && existing.isEmpty();
        int pad = (int) (owner.getResources().getDisplayMetrics().density * 20);
        LinearLayout body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad,pad/2,pad,0);
        TextView note = new TextView(owner);
        note.setTextSize(14);
        note.setLineSpacing(0,1.13f);
        String reason = broken ? "无法读取登录资料，请删除后重新绑定。" :
                flag("blocked") ? "重登已暂停，请核对账号并更新密码。" :
                day().equals(read("attempt")) ? "今天已尝试，下一次自动重登将在明天。" : "";
        note.setText(destination + (ALT_PAGE.equals(page) ? "（备用域名）" : "") + "\n"
                + (saved && !broken ? "已绑定 · 密码已加密保存\n" : "") + reason);
        body.addView(note);
        EditText name = input(owner,"邮箱或用户名",InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,254);
        name.setContentDescription("登录账号");
        if (saved) {
            name.setText(broken ? read("hint") : existing);
            name.setKeyListener(null);
            name.setLongClickable(false);
        }
        EditText password = input(owner,saved ? "新密码（留空保留原密码）" : "登录密码",InputType.TYPE_TEXT_VARIATION_PASSWORD,512);
        password.setContentDescription("登录密码");
        body.addView(name);
        body.addView(password);
        Switch enabled = new Switch(owner);
        enabled.setText("参与自动重登");
        enabled.setTextSize(16);
        enabled.setPadding(0,pad/2,0,pad/2);
        enabled.setChecked(!flag("paused"));
        body.addView(enabled);
        TextView help = new TextView(owner);
        help.setText("请仅绑定本人有权使用的账号。开启后，一键签到或每日首开时会按顺序登录，每个账号每天最多一次。需验证时由你处理。"
                + (saved ? "\n关闭开关会保留密码。更换身份请添加新账号，避免混用记录。" : "\n账号密码加密保存在本机，仅提交给上面的地址。"));
        body.addView(help);
        ScrollView scroller = new ScrollView(owner);
        scroller.addView(body);
        AlertDialog.Builder builder = new AlertDialog.Builder(owner)
                .setTitle(saved ? "重登设置" : "添加自动重登账号").setView(scroller)
                .setNegativeButton("取消",null).setPositiveButton(saved ? "保存设置" : "保存账号",null);
        if (saved) builder.setNeutralButton("删除登录资料",null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.setOnDismissListener(ignored -> { name.getText().clear(); password.getText().clear(); });
        dialog.show();
        if (saved) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
            new AlertDialog.Builder(owner).setTitle("删除此账号的登录资料？")
                .setMessage("仅删除 " + read("hint") + " 的本机登录资料，保留账号档案和历史记录。")
                .setNegativeButton("取消",null)
                .setPositiveButton("确认删除",(q,w) -> {
                    if (!forget(page)) { Toast.makeText(owner,"删除失败，请重试",Toast.LENGTH_LONG).show(); return; }
                    dialog.dismiss(); changed.run();
                }).show());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!broken);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String user = name.getText().toString().trim();
            if (user.isEmpty()) { name.setError("请填写邮箱或用户名"); return; }
            try {
                if (password.length() == 0) {
                    if (!saved || (flag("blocked") && enabled.isChecked())) { password.setError("请填写密码"); return; }
                    if (!enable(page,enabled.isChecked())) throw new IllegalStateException();
                } else save(page,user,password.getText().toString(),enabled.isChecked());
                dialog.dismiss();
                changed.run();
            } catch (IllegalArgumentException duplicate) {
                name.setError("已绑定此账号，请检查已有账号和备用域名");
            } catch (Exception unavailable) {
                Toast.makeText(owner,"本机加密保存失败，请使用手动登录",Toast.LENGTH_LONG).show();
            }
        });
        return dialog;
    }
}
