package com.truegrid.pinwei.tvnative.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import java.util.Locale

/**
 * 五语界面语言（F54=B / FB-054 / FB-058）：
 * 简中 / 繁中 / English / 日本語 / 한국어，与手机端 LANGS 一致。
 * 缺省取系统语言（detectSystemLang），非五语回退中文；用户手动选择后持久化。
 */
enum class UiLang(val code: String, val api: String, val label: String) {
    ZH("zh", "zh", "简体中文"),
    HANT("hant", "zh-Hant", "繁體中文"),
    EN("en", "en", "English"),
    JA("ja", "ja", "日本語"),
    KO("ko", "ko", "한국어");

    companion object {
        fun fromCode(code: String?): UiLang? = entries.firstOrNull { it.code == code }

        /** 系统语言 → 五语；非五语回退简体中文 */
        fun detectSystemLang(): UiLang {
            val l = Locale.getDefault()
            val lang = l.language.lowercase(Locale.ROOT)
            val region = l.country.uppercase(Locale.ROOT)
            val script = l.script.lowercase(Locale.ROOT)
            return when {
                lang == "zh" && (script.contains("hant") || region in setOf("TW", "HK", "MO")) -> HANT
                lang == "zh" -> ZH
                lang == "en" -> EN
                lang == "ja" -> JA
                lang == "ko" -> KO
                else -> ZH
            }
        }
    }
}

/** 字体大小三档（FB-056 / FB-058）：标准 / 大 / 特大，默认标准（已按 10-foot 放大） */
enum class FontSize(val key: String, val scale: Float, val labelZh: String) {
    STANDARD("standard", 1.00f, "标准"),
    LARGE("large", 1.22f, "大"),
    XLARGE("xlarge", 1.45f, "特大");

    companion object {
        fun fromKey(key: String?): FontSize = entries.firstOrNull { it.key == key } ?: STANDARD
    }
}

/** 背景颜色（FB-058）：深色默认 / 浅色柔和 */
enum class ThemeMode(val key: String, val labelZh: String) {
    DARK("dark", "深色"),
    LIGHT("light", "浅色");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: DARK
    }
}

/**
 * 五语字符串表（表驱动，缺项回退简体中文）。
 * 覆盖导航、设置、按钮、状态、空态等用户可见文案；长说明类文案保留中文或按语言映射。
 */
object I18n {
    private val zh = mapOf(
        "app_name" to "品味", "tab_home" to "主页", "tab_trend" to "趋势", "tab_discover" to "筛选",
        "tab_search" to "搜索", "tab_library" to "库", "tab_account" to "账户", "tab_help" to "帮助",
        "tab_account_help" to "账户与帮助", "personal_recommend" to "个性推荐",
        "row_movie" to "电影推荐", "row_series" to "电视剧推荐", "row_variety" to "综艺推荐",
        "row_anime" to "动画推荐", "change_batch" to "换一批", "changing" to "换批中…",
        "trend_title" to "趋势", "clips_bili" to "片花 · 影评（B站搜索）", "clips_yt" to "片花 · 影评（YouTube 搜索）",
        "search_by_title" to "按片名搜索，由你挑选想看的内容", "clip" to "片花", "review" to "影评",
        "play_platform" to "选择平台播放", "play" to "▶ 播放", "go_watch" to "去哪看",
        "settings" to "设置", "setting_language" to "界面语言", "setting_font_size" to "字体大小",
        "setting_theme" to "背景颜色", "size_standard" to "标准", "size_large" to "大", "size_xlarge" to "特大",
        "theme_dark" to "深色", "theme_light" to "浅色", "me_title" to "我的",
        "my_profile" to "我的资料", "prefs" to "偏好设置", "account_security" to "账号安全",
        "account" to "账号", "email" to "邮箱", "logout" to "退出登录", "confirm_logout" to "确认退出登录？",
        "change_password" to "修改密码", "auto_check_update" to "自动检查更新", "taste_test" to "口味测试",
        "login" to "登录 / 注册", "scan_login" to "扫码登录", "password_login" to "账号登录",
        "login_to_sync" to "登录以同步标记", "scan_login_hint" to "手机版品味 App 扫一扫",
        "search_history" to "搜索历史", "hot_search" to "热搜", "scan_input" to "扫码利用手机输入",
        "scan_input_hint" to "用手机扫码输入，电视实时跟随", "search_placeholder" to "输入片名 / 演员 / 导演",
        "search_go" to "搜索 ▶", "scope_all" to "全部", "scope_movie" to "电影", "scope_series" to "剧集",
        "scope_person" to "人名", "clear_history" to "清空历史", "related_people" to "相关人物",
        "input_hint" to "输入片名开始搜索", "discover" to "发现", "my_library" to "我的库",
        "loading" to "加载中…", "retry" to "重试", "empty_recommend" to "暂无推荐内容",
        "load_failed" to "加载失败", "timeout" to "连接超时，请检查网络后重试", "no_content" to "暂无内容",
        "exit_confirm_title" to "是否真的退出？", "yes" to "是", "no" to "否",
        "current_version" to "当前版本", "help_feedback" to "帮助与反馈", "about" to "关于我们",
        "app_download" to "应用下载", "app_update" to "应用升级", "language" to "界面语言",
        "sponsor" to "赞助品味", "my_feedback" to "反馈和投诉", "back" to "返回",
        "overview" to "简介", "overview_expand" to "展开", "overview_collapse" to "收起",
        "cast" to "演职员", "director" to "导演", "actor" to "演员", "seasons" to "选集",
        "like" to "喜欢", "normal" to "一般般", "dislike" to "不喜欢", "watched" to "已观看",
        "no_player" to "本机没有可用播放器", "confirm" to "确认", "cancel" to "取消",
        "lang_zh" to "中文", "lang_trad" to "繁體中文", "lang_en" to "English", "lang_ja" to "日本語", "lang_ko" to "한국어",
        "sort_by" to "排序",
        "more_filter" to "更多筛选",
        "less_filter" to "收起筛选",
        "region" to "地区",
        "language_filter" to "语言",
        "decade" to "年代",
        "genre" to "题材",
        "score" to "评分",
        "hot" to "热度",
        "clear" to "清空",
        "loading_dots" to "正在加载…",
        "app_service" to "应用与服务",
        "login_sync_hint" to "登录后同步你的标记与口味档案",
        "lib_empty_watched" to "还没有看过标记的作品",
        "lib_empty_like" to "还没有标记喜欢的作品",
        "lib_empty_dislike" to "还没有标记不喜欢的作品",
        "lib_empty_default" to "还没有标记，去发现页挑几部吧",
        "expand_v" to "展开 ▾",
        "collapse_u" to "收起 ▴",
        "follow_system" to "跟随系统",
    )

