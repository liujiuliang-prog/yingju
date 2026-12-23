package com.truegrid.pinwei.tvnative.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 登录态本地持久化（阶段 B）。
 * - token 是后端 session 凭证，启动时用它验 /v1/auth/session 恢复登录态。
 * - 游客用 guestId（匿名标识），登录后 marks 合并由后端按 anon_id 完成。
 * - 用 SharedPreferences 而非 DataStore：零额外依赖、minSdk 21 兼容、同步读取够用（登录态读频率极低）。
 */
class TokenStore(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("pinwei_auth", Context.MODE_PRIVATE)

    var token: String?
        get() = sp.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
        set(value) = sp.edit().putString(KEY_TOKEN, value).apply()

    var guestId: String?
        get() = sp.getString(KEY_GUEST, null)
        set(value) = sp.edit().putString(KEY_GUEST, value).apply()

    var user: UserProfile?
        get() {
            val uid = sp.getString(KEY_UID, null) ?: return null
            val name = sp.getString(KEY_NAME, null) ?: return null
            return UserProfile(
                userId = uid,
                autoId = sp.getString(KEY_AUTO_ID, "").orEmpty(),
                username = name,
                email = sp.getString(KEY_EMAIL, "").orEmpty(),
                phone = sp.getString(KEY_PHONE, "").orEmpty(),
                calibrated = sp.getBoolean(KEY_CALIBRATED, false),
            )
        }
        set(value) {
            if (value == null) {
                sp.edit()
                    .remove(KEY_UID).remove(KEY_AUTO_ID).remove(KEY_NAME)
                    .remove(KEY_EMAIL).remove(KEY_PHONE).remove(KEY_CALIBRATED)
                    .apply()
            } else {
                sp.edit()
                    .putString(KEY_UID, value.userId)
                    .putString(KEY_AUTO_ID, value.autoId)
                    .putString(KEY_NAME, value.username)
                    .putString(KEY_EMAIL, value.email)
                    .putString(KEY_PHONE, value.phone)
                    .putBoolean(KEY_CALIBRATED, value.calibrated)
                    .apply()
            }
        }

    fun saveLogin(token: String, user: UserProfile) {
        sp.edit().putString(KEY_TOKEN, token).apply()
        this.user = user
    }

    fun clearLogin() {
        sp.edit().remove(KEY_TOKEN).apply()
        this.user = null
    }

    /** 确保有稳定 guestId（游客标记/匿名事件合并用） */
    fun ensureGuestId(): String {
        guestId?.let { return it }
        val id = "tvguest_" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        guestId = id
        return id
    }

    // ---------- APP 版本更新偏好 ----------
    /** 是否开启自动检查更新（账户设置里可切换，默认开） */
    var autoCheckUpdate: Boolean
        get() = sp.getBoolean(KEY_AUTO_CHECK_UPDATE, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_CHECK_UPDATE, value).apply()

    /** 上次检查更新的时间戳（毫秒），用于避免频繁请求 */
    var lastUpdateCheckMs: Long
        get() = sp.getLong(KEY_LAST_UPDATE_CHECK, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_UPDATE_CHECK, value).apply()

    /** 用户忽略过的版本号（非强制更新不再重复弹；强制更新无视此项） */
    var ignoredVersionCode: Int
        get() = sp.getInt(KEY_IGNORED_VERSION, 0)
        set(value) = sp.edit().putInt(KEY_IGNORED_VERSION, value).apply()

    // ---------- 搜索历史（FB-044：搜索页三部分之一，本地持久化） ----------
    var searchHistory: List<String>
        get() = sp.getStringSet(KEY_SEARCH_HISTORY, emptySet()).orEmpty().toList()
        set(value) = sp.edit().putStringSet(KEY_SEARCH_HISTORY, value.take(10).toSet()).apply()

    // ---------- 界面偏好（FB-054/056/058：语言/字号/背景色，空=首次缺省） ----------
    /** 界面语言代码；null 表示未手动设置，首次进入取系统语言 */
    var uiLangCode: String?
        get() = sp.getString(KEY_UI_LANG, null)
        set(value) = sp.edit().putString(KEY_UI_LANG, value).apply()

    /** 字体大小档位 key；默认 standard */
    var fontSizeKey: String
        get() = sp.getString(KEY_FONT_SIZE, "standard") ?: "standard"
        set(value) = sp.edit().putString(KEY_FONT_SIZE, value).apply()

    /** 背景主题 key；默认 dark */
    var themeModeKey: String
        get() = sp.getString(KEY_THEME_MODE, "dark") ?: "dark"
        set(value) = sp.edit().putString(KEY_THEME_MODE, value).apply()

    companion object {
        private const val KEY_TOKEN = "token"
        private const val KEY_GUEST = "guest_id"
        private const val KEY_UID = "uid"
        private const val KEY_AUTO_ID = "auto_id"
        private const val KEY_NAME = "name"
        private const val KEY_EMAIL = "email"
        private const val KEY_PHONE = "phone"
        private const val KEY_CALIBRATED = "calibrated"
        private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check"
        private const val KEY_IGNORED_VERSION = "ignored_version"
        private const val KEY_SEARCH_HISTORY = "search_history"
        private const val KEY_UI_LANG = "ui_lang"
        private const val KEY_FONT_SIZE = "font_size"
        private const val KEY_THEME_MODE = "theme_mode"
    }
}
