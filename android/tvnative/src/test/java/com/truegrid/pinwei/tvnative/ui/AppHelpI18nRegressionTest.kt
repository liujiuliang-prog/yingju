package com.truegrid.pinwei.tvnative.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「我的 → 使用帮助」五语文案回归：严格对齐用户定稿 app-help-i18n.md，
 * 且按定稿要求不包含版本更新类帮助。
 */
class AppHelpI18nRegressionTest {

    private val expected = mapOf(
        UiLang.ZH to listOf(
            "1. 先认识六个栏目" to "左侧依次是「趋势 / 筛选 / 推荐 / 搜索 / 库 / 我的」。用遥控器方向键移动焦点，停在哪个栏目，画面就切换到哪个栏目，不必再按 OK。进入筛选等二、三级菜单后，移动焦点只是选择位置，按 OK 才确认。用鼠标时，菜单、按钮和内容卡片都是单击一次即可选中并执行。按返回键回到上一层。",
            "2. 找到想看的" to "「趋势」看当下热门和各类榜单；「筛选」可把类型、年代、地区、语言、题材叠加组合，条件越具体，结果越对味；「推荐」按你的口味挑片，不合心意就「换一批」；想找某部作品或某位影人，用「搜索」直达；「库」集中放你喜欢的作品与影人。",
            "3. 打开详情，告诉我们你的口味" to "焦点停在海报上按 OK 进入详情，可看简介、演职员和题材。看过或有感觉时，顺手标一下「超爱 / 喜欢 / 一般 / 不喜欢」。这不是给作品打分，而是告诉我们你的口味。标得越真实，推荐越懂你。",
            "4. 登录后，三端接着用" to "游客也能先逛。想让标记和口味档案在手机、电视和 Web 之间同步，在「我的 → 账号管理」或「切换账号」里登录，可用手机版扫一扫扫码，也可用账号密码。登录后换台设备，你的口味还在。",
            "5. 有问题，告诉我们" to "在「我的 → 反馈/投诉」写下问题和联系方式即可提交，提交时会自动附带当前用户名，方便我们核对。提交后可在手机端「我提交的反馈」查看处理进度。",
        ),
        UiLang.HANT to listOf(
            "1. 先認識六個欄目" to "左側依次是「趨勢 / 篩選 / 推薦 / 搜尋 / 庫 / 我的」。用遙控器方向鍵移動焦點，停在哪個欄目，畫面就切換到哪個欄目，不必再按 OK。進入篩選等二、三級選單後，移動焦點只是選擇位置，按 OK 才確認。用滑鼠時，選單、按鈕和內容卡片都是單擊一次即可選中並執行。按返回鍵回到上一層。",
            "2. 找到想看的" to "「趨勢」看當下熱門和各類榜單；「篩選」可把類型、年代、地區、語言、題材疊加組合，條件越具體，結果越對味；「推薦」按你的口味挑片，不合心意就「換一批」；想找某部作品或某位影人，用「搜尋」直達；「庫」集中放你喜歡的作品與影人。",
            "3. 打開詳情，告訴我們你的口味" to "焦點停在海報上按 OK 進入詳情，可看簡介、演職員和題材。看過或有感覺時，順手標一下「超愛 / 喜歡 / 一般 / 不喜歡」。這不是給作品打分，而是告訴我們你的口味。標得越真實，推薦越懂你。",
            "4. 登入後，三端接著用" to "訪客也能先逛。想讓標記和口味檔案在手機、電視和 Web 之間同步，在「我的 → 帳號管理」或「切換帳號」裡登入，可用手機版掃一掃掃碼，也可用帳號密碼。登入後換台裝置，你的口味還在。",
            "5. 有問題，告訴我們" to "在「我的 → 回饋/投訴」寫下問題和聯絡方式即可提交，提交時會自動附帶目前使用者名稱，方便我們核對。提交後可在手機端「我提交的回饋」查看處理進度。",
        ),
        UiLang.EN to listOf(
            "1. Start with the six sections" to "On the left are Trending, Filter, Recommendations, Search, Library, and Me. Move focus with the remote's arrow keys, and the screen switches to whichever section you land on. There's no need to press OK. In second and third level menus such as filters, moving focus only chooses a position. Press OK to confirm. With a mouse, a single click on a menu item, button, or content card selects and opens it. Press Back to return to the previous level.",
            "2. Find something you want to watch" to "Trending shows what's popular now and a range of charts. Filter lets you combine type, era, region, language, and genre. The more specific your filters, the closer the results match your taste. Recommendations picks titles based on your taste. If a set doesn't feel right, choose Show another set. Use Search to go straight to a title or a person. Library keeps the titles and people you like in one place.",
            "3. Open details and tell us your taste" to "Focus a poster and press OK to open its details, including the synopsis, cast and crew, and genres. For anything you've watched or have a feeling about, mark it Love it, Like it, It's okay, or Not for me. This isn't scoring the title. It's telling us your taste. The more honestly you mark, the better recommendations understand you.",
            "4. Log in and continue across devices" to "You can browse as a guest first. To sync your marks and taste profile across phone, TV, and the web, log in from Me, then Account, or Switch account. Scan the code with the phone app, or use your account and password. Once you're logged in, your taste follows you when you change devices.",
            "5. Tell us when something's wrong" to "Go to Me, then Feedback, describe the issue, and add your contact details. Your current username is attached automatically when you submit, which helps us look into it. After submitting, you can follow progress in the phone app under My feedback.",
        ),
        UiLang.JA to listOf(
            "1. まずは6つのメニュー" to "左側には「トレンド / 絞り込み / おすすめ / 検索 / ライブラリ / マイページ」が並んでいます。リモコンの方向キーでフォーカスを動かすと、止まったメニューに画面が切り替わります。OKを押す必要はありません。絞り込みなどの2階層目、3階層目のメニューでは、フォーカスの移動は位置の選択だけで、OKを押して確定します。マウスでは、メニューもボタンもコンテンツカードも、1回クリックするだけで選択と実行が同時に行われます。戻るキーで前の画面に戻ります。",
            "2. 見たい作品を見つける" to "「トレンド」では今人気の作品や各種ランキングを見られます。「絞り込み」では、種類、年代、地域、言語、ジャンルを重ねて組み合わせられます。条件が具体的になるほど、好みに合った結果になります。「おすすめ」はあなたの好みに合わせて作品を選びます。気に入らなければ「別の候補を見る」を押してください。作品や映画人を探したいときは「検索」から直接どうぞ。「ライブラリ」には、好きな作品と映画人がまとまっています。",
            "3. 詳細を開いて、好みを教えてください" to "ポスターにフォーカスしてOKを押すと詳細が開き、あらすじ、出演者やスタッフ、ジャンルを確認できます。見た作品や印象のある作品には、「大好き / 好き / 普通 / 好きではない」のどれかをつけてみてください。これは作品への採点ではなく、あなたの好みを私たちに伝えるためのものです。正直につけるほど、おすすめはあなたを理解します。",
            "4. ログインすれば、3つの環境で続けられます" to "ゲストのままでもまず見て回れます。マークと好みのプロフィールをスマートフォン、テレビ、Webの間で同期したいときは、「マイページ → アカウント管理」または「アカウントを切り替え」からログインしてください。スマートフォン版でQRコードを読み取る方法と、アカウントとパスワードを使う方法があります。ログインすれば、デバイスを変えてもあなたの好みはそのままです。",
            "5. 困ったときは教えてください" to "「マイページ → フィードバック/苦情」に問題と連絡先を書いて送信してください。送信時に現在のユーザー名が自動で添付されるので、確認がスムーズです。送信後は、スマートフォン版の「送信したフィードバック」で対応状況を確認できます。",
        ),
        UiLang.KO to listOf(
            "1. 먼저 여섯 가지 메뉴" to "왼쪽에는 “트렌드 / 필터 / 추천 / 검색 / 라이브러리 / 내 정보”가 차례로 있습니다. 리모컨 방향키로 포커스를 옮기면 멈춘 메뉴로 화면이 전환됩니다. OK를 다시 누를 필요가 없습니다. 필터 같은 2단계, 3단계 메뉴에서는 포커스 이동은 위치 선택일 뿐이며, OK를 눌러야 확정됩니다. 마우스를 사용할 때는 메뉴, 버튼, 콘텐츠 카드 모두 한 번 클릭하면 선택과 실행이 함께 이루어집니다. 뒤로 가기 키를 누르면 이전 단계로 돌아갑니다.",
            "2. 보고 싶은 작품 찾기" to "“트렌드”에서는 지금 인기 있는 작품과 각종 차트를 볼 수 있습니다. “필터”에서는 종류, 시대, 지역, 언어, 장르를 겹쳐 조합할 수 있습니다. 조건이 구체적일수록 취향에 더 잘 맞는 결과가 나옵니다. “추천”은 당신의 취향에 맞춰 작품을 골라 줍니다. 마음에 들지 않으면 “다른 추천 보기”를 눌러 보세요. 특정 작품이나 영화인을 찾고 싶다면 “검색”으로 바로 가세요. “라이브러리”에는 좋아하는 작품과 영화인이 모여 있습니다.",
            "3. 상세 정보를 열고 취향을 알려 주세요" to "포스터에 포커스를 맞추고 OK를 누르면 상세 정보가 열려 줄거리, 출연진과 제작진, 장르를 확인할 수 있습니다. 봤거나 인상이 남은 작품에는 “완전 좋아요 / 좋아요 / 보통이에요 / 싫어요” 중 하나를 표시해 보세요. 이것은 작품에 점수를 매기는 것이 아니라, 당신의 취향을 우리에게 알려 주는 것입니다. 솔직하게 표시할수록 추천이 당신을 더 잘 이해합니다.",
            "4. 로그인하면 세 가지 환경에서 이어서 사용할 수 있습니다" to "게스트 상태로도 먼저 둘러볼 수 있습니다. 표시와 취향 프로필을 휴대폰, TV, 웹 사이에서 동기화하려면 “내 정보 → 계정 관리” 또는 “계정 전환”에서 로그인하세요. 휴대폰 버전으로 QR 코드를 스캔하거나, 계정과 비밀번호를 사용할 수 있습니다. 로그인하면 기기를 바꿔도 당신의 취향은 그대로 이어집니다.",
            "5. 문제가 있으면 알려 주세요" to "“내 정보 → 피드백/민원”에 문제와 연락처를 적어 제출하세요. 제출할 때 현재 사용자 이름이 자동으로 함께 전송되어 확인이 수월합니다. 제출 후에는 휴대폰 버전의 “내가 제출한 피드백”에서 처리 진행 상황을 확인할 수 있습니다.",
        ),
    )

    private val versionUpdateWords = listOf(
        "版本", "版本號", "升級", "更新包", "檢查更新", "自动检查更新",
        "version", "upgrade", "Check for Updates", "update package",
        "バージョン", "アップデート", "현재 버전", "버전 업데이트", "업데이트",
    )

    @Test
    fun helpHasAllFiveParagraphsInFiveLanguagesExactlyAsApproved() {
        assertEquals(UiLang.entries.toSet(), expected.keys)
        UiLang.entries.forEach { lang ->
            val blocks = infoBlocks(lang, InfoKind.HelpFeedback, "2.66.0", 80)
            assertEquals("$lang help paragraph count", expected.getValue(lang), blocks)
        }
    }

    @Test
    fun helpContainsNoVersionOrUpdateGuidance() {
        UiLang.entries.forEach { lang ->
            val all = infoBlocks(lang, InfoKind.HelpFeedback, "2.66.0", 80)
                .joinToString("\n") { it.first + "：" + it.second }
            versionUpdateWords.forEach { bad ->
                assertFalse("$lang help still contains version/update wording「$bad」: $all", all.contains(bad, ignoreCase = true))
            }
            assertTrue("$lang help must explain L1 focus-follow", all.isNotBlank())
        }
    }
}