    private val hant = mapOf(
        "app_name" to "品味", "tab_home" to "主頁", "tab_trend" to "趨勢", "tab_discover" to "篩選",
        "tab_search" to "搜尋", "tab_library" to "庫", "tab_account" to "帳戶", "tab_help" to "幫助",
        "tab_account_help" to "帳戶與幫助", "personal_recommend" to "個性推薦",
        "row_movie" to "電影推薦", "row_series" to "電視劇推薦", "row_variety" to "綜藝推薦",
        "row_anime" to "動畫推薦", "change_batch" to "換一批", "changing" to "換批中…",
        "trend_title" to "趨勢", "clips_bili" to "片花 · 影評（B站搜尋）", "clips_yt" to "片花 · 影評（YouTube 搜尋）",
        "search_by_title" to "按片名搜尋，由你挑選想看的內容", "clip" to "片花", "review" to "影評",
        "play_platform" to "選擇平台播放", "play" to "▶ 播放", "go_watch" to "去哪看",
        "settings" to "設定", "setting_language" to "介面語言", "setting_font_size" to "字體大小",
        "setting_theme" to "背景顏色", "size_standard" to "標準", "size_large" to "大", "size_xlarge" to "特大",
        "theme_dark" to "深色", "theme_light" to "淺色", "me_title" to "我的",
        "my_profile" to "我的資料", "prefs" to "偏好設定", "account_security" to "帳戶安全",
        "account" to "帳號", "email" to "電子郵件", "logout" to "登出", "confirm_logout" to "確認登出？",
        "change_password" to "修改密碼", "auto_check_update" to "自動檢查更新", "taste_test" to "口味測試",
        "login" to "登入 / 註冊", "scan_login" to "掃碼登入", "password_login" to "帳號登入",
        "login_to_sync" to "登入以同步標記", "scan_login_hint" to "手機版品味 App 掃一掃",
        "search_history" to "搜尋歷史", "hot_search" to "熱搜", "scan_input" to "掃碼利用手機輸入",
        "scan_input_hint" to "用手機掃碼輸入，電視即時跟隨", "search_placeholder" to "輸入片名 / 演員 / 導演",
        "search_go" to "搜尋 ▶", "scope_all" to "全部", "scope_movie" to "電影", "scope_series" to "劇集",
        "scope_person" to "人名", "clear_history" to "清空歷史", "related_people" to "相關人物",
        "input_hint" to "輸入片名開始搜尋", "discover" to "發現", "my_library" to "我的庫",
        "loading" to "載入中…", "retry" to "重試", "empty_recommend" to "暫無推薦內容",
        "load_failed" to "載入失敗", "timeout" to "連線逾時，請檢查網路後重試", "no_content" to "暫無內容",
        "exit_confirm_title" to "是否真的退出？", "yes" to "是", "no" to "否",
        "current_version" to "目前版本", "help_feedback" to "幫助與回饋", "about" to "關於我們",
        "app_download" to "應用下載", "app_update" to "應用升級", "language" to "介面語言",
        "sponsor" to "贊助品味", "my_feedback" to "回饋和投訴", "back" to "返回",
        "overview" to "簡介", "overview_expand" to "展開", "overview_collapse" to "收起",
        "cast" to "演職員", "director" to "導演", "actor" to "演員", "seasons" to "選集",
        "like" to "喜歡", "normal" to "普通", "dislike" to "不喜歡", "watched" to "已觀看",
        "no_player" to "本機沒有可用播放器", "confirm" to "確認", "cancel" to "取消",
        "lang_zh" to "中文", "lang_trad" to "繁體中文", "lang_en" to "English", "lang_ja" to "日本語", "lang_ko" to "한국어",
        "sort_by" to "排序",
        "more_filter" to "更多篩選",
        "less_filter" to "收起篩選",
        "region" to "地區",
        "language_filter" to "語言",
        "decade" to "年代",
        "genre" to "題材",
        "score" to "評分",
        "hot" to "熱度",
        "clear" to "清空",
        "loading_dots" to "正在載入…",
        "app_service" to "應用與服務",
        "login_sync_hint" to "登入以同步標記與口味檔案",
        "lib_empty_watched" to "還沒有看過標記的作品",
        "lib_empty_like" to "還沒有標記喜歡的作品",
        "lib_empty_dislike" to "還沒有標記不喜歡的作品",
        "lib_empty_default" to "還沒有標記，去發現頁挑幾部吧",
        "expand_v" to "展開 ▾",
        "collapse_u" to "收起 ▴",
        "follow_system" to "跟隨系統",
    )

