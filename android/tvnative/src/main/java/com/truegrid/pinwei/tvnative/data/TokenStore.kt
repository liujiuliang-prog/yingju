package com.truegrid.pinwei.tvnative.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

    /** 本机留底账户（切换账号用）：仅存账户名 + Android Keystore 加密的 session token，绝不存明文密码 */
    data class SavedAccount(val username: String, val userId: String, val token: String)

    fun saveLogin(token: String, user: UserProfile) {
        sp.edit().putString(KEY_TOKEN, token).apply()
        this.user = user
        rememberAccount(user, token)
    }

    /** 登出：只清除当前登录态，保留本机留底账户名与凭据，供「切换账号」静默登录 */
    fun clearLogin() {
        sp.edit().remove(KEY_TOKEN).apply()
        this.user = null
    }

    fun rememberAccount(user: UserProfile, token: String) {
        if (token.isBlank() || user.username.isBlank()) return
        val list = savedAccounts.filterNot { it.userId == user.userId && it.username == user.username } +
            SavedAccount(user.username, user.userId, token)
        savedAccounts = list.take(8)
    }

    var savedAccounts: List<SavedAccount>
        get() {
            val raw = sp.getString(KEY_SAVED_ACCOUNTS, null) ?: return emptyList()
            val plain = decrypt(raw) ?: return emptyList()
            return runCatching {
                val arr = JSONArray(plain)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val u = o.optString("username")
                    val id = o.optString("user_id")
                    val tk = o.optString("token")
                    if (u.isBlank() || tk.isBlank()) null else SavedAccount(u, id, tk)
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val arr = JSONArray()
            value.forEach { arr.put(JSONObject().put("username", it.username).put("user_id", it.userId).put("token", it.token)) }
            val plain = arr.toString()
            val cipher = encrypt(plain)
            if (cipher != null) sp.edit().putString(KEY_SAVED_ACCOUNTS, cipher).apply()
            else sp.edit().remove(KEY_SAVED_ACCOUNTS).apply() // 无安全存储能力时不落盘凭据
        }

    /** Android Keystore AES/GCM 加密，仅 API 23+；低版本不落盘任何凭据 */
    private fun key(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey ?: run {
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                kg.init(KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
                kg.generateKey()
            }
        }.getOrNull()
    }

    private fun encrypt(plain: String): String? {
        val k = key() ?: return null
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            val blob = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(blob, Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun decrypt(cipherText: String): String? {
        val k = key() ?: return null
        return runCatching {
            val blob = Base64.decode(cipherText, Base64.NO_WRAP)
            val iv = blob.copyOfRange(0, 12)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            }
            String(c.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
        }.getOrNull()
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

    // ---------- 端上 TMDB 直连 Key（liu #10 8177177934 红线：绝不硬编码进 APK） ----------
    /** 来源：远端配置下发（tmdb-config.json）或用户配置写入；空 = 不启用直连，走 /v1/search */
    var tmdbApiKey: String?
        get() = sp.getString(KEY_TMDB_API_KEY, null)?.takeIf { it.isNotBlank() }
        set(value) = sp.edit().putString(KEY_TMDB_API_KEY, value?.trim()).apply()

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
        private const val KEY_SAVED_ACCOUNTS = "saved_accounts_enc"
        private const val KEY_TMDB_API_KEY = "tmdb_api_key"
        private const val KEYSTORE_ALIAS = "pinwei_saved_accounts_v1"
    }
}
