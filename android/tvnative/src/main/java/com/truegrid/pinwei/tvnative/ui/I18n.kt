package com.truegrid.pinwei.tvnative.ui

import android.content.Context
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
        "app_name" to "品味", "tab_home" to "主页", "tab_trend" to "趋势", "tab_discover" to "发现",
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
        "sponsor" to "赞助品味", "my_feedback" to "我提交的反馈", "back" to "返回",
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
        "app_name" to "品味", "tab_home" to "主頁", "tab_trend" to "趨勢", "tab_discover" to "發現",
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
        "sponsor" to "贊助品味", "my_feedback" to "我提交的回饋", "back" to "返回",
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
        "app_name" to "Pinwei", "tab_home" to "Home", "tab_trend" to "Trending", "tab_discover" to "Discover",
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
        "sponsor" to "Support Pinwei", "my_feedback" to "My Feedback", "back" to "Back",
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
        "app_name" to "品味", "tab_home" to "ホーム", "tab_trend" to "トレンド", "tab_discover" to "見つける",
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
        "sponsor" to "応援する", "my_feedback" to "送信したフィードバック", "back" to "戻る",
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
        "app_name" to "품위", "tab_home" to "홈", "tab_trend" to "트렌드", "tab_discover" to "발견",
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
        "sponsor" to "후원하기", "my_feedback" to "보낸 피드백", "back" to "뒤로",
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