    private val en = mapOf(
        "app_name" to "Pinwei", "tab_home" to "Home", "tab_trend" to "Trending", "tab_discover" to "Filter",
        "tab_search" to "Search", "tab_library" to "Library", "tab_account" to "Account", "tab_help" to "Help",
        "tab_account_help" to "Account & Help", "personal_recommend" to "For You",
        "row_movie" to "Recommended Movies", "row_series" to "Recommended Series",
        "row_variety" to "Recommended Variety", "row_anime" to "Recommended Anime",
        "change_batch" to "Refresh", "changing" to "Refreshing…",
        "trend_title" to "Trending", "clips_bili" to "Trailers & Reviews (Bilibili)", "clips_yt" to "Trailers & Reviews (YouTube)",
        "search_by_title" to "Search by title — pick what you like", "clip" to "Trailers", "review" to "Reviews",
        "play_platform" to "Choose a player", "play" to "▶ Play", "go_watch" to "Where to Watch",
        "settings" to "Settings", "setting_language" to "Display Language", "setting_font_size" to "Font Size",
        "setting_theme" to "Background", "size_standard" to "Standard", "size_large" to "Large", "size_xlarge" to "Extra Large",
        "theme_dark" to "Dark", "theme_light" to "Light", "me_title" to "Me",
        "my_profile" to "My Profile", "prefs" to "Preferences", "account_security" to "Account Security",
        "account" to "Account", "email" to "Email", "logout" to "Sign Out", "confirm_logout" to "Sign out?",
        "change_password" to "Change Password", "auto_check_update" to "Auto Check Updates", "taste_test" to "Taste Quiz",
        "login" to "Sign In / Register", "scan_login" to "Scan to Sign In", "password_login" to "Sign In",
        "login_to_sync" to "Sign in to sync", "scan_login_hint" to "Scan with the Pinwei phone app",
        "search_history" to "Search History", "hot_search" to "Trending Searches", "scan_input" to "Scan to type on phone",
        "scan_input_hint" to "Scan and type on your phone, TV follows live", "search_placeholder" to "Title / Actor / Director",
        "search_go" to "Search ▶", "scope_all" to "All", "scope_movie" to "Movies", "scope_series" to "Series",
        "scope_person" to "People", "clear_history" to "Clear History", "related_people" to "Related People",
        "input_hint" to "Type a title to start searching", "discover" to "Discover", "my_library" to "My Library",
        "loading" to "Loading…", "retry" to "Retry", "empty_recommend" to "No recommendations yet",
        "load_failed" to "Failed to load", "timeout" to "Connection timed out, check your network", "no_content" to "No content",
        "exit_confirm_title" to "Really exit?", "yes" to "Yes", "no" to "No",
        "current_version" to "Current version", "help_feedback" to "Help & Feedback", "about" to "About",
        "app_download" to "Download App", "app_update" to "Check Updates", "language" to "Display Language",
        "sponsor" to "Support Pinwei", "my_feedback" to "Feedback & Complaints", "back" to "Back",
        "overview" to "Overview", "overview_expand" to "More", "overview_collapse" to "Less",
        "cast" to "Cast & Crew", "director" to "Director", "actor" to "Cast", "seasons" to "Episodes",
        "like" to "Like", "normal" to "Meh", "dislike" to "Dislike", "watched" to "Watched",
        "no_player" to "No player available on this device", "confirm" to "OK", "cancel" to "Cancel",
        "lang_zh" to "中文", "lang_trad" to "繁體中文", "lang_en" to "English", "lang_ja" to "日本語", "lang_ko" to "한국어",
        "sort_by" to "Sort",
        "more_filter" to "More Filters",
        "less_filter" to "Fewer Filters",
        "region" to "Region",
        "language_filter" to "Language",
        "decade" to "Decade",
        "genre" to "Genre",
        "score" to "Rating",
        "hot" to "Popularity",
        "clear" to "Clear",
        "loading_dots" to "Loading…",
        "app_service" to "App & Services",
        "login_sync_hint" to "Sign in to sync marks & taste",
        "lib_empty_watched" to "No watched titles yet",
        "lib_empty_like" to "No liked titles yet",
        "lib_empty_dislike" to "No disliked titles yet",
        "lib_empty_default" to "Nothing marked — discover something",
        "expand_v" to "Expand ▾",
        "collapse_u" to "Collapse ▴",
        "follow_system" to "Follow system",
    )

