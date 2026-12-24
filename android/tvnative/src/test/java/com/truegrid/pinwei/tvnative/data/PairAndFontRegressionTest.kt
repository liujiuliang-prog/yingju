package com.truegrid.pinwei.tvnative.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.ui.FontSize
import com.truegrid.pinwei.tvnative.ui.I18n
import com.truegrid.pinwei.tvnative.ui.UiLang
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R34 配对码轮询解析 + R37 字号设置链路的确定性回归。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PairAndFontRegressionTest {

    @Test
    fun pairPollParsesLiveLoginMessage() {
        // 结构与线上 /v1/pair/poll 实际返回一致（text/msgs/expired/type/owner_id）
        val live = JSONObject(
            """{"text":"","msgs":[{"t":"login","token":"tok-abc","user":{"user_id":"u1","username":"观影片","auto_id":"A1"}}],"expired":false,"type":"login","owner_id":""}"""
        )
        val msgs = ApiClient.parsePairMsgs(live)
        assertEquals(1, msgs.size)
        val m = msgs[0]
        assertEquals("login", m.type)
        assertEquals("tok-abc", m.token)
        assertNotNull(m.user)
        assertEquals("u1", m.user!!.userId)
        assertEquals("观影片", m.user!!.username)
    }

    @Test
    fun pairPollEmptyAndLegacyShapesAreSafe() {
        assertEquals(0, ApiClient.parsePairMsgs(JSONObject("""{"text":"","msgs":[],"expired":true}""")).size)
        val legacy = ApiClient.parsePairMsgs(JSONObject("""{"text":"星际穿越","msgs":[]}"""))
        assertEquals(1, legacy.size)
        assertEquals("search", legacy[0].type)
        assertEquals("星际穿越", legacy[0].text)
        // 单条坏数据隔离，不影响其它消息
        val mixed = ApiClient.parsePairMsgs(
            JSONObject("""{"msgs":[1,{"t":"search","text":"沙丘"}],"expired":false}""")
        )
        assertEquals(1, mixed.size)
        assertEquals("沙丘", mixed[0].text)
    }

    @Test
    fun fontSizeLabelsExistInAllFiveLanguages() {
        UiLang.entries.forEach { lang ->
            FontSize.entries.forEach { size ->
                val label = I18n.fontSizeLabel(lang, size)
                assertTrue("empty label $lang/$size", label.isNotBlank())
                assertTrue("key leaked $lang/$size -> $label", !label.startsWith("me_") && !label.startsWith("setting_"))
            }
        }
        // R37：三档标签互不相同，避免界面像「没有字号设置」
        UiLang.entries.forEach { lang ->
            val labels = FontSize.entries.map { I18n.fontSizeLabel(lang, it) }
            assertEquals("dup labels $lang: $labels", 3, labels.toSet().size)
        }
    }

    @Test
    fun fontSizeKeyRoundTripsThroughTokenStoreAndViewModel() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = TokenStore(ctx)
        store.fontSizeKey = "large"
        assertEquals("large", TokenStore(ctx).fontSizeKey)
        assertEquals(1.22f, FontSize.fromKey("large").scale, 0.001f)
        assertEquals(1.45f, FontSize.fromKey("xlarge").scale, 0.001f)
        assertEquals(1.00f, FontSize.fromKey("standard").scale, 0.001f)

        // 非法/脏值回退标准档，不出现「设置丢失」
        assertEquals(FontSize.STANDARD, FontSize.fromKey("garbage"))

        // ViewModel 链路：setFontSize 立即更新状态并落盘
        val vm = MainViewModel()
        vm.setFontSize("xlarge")
        assertEquals("xlarge", vm.fontSizeKey.value)
    }
}
