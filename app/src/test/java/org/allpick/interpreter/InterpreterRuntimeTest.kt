package org.allpick.interpreter

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InterpreterRuntimeTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        NetworkMonitor.forceOfflineForTests = null
        InterpreterBillingManager.setProForState(context, false)
        InterpreterAdManager.resetAllCountersForTests(context)
        InterpreterQuotaManager.resetForTests(context)
        ConversationHistoryStore.clear(context)
    }

    @After
    fun tearDown() {
        NetworkMonitor.forceOfflineForTests = null
    }

    @Test
    fun mainActivity_launchesCleanlyWithAllControlsAndFaceToFaceToggle() {
        val config = Configuration(context.resources.configuration).apply {
            fontScale = 1.3f
            setLocale(Locale.KOREA)
        }
        context.resources.updateConfiguration(config, context.resources.displayMetrics)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        val btnSpeakA = activity.findViewById<MaterialButton>(R.id.btnSpeakA)
        val btnSpeakB = activity.findViewById<MaterialButton>(R.id.btnSpeakB)
        val btnKeyboard = activity.findViewById<ImageButton>(R.id.btnKeyboardInput)
        val btnPhrasebook = activity.findViewById<ImageButton>(R.id.btnPhrasebook)
        val btnUiLanguage = activity.findViewById<ImageButton>(R.id.btnUiLanguage)
        val btnTone = activity.findViewById<MaterialButton>(R.id.btnTonePicker)
        val btnPron = activity.findViewById<MaterialButton>(R.id.btnPronToggle)
        val btnFace = activity.findViewById<ImageButton>(R.id.btnFaceToFace)
        val faceContainer = activity.findViewById<LinearLayout>(R.id.faceToFaceContainer)
        val faceTopPane = activity.findViewById<LinearLayout>(R.id.faceTopPane)

        assertNotNull(btnSpeakA)
        assertNotNull(btnSpeakB)
        assertNotNull(btnKeyboard)
        assertNotNull(btnPhrasebook)
        assertNotNull(btnUiLanguage)
        assertNotNull(btnTone)
        assertNotNull(btnPron)
        assertEquals(View.VISIBLE, btnSpeakA.visibility)
        assertEquals(View.VISIBLE, btnSpeakB.visibility)
        assertEquals(View.VISIBLE, btnKeyboard.visibility)
        assertEquals(View.VISIBLE, btnPhrasebook.visibility)
        assertEquals(View.GONE, faceContainer.visibility)

        btnFace.performClick()
        assertEquals(View.VISIBLE, faceContainer.visibility)
        assertEquals(180f, faceTopPane.rotation, 0.01f)

        // Tone cycles Polite -> Casual -> Business -> Polite
        val initialTone = btnTone.text.toString()
        btnTone.performClick()
        val secondTone = btnTone.text.toString()
        assertTrue(initialTone != secondTone)

        controller.pause().stop().destroy()
    }

    @Test
    fun zeroBypassAdManager_blocksOfflineBlocksUnloadedOwedAdAndTriggersAt6Turns() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        // 1. Offline hard block (even for turn #1 and even for Pro!)
        NetworkMonitor.forceOfflineForTests = true
        var proceeded = false
        var blockReason: InterpreterAdManager.BlockReason? = null
        InterpreterAdManager.gateBeforeTranslate(
            activity = activity,
            onProceed = { proceeded = true },
            onBlocked = { blockReason = it }
        )
        assertFalse(proceeded)
        assertEquals(InterpreterAdManager.BlockReason.OFFLINE, blockReason)

        // Pro user is also online-only
        InterpreterBillingManager.setProForState(context, true)
        proceeded = false
        blockReason = null
        InterpreterAdManager.gateBeforeTranslate(
            activity = activity,
            onProceed = { proceeded = true },
            onBlocked = { blockReason = it }
        )
        assertFalse(proceeded)
        assertEquals(InterpreterAdManager.BlockReason.OFFLINE, blockReason)

        // Back online & Free tier
        InterpreterBillingManager.setProForState(context, false)
        NetworkMonitor.forceOfflineForTests = false

        // 1..5 turns: no ad due yet
        repeat(5) {
            assertFalse(InterpreterAdManager.recordCompletedTurn(context))
        }
        assertFalse(InterpreterAdManager.isPendingAdDue(context))

        // 6th turn (3 per speaker): pending_ad_due = true
        assertTrue(InterpreterAdManager.recordCompletedTurn(context))
        assertTrue(InterpreterAdManager.isPendingAdDue(context))

        // Zero-bypass check: when owed ad cannot load (AdGuard / DNS blocker / Robolectric), MUST BLOCK!
        proceeded = false
        blockReason = null
        InterpreterAdManager.gateBeforeTranslate(
            activity = activity,
            onProceed = { proceeded = true },
            onBlocked = { blockReason = it }
        )
        assertFalse(proceeded)
        assertEquals(InterpreterAdManager.BlockReason.AD_UNAVAILABLE, blockReason)

        // Watching & dismissing resets counters cleanly
        InterpreterAdManager.markAdWatchedAndReset(context)
        assertFalse(InterpreterAdManager.isPendingAdDue(context))
        proceeded = false
        blockReason = null
        InterpreterAdManager.gateBeforeTranslate(
            activity = activity,
            onProceed = { proceeded = true },
            onBlocked = { blockReason = it }
        )
        assertTrue(proceeded)

        // Short-session restart defense (3 restarts triggers pending_ad_due)
        for (i in 1..2) {
            InterpreterAdManager.recordCompletedTurn(context)
            InterpreterAdManager.onAppLaunch(context)
            assertFalse(InterpreterAdManager.isPendingAdDue(context))
        }
        InterpreterAdManager.recordCompletedTurn(context)
        InterpreterAdManager.onAppLaunch(context)
        assertTrue(InterpreterAdManager.isPendingAdDue(context))

        controller.destroy()
    }

    @Test
    fun quotaManager_enforcesFreeAndProLimitsAndClampsLength() {
        // Free clamping (80 chars) vs Pro clamping (150 chars)
        val long200 = "a".repeat(200)
        val (freeClamped, freeTrunc) = InterpreterQuotaManager.clampText(long200, isPro = false)
        assertEquals(80, freeClamped.length)
        assertTrue(freeTrunc)

        val (proClamped, proTrunc) = InterpreterQuotaManager.clampText(long200, isPro = true)
        assertEquals(150, proClamped.length)
        assertTrue(proTrunc)

        // Free daily limit: 30 turns
        repeat(29) {
            assertTrue(InterpreterQuotaManager.checkQuota(context, isPro = false).allowed)
            InterpreterQuotaManager.recordCompletedTranslation(context)
        }
        assertTrue(InterpreterQuotaManager.checkQuota(context, isPro = false).allowed)
        InterpreterQuotaManager.recordCompletedTranslation(context)

        val blockedFree = InterpreterQuotaManager.checkQuota(context, isPro = false)
        assertFalse(blockedFree.allowed)
        assertEquals(InterpreterQuotaManager.QuotaBlockReason.FREE_DAILY_REACHED, blockedFree.reason)

        // Same user upgrading to Pro immediately gets Pro daily limit (120/day, 1500/mo)
        assertTrue(InterpreterQuotaManager.checkQuota(context, isPro = true).allowed)

        // Verify Pro daily safety cap at 120 turns
        repeat(90) { InterpreterQuotaManager.recordCompletedTranslation(context) }
        val blockedProDaily = InterpreterQuotaManager.checkQuota(context, isPro = true)
        assertFalse(blockedProDaily.allowed)
        assertEquals(InterpreterQuotaManager.QuotaBlockReason.PRO_DAILY_REACHED, blockedProDaily.reason)
    }

    @Test
    fun billingManager_subscriptionConstantsAndBannerHideWork() {
        assertEquals("allpick_interpreter_pro", InterpreterBillingManager.PRODUCT_ID_PRO)
        assertEquals("monthly", InterpreterBillingManager.BASE_PLAN_MONTHLY)
        assertEquals("yearly", InterpreterBillingManager.BASE_PLAN_YEARLY)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val banner = activity.findViewById<FrameLayout>(R.id.adBannerContainer)
        assertEquals(View.VISIBLE, banner.visibility)

        InterpreterBillingManager.setProForState(context, true)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, banner.visibility)
        assertTrue(InterpreterBillingManager.isPro(context))
        assertFalse(InterpreterAdManager.recordCompletedTurn(context))

        controller.destroy()
    }

    @Test
    fun historyStore_phrasebookAndOnlinePayloadParsingWork() {
        // Emergency Phrasebook has 50 native-verified phrases
        assertEquals(50, EmergencyPhrasebookDialog.PHRASES.size)
        assertTrue(EmergencyPhrasebookDialog.PHRASES.all { it.textFor("ko").isNotBlank() && it.textFor("zh").isNotBlank() && it.textFor("ru").isNotBlank() })

        // History persistence saves non-failed messages and ignores failed ones
        val okMsg = ConversationMessage(
            id = 10L,
            side = SpeakerSide.A,
            sourceLang = SupportedLanguage.DEFAULT_A,
            targetLang = SupportedLanguage.DEFAULT_B,
            originalText = "안녕하세요",
            translatedText = "Здравствуйте",
            pronunciation = "즈드라스부이쪠"
        )
        val failMsg = ConversationMessage(
            id = 11L,
            side = SpeakerSide.B,
            sourceLang = SupportedLanguage.DEFAULT_B,
            targetLang = SupportedLanguage.DEFAULT_A,
            originalText = "Привет",
            translatedText = "",
            isFailed = true,
            failureReason = "offline"
        )
        ConversationHistoryStore.save(context, listOf(okMsg, failMsg))
        val restored = ConversationHistoryStore.load(context)
        assertEquals(1, restored.size)
        assertEquals("Здравствуйте", restored[0].translatedText)
        assertEquals("즈드라스부이쪠", restored[0].pronunciation)

        // Online payload & JSON parsing
        val payload = OnlineAiInterpreterEngine.buildTranslatePayload(
            text = "오늘 점심 뭐 먹었어요?",
            sourceLang = SupportedLanguage.DEFAULT_A,
            targetLang = SupportedLanguage.findByCode("zh", SupportedLanguage.DEFAULT_B),
            isPro = true,
            tone = TranslationTone.BUSINESS,
            includePronunciation = true
        )
        assertTrue(payload.contains("\"tier\":\"pro\""))
        assertTrue(payload.contains("\"tone\":\"business\""))
        assertTrue(payload.contains("\"includePronunciation\":true"))

        val parsed = OnlineAiInterpreterEngine.parseTranslateResponse(
            """{"translatedText":"今天午饭吃了什么？","pronunciation":"진티엔 우판 츠 선머 러?","truncated":false}"""
        )
        assertNotNull(parsed)
        assertEquals("今天午饭吃了什么？", parsed!!.translatedText)
        assertEquals("진티엔 우판 츠 선머 러?", parsed.pronunciation)
    }
}