    private val ja = mapOf(
        "app_name" to "品味", "tab_home" to "ホーム", "tab_trend" to "トレンド", "tab_discover" to "絞り込み",
        "tab_search" to "検索", "tab_library" to "ライブラリ", "tab_account" to "アカウント", "tab_help" to "ヘルプ",
        "tab_account_help" to "アカウントとヘルプ", "personal_recommend" to "おすすめ",
        "row_movie" to "映画のおすすめ", "row_series" to "ドラマのおすすめ", "row_variety" to "バラエティのおすすめ",
        "row_anime" to "アニメのおすすめ", "change_batch" to "更新", "changing" to "更新中…",
        "trend_title" to "トレンド", "clips_bili" to "予告・レビュー（Bilibili）", "clips_yt" to "予告・レビュー（YouTube）",
        "search_by_title" to "タイトルで検索して選んでください", "clip" to "予告", "review" to "レビュー",
        "play_platform" to "再生アプリを選ぶ", "play" to "▶ 再生", "go_watch" to "視聴方法",
        "settings" to "設定", "setting_language" to "表示言語", "setting_font_size" to "文字サイズ",
        "setting_theme" to "背景色", "size_standard" to "標準", "size_large" to "大", "size_xlarge" to "特大",
        "theme_dark" to "ダーク", "theme_light" to "ライト", "me_title" to "マイページ",
        "my_profile" to "プロフィール", "prefs" to "環境設定", "account_security" to "アカウント保護",
        "account" to "アカウント", "email" to "メール", "logout" to "ログアウト", "confirm_logout" to "ログアウトしますか？",
        "change_password" to "パスワード変更", "auto_check_update" to "自動更新確認", "taste_test" to "好み診断",
        "login" to "ログイン / 登録", "scan_login" to "QRログイン", "password_login" to "ログイン",
        "login_to_sync" to "ログインして同期", "scan_login_hint" to "スマホアプリでスキャン",
        "search_history" to "検索履歴", "hot_search" to "人気検索", "scan_input" to "スマホで入力",
        "scan_input_hint" to "スキャンしてスマホで入力、TVに反映", "search_placeholder" to "タイトル / 俳優 / 監督",
        "search_go" to "検索 ▶", "scope_all" to "すべて", "scope_movie" to "映画", "scope_series" to "ドラマ",
        "scope_person" to "人物", "clear_history" to "履歴を消去", "related_people" to "関連人物",
        "input_hint" to "タイトルを入力して検索", "discover" to "見つける", "my_library" to "マイライブラリ",
        "loading" to "読み込み中…", "retry" to "再試行", "empty_recommend" to "おすすめがありません",
        "load_failed" to "読み込み失敗", "timeout" to "接続がタイムアウトしました", "no_content" to "コンテンツなし",
        "exit_confirm_title" to "本当に終了しますか？", "yes" to "はい", "no" to "いいえ",
        "current_version" to "現在のバージョン", "help_feedback" to "ヘルプとフィードバック", "about" to "このアプリについて",
        "app_download" to "アプリをダウンロード", "app_update" to "更新を確認", "language" to "表示言語",
        "sponsor" to "応援する", "my_feedback" to "フィードバック・ご意見", "back" to "戻る",
        "overview" to "あらすじ", "overview_expand" to "展开", "overview_collapse" to "收起",
        "cast" to "出演・スタッフ", "director" to "監督", "actor" to "出演", "seasons" to "エピソード",
        "like" to "好き", "normal" to "普通", "dislike" to "嫌い", "watched" to "視聴済み",
        "no_player" to "再生アプリがありません", "confirm" to "確認", "cancel" to "キャンセル",
        "lang_zh" to "中文", "lang_trad" to "繁體中文", "lang_en" to "English", "lang_ja" to "日本語", "lang_ko" to "한국어",
        "sort_by" to "並び替え",
        "more_filter" to "詳細絞り込み",
        "less_filter" to "絞り込みを閉じる",
        "region" to "地域",
        "language_filter" to "言語",
        "decade" to "年代",
        "genre" to "ジャンル",
        "score" to "評価",
        "hot" to "人気",
        "clear" to "クリア",
        "loading_dots" to "読み込み中…",
        "app_service" to "アプリとサービス",
        "login_sync_hint" to "ログインで評価を同期",
        "lib_empty_watched" to "視聴済みはまだありません",
        "lib_empty_like" to "好きな作品はまだありません",
        "lib_empty_dislike" to "嫌いな作品はまだありません",
        "lib_empty_default" to "未評価 — 見つけるから選んでください",
        "expand_v" to "展開 ▾",
        "collapse_u" to "閉じる ▴",
        "follow_system" to "システムに従う",
    )

