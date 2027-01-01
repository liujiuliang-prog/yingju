package com.truegrid.pinwei.tvnative.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.65.4(77) B7：评分来源只诚实标 TMDB；应用简介不得再承诺多源综合 */
class B7ScoreLabelRegressionTest {
    @Test
    fun scoreSrcCompositeIsHonestTmdbLabelInFiveLanguages() {
        val banned = listOf("综合", "綜合", "Overall", "総合", "종합")
        UiLang.entries.forEach { lang ->
            val label = I18n.t(lang, "score_src_composite")
            assertTrue("${lang.name} -> $label", label.contains("TMDB"))
            banned.forEach { b ->
                assertFalse("${lang.name} 仍出现 $b: $label", label.contains(b))
            }
        }
    }

    @Test
    fun appIntroNeverPromisesMultiSource() {
        val banned = listOf("多源", "豆瓣", "Douban", "Filmarks", "Watcha", "CGV", "여러")
        UiLang.entries.forEach { lang ->
            val text = I18nOptions.t(lang, "app_intro_p1")
            assertTrue("${lang.name} intro 缺少 TMDB: $text", text.contains("TMDB"))
            banned.forEach { b ->
                assertFalse("${lang.name} intro 仍承诺多源($b): $text", text.contains(b))
            }
        }
    }
}
