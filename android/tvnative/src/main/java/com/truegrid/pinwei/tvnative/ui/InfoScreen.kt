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

    // 五语「使用帮助」按用户定稿 app-help-i18n.md 逐字落表；纯操作/账号/反馈说明，不含版本更新类内容。
    InfoKind.HelpFeedback -> when (lang) {
        UiLang.ZH -> listOf(
            "1. 先认识六个栏目" to "左侧依次是「趋势 / 筛选 / 推荐 / 搜索 / 库 / 我的」。用遥控器方向键移动焦点，停在哪个栏目，画面就切换到哪个栏目，不必再按 OK。进入筛选等二、三级菜单后，移动焦点只是选择位置，按 OK 才确认。用鼠标时，菜单、按钮和内容卡片都是单击一次即可选中并执行。按返回键回到上一层。",
            "2. 找到想看的" to "「趋势」看当下热门和各类榜单；「筛选」可把类型、年代、地区、语言、题材叠加组合，条件越具体，结果越对味；「推荐」按你的口味挑片，不合心意就「换一批」；想找某部作品或某位影人，用「搜索」直达；「库」集中放你喜欢的作品与影人。",
            "3. 打开详情，告诉我们你的口味" to "焦点停在海报上按 OK 进入详情，可看简介、演职员和题材。看过或有感觉时，顺手标一下「超爱 / 喜欢 / 一般 / 不喜欢」。这不是给作品打分，而是告诉我们你的口味。标得越真实，推荐越懂你。",
            "4. 登录后，三端接着用" to "游客也能先逛。想让标记和口味档案在手机、电视和 Web 之间同步，在「我的 → 账号管理」或「切换账号」里登录，可用手机版扫一扫扫码，也可用账号密码。登录后换台设备，你的口味还在。",
            "5. 有问题，告诉我们" to "在「我的 → 反馈/投诉」写下问题和联系方式即可提交，提交时会自动附带当前用户名，方便我们核对。提交后可在手机端「我提交的反馈」查看处理进度。",
        )
        UiLang.HANT -> listOf(
            "1. 先認識六個欄目" to "左側依次是「趨勢 / 篩選 / 推薦 / 搜尋 / 庫 / 我的」。用遙控器方向鍵移動焦點，停在哪個欄目，畫面就切換到哪個欄目，不必再按 OK。進入篩選等二、三級選單後，移動焦點只是選擇位置，按 OK 才確認。用滑鼠時，選單、按鈕和內容卡片都是單擊一次即可選中並執行。按返回鍵回到上一層。",
            "2. 找到想看的" to "「趨勢」看當下熱門和各類榜單；「篩選」可把類型、年代、地區、語言、題材疊加組合，條件越具體，結果越對味；「推薦」按你的口味挑片，不合心意就「換一批」；想找某部作品或某位影人，用「搜尋」直達；「庫」集中放你喜歡的作品與影人。",
            "3. 打開詳情，告訴我們你的口味" to "焦點停在海報上按 OK 進入詳情，可看簡介、演職員和題材。看過或有感覺時，順手標一下「超愛 / 喜歡 / 一般 / 不喜歡」。這不是給作品打分，而是告訴我們你的口味。標得越真實，推薦越懂你。",
            "4. 登入後，三端接著用" to "訪客也能先逛。想讓標記和口味檔案在手機、電視和 Web 之間同步，在「我的 → 帳號管理」或「切換帳號」裡登入，可用手機版掃一掃掃碼，也可用帳號密碼。登入後換台裝置，你的口味還在。",
            "5. 有問題，告訴我們" to "在「我的 → 回饋/投訴」寫下問題和聯絡方式即可提交，提交時會自動附帶目前使用者名稱，方便我們核對。提交後可在手機端「我提交的回饋」查看處理進度。",
        )
        UiLang.EN -> listOf(
            "1. Start with the six sections" to "On the left are Trending, Filter, Recommendations, Search, Library, and Me. Move focus with the remote's arrow keys, and the screen switches to whichever section you land on. There's no need to press OK. In second and third level menus such as filters, moving focus only chooses a position. Press OK to confirm. With a mouse, a single click on a menu item, button, or content card selects and opens it. Press Back to return to the previous level.",
            "2. Find something you want to watch" to "Trending shows what's popular now and a range of charts. Filter lets you combine type, era, region, language, and genre. The more specific your filters, the closer the results match your taste. Recommendations picks titles based on your taste. If a set doesn't feel right, choose Show another set. Use Search to go straight to a title or a person. Library keeps the titles and people you like in one place.",
            "3. Open details and tell us your taste" to "Focus a poster and press OK to open its details, including the synopsis, cast and crew, and genres. For anything you've watched or have a feeling about, mark it Love it, Like it, It's okay, or Not for me. This isn't scoring the title. It's telling us your taste. The more honestly you mark, the better recommendations understand you.",
            "4. Log in and continue across devices" to "You can browse as a guest first. To sync your marks and taste profile across phone, TV, and the web, log in from Me, then Account, or Switch account. Scan the code with the phone app, or use your account and password. Once you're logged in, your taste follows you when you change devices.",
            "5. Tell us when something's wrong" to "Go to Me, then Feedback, describe the issue, and add your contact details. Your current username is attached automatically when you submit, which helps us look into it. After submitting, you can follow progress in the phone app under My feedback.",
        )
        UiLang.JA -> listOf(
            "1. まずは6つのメニュー" to "左側には「トレンド / 絞り込み / おすすめ / 検索 / ライブラリ / マイページ」が並んでいます。リモコンの方向キーでフォーカスを動かすと、止まったメニューに画面が切り替わります。OKを押す必要はありません。絞り込みなどの2階層目、3階層目のメニューでは、フォーカスの移動は位置の選択だけで、OKを押して確定します。マウスでは、メニューもボタンもコンテンツカードも、1回クリックするだけで選択と実行が同時に行われます。戻るキーで前の画面に戻ります。",
            "2. 見たい作品を見つける" to "「トレンド」では今人気の作品や各種ランキングを見られます。「絞り込み」では、種類、年代、地域、言語、ジャンルを重ねて組み合わせられます。条件が具体的になるほど、好みに合った結果になります。「おすすめ」はあなたの好みに合わせて作品を選びます。気に入らなければ「別の候補を見る」を押してください。作品や映画人を探したいときは「検索」から直接どうぞ。「ライブラリ」には、好きな作品と映画人がまとまっています。",
            "3. 詳細を開いて、好みを教えてください" to "ポスターにフォーカスしてOKを押すと詳細が開き、あらすじ、出演者やスタッフ、ジャンルを確認できます。見た作品や印象のある作品には、「大好き / 好き / 普通 / 好きではない」のどれかをつけてみてください。これは作品への採点ではなく、あなたの好みを私たちに伝えるためのものです。正直につけるほど、おすすめはあなたを理解します。",
            "4. ログインすれば、3つの環境で続けられます" to "ゲストのままでもまず見て回れます。マークと好みのプロフィールをスマートフォン、テレビ、Webの間で同期したいときは、「マイページ → アカウント管理」または「アカウントを切り替え」からログインしてください。スマートフォン版でQRコードを読み取る方法と、アカウントとパスワードを使う方法があります。ログインすれば、デバイスを変えてもあなたの好みはそのままです。",
            "5. 困ったときは教えてください" to "「マイページ → フィードバック/苦情」に問題と連絡先を書いて送信してください。送信時に現在のユーザー名が自動で添付されるので、確認がスムーズです。送信後は、スマートフォン版の「送信したフィードバック」で対応状況を確認できます。",
        )
        UiLang.KO -> listOf(
            "1. 먼저 여섯 가지 메뉴" to "왼쪽에는 “트렌드 / 필터 / 추천 / 검색 / 라이브러리 / 내 정보”가 차례로 있습니다. 리모컨 방향키로 포커스를 옮기면 멈춘 메뉴로 화면이 전환됩니다. OK를 다시 누를 필요가 없습니다. 필터 같은 2단계, 3단계 메뉴에서는 포커스 이동은 위치 선택일 뿐이며, OK를 눌러야 확정됩니다. 마우스를 사용할 때는 메뉴, 버튼, 콘텐츠 카드 모두 한 번 클릭하면 선택과 실행이 함께 이루어집니다. 뒤로 가기 키를 누르면 이전 단계로 돌아갑니다.",
            "2. 보고 싶은 작품 찾기" to "“트렌드”에서는 지금 인기 있는 작품과 각종 차트를 볼 수 있습니다. “필터”에서는 종류, 시대, 지역, 언어, 장르를 겹쳐 조합할 수 있습니다. 조건이 구체적일수록 취향에 더 잘 맞는 결과가 나옵니다. “추천”은 당신의 취향에 맞춰 작품을 골라 줍니다. 마음에 들지 않으면 “다른 추천 보기”를 눌러 보세요. 특정 작품이나 영화인을 찾고 싶다면 “검색”으로 바로 가세요. “라이브러리”에는 좋아하는 작품과 영화인이 모여 있습니다.",
            "3. 상세 정보를 열고 취향을 알려 주세요" to "포스터에 포커스를 맞추고 OK를 누르면 상세 정보가 열려 줄거리, 출연진과 제작진, 장르를 확인할 수 있습니다. 봤거나 인상이 남은 작품에는 “완전 좋아요 / 좋아요 / 보통이에요 / 싫어요” 중 하나를 표시해 보세요. 이것은 작품에 점수를 매기는 것이 아니라, 당신의 취향을 우리에게 알려 주는 것입니다. 솔직하게 표시할수록 추천이 당신을 더 잘 이해합니다.",
            "4. 로그인하면 세 가지 환경에서 이어서 사용할 수 있습니다" to "게스트 상태로도 먼저 둘러볼 수 있습니다. 표시와 취향 프로필을 휴대폰, TV, 웹 사이에서 동기화하려면 “내 정보 → 계정 관리” 또는 “계정 전환”에서 로그인하세요. 휴대폰 버전으로 QR 코드를 스캔하거나, 계정과 비밀번호를 사용할 수 있습니다. 로그인하면 기기를 바꿔도 당신의 취향은 그대로 이어집니다.",
            "5. 문제가 있으면 알려 주세요" to "“내 정보 → 피드백/민원”에 문제와 연락처를 적어 제출하세요. 제출할 때 현재 사용자 이름이 자동으로 함께 전송되어 확인이 수월합니다. 제출 후에는 휴대폰 버전의 “내가 제출한 피드백”에서 처리 진행 상황을 확인할 수 있습니다.",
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