    private val ko = mapOf(
        "app_name" to "품위", "tab_home" to "홈", "tab_trend" to "트렌드", "tab_discover" to "필터",
        "tab_search" to "검색", "tab_library" to "보관함", "tab_account" to "계정", "tab_help" to "도움말",
        "tab_account_help" to "계정 및 도움말", "personal_recommend" to "맞춤 추천",
        "row_movie" to "영화 추천", "row_series" to "드라마 추천", "row_variety" to "예능 추천",
        "row_anime" to "애니 추천", "change_batch" to "새로고침", "changing" to "새로고침 중…",
        "trend_title" to "트렌드", "clips_bili" to "예고·리뷰 (Bilibili)", "clips_yt" to "예고·리뷰 (YouTube)",
        "search_by_title" to "제목으로 검색해 직접 골라보세요", "clip" to "예고", "review" to "리뷰",
        "play_platform" to "재생 앱 선택", "play" to "▶ 재생", "go_watch" to "어디서 볼까요",
        "settings" to "설정", "setting_language" to "표시 언어", "setting_font_size" to "글자 크기",
        "setting_theme" to "배경색", "size_standard" to "보통", "size_large" to "크게", "size_xlarge" to "아주 크게",
        "theme_dark" to "어둡게", "theme_light" to "밝게", "me_title" to "마이",
        "my_profile" to "내 정보", "prefs" to "환경 설정", "account_security" to "계정 보안",
        "account" to "계정", "email" to "이메일", "logout" to "로그아웃", "confirm_logout" to "로그아웃할까요?",
        "change_password" to "비밀번호 변경", "auto_check_update" to "자동 업데이트 확인", "taste_test" to "취향 테스트",
        "login" to "로그인 / 회원가입", "scan_login" to "QR 로그인", "password_login" to "로그인",
        "login_to_sync" to "로그인해 동기화", "scan_login_hint" to "휴대폰 앱으로 스캔",
        "search_history" to "검색 기록", "hot_search" to "인기 검색", "scan_input" to "휴대폰으로 입력",
        "scan_input_hint" to "스캔 후 휴대폰으로 입력, TV에 반영", "search_placeholder" to "제목 / 배우 / 감독",
        "search_go" to "검색 ▶", "scope_all" to "전체", "scope_movie" to "영화", "scope_series" to "드라마",
        "scope_person" to "인물", "clear_history" to "기록 지우기", "related_people" to "관련 인물",
        "input_hint" to "제목을 입력해 검색", "discover" to "발견", "my_library" to "내 보관함",
        "loading" to "불러오는 중…", "retry" to "다시 시도", "empty_recommend" to "추천이 없습니다",
        "load_failed" to "불러오기 실패", "timeout" to "연결 시간이 초과되었습니다", "no_content" to " 콘텐츠 없음",
        "exit_confirm_title" to "정말 종료할까요?", "yes" to "예", "no" to "아니요",
        "current_version" to "현재 버전", "help_feedback" to "도움말 및 피드백", "about" to "about",
        "app_download" to "앱 다운로드", "app_update" to "업데이트 확인", "language" to "표시 언어",
        "sponsor" to "후원하기", "my_feedback" to "피드백 및 신고", "back" to "뒤로",
        "overview" to "줄거리", "overview_expand" to "더 보기", "overview_collapse" to "접기",
        "cast" to "출연·제작", "director" to "감독", "actor" to "출연", "seasons" to "에피소드",
        "like" to "좋아요", "normal" to "보통", "dislike" to "싫어요", "watched" to "본 작품",
        "no_player" to "재생 앱이 없습니다", "confirm" to "확인", "cancel" to "취소",
        "lang_zh" to "中文", "lang_trad" to "繁體中文", "lang_en" to "English", "lang_ja" to "日本語", "lang_ko" to "한국어",
        "sort_by" to "정렬",
        "more_filter" to "상세 필터",
        "less_filter" to "필터 접기",
        "region" to "지역",
        "language_filter" to "언어",
        "decade" to "연대",
        "genre" to "장르",
        "score" to "평점",
        "hot" to "인기",
        "clear" to "지우기",
        "loading_dots" to "불러오는 중…",
        "app_service" to "앱 및 서비스",
        "login_sync_hint" to "로그인해 평가 동기화",
        "lib_empty_watched" to "본 작품이 아직 없습니다",
        "lib_empty_like" to "좋아요 작품이 없습니다",
        "lib_empty_dislike" to "싫어요 작품이 없습니다",
        "lib_empty_default" to "평가 없음 — 발견에서 골라보세요",
        "expand_v" to "펼치기 ▾",
        "collapse_u" to "접기 ▴",
        "follow_system" to "시스템 설정",
    )

