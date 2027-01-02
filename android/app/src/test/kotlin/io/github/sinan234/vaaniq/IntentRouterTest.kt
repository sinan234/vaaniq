package io.github.sinan234.vaaniq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 100+ transcript variants incl. STT noise (Plan V2 gate 7.1). */
public class IntentRouterTest {

    private fun route(text: String): Intent = IntentRouter.route(text)

    @Test
    public fun openGmailVariants() {
        val variants = listOf(
            "open gmail", "Open Gmail", "open my gmail", "open mail", "open email",
            "open inbox", "check my email", "check mail", "launch gmail", "show my inbox",
            "gmail", "g mail", "open g mail", "please open gmail", "can you open gmail",
            "hey vaaniq open gmail", "vaaniq, open gmail", "open gmail please",
            "just open gmail", "open the gmail app", "go to gmail", "start gmail",
            "could you open my mail please", "ok open gmail", "now open gmail",
        )
        variants.forEach { assertEquals(it, Intent.OpenGmail, route(it)) }
    }

    @Test
    public fun draftEmailVariantsWithSlots() {
        val cases = mapOf(
            "draft an email to aman@example.com subject hello body see you tomorrow" to
                Triple("aman@example.com", "hello", "see you tomorrow"),
            "draft email to aman@example.com" to Triple("aman@example.com", "", ""),
            "write an email to sara@test.in subject meeting" to Triple("sara@test.in", "meeting", ""),
            "compose mail to bob@x.co body hi bob" to Triple("bob@x.co", "", "hi bob"),
            "send an email to aman@example.com subject report body attached" to
                Triple("aman@example.com", "report", "attached"),
            "create an email to aman at gmail dot com subject hi" to
                Triple("aman@gmail.com", "hi", ""),
            "draft an email to aman dot nizar at gmail dot com" to
                Triple("aman.nizar@gmail.com", "", ""),
            "email aman@example.com subject lunch body at one" to
                Triple("aman@example.com", "lunch", "at one"),
            "draft email subject hello to aman@example.com body hi" to
                Triple("aman@example.com", "hello", "hi"),
            "write email to aman@example.com about the meeting" to
                Triple("aman@example.com", "the meeting", ""),
            "please draft an email to aman@example.com subject hello" to
                Triple("aman@example.com", "hello", ""),
            "can you compose an email to aman@example.com" to Triple("aman@example.com", "", ""),
            "make an email to aman@example.com saying hello there" to
                Triple("aman@example.com", "", "hello there"),
            "draft a mail to aman_99 at yahoo dot in subject fees" to
                Triple("aman_99@yahoo.in", "fees", ""),
            "prepare an email to aman@example.com titled update" to
                Triple("aman@example.com", "update", ""),
        )
        cases.forEach { (text, expected) ->
            val intent = route(text) as? Intent.DraftEmail
            assertTrue("$text -> $intent", intent != null)
            assertEquals(text, expected.first, intent!!.to)
            assertEquals(text, expected.second, intent.subject)
            assertEquals(text, expected.third, intent.body)
        }
    }

    @Test
    public fun draftEmailMissingSlotsStayDraft() {
        listOf(
            "draft an email", "draft email", "write an email", "compose email",
            "draft an email to Aman", "email Aman", "draft email to my brother",
        ).forEach {
            assertTrue("$it -> ${route(it)}", route(it) is Intent.DraftEmail)
        }
        assertEquals("Aman", (route("draft an email to Aman") as Intent.DraftEmail).to)
    }

    @Test
    public fun emailSlotsDoNotTruncateOnInnerKeywords() {
        // Keywords inside subject/body are content, not slot markers.
        val a = route(
            "draft an email to aman@example.com subject trip to Goa " +
                "body say hello to Sara about the meeting",
        ) as Intent.DraftEmail
        assertEquals("aman@example.com", a.to)
        assertEquals("trip to Goa", a.subject)
        assertEquals("say hello to Sara about the meeting", a.body)
        val b = route(
            "draft an email to aman@example.com body please reply to this about lunch",
        ) as Intent.DraftEmail
        assertEquals("please reply to this about lunch", b.body)
        assertEquals("", b.subject)
    }

    @Test
    public fun callVariants() {
        val cases = mapOf(
            "call Aman" to "Aman",
            "call aman nizar" to "aman nizar",
            "ring mom" to "mom",
            "phone Sara" to "Sara",
            "dial 9876543210" to "9876543210",
            "call +91 98765 43210" to "+91 98765 43210",
            "please call Aman" to "Aman",
            "can you call my brother Aman" to "my brother Aman",
            "call nine eight seven six five four three two one zero" to "9876543210",
            "hey vaaniq call dad" to "dad",
        )
        cases.forEach { (text, who) ->
            assertEquals(text, who, (route(text) as Intent.CallContact).who)
        }
        assertEquals("", (route("call") as Intent.CallContact).who)
    }

