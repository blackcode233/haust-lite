package cn.edu.haust.lite.data

import android.content.Context
import android.util.Base64
import cn.edu.haust.lite.model.UserProfile
import org.json.JSONObject

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("haust_lite_session", Context.MODE_PRIVATE)

    var idToken: String
        get() = prefs.getString(KEY_ID_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ID_TOKEN, value).apply()

    var isDemoMode: Boolean
        get() = prefs.getBoolean(KEY_DEMO_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_DEMO_MODE, value).apply()

    var darkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, false)
        set(value) = prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()

    var cachedAccount: String
        get() = prefs.getString(KEY_ACCOUNT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACCOUNT, value).apply()

    val isLoggedIn: Boolean
        get() = isDemoMode || idToken.isNotBlank()

    fun logout() {
        prefs.edit()
            .remove(KEY_ID_TOKEN)
            .putBoolean(KEY_DEMO_MODE, false)
            .apply()
    }

    /** Decode standard JWT payload from HAUST idToken without external dependency. */
    fun decodeJwtProfile(): UserProfile {
        if (isDemoMode) {
            return UserProfile(
                accountName = "202301010101",
                userName = "河科大同学",
                department = "信息工程学院",
                identityType = "本科生",
                mobile = "138****8888",
                email = "student@haust.edu.cn"
            )
        }
        val token = idToken
        val parts = token.split(".")
        if (parts.size < 2) return UserProfile(accountName = cachedAccount)
        return try {
            val decoded = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            val json = JSONObject(decoded)
            UserProfile(
                accountName = json.optString("sub", cachedAccount),
                userName = json.optString("ATTR_userName", json.optString("name", cachedAccount)),
                department = json.optString("ATTR_organizationName", json.optString("deptName", "")),
                identityType = json.optString("ATTR_identityTypeName", ""),
                mobile = json.optString("ATTR_mobile", ""),
                email = json.optString("ATTR_email", "")
            )
        } catch (_: Exception) {
            UserProfile(accountName = cachedAccount)
        }
    }

    companion object {
        private const val KEY_ID_TOKEN = "id_token"
        private const val KEY_DEMO_MODE = "demo_mode"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_ACCOUNT = "cached_account"
    }
}