    private val tables = mapOf(
        UiLang.ZH to zh, UiLang.HANT to hant, UiLang.EN to en, UiLang.JA to ja, UiLang.KO to ko
    )

    /** 取文案：当前语言 → 简体中文回退 → key 本身 */
    fun t(lang: UiLang, key: String): String =
        tables[lang]?.get(key) ?: zh[key] ?: key

    fun fontSizeLabel(lang: UiLang, size: FontSize): String = when (lang) {
        UiLang.ZH, UiLang.HANT -> size.labelZh
        UiLang.EN -> when (size) { FontSize.STANDARD -> "Standard"; FontSize.LARGE -> "Large"; FontSize.XLARGE -> "Extra Large" }
        UiLang.JA -> when (size) { FontSize.STANDARD -> "標準"; FontSize.LARGE -> "大"; FontSize.XLARGE -> "特大" }
        UiLang.KO -> when (size) { FontSize.STANDARD -> "보통"; FontSize.LARGE -> "크게"; FontSize.XLARGE -> "아주 크게" }
    }

    fun themeLabel(lang: UiLang, mode: ThemeMode): String = when (lang) {
        UiLang.ZH, UiLang.HANT -> mode.labelZh
        UiLang.EN -> if (mode == ThemeMode.DARK) "Dark" else "Light"
        UiLang.JA -> if (mode == ThemeMode.DARK) "ダーク" else "ライト"
        UiLang.KO -> if (mode == ThemeMode.DARK) "어둡게" else "밝게"
    }
}

/**
 * 筛选/榜单选项五语表（T3/T5/T7）：
 * FilterSpec 存稳定 key，各页展示时经 opt() 解析为当前语言，中文下不含英文枚举值。
 */
