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
        InterpreterBillingManager.setEntitlementsForState(context, lifetimeAdFree = false, aiPro = false)
        InterpreterAdManager.resetAllCountersForTests(context)
    }

    @Test
    fun mainActivity_launchesCleanlyWithLargeFontScaleAndFaceToFaceToggle() {
        val config = Configuration(context.resources.configuration).apply {
            fontScale = 1.3f
            setLocale(Locale.KOREA)
        }
        context.resources.updateConfiguration(config, context.resources.displayMetrics)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        val btnSpeakA = activity.findViewById<MaterialButton>(R.id.btnSpeakA)
        val btnSpeakB = activity.findViewById<MaterialButton>(R.id.btnSpeakB)
        val btnUiLanguage = activity.findViewById<ImageButton>(R.id.btnUiLanguage)
        val btnShareAll = activity.findViewById<ImageButton>(R.id.btnShareAll)
        val btnProPlan = activity.findViewById<MaterialButton>(R.id.btnProPlan)
        val btnFace = activity.findViewById<ImageButton>(R.id.btnFaceToFace)
        val faceContainer = activity.findViewById<LinearLayout>(R.id.faceToFaceContainer)
        val faceTopPane = activity.findViewById<LinearLayout>(R.id.faceTopPane)

        assertNotNull(btnSpeakA)
        assertNotNull(btnSpeakB)
        assertNotNull(btnUiLanguage)
        assertNotNull(btnShareAll)
        assertNotNull(btnProPlan)
        assertEquals(View.VISIBLE, btnUiLanguage.visibility)
        assertEquals("🇷🇺 Русский", SupportedLanguage.DEFAULT_B.displayShort("en"))
        assertEquals("🇷🇺 러시아어", SupportedLanguage.DEFAULT_B.displayShort("ko"))
        assertEquals(View.VISIBLE, btnSpeakA.visibility)
        assertEquals(View.VISIBLE, btnSpeakB.visibility)
        assertEquals(View.GONE, faceContainer.visibility)

        btnFace.performClick()
        assertEquals(View.VISIBLE, faceContainer.visibility)
        assertEquals(180f, faceTopPane.rotation, 0.01f)

        controller.pause().stop().destroy()
    }

    @Test
    fun antiBypassAdManager_tracks10TurnsPersistsPendingAndCatchesShortRestarts() {
        // 1..9 turns: no ad due yet
        repeat(9) {
            assertFalse(InterpreterAdManager.recordCompletedTurn(context))
        }
        assertEquals(9, InterpreterAdManager.getCumulativeTurns(context))
        assertFalse(InterpreterAdManager.isPendingAdDue(context))

        // 10th turn (5 turns per speaker): pending_ad_due becomes true on disk
        assertTrue(InterpreterAdManager.recordCompletedTurn(context))
        assertTrue(InterpreterAdManager.isPendingAdDue(context))

        // App killed without watching ad -> pending_ad_due stays true after relaunch!
        InterpreterAdManager.onAppLaunch(context)
        assertTrue(InterpreterAdManager.isPendingAdDue(context))

        // Only watching/dismissing resets counters
        InterpreterAdManager.markAdWatchedAndReset(context)
        assertFalse(InterpreterAdManager.isPendingAdDue(context))
        assertEquals(0, InterpreterAdManager.getCumulativeTurns(context))

        // Short-session restart evasion (2 turns -> kill -> 2 turns -> kill -> 2 turns -> kill)
        for (session in 1..2) {
            InterpreterAdManager.recordCompletedTurn(context)
            InterpreterAdManager.recordCompletedTurn(context)
            InterpreterAdManager.onAppLaunch(context)
            assertFalse(InterpreterAdManager.isPendingAdDue(context))
        }
        // 3rd restart after short chatting triggers pending_ad_due!
        InterpreterAdManager.recordCompletedTurn(context)
        InterpreterAdManager.recordCompletedTurn(context)
        InterpreterAdManager.onAppLaunch(context)
        assertEquals(3, InterpreterAdManager.getRestartCount(context))
        assertTrue(InterpreterAdManager.isPendingAdDue(context))
    }

    @Test
    fun billingManager_constantsEntitlementsAndBannerHideWork() {
        assertEquals("allpick_ad_free_lifetime", InterpreterBillingManager.PRODUCT_ID_LIFETIME_AD_FREE)
        assertEquals("allpick_ai_pro", InterpreterBillingManager.PRODUCT_ID_AI_PRO)
        assertEquals("monthly", InterpreterBillingManager.BASE_PLAN_AI_MONTHLY)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val banner = activity.findViewById<FrameLayout>(R.id.adBannerContainer)
        assertEquals(View.VISIBLE, banner.visibility)

        // Enable Tier 2 Lifetime Ad-Free -> banner hides & ads disabled
        InterpreterBillingManager.setEntitlementsForState(context, lifetimeAdFree = true, aiPro = false)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, banner.visibility)
        assertTrue(InterpreterBillingManager.isAdFree(context))
        assertFalse(InterpreterBillingManager.hasAiPro(context))
        assertFalse(InterpreterAdManager.recordCompletedTurn(context))

        // Enable Tier 3 AI Pro -> both ad-free and AI Pro active
        InterpreterBillingManager.setEntitlementsForState(context, lifetimeAdFree = false, aiPro = true)
        assertTrue(InterpreterBillingManager.isAdFree(context))
        assertTrue(InterpreterBillingManager.hasAiPro(context))

        controller.destroy()
    }

    @Test
    fun shareFormatter_formatsSingleAndFullConversationCleanly() {
        val m1 = ConversationMessage(
            id = 1L,
            side = SpeakerSide.A,
            sourceLang = SupportedLanguage.DEFAULT_A,
            targetLang = SupportedLanguage.DEFAULT_B,
            originalText = "안녕하세요",
            translatedText = "Здравствуйте"
        )
        val m2 = ConversationMessage(
            id = 2L,
            side = SpeakerSide.B,
            sourceLang = SupportedLanguage.DEFAULT_B,
            targetLang = SupportedLanguage.DEFAULT_A,
            originalText = "Спасибо",
            translatedText = "감사합니다"
        )

        val single = ConversationShareFormatter.formatSingle(m1)
        assertTrue(single.contains("안녕하세요"))
        assertTrue(single.contains("Здравствуйте"))

        val fullKo = ConversationShareFormatter.formatConversation(
            "Allpick 동시 통역기",
            SupportedLanguage.DEFAULT_A,
            SupportedLanguage.DEFAULT_B,
            listOf(m1, m2),
            uiLangCode = "ko"
        )
        assertTrue(fullKo.contains("한국어 ↔ 러시아어"))
        assertTrue(fullKo.contains("Здравствуйте"))
        assertTrue(fullKo.contains("감사합니다"))

        val fullEn = ConversationShareFormatter.formatConversation(
            "Allpick Interpreter",
            SupportedLanguage.DEFAULT_A,
            SupportedLanguage.DEFAULT_B,
            listOf(m1, m2),
            uiLangCode = "en"
        )
        assertTrue(fullEn.contains("한국어 ↔ Русский"))
    }

    @Test
    fun onlineAiEngine_wavEncodingJsonParsingAndMonthlyAllowanceWork() {
        val pcm = ByteArray(3200) { 1 }
        val wav = OnlineAiInterpreterEngine.encodePcmToWav(pcm)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))

        val req = OnlineAiInterpreterEngine.buildRequestBody("AAAA", SupportedLanguage.DEFAULT_A, SupportedLanguage.DEFAULT_B, true)
        assertTrue(req.contains("\"langA\":\"ko\""))
        assertTrue(req.contains("\"langB\":\"ru\""))
        assertTrue(req.contains("\"wantNaturalVoice\":true"))

        val parsedA = OnlineAiInterpreterEngine.parseProxyResponse(
            """{"detectedLang":"A","originalText":"안녕하세요","translatedText":"Здравствуйте","audioBase64":null}"""
        )
        assertNotNull(parsedA)
        assertEquals(SpeakerSide.A, parsedA!!.detectedSide)
        assertEquals("Здравствуйте", parsedA.translatedText)

        val parsedNoise = OnlineAiInterpreterEngine.parseProxyResponse(
            """{"detectedLang":"noise","originalText":"","translatedText":""}"""
        )
        assertNotNull(parsedNoise)
        assertEquals(null, parsedNoise!!.detectedSide)

        assertTrue(OnlineAiInterpreterEngine.shouldUseNaturalAiVoice(context))
        OnlineAiInterpreterEngine.addMonthlySecondsUsed(context, OnlineAiInterpreterEngine.MONTHLY_AI_VOICE_ALLOWANCE_SECONDS)
        assertFalse(OnlineAiInterpreterEngine.shouldUseNaturalAiVoice(context))
    }
}