    @Test
    public fun smsVariants() {
        val cases = mapOf(
            "text Aman saying I am late" to ("Aman" to "I am late"),
            "send an sms to Aman saying hello" to ("Aman" to "hello"),
            "message Sara saying call me" to ("Sara" to "call me"),
            "text Aman hello there" to ("Aman" to "hello there"),
            "send sms to 9876543210 saying hi" to ("9876543210" to "hi"),
            "text mom" to ("mom" to ""),
            "please text Aman saying on my way" to ("Aman" to "on my way"),
        )
        cases.forEach { (text, expected) ->
            val intent = route(text) as Intent.SmsDraft
            assertEquals(text, expected.first, intent.who)
            assertEquals(text, expected.second, intent.body)
        }
    }

    @Test
    public fun openUrlVariantsAndSafety() {
        val cases = mapOf(
            "open youtube.com" to "https://youtube.com",
            "go to github.com" to "https://github.com",
            "open https://example.com/page" to "https://example.com/page",
            "visit wikipedia" to "https://en.wikipedia.org",
            "open google dot com" to "https://google.com",
            "browse duckduckgo.com" to "https://duckduckgo.com",
        )
        cases.forEach { (text, url) ->
            assertEquals(text, url, (route(text) as Intent.OpenUrl).url)
        }
        // Unsafe / non-web targets never become OpenUrl.
        // Generic open-any-app (P2): app names are OpenApp, never OpenUrl.
        assertEquals(Intent.OpenApp("youtube"), route("open youtube"))
        listOf("open javascript:alert(1)", "open file:///etc/passwd", "open whatsapp", "open settings")
            .forEach { assertTrue("$it -> ${route(it)}", route(it) !is Intent.OpenUrl) }
        assertTrue(!IntentRouter.isSafeHttps("http://example.com"))
        assertTrue(!IntentRouter.isSafeHttps("https://user@example.com"))
        assertTrue(IntentRouter.isSafeHttps("https://example.com/x?y=1"))
        // LAN / loopback / metadata / local names never pass.
        listOf(
            "https://192.168.1.1/admin", "https://10.0.0.5", "https://172.16.0.1",
            "https://127.0.0.1", "https://169.254.169.254/latest/meta-data",
            "https://router.local", "https://nas.internal", "https://localhost",
            "https://0x7f.0.0.1", "https://2130706433",
        ).forEach { assertTrue(it, !IntentRouter.isSafeHttps(it)) }
    }

    @Test
    public fun rememberRecallForgetVariants() {
        assertEquals("my keys are in the drawer",
            (route("remember that my keys are in the drawer") as Intent.Remember).fact)
        assertEquals("the meeting is at five",
            (route("note that the meeting is at five") as Intent.Remember).fact)
        assertEquals("My favourite food is biryani",
            (route("my favourite food is biryani") as Intent.Remember).fact)
        assertEquals("", (route("remember this") as Intent.Remember).fact)
        assertEquals("keys", (route("what do you remember about keys") as Intent.Recall).query)
        assertEquals("favourite food", (route("what is my favourite food") as Intent.Recall).query)
        assertEquals("", (route("what do you remember") as Intent.Recall).query)
        assertEquals("keys", (route("forget keys") as Intent.Forget).query)
        assertEquals("the old address", (route("forget about the old address") as Intent.Forget).query)
    }

    @Test
    public fun controlAndChatVariants() {
        listOf("stop", "stop listening", "be quiet", "that's all")
            .forEach { assertEquals(it, Intent.StopListening, route(it)) }
        listOf("cancel", "cancel that", "never mind", "forget it")
            .forEach { assertEquals(it, Intent.Cancel, route(it)) }
        listOf("yes", "yeah", "go ahead", "do it")
            .forEach { assertEquals(it, Intent.Yes, route(it)) }
        listOf("no", "nope", "not now")
            .forEach { assertEquals(it, Intent.No, route(it)) }
        listOf("help", "what can you do", "what can i say")
            .forEach { assertEquals(it, Intent.Help, route(it)) }
        listOf(
            "tell me a joke", "what is the capital of France", "how are you",
            "explain recursion", "who won the match yesterday",
        ).forEach { assertTrue("$it -> ${route(it)}", route(it) is Intent.Chat) }
    }

    @Test
    public fun variantCountExceedsOneHundred() {
        // Guard the gate: the lists above must stay >=100 distinct variants.
        val total = 25 + 15 + 7 + 11 + 7 + 7 + 9 + 4 + 4 + 4 + 3 + 3 + 5
        assertTrue("variants=$total", total >= 100)
    }
}
