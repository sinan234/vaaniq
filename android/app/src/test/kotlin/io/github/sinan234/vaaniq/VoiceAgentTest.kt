package io.github.sinan234.vaaniq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class VoiceAgentTest {
    private val apps = listOf(
        AppEntry("Instagram", "com.instagram.android"),
        AppEntry("Gmail", "com.google.android.gm"),
        AppEntry("Outlook", "com.microsoft.office.outlook"),
        AppEntry("WhatsApp", "com.whatsapp"),
        AppEntry("Google Maps", "com.google.android.apps.maps"),
        AppEntry("Google Pay", "com.google.android.apps.nbu.paisa.user"),
        AppEntry("YouTube", "com.google.android.youtube"),
        AppEntry("Chrome", "com.android.chrome"),
        AppEntry("Photos", "com.google.android.apps.photos"),
        AppEntry("Mail", "com.example.mailone"),
        AppEntry("Mail", "com.example.mailtwo"),
        AppEntry("Notes", "com.example.notesone"),
        AppEntry("Notes", "com.example.notestwo"),
    )

    @Test
    public fun genericOpenAnyApp() {
        assertEquals(Intent.OpenApp("Instagram"), IntentRouter.route("open Instagram"))
        assertEquals(Intent.OpenApp("spotify"), IntentRouter.route("launch spotify"))
        assertEquals(Intent.OpenApp("insta"), IntentRouter.route("open insta"))
        assertTrue(IntentRouter.route("open example.com") is Intent.OpenUrl)
        assertEquals(Intent.ListApps, IntentRouter.route("list apps"))
    }

    @Test
    public fun matcherExactAliasFuzzyAmbiguous() {
        fun found(query: String): String =
            (AppMatcher.match(query, apps) as AppMatch.Found).entry.packageName
        assertEquals("com.instagram.android", found("instagram"))
        assertEquals("com.instagram.android", found("insta"))
        assertEquals("com.whatsapp", found("whats app"))
        assertEquals("com.google.android.apps.maps", found("maps"))
        assertEquals("com.google.android.youtube", found("yt"))
        assertEquals("com.instagram.android", found("instgram"))
        assertEquals("com.google.android.gm", found("g mail"))
        assertTrue(AppMatcher.match("notes", apps) is AppMatch.Ambiguous)
        assertTrue(AppMatcher.match("nonexistentthing", apps) is AppMatch.NotFound)
        assertTrue(AppMatcher.match("", apps) is AppMatch.NotFound)
        assertTrue(AppMatcher.match("instagram", emptyList()) is AppMatch.NotFound)
        assertEquals(
            "com.microsoft.office.outlook",
            (AppMatcher.match(
                "mail", apps, remembered = mapOf("mail" to "com.microsoft.office.outlook"),
            ) as AppMatch.Found).entry.packageName,
        )
        assertEquals(
            "com.android.chrome",
            (AppMatcher.match(
                "browser2", apps, taughtAliases = mapOf("browser2" to "com.android.chrome"),
            ) as AppMatch.Found).entry.packageName,
        )
    }

    @Test
    public fun taskIntents() {
        assertEquals(
            Intent.WhatsAppDraft("Aman", "hi there"),
            IntentRouter.route("message Aman on whatsapp saying hi there"),
        )
        assertEquals(Intent.SetAlarm(7, 30), IntentRouter.route("set alarm for 7:30 am"))
        assertEquals(Intent.SetAlarm(19, 0), IntentRouter.route("alarm for 7 pm"))
        assertEquals(Intent.SetTimer(300), IntentRouter.route("set timer for 5 minutes"))
        assertEquals(Intent.Directions("Kochi"), IntentRouter.route("directions to Kochi"))
        assertEquals(Intent.Flashlight(true), IntentRouter.route("flashlight on"))
        assertEquals(Intent.Flashlight(false), IntentRouter.route("turn off the torch"))
        assertEquals(Intent.Volume("up"), IntentRouter.route("volume up"))
        assertEquals(Intent.WebSearch("cats"), IntentRouter.route("search for cats"))
        assertEquals(Intent.ShareText("hello"), IntentRouter.route("share hello"))
        assertEquals(
            Intent.AccessibilityCommand("tap", "send"),
            IntentRouter.route("tap send"),
        )
        assertEquals(Intent.AccessibilityCommand("back"), IntentRouter.route("go back"))
        assertEquals(Intent.AccessibilityCommand("scroll_down"), IntentRouter.route("scroll down"))
        assertEquals(
            Intent.AccessibilityCommand("type", "hello world"),
            IntentRouter.route("type hello world"),
        )
        assertEquals(Intent.AccessibilityCommand("read"), IntentRouter.route("read screen"))
    }

    @Test
    public fun femaleVoiceSelection() {
        val voices = listOf(
            VoiceInfo("en-in-x-ene#male_1-local", "en-IN", 400, false),
            VoiceInfo("en-in-x-ene#female_1-local", "en-IN", 300, false),
            VoiceInfo("en-us-x-sfg#female_1-local", "en-US", 500, false),
            VoiceInfo("en-in-network-female", "en-IN", 500, true),
        )
        assertEquals(
            "en-in-x-ene#female_1-local",
            VoiceSelection.pick(voices, "", "en-IN")?.name,
        )
        assertEquals(
            "en-in-x-ene#male_1-local",
            VoiceSelection.pick(voices, "en-in-x-ene#male_1-local", "en-IN")?.name,
        )
        assertEquals(null, VoiceSelection.pick(emptyList(), "", "en-IN"))
        assertTrue(VoiceSelection.isFemaleNamed(voices[1]))
        assertFalse(VoiceSelection.isFemaleNamed(voices[0]))
    }

    @Test
    public fun ackPhrasesAndEcho() {
        assertEquals("Opening Instagram.", SpeechPhrases.ack(Intent.OpenApp("Instagram")))
        assertEquals("Opening Gmail.", SpeechPhrases.ack(Intent.OpenGmail))
        assertEquals("Calling Aman.", SpeechPhrases.ack(Intent.CallContact("Aman")))
        assertEquals("Drafting that email.", SpeechPhrases.ack(Intent.DraftEmail()))
        assertTrue(SpeechPhrases.ack(Intent.SetTimer(60)).isNotBlank())
        assertTrue(SpeechPhrases.isEcho("opening instagram", "Opening Instagram."))
        assertFalse(SpeechPhrases.isEcho("stop", "Opening Instagram."))
        assertFalse(SpeechPhrases.isEcho("call aman", "Opening Instagram."))
    }

    @Test
    public fun sessionSpeaksAckAndChainsCompound() {
        val spoken = mutableListOf<String>()
        val executed = mutableListOf<Intent>()
        val core = SessionCore(
            executor = object : ActionExecutor {
                override fun execute(intent: Intent): ExecResult {
                    executed.add(intent)
                    return ExecResult.Success("Done ${intent.describe()}")
                }
            },
            memory = object : MemoryStore {
                override fun remember(fact: String) = Unit
                override fun recall(query: String): List<String> = emptyList()
                override fun forget(query: String): Int = 0
                override fun allMemories(): List<String> = emptyList()
            },
            speaker = object : Speaker {
                override fun speak(text: String, onDone: () -> Unit) {
                    spoken.add(text)
                    onDone()
                }
                override fun stop() = Unit
            },
            chat = ChatHandler { _, reply -> reply("chat") },
        )
        core.beginListening(continuousMode = true)
        core.onTranscript("open Instagram and then call Aman")
        assertEquals(
            listOf(Intent.OpenApp("Instagram"), Intent.CallContact("Aman")), executed,
        )
        assertEquals("Opening Instagram.", spoken.first())
        assertTrue(spoken.contains("Calling Aman."))
        assertTrue(core.wantsListening())
    }

    @Test
    public fun accessibilityPolicy() {
        val allow = setOf("com.whatsapp", "com.example.bankapp")
        assertTrue(AccessibilityPolicy.canControl("com.whatsapp", true, allow))
        assertFalse(AccessibilityPolicy.canControl("com.whatsapp", false, allow))
        assertFalse(AccessibilityPolicy.canControl("com.instagram.android", true, allow))
        assertFalse(AccessibilityPolicy.canControl("com.example.bankapp", true, allow))
        assertFalse(AccessibilityPolicy.canControl("com.android.settings", true, allow))
        assertTrue(AccessibilityPolicy.canNavigate(true))
        assertFalse(AccessibilityPolicy.canNavigate(false))
        assertTrue(
            AccessibilityPolicy.needsConfirmation(Intent.AccessibilityCommand("tap", "send")),
        )
        assertFalse(
            AccessibilityPolicy.needsConfirmation(Intent.AccessibilityCommand("tap", "search")),
        )
    }

    @Test
    public fun allAcksDescribesAndSessionBranches() {
        val intents = listOf(
            Intent.OpenGmail, Intent.OpenApp("Instagram"), Intent.DraftEmail(),
            Intent.CallContact("Aman"), Intent.SmsDraft("Aman", "hi"),
            Intent.WhatsAppDraft("Aman", "hi"), Intent.OpenUrl("https://example.com"),
            Intent.SetAlarm(7, 30), Intent.SetTimer(60), Intent.Directions("Kochi"),
            Intent.Flashlight(true), Intent.Flashlight(false), Intent.Volume("up"),
            Intent.WebSearch("cats"), Intent.ShareText("hi"), Intent.ListApps,
            Intent.AccessibilityCommand("tap", "search"),
            Intent.AccessibilityCommand("scroll_down"), Intent.AccessibilityCommand("scroll_up"),
            Intent.AccessibilityCommand("back"), Intent.AccessibilityCommand("home"),
            Intent.AccessibilityCommand("recents"), Intent.AccessibilityCommand("type", "hi"),
            Intent.AccessibilityCommand("read"), Intent.AccessibilityCommand("find", "send"),
            Intent.AccessibilityCommand("unknown"), Intent.Help,
        )
        intents.forEach {
            assertTrue(SpeechPhrases.ack(it).isNotBlank())
            assertTrue(it.describe().isNotBlank())
        }
        val spoken = mutableListOf<String>()
        val executed = mutableListOf<Intent>()
        val core = SessionCore(
            executor = object : ActionExecutor {
                override fun execute(intent: Intent): ExecResult {
                    executed.add(intent)
                    return ExecResult.Success("ok")
                }
            },
            memory = object : MemoryStore {
                override fun remember(fact: String) = Unit
                override fun recall(query: String): List<String> = emptyList()
                override fun forget(query: String): Int = 0
                override fun allMemories(): List<String> = emptyList()
            },
            speaker = object : Speaker {
                override fun speak(text: String, onDone: () -> Unit) {
                    spoken.add(text); onDone()
                }
                override fun stop() = Unit
            },
            chat = ChatHandler { _, reply -> reply("chat") },
        )
        listOf(
            "list apps", "message Aman on whatsapp saying hi", "set alarm for 7 am",
            "set timer for 2 minutes", "directions to Kochi", "flashlight on",
            "volume up", "search for cats", "share hello", "tap search",
            "scroll down", "go back", "read screen",
        ).forEach { core.onTranscript(it) }
        assertTrue(executed.size >= 13)
        // Consequential tap confirms first.
        core.onTranscript("tap send")
        val before = executed.size
        core.onTranscript("yes")
        assertEquals(before + 1, executed.size)
        assertTrue(spoken.isNotEmpty())
        core.settings = SessionSettings(verbosity = Verbosity.CHATTY)
        core.onTranscript("open Instagram")
        assertTrue(spoken.any { it.contains("What next?") })
        var remembered: Pair<String, String>? = null
        val ambiguousCore = SessionCore(
            executor = object : ActionExecutor {
                override fun execute(intent: Intent): ExecResult =
                    if (intent is Intent.OpenApp && intent.packageName.isBlank()) {
                        ExecResult.Ambiguous(
                            "Which one?",
                            listOf(
                                ContactOption("Notes", "com.example.notesone"),
                                ContactOption("Notes", "com.example.notestwo"),
                            ),
                            intent,
                        )
                    } else {
                        ExecResult.Success("ok")
                    }
            },
            memory = object : MemoryStore {
                override fun remember(fact: String) = Unit
                override fun recall(query: String): List<String> = emptyList()
                override fun forget(query: String): Int = 0
                override fun allMemories(): List<String> = emptyList()
            },
            speaker = object : Speaker {
                override fun speak(text: String, onDone: () -> Unit) = onDone()
                override fun stop() = Unit
            },
            chat = ChatHandler { _, reply -> reply("chat") },
        )
        ambiguousCore.onAppChoice = { spokenName, pkg -> remembered = spokenName to pkg }
        ambiguousCore.onTranscript("open notes")
        ambiguousCore.onTranscript("first")
        assertEquals("notes" to "com.example.notesone", remembered)
    }

    @Test
    public fun matcherAndRouterEdges() {
        // Joined-name, partial, fuzzy-tie and alias paths.
        val joined = listOf(AppEntry("WhatsApp", "com.whatsapp"))
        assertTrue(AppMatcher.match("whats app", joined) is AppMatch.Found)
        val partial = listOf(
            AppEntry("Google Maps", "maps"), AppEntry("Google Docs", "docs"),
        )
        assertTrue(AppMatcher.match("google", partial) is AppMatch.Ambiguous)
        assertTrue(
            AppMatcher.match("maps", listOf(AppEntry("Google Maps", "maps"))) is AppMatch.Found,
        )
        val fuzzyTie = listOf(AppEntry("Cat", "a"), AppEntry("Cut", "b"))
        assertTrue(AppMatcher.match("cot", fuzzyTie) is AppMatch.Ambiguous)
        assertEquals(
            "com.whatsapp",
            (AppMatcher.match(
                "chat", joined, taughtAliases = mapOf("chat" to "com.whatsapp"),
            ) as AppMatch.Found).entry.packageName,
        )
        assertTrue(IntentRouter.route("alarm for 25 pm") is Intent.Chat)
        assertTrue(IntentRouter.route("set timer for 0 seconds") is Intent.Chat)
        assertEquals(Intent.SetTimer(3600), IntentRouter.route("timer for 1 hours"))
        assertEquals(Intent.Volume("mute"), IntentRouter.route("mute"))
        assertEquals(Intent.Volume("max"), IntentRouter.route("max volume"))
        assertEquals(Intent.Volume("down"), IntentRouter.route("volume down"))
        assertEquals(Intent.Volume("unmute"), IntentRouter.route("unmute"))
        assertEquals(
            Intent.AccessibilityCommand("recents"), IntentRouter.route("recent apps"),
        )
        assertFalse(SpeechPhrases.isEcho("", "Opening Gmail."))
        assertFalse(SpeechPhrases.isEcho("hello", ""))
        val known = listOf(VoiceInfo("en-in-x-ene-local", "en-IN", 100, false))
        assertEquals("en-in-x-ene-local", VoiceSelection.pick(known, "", "en-IN")?.name)
        assertTrue(VoiceSelection.isFemaleNamed(known.first()))
        val plain = listOf(VoiceInfo("en-in-plain", "en-IN", 100, false))
        assertEquals("en-in-plain", VoiceSelection.pick(plain, "", "en-IN")?.name)
        assertFalse(VoiceSelection.isFemaleNamed(plain.first()))
    }
}
