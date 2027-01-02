@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.BuildConfig
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel

/** 账户与帮助栏目下的静态信息页类型（设计书 A30：帮助与账户并列，不设独立配置项） */
enum class InfoKind {
    TasteTest, AppDownload, HelpFeedback, About,
    Language, Feedback, Sponsor, AccountManage,
}

/**
 * 通用信息页：偏好测试 / 应用下载 / 使用帮助 / 关于我们。
 * 内容取自设计书 v3.0 与 A30，不编造功能；可键盘/遥控器滚动阅读，按钮可 D-pad 聚焦。
 */
@Composable
fun InfoScreen(
    kind: InfoKind,
    vm: MainViewModel,
    auth: AuthState,
    onBack: () -> Unit,
    /** liu 8223950217：口味测试说明页直达实际测试 */
    onOpenTasteQuiz: () -> Unit = {},
) {
    // T11：反馈和投诉改为带输入栏的页面，提交时自动附带用户名
    if (kind == InfoKind.Feedback) {
        FeedbackInputScreen(vm = vm, auth = auth, onBack = onBack)
        return
    }
    val lang = LocalUiLang.current
    val title = infoTitle(lang, kind)
    val blocks = infoBlocks(lang, kind, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    val backReq = remember { FocusRequester() }
    var backFocused by remember { mutableStateOf(false) }
    // R39/R41 同口径：进入信息页即锚定返回按钮，保证遥控器一进来就有可见焦点
    LaunchedEffect(Unit) { anchorFocus(backReq, isFocused = { backFocused }) }

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Column(Modifier.fillMaxSize().focusGroup()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton(
                    t("back"),
                    onClick = onBack,
                    focusRequester = backReq,
                    onFocusChanged = { backFocused = it },
                )
                Spacer(Modifier.width(20.dp))
                Text(title, color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(20.dp))
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (kind == InfoKind.TasteTest) {
                    item {
                        TvButton(
                            if (auth.user?.calibrated == true) t("taste_retry") else t("taste_start"),
                            primary = true,
                            onClick = onOpenTasteQuiz,
                        )
                    }
                }
                items(blocks.size) { i ->
                    val (h, body) = blocks[i]
                    InfoBlock(h, body)
                }
                if (kind == InfoKind.AppDownload) {
                    item { DownloadActions(lang) }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

/**
 * R42：应用下载页不再只有静态文字 —— 提供可用遥控器聚焦的「打开下载页 / 复制下载地址」动作
 * 与下载二维码；无浏览器环境给出清晰大白话提示而非静默无反应。
 */
@Composable
private fun DownloadActions(lang: UiLang) {
    val context = LocalContext.current
    val url = "https://truegrid.cc.cd/"
    val qr = remember(url) { QrHelper.encode(url, 280) }
    var status by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(TvSpec.Panel)
            .border(1.dp, TvSpec.Border, RoundedCornerShape(12.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            if (qr != null) {
                Image(
                    bitmap = qr,
                    contentDescription = I18n.t(lang, "download_qr_desc"),
                    modifier = Modifier
                        .size(180.dp)
                        .background(Color.White, RoundedCornerShape(8.dp))
                        .padding(6.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(I18n.t(lang, "download_scan_hint"), color = TvSpec.Dim, fontSize = fs(18f))
                Text(url, color = TvSpec.Text, fontSize = fs(18f))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvButton(
                        I18n.t(lang, "download_open_page"),
                        primary = true,
                        onClick = {
                            status = try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                                null
                            } catch (e: Exception) {
                                I18n.t(lang, "download_no_browser")
                            }
                        },
                    )
                    TvButton(
                        I18n.t(lang, "download_copy_link"),
                        onClick = {
                            status = try {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("pinwei_download", url))
                                    I18n.t(lang, "download_copied")
                                } else I18n.t(lang, "download_failed")
                            } catch (e: Exception) {
                                I18n.t(lang, "download_failed")
                            }
                        },
                    )
                }
                if (status != null) {
                    Text(status!!, color = TvSpec.Text, fontSize = fs(18f))
                }
            }
        }
    }
}

@Composable
private fun InfoBlock(heading: String, body: String) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(TvSpec.Panel)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(12.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .padding(18.dp),
    ) {
        Text(heading, color = TvSpec.Text, fontSize = fs(21f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(body, color = TvSpec.Text, fontSize = fs(18f), lineHeight = 28.sp)
    }
}

// ============================================================
// R43：信息页五语文案（按《整合定版 v3.0》现行口径，随界面语言切换）
// ============================================================
internal fun infoTitle(lang: UiLang, kind: InfoKind): String = I18n.t(
    lang,
    when (kind) {
        InfoKind.TasteTest -> "taste_test"
        InfoKind.AppDownload -> "app_download"
        InfoKind.HelpFeedback -> "me_help"
        InfoKind.About -> "about"
        InfoKind.Language -> "language"
        InfoKind.Sponsor -> "sponsor"
        InfoKind.AccountManage -> "me_account_manage"
        InfoKind.Feedback -> "my_feedback"
    },
)

internal fun infoBlocks(
    lang: UiLang,
    kind: InfoKind,
    versionName: String,
    versionCode: Int,
): List<Pair<String, String>> = when (kind) {
    InfoKind.TasteTest -> when (lang) {
        UiLang.ZH -> listOf(
            "口味测试" to "品味会根据你的标记和口味持续学习，越用越懂你。点上方按钮即可开始四步测试，不需要等推荐冷启动。",
            "四向评价" to "详情页与猜片环节共用「超爱 / 喜欢 / 一般 / 不喜欢」四向评价：OK 打开、方向键选中、OK 确认、BACK 取消或跳过。",
            "登录同步" to "登录后，你的标记与口味档案会跨设备同步。",
        )
        UiLang.HANT -> listOf(
            "口味測試" to "品味會根據你的標記和口味持續學習，越用越懂你。點上方按鈕即可開始四步測試，不需等推薦冷啟動。",
            "四向評價" to "詳情頁與猜片環節共用「超愛 / 喜歡 / 一般 / 不喜歡」四向評價：OK 開啟、方向鍵選中、OK 確認、BACK 取消或跳過。",
            "登入同步" to "登入後，你的標記與口味檔案會跨裝置同步。",
        )
        UiLang.EN -> listOf(
            "Taste Quiz" to "Pinwei keeps learning from your marks and taste — the more you use it, the better it knows you. Start the 4-step quiz above; no cold-start wait required.",
            "Four-way rating" to "Detail pages and the quiz share Love it / Like / Meh / Dislike: OK to open, D-pad to select, OK to confirm, BACK to cancel or skip.",
            "Sync on sign-in" to "Sign in to sync your marks and taste profile across devices.",
        )
        UiLang.JA -> listOf(
            "好み診断" to "品味はあなたの評価と好みから学び続けます。使うほどに好みを理解します。上のボタンから4ステップの診断をすぐ開始できます。",
            "四方向評価" to "詳細ページと診断は「大好き / 好き / 普通 / 嫌い」の四方向評価を共通利用します。OKで開き、方向キーで選び、OKで確定、BACKでキャンセルまたはスキップ。",
            "ログインで同期" to "ログインすると評価と好みのプロフィールが端末間で同期されます。",
        )
        UiLang.KO -> listOf(
            "취향 테스트" to "품위는 평가와 취향을 계속 학습해 사용할수록 더 잘 이해합니다. 위 버튼으로 4단계 테스트를 바로 시작할 수 있습니다.",
            "사방향 평가" to "상세 페이지와 테스트는 「정말 좋아요 / 좋아요 / 보통 / 싫어요」 사방향 평가를 함께 사용합니다. OK로 열고 방향키로 선택, OK로 확인, BACK으로 취소 또는 건너뛰기.",
            "로그인 동기화" to "로그인하면 평가와 취향 프로필이 기기 간 동기화됩니다.",
        )
    }

    InfoKind.AppDownload -> when (lang) {
        UiLang.ZH -> listOf(
            "手机端" to "到官网 truegrid.cc.cd 下载手机版，竖屏使用，支持扫码登录。",
            "电视端" to "本页即 TV 版（横屏 + 遥控器）；也可在官网下载最新安装包，国产老电视可选 X5 内核版。",
            "更新" to "在「我的 → 更新与下载」点「检查更新」；本页可直接打开下载页或复制下载地址。新版保持固定签名，可覆盖安装。",
        )
        UiLang.HANT -> listOf(
            "手機端" to "到官網 truegrid.cc.cd 下載手機版，直向使用，支援掃碼登入。",
            "電視端" to "本頁即 TV 版（橫向 + 遙控器）；也可在官網下載最新安裝包，國產舊電視可選 X5 核心版。",
            "更新" to "在「我的 → 更新與下載」點「檢查更新」；本頁可直接開啟下載頁或複製下載連結。新版保持固定簽名，可覆蓋安裝。",
        )
        UiLang.EN -> listOf(
            "Phone" to "Download the phone version at truegrid.cc.cd — portrait layout, supports QR sign-in.",
            "TV" to "This page is the TV version (landscape + remote). You can also get the latest package from the website; older Chinese TVs can use the X5 engine build.",
            "Updates" to "Tap Check for Updates under Me → Updates & Downloads, or open the download page / copy the link below. New builds keep the same signing key, so they install over the old one.",
        )
        UiLang.JA -> listOf(
            "スマホ版" to "公式サイト truegrid.cc.cd からスマホ版をダウンロード。縦画面で、QR ログインに対応します。",
            "テレビ版" to "このページは TV 版（横画面＋リモコン）です。公式サイトから最新パッケージも取得できます。旧型の中国製テレビでは X5 エンジン版も選べます。",
            "更新" to "「マイページ → 更新とダウンロード」の「更新を確認」から確認でき、このページでダウンロードページを開く／リンクをコピーできます。新しいパッケージは同じ署名なので上書きインストールできます。",
        )
        UiLang.KO -> listOf(
            "휴대폰" to "공식 사이트 truegrid.cc.cd 에서 휴대폰 버전을 다운로드하세요. 세로 화면이며 QR 로그인을 지원합니다.",
            "TV" to "이 페이지가 TV 버전(가로 화면 + 리모컨)입니다. 공식 사이트에서 최신 패키지를 받을 수도 있으며, 오래된 중국 TV는 X5 엔진 버전을 선택할 수 있습니다.",
            "업데이트" to "「마이 → 업데이트 및 다운로드」에서 「업데이트 확인」을 누르거나, 이 페이지에서 다운로드 페이지를 열거나 링크를 복사하세요. 새 빌드는 같은 서명이라 덮어쓰기 설치됩니다.",
        )
    }

    InfoKind.HelpFeedback -> when (lang) {
        UiLang.ZH -> listOf(
            "六个栏目" to "左侧六个栏目，依次为「趋势 / 筛选 / 推荐 / 搜索 / 库 / 我的」。遥控器方向键移动焦点即生效、无需再按 OK 确认：移到哪个栏目就切换哪个栏目，移到哪个筛选项就立即选中；返回键回到上一层。",
            "浏览内容" to "「趋势」看热门与榜单；「筛选」按类型、年代、地区、语言、题材组合筛选；「推荐」按你的口味推荐，可「换一批」；「库」看喜欢的作品与影人。",
            "进入详情" to "焦点停在作品海报上按 OK 进入详情，看简介、演职员、题材，并标记喜欢 / 一般般 / 不喜欢 / 已观看。",
            "登录" to "游客可在「我的 → 账号管理」或「切换账号」里选「扫码登录」（手机版扫一扫）或账号密码登录；登录后标记与口味档案跨设备同步。",
            "反馈投诉" to "在「我的 → 反馈/投诉」填写内容与联系方式，提交时自动附带当前用户名；也可在手机端「我提交的反馈」查看进度。",
        )
        UiLang.HANT -> listOf(
            "六個欄目" to "左側六個欄目，依次為「趨勢 / 篩選 / 推薦 / 搜尋 / 庫 / 我的」。遙控器方向鍵移動焦點即生效、無需再按 OK 確認：移到哪個欄目就切換哪個欄目，移到哪個篩選選項就立即選中；返回鍵回到上一層。",
            "瀏覽內容" to "「趨勢」看熱門與榜單；「篩選」按類型、年代、地區、語言、題材組合篩選；「推薦」按你的口味推薦，可「換一批」；「庫」看喜歡的作品與影人。",
            "進入詳情" to "焦點停在作品海報上按 OK 進入詳情，看簡介、演職員、題材，並標記喜歡 / 一般般 / 不喜歡 / 已觀看。",
            "登入" to "訪客可在「我的 → 帳號管理」或「切換帳號」裡選「掃碼登入」（手機版掃一掃）或帳號密碼登入；登入後標記與口味檔案跨裝置同步。",
            "回饋投訴" to "在「我的 → 回饋/投訴」填寫內容與聯絡方式，提交時自動附帶目前用戶名；也可在手機端「我提交的回饋」查看進度。",
        )
        UiLang.EN -> listOf(
            "Six columns" to "The left rail has six columns in order: Trending / Filter / Recommend / Search / Library / My Page. With a remote, moving focus is the confirmation — no OK needed to switch columns or pick filter options. Back returns to the previous level.",
            "Browsing" to "Trending shows popular titles and charts; Filter combines type, decade, region, language and genre; Recommend suggests by your taste with Refresh; Library holds liked titles and people.",
            "Details" to "With focus on a poster, press OK to open details: overview, cast & crew, genres, and mark Like / Meh / Dislike / Watched.",
            "Sign in" to "Guests can choose Scan to Sign In (scan with the phone app) or sign in with password under My Page → Account Management or Switch Account. Marks and taste profile sync across devices after sign-in.",
            "Feedback" to "Write your message and contact under My Page → Feedback / Complaints; your username is attached automatically. You can track progress in My Feedback on the phone app.",
        )
        UiLang.JA -> listOf(
            "6つのカラム" to "左側の 6 つのカラムは「トレンド / 絞り込み / おすすめ / 検索 / ライブラリ / マイページ」の順です。方向キーでフォーカスを動かすだけで即決定し、OK は不要です。戻るキーで前の階層に戻ります。",
            "コンテンツを見る" to "「トレンド」は人気とランキング、「絞り込み」は種類・年代・地域・言語・ジャンルで絞り込み、「おすすめ」は好みに合わせた提案と「更新」、「ライブラリ」は好きな作品と人物です。",
            "詳細へ" to "ポスターにフォーカスして OK を押すと詳細を開き、あらすじ・出演者・ジャンルを確認し、「好き / 普通 / 嫌い / 視聴済み」を付けられます。",
            "ログイン" to "ゲストは「マイページ → アカウント管理」または「アカウント切替」で「QRログイン」（スマホアプリでスキャン）かパスワードログインを選べます。ログイン後、評価と好みは端末間で同期されます。",
            "フィードバック" to "「マイページ → フィードバック・ご意見」で内容と連絡先を入力すると、ユーザー名が自動で付与されます。スマホ版の「送信したご意見」で進捗を確認できます。",
        )
        UiLang.KO -> listOf(
            "여섯 개 열" to "왼쪽 여섯 개 열은 「트렌드 / 필터 / 추천 / 검색 / 보관함 / 마이페이지」 순서입니다. 방향키로 초점을 옮기면 바로 적용되며 OK를 누를 필요가 없습니다. 뒤로 키는 이전 단계로 돌아갑니다.",
            "콘텐츠 보기" to "「트렌드」는 인기와 차트, 「필터」는 유형·연대·지역·언어·장르 조합, 「추천」은 취향 기반 추천과 「새로고침」, 「보관함」은 좋아하는 작품과 인물입니다.",
            "상세 보기" to "포스터에 포커스를 두고 OK를 누르면 상세가 열리며 줄거리·출연진·장르를 보고 「좋아요 / 보통 / 싫어요 / 봤어요」를 표시할 수 있습니다.",
            "로그인" to "게스트는 「마이페이지 → 계정 관리」 또는 「계정 전환」에서 「QR 로그인」(휴대폰 앱으로 스캔) 또는 비밀번호 로그인을 선택할 수 있습니다. 로그인하면 평가와 취향 프로필이 기기 간 동기화됩니다.",
            "피드백" to "「마이페이지 → 피드백 및 신고」에서 내용과 연락처를 입력하면 사용자 이름이 자동 첨부됩니다. 휴대폰 앱의 「내가 보낸 피드백」에서 진행 상황을 볼 수 있습니다.",
        )
    }

    InfoKind.About -> when (lang) {
        UiLang.ZH -> listOf(
            "品味" to "一份克制的观影口味档案：记录你喜欢的电影、剧集与影人，越用越懂你的偏好。",
            "数据同步" to "网站与 App 数据共享，同一账号跨设备同步。",
            "无广告" to "品味没有广告打扰，靠捐赠与少量收入维持运营。",
            "支持我们" to "如喜欢品味，可在「我的 → 打赏我们」查看说明，或反馈建议帮助我们做得更好。",
            "版本" to "当前版本 v$versionName（$versionCode）。",
        )
        UiLang.HANT -> listOf(
            "品味" to "一份克制的觀影口味檔案：記錄你喜歡的電影、劇集與影人，越用越懂你的偏好。",
            "資料同步" to "網站與 App 資料共享，同一帳號跨裝置同步。",
            "無廣告" to "品味沒有廣告打擾，靠捐贈與少量收入維持營運。",
            "支持我們" to "如喜歡品味，可在「我的 → 抖內我們」查看說明，或回饋建議幫助我們做得更好。",
            "版本" to "目前版本 v$versionName（$versionCode）。",
        )
        UiLang.EN -> listOf(
            "Pinwei" to "A restrained taste profile for what you watch: it records the films, series and people you like, and understands you better over time.",
            "Sync" to "Website and apps share the same data; the same account syncs across devices.",
            "No ads" to "Pinwei has no ads; it runs on donations and modest income.",
            "Support" to "If you enjoy Pinwei, see My Page → Donate, or send feedback to help us improve.",
            "Version" to "Current version v$versionName ($versionCode).",
        )
        UiLang.JA -> listOf(
            "品味" to "控えめな視聴好みの記録。好きな映画・ドラマ・人物を記録し、使うほど好みを理解します。",
            "データ同期" to "サイトとアプリはデータを共有し、同じアカウントで端末間同期できます。",
            "広告なし" to "品味には広告がありません。寄付とわずかな収入で運営しています。",
            "応援" to "気に入ったら「マイページ → 開発を支援」でご案内を確認するか、ご意見をお寄せください。",
            "バージョン" to "現在のバージョン v$versionName（$versionCode）。",
        )
        UiLang.KO -> listOf(
            "품위" to "절제된 시청 취향 기록입니다. 좋아하는 영화·드라마·인물을 기록하고 사용할수록 취향을 더 잘 이해합니다.",
            "데이터 동기화" to "웹사이트와 앱이 같은 데이터를 공유하며 같은 계정으로 기기 간 동기화됩니다.",
            "광고 없음" to "품위에는 광고가 없습니다. 후원과 소량의 수익으로 운영합니다.",
            "후원" to "품위가 마음에 들면 「마이페이지 → 후원하기」에서 안내를 확인하거나 의견을 보내 주세요.",
            "버전" to "현재 버전 v$versionName ($versionCode).",
        )
    }

    InfoKind.Language -> when (lang) {
        UiLang.ZH -> listOf(
            "当前语言" to "品味提供 简体中文 / 繁體中文 / English / 日本語 / 한국어 五种界面语言。",
            "切换方式" to "在「我的 → 设置 → 界面语言」用方向键移动焦点，按 OK 确认后生效并自动记住；默认跟随系统语言。",
            "内容语言" to "作品简介、演职员与片花/影评搜索关键词均按你选择的界面语言返回，缺失时回退其它语言。",
        )
        UiLang.HANT -> listOf(
            "目前語言" to "品味提供 简体中文 / 繁體中文 / English / 日本語 / 한국어 五種介面語言。",
            "切換方式" to "在「我的 → 設定 → 介面語言」用方向鍵移動焦點，按 OK 確認後生效並自動記住；預設跟隨系統語言。",
            "內容語言" to "作品簡介、演職員與片花/影評搜尋關鍵字均按你選擇的介面語言回傳，缺失時回退其它語言。",
        )
        UiLang.EN -> listOf(
            "Languages" to "Pinwei offers five interface languages: 简体中文 / 繁體中文 / English / 日本語 / 한국어.",
            "Switching" to "Under My Page → Settings → Display Language, move focus with the D-pad and press OK to confirm; it applies and is remembered. The default follows the system language.",
            "Content language" to "Overviews, cast and trailer/review search keywords are returned in your chosen language, falling back to other languages when missing.",
        )
        UiLang.JA -> listOf(
            "言語" to "品味は 简体中文 / 繁體中文 / English / 日本語 / 한국어 の 5 言語に対応しています。",
            "切り替え" to "「マイページ → 設定 → 表示言語」で方向キーでフォーカスを移動し、OK で確定すると反映され、記憶されます。初期値はシステム言語に従います。",
            "コンテンツ言語" to "あらすじ・出演者・予告／レビューの検索語は選択した言語で返し、無い場合は他言語にフォールバックします。",
        )
        UiLang.KO -> listOf(
            "언어" to "품위는 简体中文 / 繁體中文 / English / 日本語 / 한국어 다섯 가지 인터페이스 언어를 제공합니다.",
            "전환" to "「마이페이지 → 설정 → 표시 언어」에서 방향키로 초점을 옮기고 OK로 확인하면 적용되고 저장됩니다. 기본값은 시스템 언어를 따릅니다.",
            "콘텐츠 언어" to "줄거리·출연진·예고/리뷰 검색어는 선택한 언어로 제공되며, 없으면 다른 언어로 대체됩니다.",
        )
    }

    InfoKind.Sponsor -> when (lang) {
        UiLang.ZH -> listOf(
            "支持者账号" to "支持者账号与专属二维码即将开放，敬请期待。",
            "核心免费" to "品味的核心功能将始终免费，不设 VIP 门槛。",
            "其它支持" to "反馈建议、分享给朋友，都是对品味的支持；打赏入口另行确认后开放。",
        )
        UiLang.HANT -> listOf(
            "支持者帳號" to "支持者帳號與專屬二維碼即將開放，敬請期待。",
            "核心免費" to "品味核心功能將始終免費，不設 VIP 門檻。",
            "其它支持" to "回饋建議、分享給朋友，都是對品味的支持；抖內入口另行確認後開放。",
        )
        UiLang.EN -> listOf(
            "Supporter account" to "Supporter accounts and a dedicated QR code are coming soon.",
            "Core is free" to "Pinwei's core features will always be free — no VIP wall.",
            "Other ways" to "Feedback and telling friends all support Pinwei; the tipping entry opens after separate review.",
        )
        UiLang.JA -> listOf(
            "サポーターアカウント" to "サポーターアカウントと専用 QR コードは近日公開予定です。",
            "基本無料" to "品味の基本機能は常に無料で、VIP の壁はありません。",
            "その他の応援" to "ご意見や友だちへの紹介も応援になります。開発を支援の入口は別途確認後に開放します。",
        )
        UiLang.KO -> listOf(
            "서포터 계정" to "서포터 계정과 전용 QR 코드가 곧 공개됩니다.",
            "핵심 무료" to "품위의 핵심 기능은 항상 무료이며 VIP 장벽이 없습니다.",
            "다른 후원" to "의견과 친구 추천도 후원입니다. 후원 입구는 별도 확인 후 오픈합니다.",
        )
    }

    InfoKind.AccountManage -> when (lang) {
        UiLang.ZH -> listOf(
            "登录 / 注册" to "在「我的 → 账号管理」选择扫码登录或账号密码登录，登录后标记跨设备同步。",
            "账号设置" to "修改密码、修改头像在「我的 → 账号管理」中操作。",
            "切换账号" to "在「我的 → 切换账号」选择本机留底账号，或扫码 / 密码登录其他账号；「登出」只清当前登录态并保留留底账户。",
        )
        UiLang.HANT -> listOf(
            "登入 / 註冊" to "在「我的 → 帳號管理」選擇掃碼登入或帳號密碼登入，登入後標記跨裝置同步。",
            "帳號設定" to "修改密碼、修改頭像在「我的 → 帳號管理」中操作。",
            "切換帳號" to "在「我的 → 切換帳號」選擇本機留底帳號，或掃碼 / 密碼登入其他帳號；「登出」只清目前登入態並保留留底帳戶。",
        )
        UiLang.EN -> listOf(
            "Sign in / Register" to "Choose QR sign-in or password sign-in under Me → Account Management; marks sync across devices after sign-in.",
            "Account settings" to "Change password and avatar under Me → Account Management.",
            "Switch account" to "Pick a saved account under Me → Switch Account, or sign in another account by QR / password. Sign Out clears only the current session and keeps saved accounts.",
        )
        UiLang.JA -> listOf(
            "ログイン / 登録" to "「マイページ → アカウント管理」で QR ログインまたはパスワードログインを選択。ログイン後、評価は端末間で同期されます。",
            "アカウント設定" to "パスワード変更とアイコン変更は「マイページ → アカウント管理」で行います。",
            "アカウント切替" to "「マイページ → アカウント切替」で保存済みアカウントを選ぶか、QR／パスワードで別アカウントにログインします。「ログアウト」は現在のセッションのみ解除し、保存済みアカウントは残します。",
        )
        UiLang.KO -> listOf(
            "로그인 / 가입" to "「마이 → 계정 관리」에서 QR 로그인 또는 비밀번호 로그인을 선택하세요. 로그인하면 평가가 기기 간 동기화됩니다.",
            "계정 설정" to "비밀번호 변경과 프로필 이미지 변경은 「마이 → 계정 관리」에서 합니다.",
            "계정 전환" to "「마이 → 계정 전환」에서 저장된 계정을 고르거나 QR/비밀번호로 다른 계정에 로그인하세요. 「로그아웃」은 현재 세션만 지우고 저장된 계정은 유지합니다.",
        )
    }

    // 上面已提前 return 到 FeedbackInputScreen，此分支仅满足 when 穷举检查。
    InfoKind.Feedback -> emptyList()
}

/**
 * T11「反馈和投诉」输入页：用户填写内容，提交时自动附带当前登录用户 id，
 * 走与手机端同源的 POST /v1/feedback/submit。
 */
@Composable
private fun FeedbackInputScreen(vm: MainViewModel, auth: AuthState, onBack: () -> Unit) {
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var contentFocused by remember { mutableStateOf(false) }
    val lang = LocalUiLang.current
    val username = auth.user?.username ?: t("guest")
    val sentLabel = opt("feedback_sent")

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Column(Modifier.fillMaxSize().focusGroup(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton(t("back"), onClick = onBack)
                Spacer(Modifier.width(20.dp))
                Text(t("my_feedback"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
            }
            Text(opt("feedback_hint"), color = TvSpec.Dim, fontSize = fs(18f))
            Text("${t("account")}：$username", color = TvSpec.Text, fontSize = fs(20f))
            TextField(
                value = content,
                onValueChange = { content = it; status = null },
                label = { Text(opt("feedback_title")) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp)
                    .onFocusChanged { contentFocused = it.isFocused }
                    // 2.50-5：全端唯一 2dp FocusOutline 焦点环，不用金色下划线
                    .border(
                        width = if (contentFocused) 2.dp else 1.dp,
                        color = if (contentFocused) TvSpec.FocusOutline else TvSpec.Border,
                        shape = RoundedCornerShape(10.dp),
                    ),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = TvSpec.Card,
                    unfocusedContainerColor = TvSpec.Card,
                    focusedTextColor = TvSpec.Text,
                    unfocusedTextColor = TvSpec.Text,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = TvSpec.Text,
                ),
            )
            TvButton(
                opt("feedback_submit"),
                primary = true,
                enabled = content.isNotBlank() && !sending,
                onClick = {
                    sending = true
                    vm.submitFeedback(content) { err ->
                        sending = false
                        status = err?.let { I18n.localizeMessage(lang, it) } ?: sentLabel
                        if (err == null) content = ""
                    }
                },
            )
            if (status != null) {
                Text(status!!, color = TvSpec.Text, fontSize = fs(18f))
            }
        }
    }
}
