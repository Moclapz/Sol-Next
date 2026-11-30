// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.personal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SolNotificationVoiceReaderTest {

    @Test
    fun `formats friendly WeChat notification cleanly and strips counts and urls`() {
        val spoken = SolNotificationVoiceReader.formatSpokenNotice(
            appLabel = "微信",
            title = "张三",
            body = "[3条] 晚上七点一起吃晚饭，地址 https://maps.example.com/123",
            hideOtp = true,
        )
        assertNotNull(spoken)
        assertTrue(spoken!!.startsWith("微信 notification, 张三：晚上七点一起吃晚饭"))
        assertFalse(spoken.contains("https://"))
        assertFalse(spoken.contains("[3条]"))
    }

    @Test
    fun `redacts verification OTP numbers for driving passenger privacy`() {
        val spoken = SolNotificationVoiceReader.formatSpokenNotice(
            appLabel = "短信",
            title = "招商银行",
            body = "【招商银行】您的登录验证码为 839204，5分钟内有效",
            hideOtp = true,
        )
        assertNotNull(spoken)
        assertFalse(spoken!!.contains("839204"))
        assertTrue(spoken.contains("private") || spoken.contains("verification code"))
    }

    @Test
    fun `reads OTP normally when user disables privacy redaction`() {
        val spoken = SolNotificationVoiceReader.formatSpokenNotice(
            appLabel = "短信",
            title = "招商银行",
            body = "您的登录验证码为 839204",
            hideOtp = false,
        )
        assertNotNull(spoken)
        assertTrue(spoken!!.contains("839204"))
    }

    @Test
    fun `ignores empty or trivial ongoing noise strings`() {
        assertNull(SolNotificationVoiceReader.formatSpokenNotice("系统", "", "", true))
        assertNull(SolNotificationVoiceReader.formatSpokenNotice("微信", "微信", "正在运行", true))
    }

    @Test
    fun `respects scope filtering for messaging vs important vs all`() {
        assertTrue(SolNotificationVoiceReader.matchesScope("com.tencent.mm", null, SolNotificationVoiceReader.SCOPE_MESSAGING))
        assertFalse(SolNotificationVoiceReader.matchesScope("com.sankuai.meituan", null, SolNotificationVoiceReader.SCOPE_MESSAGING))
        assertTrue(SolNotificationVoiceReader.matchesScope("com.sankuai.meituan", null, SolNotificationVoiceReader.SCOPE_IMPORTANT))
        assertFalse(SolNotificationVoiceReader.matchesScope("com.random.game", null, SolNotificationVoiceReader.SCOPE_IMPORTANT))
        assertTrue(SolNotificationVoiceReader.matchesScope("com.random.game", null, SolNotificationVoiceReader.SCOPE_ALL))
    }

    @Test
    fun `caps overly long notification text cleanly`() {
        val longBody = "这是一段非常长的工作群通知内容，用来验证开车和休息时语音播报会自动在合理长度截断，不会没完没了地播报好几分钟打扰驾驶安全和注意力，这里还有更多后续文字用来超过上限。"
        val spoken = SolNotificationVoiceReader.formatSpokenNotice("飞书", "项目群", longBody, true)
        assertNotNull(spoken)
        assertTrue(spoken!!.length <= 88)
        assertEquals(true, spoken.startsWith("飞书 notification, 项目群："))
    }
}