object I18nOptions {
    private val zh = mapOf(
        "all" to "全部", "all_lang" to "全部语言", "any" to "不限",
        "type_movie" to "电影", "type_series" to "电视剧", "type_variety" to "综艺", "type_anime" to "动画",
        "sort_hot" to "热度", "sort_rating" to "评分", "sort_year" to "新旧", "sort_default" to "默认",
        "region_huayu" to "华语区", "region_us" to "美加", "region_eu" to "欧洲", "region_jp" to "日本",
        "region_kr" to "韩国", "region_other" to "其它", "region_gb" to "英国", "region_th" to "泰国",
        "region_es" to "西班牙", "region_in" to "印度", "region_it" to "意大利",
        "lang_zh" to "中文", "lang_ja" to "日语", "lang_ko" to "韩语", "lang_en" to "英语",
        "lang_fr" to "法语", "lang_de" to "德语", "lang_es" to "西班牙语", "lang_ru" to "俄语",
        "lang_hi" to "印地语", "lang_other" to "其它",
        "dec_earlier" to "更早", "dec_60" to "60年代", "dec_70" to "70年代", "dec_80" to "80年代",
        "dec_90" to "90年代", "dec_2000" to "2000年代", "dec_2010" to "2010年代",
        "score_6" to "6.0 分以上", "score_7" to "7.0 分以上", "score_8" to "8.0 分以上", "score_9" to "9.0 分以上",
        "score_7plus" to "7 分以上", "score_8plus" to "8 分以上", "score_9plus" to "9 分以上",
        "year_3y" to "近三年", "year_2y" to "近两年", "year_this" to "本年",
        "genre_intersect" to "题材（交集）", "tab_hot" to "热播", "tab_chart" to "榜单",
        "liked_actors" to "喜欢的明星", "liked_directors" to "喜欢的导演",
        "hot_movies" to "热搜电影", "hot_series" to "热搜剧集", "hot_variety" to "热搜综艺", "hot_anime" to "热搜动画",
        "qr_scan" to "扫一扫手机输入", "feedback_title" to "反馈和投诉", "feedback_hint" to "请填写反馈或投诉内容，提交时自动附带用户名",
        "feedback_submit" to "提交反馈", "feedback_sent" to "已提交，感谢反馈", "no_source_data" to "暂无数据",
        "no_liked_people" to "还没有喜欢的影人，可在作品详情页点心添加", "liked_people_hint" to "点击名字查看作品与简介",
    )
    private val hant = mapOf(
        "all" to "全部", "all_lang" to "全部語言", "any" to "不限",
        "type_movie" to "電影", "type_series" to "電視劇", "type_variety" to "綜藝", "type_anime" to "動畫",
        "sort_hot" to "熱度", "sort_rating" to "評分", "sort_year" to "新舊", "sort_default" to "預設",
        "region_huayu" to "華語區", "region_us" to "美加", "region_eu" to "歐洲", "region_jp" to "日本",
        "region_kr" to "韓國", "region_other" to "其它", "region_gb" to "英國", "region_th" to "泰國",
        "region_es" to "西班牙", "region_in" to "印度", "region_it" to "意大利",
        "lang_zh" to "中文", "lang_ja" to "日語", "lang_ko" to "韓語", "lang_en" to "英語",
        "lang_fr" to "法語", "lang_de" to "德語", "lang_es" to "西班牙語", "lang_ru" to "俄語",
        "lang_hi" to "印地語", "lang_other" to "其它",
        "dec_earlier" to "更早", "dec_60" to "60年代", "dec_70" to "70年代", "dec_80" to "80年代",
        "dec_90" to "90年代", "dec_2000" to "2000年代", "dec_2010" to "2010年代",
        "score_6" to "6.0 分以上", "score_7" to "7.0 分以上", "score_8" to "8.0 分以上", "score_9" to "9.0 分以上",
        "score_7plus" to "7 分以上", "score_8plus" to "8 分以上", "score_9plus" to "9 分以上",
        "year_3y" to "近三年", "year_2y" to "近兩年", "year_this" to "本年",
        "genre_intersect" to "題材（交集）", "tab_hot" to "熱播", "tab_chart" to "榜單",
        "liked_actors" to "喜歡的明星", "liked_directors" to "喜歡的導演",
        "hot_movies" to "熱搜電影", "hot_series" to "熱搜劇集", "hot_variety" to "熱搜綜藝", "hot_anime" to "熱搜動畫",
        "qr_scan" to "掃一掃手機輸入", "feedback_title" to "回饋和投訴", "feedback_hint" to "請填寫回饋或投訴內容，提交時自動附帶用戶名",
        "feedback_submit" to "提交回饋", "feedback_sent" to "已提交，感謝回饋", "no_source_data" to "暫無資料",
        "no_liked_people" to "還沒有喜歡的影人，可在作品詳情頁點心添加", "liked_people_hint" to "點名字查看作品與簡介",
    )
    private val en = mapOf(
        "all" to "All", "all_lang" to "All Languages", "any" to "Any",
        "type_movie" to "Movies", "type_series" to "Series", "type_variety" to "Variety", "type_anime" to "Anime",
        "sort_hot" to "Popular", "sort_rating" to "Rating", "sort_year" to "Newest", "sort_default" to "Default",
        "region_huayu" to "Chinese", "region_us" to "US & Canada", "region_eu" to "Europe", "region_jp" to "Japan",
        "region_kr" to "Korea", "region_other" to "Other", "region_gb" to "UK", "region_th" to "Thailand",
        "region_es" to "Spain", "region_in" to "India", "region_it" to "Italy",
        "lang_zh" to "Chinese", "lang_ja" to "Japanese", "lang_ko" to "Korean", "lang_en" to "English",
        "lang_fr" to "French", "lang_de" to "German", "lang_es" to "Spanish", "lang_ru" to "Russian",
        "lang_hi" to "Hindi", "lang_other" to "Other",
        "dec_earlier" to "Earlier", "dec_60" to "1960s", "dec_70" to "1970s", "dec_80" to "1980s",
        "dec_90" to "1990s", "dec_2000" to "2000s", "dec_2010" to "2010s",
        "score_6" to "6.0+", "score_7" to "7.0+", "score_8" to "8.0+", "score_9" to "9.0+",
        "score_7plus" to "7+", "score_8plus" to "8+", "score_9plus" to "9+",
        "year_3y" to "Last 3 yrs", "year_2y" to "Last 2 yrs", "year_this" to "This year",
        "genre_intersect" to "Genre (all)", "tab_hot" to "Popular", "tab_chart" to "Charts",
        "liked_actors" to "Favorite Actors", "liked_directors" to "Favorite Directors",
        "hot_movies" to "Trending Movies", "hot_series" to "Trending Series", "hot_variety" to "Trending Variety", "hot_anime" to "Trending Anime",
        "qr_scan" to "Scan to type on phone", "feedback_title" to "Feedback & Complaints", "feedback_hint" to "Write your feedback; your username is attached automatically",
        "feedback_submit" to "Submit", "feedback_sent" to "Sent, thank you", "no_source_data" to "No data yet",
        "no_liked_people" to "No favorite actors or directors yet — tap the heart on a title page", "liked_people_hint" to "Tap a name to see works and bio",
    )
    private val ja = mapOf(
        "all" to "すべて", "all_lang" to "全言語", "any" to "指定なし",
        "type_movie" to "映画", "type_series" to "ドラマ", "type_variety" to "バラエティ", "type_anime" to "アニメ",
        "sort_hot" to "人気", "sort_rating" to "評価", "sort_year" to "新しい順", "sort_default" to "デフォルト",
        "region_huayu" to "華語圏", "region_us" to "米加", "region_eu" to "欧州", "region_jp" to "日本",
        "region_kr" to "韓国", "region_other" to "その他", "region_gb" to "英国", "region_th" to "タイ",
        "region_es" to "スペイン", "region_in" to "インド", "region_it" to "イタリア",
        "lang_zh" to "中国語", "lang_ja" to "日本語", "lang_ko" to "韓国語", "lang_en" to "英語",
        "lang_fr" to "フランス語", "lang_de" to "ドイツ語", "lang_es" to "スペイン語", "lang_ru" to "ロシア語",
        "lang_hi" to "ヒンディー語", "lang_other" to "その他",
        "dec_earlier" to "それ以前", "dec_60" to "60年代", "dec_70" to "70年代", "dec_80" to "80年代",
        "dec_90" to "90年代", "dec_2000" to "2000年代", "dec_2010" to "2010年代",
        "score_6" to "6.0以上", "score_7" to "7.0以上", "score_8" to "8.0以上", "score_9" to "9.0以上",
        "score_7plus" to "7以上", "score_8plus" to "8以上", "score_9plus" to "9以上",
        "year_3y" to "直近3年", "year_2y" to "直近2年", "year_this" to "今年",
        "genre_intersect" to "ジャンル（すべて）", "tab_hot" to "人気", "tab_chart" to "ランキング",
        "liked_actors" to "好きな俳優", "liked_directors" to "好きな監督",
        "hot_movies" to "人気映画", "hot_series" to "人気ドラマ", "hot_variety" to "人気バラエティ", "hot_anime" to "人気アニメ",
        "qr_scan" to "スキャンして入力", "feedback_title" to "フィードバック・ご意見", "feedback_hint" to "ご意見をご記入ください。ユーザー名は自動で付与されます",
        "feedback_submit" to "送信", "feedback_sent" to "送信しました", "no_source_data" to "データなし",
        "no_liked_people" to "好きな俳優・監督はまだありません。作品詳細で♡を押してください", "liked_people_hint" to "名前を押すと作品と経歴を表示",
    )
    private val ko = mapOf(
        "all" to "전체", "all_lang" to "전체 언어", "any" to "전체",
        "type_movie" to "영화", "type_series" to "드라마", "type_variety" to "예능", "type_anime" to "애니",
        "sort_hot" to "인기", "sort_rating" to "평점", "sort_year" to "최신순", "sort_default" to "기본",
        "region_huayu" to "중화권", "region_us" to "미·캐", "region_eu" to "유럽", "region_jp" to "일본",
        "region_kr" to "한국", "region_other" to "기타", "region_gb" to "영국", "region_th" to "태국",
        "region_es" to "스페인", "region_in" to "인도", "region_it" to "이탈리아",
        "lang_zh" to "중국어", "lang_ja" to "일본어", "lang_ko" to "한국어", "lang_en" to "영어",
        "lang_fr" to "프랑스어", "lang_de" to "독일어", "lang_es" to "스페인어", "lang_ru" to "러시아어",
        "lang_hi" to "힌디어", "lang_other" to "기타",
        "dec_earlier" to "이전", "dec_60" to "60년대", "dec_70" to "70년대", "dec_80" to "80년대",
        "dec_90" to "90년대", "dec_2000" to "2000년대", "dec_2010" to "2010년대",
        "score_6" to "6.0 이상", "score_7" to "7.0 이상", "score_8" to "8.0 이상", "score_9" to "9.0 이상",
        "score_7plus" to "7 이상", "score_8plus" to "8 이상", "score_9plus" to "9 이상",
        "year_3y" to "최근 3년", "year_2y" to "최근 2년", "year_this" to "올해",
        "genre_intersect" to "장르(모두)", "tab_hot" to "인기", "tab_chart" to "차트",
        "liked_actors" to "좋아하는 배우", "liked_directors" to "좋아하는 감독",
        "hot_movies" to "인기 영화", "hot_series" to "인기 드라마", "hot_variety" to "인기 예능", "hot_anime" to "인기 애니",
        "qr_scan" to "스캔으로 입력", "feedback_title" to "피드백 및 신고", "feedback_hint" to "의견을 작성해 주세요. 사용자 이름은 자동으로 첨부됩니다",
        "feedback_submit" to "전송", "feedback_sent" to "전송되었습니다", "no_source_data" to "데이터 없음",
        "no_liked_people" to "좋아하는 배우·감독이 없습니다. 작품 상세에서 ♡를 눌러 주세요", "liked_people_hint" to "이름을 누르면 작품과 소개를 볼 수 있습니다",
    )
    private val tables = mapOf(
        UiLang.ZH to zh, UiLang.HANT to hant, UiLang.EN to en, UiLang.JA to ja, UiLang.KO to ko
    )
    fun t(lang: UiLang, key: String): String = tables[lang]?.get(key) ?: zh[key] ?: key
}

/** 当前语言的选项文案 */
@Composable
@ReadOnlyComposable
fun opt(key: String): String = I18nOptions.t(LocalUiLang.current, key)
