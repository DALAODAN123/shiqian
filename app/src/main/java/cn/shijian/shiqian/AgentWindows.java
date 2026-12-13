package cn.shijian.shiqian;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.WebView;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

/** Persistent WebView storage, isolated by account and origin. Never copy a web session. */
final class AgentWindows {
    private final SharedPreferences removals;
    final boolean supported;

    AgentWindows(Context context) {
        removals = context.getSharedPreferences("agent_window_cleanup", Context.MODE_PRIVATE);
        boolean available;
        try {
            available = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        } catch (RuntimeException | LinkageError unavailable) {
            available = false;
        }
        supported = available;
        if (supported) for (String name : removals.getAll().keySet()) delete(name);
    }

    static String name(String page, String id) {
        if (!AgentAccount.isPage(page) || id == null || !id.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("Invalid account window");
        return (AgentAccount.PAGE.equals(page) ? "agent_main_" : "agent_alt_") + id;
    }

    Profile attach(WebView web, String name) {
        if (!supported || removals.contains(name)) throw new IllegalStateException("Profile unavailable");
        // Must be the first operation after constructing the WebView.
        WebViewCompat.setProfile(web, name);
        Profile selected = WebViewCompat.getProfile(web);
        if (!name.equals(selected.getName())) throw new IllegalStateException("Wrong profile");
        return selected;
    }

    void retire(String page, String id) {
        String name = name(page, id);
        removals.edit().putBoolean(name, true).apply();
        if (supported) delete(name);
    }

    private void delete(String name) {
        if (!name.matches("agent_(main|alt)_[0-9a-f]{32}")) return;
        try {
            ProfileStore.getInstance().deleteProfile(name);
            removals.edit().remove(name).apply();
        } catch (RuntimeException | LinkageError busy) {
            // A loaded profile cannot be deleted until the next cold start.
        }
    }
}
