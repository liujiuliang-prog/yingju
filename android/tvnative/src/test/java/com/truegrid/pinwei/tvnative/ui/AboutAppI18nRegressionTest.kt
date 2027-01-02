package com.truegrid.pinwei.tvnative.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「我的 → 应用简介」五语文案回归：严格对齐 liu 2027-01-02 定稿 app-about-i18n.md。
 */
class AboutAppI18nRegressionTest {

    private val keys = listOf("about_app_lead", "about_app_p1", "about_app_p2", "about_app_p3", "about_app_p4", "about_app_p5")

    private val expected = mapOf(
        UiLang.ZH to listOf(
            "不是别人说好，而是你会喜欢。",
            "热门榜单告诉你大家都在看什么，高分榜单告诉你别人觉得什么好。但真正适合你的片子，未必在榜单上。",
            "我们更关心你的口味。根据你喜欢的电影、电视剧、演员和导演，推测你可能喜欢的作品，慢慢拼出属于你的观影偏好。推荐的不是“大家都说好”，而是“这部，你大概会喜欢”。",
            "想自己找片时，也不用被单一分类限制。年代、国家地区、题材可以多重选择、自由组合。比如想看九十年代的日本悬疑，或者近几年的欧美喜剧，几个条件一叠加，就能找到更对味的结果。",
            "手机、电视、Web 三端都能用。在电视上既支持遥控器，也完美支持鼠标，躺在沙发上能选，坐在桌前也能点。操作方式贴近你平时的使用习惯，会用手机和电视，就能自然上手，不用重新学习一套规则。",
            "找片这件事，不该靠运气，也不该只看热度和评分。愿每一次打开，都能更快找到真正想看的那一部。",
        ),
        UiLang.HANT to listOf(
            "不是別人說好，而是你會喜歡。",
            "熱門榜單告訴你大家都在看什麼，高分榜單告訴你別人覺得什麼好。但真正適合你的片子，未必在榜單上。",
            "我們更關心你的口味。根據你喜歡的電影、電視劇、演員和導演，推測你可能喜歡的作品，慢慢拼出屬於你的觀影偏好。推薦的不是「大家都說好」，而是「這部，你大概會喜歡」。",
            "想自己找片時，也不用被單一分類限制。年代、國家地區、題材可以多重選擇、自由組合。比如想看九十年代的日本懸疑，或者近幾年的歐美喜劇，幾個條件一疊加，就能找到更對味的結果。",
            "手機、電視、Web 三端都能用。在電視上既支援遙控器，也完美支援滑鼠，躺在沙發上能選，坐在桌前也能點。操作方式貼近你平時的使用習慣，會用手機和電視，就能自然上手，不用重新學習一套規則。",
            "找片這件事，不該靠運氣，也不該只看熱度和評分。願每一次打開，都能更快找到真正想看的那一部。",
        ),
        UiLang.EN to listOf(
            "Not what everyone says is great. What you'll actually love.",
            "Trending charts tell you what everyone is watching. Top-rated lists tell you what other people think is good. But the title that's truly right for you may not be on either list.",
            "We care more about your taste. Based on the movies, TV shows, actors, and directors you like, we infer what you may enjoy and gradually piece together your personal viewing preferences. We don't recommend what “everyone says is great.” We recommend what you'll probably love.",
            "When you want to browse for yourself, you're not limited to a single category. Mix and match era, country or region, and genre. Looking for a Japanese mystery from the 1990s, or a recent comedy from Europe or the US? Combine a few filters and find something that fits your taste even better.",
            "Use it across phone, TV, and the web. On TV, it works perfectly with both a remote and a mouse, so you can pick from the couch or click at your desk. The controls follow the habits you already have. If you can use a phone and a TV, you can use this naturally, with no new rules to learn.",
            "Finding something to watch shouldn't depend on luck, popularity, or ratings alone. May every time you open the app bring you faster to the one you truly want to watch.",
        ),
        UiLang.JA to listOf(
            "みんなが良いと言うものではなく、あなたが好きになるもの。",
            "人気ランキングは、みんなが何を見ているかを教えてくれます。高評価ランキングは、他の人が何を良いと思っているかを教えてくれます。でも、本当にあなたに合う作品が、その中に含まれているとは限りません。",
            "私たちが大切にしているのは、あなたの好みです。好きな映画、ドラマ、俳優、監督をもとに、あなたが好きになりそうな作品を推測し、少しずつあなただけの視聴傾向を形にしていきます。おすすめするのは「みんなが良いと言う作品」ではなく、「これは、きっとあなたが好きな作品」です。",
            "自分で探したいときも、一つのカテゴリに縛られる必要はありません。年代、国や地域、ジャンルを複数選んで自由に組み合わせられます。たとえば90年代の日本のミステリーや、最近の欧米コメディなど、条件を重ねるほど、好みに合った作品が見つかります。",
            "スマートフォン、テレビ、Webの3つの環境で使えます。テレビではリモコンにもマウスにもしっかり対応しているので、ソファでくつろぎながら選ぶことも、机の前でクリックして選ぶこともできます。操作は普段の使い方に寄せてあるので、スマートフォンやテレビを使える人なら、自然に使い始められます。新しいルールを覚える必要はありません。",
            "作品探しは、運任せであるべきではありません。人気や評価だけに頼るものでもありません。開くたびに、本当に見たい一作へ、より早くたどり着けますように。",
        ),
        UiLang.KO to listOf(
            "남들이 좋다고 말하는 작품이 아니라, 당신이 좋아할 작품.",
            "인기 차트는 모두가 무엇을 보고 있는지 알려줍니다. 고평점 차트는 다른 사람들이 무엇을 좋다고 생각하는지 알려줍니다. 하지만 정말 당신에게 맞는 작품이 그 안에 있다고는 할 수 없습니다.",
            "우리는 당신의 취향을 더 중요하게 생각합니다. 좋아하는 영화, 드라마, 배우, 감독을 바탕으로 당신이 좋아할 만한 작품을 추측하고, 조금씩 당신만의 시청 취향을 완성해 갑니다. 추천하는 것은 “모두가 좋다고 말하는 작품”이 아니라 “이 작품은 아마 당신이 좋아할 작품”입니다.",
            "직접 찾고 싶을 때도 하나의 분류에만 묶일 필요는 없습니다. 시대, 국가와 지역, 장르를 여러 개 선택해 자유롭게 조합할 수 있습니다. 예를 들어 90년대 일본 미스터리나 최근의 유럽과 미국 코미디처럼, 조건을 겹칠수록 취향에 더 잘 맞는 결과를 찾을 수 있습니다.",
            "휴대폰, TV, 웹 세 가지 환경에서 모두 사용할 수 있습니다. TV에서는 리모컨은 물론 마우스도 완벽하게 지원하므로, 소파에 누워서 고를 수도 있고 책상 앞에서 클릭해 고를 수도 있습니다. 조작 방식은 평소 사용 습관에 가깝게 만들었기 때문에, 휴대폰과 TV를 사용할 수 있다면 자연스럽게 시작할 수 있습니다. 새로운 규칙을 다시 배울 필요는 없습니다.",
            "작품을 찾는 일이 운에 맡겨져서는 안 됩니다. 인기와 평점에만 의존해서도 안 됩니다. 열 때마다 정말 보고 싶은 작품을 더 빨리 찾을 수 있기를 바랍니다.",
        ),
    )

    @Test
    fun aboutAppHasAllSixParagraphsInFiveLanguagesExactlyAsApproved() {
        assertEquals(UiLang.entries.toSet(), expected.keys)
        UiLang.entries.forEach { lang ->
            val lines = expected.getValue(lang)
            assertEquals("$lang paragraph count", keys.size, lines.size)
            keys.forEachIndexed { i, key ->
                val actual = I18nOptions.t(lang, key)
                assertEquals("$lang/$key", lines[i], actual)
                assertFalse("$lang/$key leaked raw key", actual == key)
            }
            val all = lines.joinToString("\n")
            assertFalse("$lang still contains old TMDB filter copy", all.contains("TMDB"))
            assertFalse("$lang still contains old QR notepad copy", all.contains("扫码当写字板"))
            assertTrue("$lang states dual input support", all.contains("鼠标") || all.contains("滑鼠") ||
                all.contains("mouse") || all.contains("マウス") || all.contains("마우스"))
        }
    }
}
