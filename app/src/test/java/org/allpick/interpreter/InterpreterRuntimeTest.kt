package org.allpick.interpreter

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.Purchase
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
        AppFeedbackHelper.resetForTest(context)
        ConversationHistoryStore.clear(context)
        context.getSharedPreferences(MainActivity.PREFS_UI, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        NetworkMonitor.forceOfflineForTests = null
    }

    @Test
    fun mainActivity_launchesWithProminentFaceToFaceAdaptiveLongTextAndKoreanTones() {
        val config = Configuration(context.resources.configuration).apply {
            fontScale = 1.3f
            setLocale(Locale.KOREA)
        }
        context.resources.updateConfiguration(config, context.resources.displayMetrics)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        val twoButtonRow = activity.findViewById<LinearLayout>(R.id.twoButtonRow)
        val btnSpeakA = activity.findViewById<MaterialButton>(R.id.btnSpeakA)
        val btnSpeakB = activity.findViewById<MaterialButton>(R.id.btnSpeakB)
        val btnFace = activity.findViewById<ImageButton>(R.id.btnFaceToFace)
        val btnKeyboard = activity.findViewById<ImageButton>(R.id.btnKeyboardInput)
        val btnDefaultLang = activity.findViewById<ImageButton>(R.id.btnDefaultForeignLang)
        val btnUiLanguage = activity.findViewById<ImageButton>(R.id.btnUiLanguage)
        val btnTone = activity.findViewById<MaterialButton>(R.id.btnTonePicker)
        val btnPron = activity.findViewById<MaterialButton>(R.id.btnPronToggle)
        val faceContainer = activity.findViewById<LinearLayout>(R.id.faceToFaceContainer)
        val faceTopPane = activity.findViewById<LinearLayout>(R.id.faceTopPane)
        val faceTopScroll = activity.findViewById<ScrollView>(R.id.faceTopScroll)
        val faceBottomScroll = activity.findViewById<ScrollView>(R.id.faceBottomScroll)
        val tvFaceTopMain = activity.findViewById<TextView>(R.id.tvFaceTopMain)

        // Airplane button removed; Default Foreign Language button & prominent center Face-to-Face icon present
        assertEquals(0, activity.resources.getIdentifier("btnPhrasebook", "id", activity.packageName))
        assertNotNull(btnDefaultLang)
        assertEquals(View.VISIBLE, btnDefaultLang.visibility)
        assertNotNull(btnFace)
        assertEquals(twoButtonRow, btnFace.parent)
        assertEquals(1, twoButtonRow.indexOfChild(btnFace)) // Centered right between Speak A (0) and Speak B (2)

        assertNotNull(btnSpeakA)
        assertNotNull(btnSpeakB)
        assertNotNull(btnKeyboard)
        assertNotNull(btnUiLanguage)
        assertNotNull(btnTone)
        assertNotNull(btnPron)
        assertNotNull(faceTopScroll)
        assertNotNull(faceBottomScroll)
        assertEquals(View.GONE, faceContainer.visibility)

        // Toggle Face-to-Face split screen
        btnFace.performClick()
        assertEquals(View.VISIBLE, faceContainer.visibility)
        assertEquals(180f, faceTopPane.rotation, 0.01f)

        // Long 135-char sentence scales down cleanly inside scrollable pane so text never clips
        val shortSizePx = tvFaceTopMain.textSize
        val longTranslation = "Thank you very much for taking the time to meet with our team today. Could you please review this business proposal and share feedback?"
        activity.onTranslationCompleted(
            ConversationMessage(
                id = 100L,
                side = SpeakerSide.A,
                sourceLang = SupportedLanguage.DEFAULT_A,
                targetLang = SupportedLanguage.DEFAULT_B,
                originalText = "오늘 저희 팀과 시간을 내어 만나 주셔서 진심으로 감사드립니다. 이 제안서를 검토해 주시겠어요?",
                translatedText = longTranslation
            ),
            replacedMessageId = null
        )
        assertEquals(longTranslation, tvFaceTopMain.text.toString())
        assertTrue("Long text should auto-shrink below short prompt size", tvFaceTopMain.textSize < shortSizePx)

        // Tone cycles exact Korean strings: 정중하게 -> 친근하게 -> 비즈니스 -> 정중하게
        assertEquals("정중하게", btnTone.text.toString())
        btnTone.performClick()
        assertEquals("친근하게", btnTone.text.toString())
        btnTone.performClick()
        assertEquals("비즈니스", btnTone.text.toString())
        btnTone.performClick()
        assertEquals("정중하게", btnTone.text.toString())

        controller.pause().stop().destroy()
    }

    @Test
    fun startupDefaultForeignLanguage_migratesAwayFromRussianAndRestoresPinnedForeignOnReopen() {
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.KOREA)
        }
        context.resources.updateConfiguration(config, context.resources.displayMetrics)

        // Simulate legacy v1.4.2 user who had old hardcoded "ru" saved before startup_pref_migrated_v2
        val prefs = context.getSharedPreferences(MainActivity.PREFS_UI, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(MainActivity.KEY_LANG_A, "ko")
            .putString(MainActivity.KEY_LANG_B, "ru")
            .commit()

        val firstLaunch = Robolectric.buildActivity(MainActivity::class.java).setup()
        val firstActivity = firstLaunch.get()
        val btnLangB1 = firstActivity.findViewById<MaterialButton>(R.id.btnLangB)
        assertTrue("Default foreign language should migrate to English instead of Russian", btnLangB1.text.toString().contains("영어"))
        firstLaunch.pause().stop().destroy()

        // User pins Japanese ("ja") as startup default, temporarily switches session lang_b to Thai ("th"), then closes & reopens app
        prefs.edit()
            .putString(MainActivity.KEY_DEFAULT_FOREIGN_LANG, "ja")
            .putString(MainActivity.KEY_LANG_A, "ko")
            .putString(MainActivity.KEY_LANG_B, "th")
            .putBoolean(MainActivity.KEY_STARTUP_PREF_MIGRATED_V2, true)
            .commit()

        val secondLaunch = Robolectric.buildActivity(MainActivity::class.java).setup()
        val secondActivity = secondLaunch.get()
        val btnLangA2 = secondActivity.findViewById<MaterialButton>(R.id.btnLangA)
        val btnLangB2 = secondActivity.findViewById<MaterialButton>(R.id.btnLangB)
        assertTrue(btnLangA2.text.toString().contains("한국어"))
        assertTrue("Reopening app must restore user's configured default foreign language (Japanese)", btnLangB2.text.toString().contains("일본어"))
        secondLaunch.pause().stop().destroy()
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
    fun billingFlow_purchaseImmediatelyRemovesAdsAndClearsPendingAdAndHandlesPendingRevokeOffline() {
        NetworkMonitor.forceOfflineForTests = false
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val banner = activity.findViewById<FrameLayout>(R.id.adBannerContainer)
        assertEquals(View.VISIBLE, banner.visibility)

        // Pre-trip pending_ad_due (6 turns completed while Free)
        repeat(6) { InterpreterAdManager.recordCompletedTurn(context) }
        assertTrue(InterpreterAdManager.isPendingAdDue(context))

        // 1. PENDING purchase (JSON purchaseState=4) must NOT unlock Pro and must deliver pending toast
        val pendingPurchase = Purchase(
            """{"orderId":"GPA.PEND","packageName":"org.allpick.interpreter","productId":"allpick_interpreter_pro","purchaseTime":1700000000000,"purchaseState":4,"purchaseToken":"tok_pending","acknowledged":false}""",
            "test-sig"
        )
        assertEquals(Purchase.PurchaseState.PENDING, pendingPurchase.purchaseState)
        var pendingMsg = ""
        InterpreterBillingManager.handlePurchasesUpdatedForTest(
            context,
            BillingClient.BillingResponseCode.OK,
            listOf(pendingPurchase)
        ) { pendingMsg = it }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(InterpreterBillingManager.isPro(context))
        assertEquals(View.VISIBLE, banner.visibility)
        assertTrue(pendingMsg.isNotBlank())

        // 2. PURCHASED (JSON purchaseState=0) immediately unlocks Pro, hides banner, clears pending_ad_due, and lets translate proceed!
        val purchased = Purchase(
            """{"orderId":"GPA.OK","packageName":"org.allpick.interpreter","productId":"allpick_interpreter_pro","purchaseTime":1700000001000,"purchaseState":0,"purchaseToken":"tok_pro_123","acknowledged":false}""",
            "test-sig"
        )
        assertEquals(Purchase.PurchaseState.PURCHASED, purchased.purchaseState)
        var successMsg = ""
        InterpreterBillingManager.handlePurchasesUpdatedForTest(
            context,
            BillingClient.BillingResponseCode.OK,
            listOf(purchased)
        ) { successMsg = it }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(InterpreterBillingManager.isPro(context))
        assertEquals("tok_pro_123", InterpreterBillingManager.getLastPurchaseToken(context))
        assertEquals(View.GONE, banner.visibility)
        assertFalse(InterpreterAdManager.isPendingAdDue(context))
        assertTrue(successMsg.isNotBlank())

        var proceededAfterBuy = false
        InterpreterAdManager.gateBeforeTranslate(
            activity = activity,
            onProceed = { proceededAfterBuy = true },
            onBlocked = { }
        )
        assertTrue("Pre-existing pending_ad_due must be bypassed immediately after Pro purchase", proceededAfterBuy)

        // 3. Offline query error preserves cached Pro state
        InterpreterBillingManager.applyQueriedPurchasesForTest(
            context,
            BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
            emptyList()
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(InterpreterBillingManager.isPro(context))
        assertEquals(View.GONE, banner.visibility)

        // 4. Online OK with empty purchases revokes Pro and restores banner
        InterpreterBillingManager.applyQueriedPurchasesForTest(
            context,
            BillingClient.BillingResponseCode.OK,
            emptyList()
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(InterpreterBillingManager.isPro(context))
        assertEquals(View.VISIBLE, banner.visibility)

        // 5. Offer selection prefers offerId==null and NEVER falls back from monthly to yearly
        val yearlyOnly = listOf(
            InterpreterBillingManager.OfferSnapshot("yearly", null, "tok_yearly", "₩40,000")
        )
        assertEquals(null, InterpreterBillingManager.selectPreferredOfferSnapshot(yearlyOnly, "monthly"))
        val multiOffers = listOf(
            InterpreterBillingManager.OfferSnapshot("monthly", "promo_1", "tok_promo", "₩0"),
            InterpreterBillingManager.OfferSnapshot("monthly", null, "tok_base_mo", "₩4,900"),
            InterpreterBillingManager.OfferSnapshot("yearly", null, "tok_base_yr", "₩40,000")
        )
        assertEquals("tok_base_mo", InterpreterBillingManager.selectPreferredOfferSnapshot(multiOffers, "monthly")?.offerToken)
        assertEquals("tok_base_yr", InterpreterBillingManager.selectPreferredOfferSnapshot(multiOffers, "yearly")?.offerToken)

        // 6. Live Play prices always retain recurring billing period suffix
        InterpreterBillingManager.setRawPricesForTest("₩4,900", "₩40,000")
        val moLabel = InterpreterBillingManager.getMonthlyPriceLabel(activity)
        val yrLabel = InterpreterBillingManager.getYearlyPriceLabel(activity)
        assertTrue("Monthly label must include price and period: $moLabel", moLabel.contains("₩4,900") && moLabel.contains("/"))
        assertTrue("Yearly label must include price and period: $yrLabel", yrLabel.contains("₩40,000") && yrLabel.contains("/"))
        InterpreterBillingManager.setRawPricesForTest(null, null)

        // 7. ProPlanDialog renders cleanly in both Free and Pro states
        ProPlanDialog.show(activity)
        InterpreterBillingManager.setProForState(context, true)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        ProPlanDialog.show(activity)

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
            translatedText = "Hello",
            pronunciation = "헬로"
        )
        val failMsg = ConversationMessage(
            id = 11L,
            side = SpeakerSide.B,
            sourceLang = SupportedLanguage.DEFAULT_B,
            targetLang = SupportedLanguage.DEFAULT_A,
            originalText = "Hello",
            translatedText = "",
            isFailed = true,
            failureReason = "offline"
        )
        ConversationHistoryStore.save(context, listOf(okMsg, failMsg))
        val restored = ConversationHistoryStore.load(context)
        assertEquals(1, restored.size)
        assertEquals("Hello", restored[0].translatedText)
        assertEquals("헬로", restored[0].pronunciation)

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

    @Test
    fun feedbackHelper_enforces30DayCooldownBugReportIntentAndCleanPhrasebookSubtitle() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        // Bug report link is visible and clickable on MainActivity
        val bugLink = activity.findViewById<TextView>(R.id.tvBugReportLink)
        assertNotNull(bugLink)
        assertEquals(View.VISIBLE, bugLink.visibility)

        // Play In-App Review threshold (>= 2 successes) and 30-day cooldown
        val dayMs = 24L * 60L * 60L * 1000L
        val t0 = 1_700_000_000_000L
        assertFalse(AppFeedbackHelper.recordSuccessAndMaybePrompt(activity, t0))
        assertTrue(AppFeedbackHelper.recordSuccessAndMaybePrompt(activity, t0 + 1_000L))
        assertFalse(AppFeedbackHelper.recordSuccessAndMaybePrompt(activity, t0 + 29L * dayMs))
        assertTrue(AppFeedbackHelper.recordSuccessAndMaybePrompt(activity, t0 + 30L * dayMs + 2_000L))

        // Diagnostic bug report intent routes cleanly to contact@allpick.org
        val intent = AppFeedbackHelper.buildBugReportIntent(activity)
        val emails = intent.getStringArrayExtra(android.content.Intent.EXTRA_EMAIL)
        assertNotNull(emails)
        assertEquals(AppFeedbackHelper.SUPPORT_EMAIL, emails!![0])
        val body = intent.getStringExtra(android.content.Intent.EXTRA_TEXT).orEmpty()
        assertTrue(body.contains(activity.packageName))
        assertTrue(body.contains(BuildConfig.VERSION_NAME))

        // Escaped 100%% format in phrasebook_subtitle formats safely without FormatConversionException
        val formattedSubtitle = activity.getString(R.string.phrasebook_subtitle, "KO", "EN")
        assertTrue(formattedSubtitle.contains("KO"))
        assertTrue(formattedSubtitle.contains("EN"))

        controller.destroy()
    }
}
