package org.allpick.interpreter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.util.TypedValue
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.ads.AdView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import java.util.Locale

class MainActivity : AppCompatActivity(), LiveSpeechEngine.Callback {

    companion object {
        internal const val PREFS_UI = "allpick_interpreter_ui"
        internal const val KEY_LANG_A = "lang_a"
        internal const val KEY_LANG_B = "lang_b"
        internal const val KEY_DEFAULT_FOREIGN_LANG = "default_foreign_lang"
        internal const val KEY_STARTUP_PREF_MIGRATED_V2 = "startup_pref_migrated_v2"
        internal const val VALUE_KEEP_LAST_FOREIGN = "__keep_last__"
        private const val KEY_PING_PONG = "ping_pong"
        private const val KEY_TONE = "translation_tone"
        private const val KEY_PRONUNCIATION = "show_pronunciation"
    }

    private lateinit var btnLangA: MaterialButton
    private lateinit var btnLangB: MaterialButton
    private lateinit var btnSwapLangs: ImageButton
    private lateinit var btnDefaultForeignLang: ImageButton
    private lateinit var btnUiLanguage: ImageButton
    private lateinit var btnFaceToFace: ImageButton
    private lateinit var btnShareAll: ImageButton
    private lateinit var btnProPlan: MaterialButton

    private lateinit var tvStatusBanner: TextView
    private lateinit var normalChatContainer: FrameLayout
    private lateinit var rvMessages: RecyclerView
    private lateinit var emptyStateView: LinearLayout
    private lateinit var tvLiveTranscript: TextView

    private lateinit var faceToFaceContainer: LinearLayout
    private lateinit var faceTopPane: LinearLayout
    private lateinit var faceTopScroll: ScrollView
    private lateinit var faceTopTapArea: LinearLayout
    private lateinit var tvFaceTopLang: TextView
    private lateinit var tvFaceTopMain: TextView
    private lateinit var tvFaceTopSub: TextView

    private lateinit var faceBottomPane: LinearLayout
    private lateinit var faceBottomScroll: ScrollView
    private lateinit var faceBottomTapArea: LinearLayout
    private lateinit var tvFaceBottomLang: TextView
    private lateinit var tvFaceBottomMain: TextView
    private lateinit var tvFaceBottomSub: TextView

    private lateinit var btnTonePicker: MaterialButton
    private lateinit var btnPronToggle: MaterialButton
    private lateinit var switchPingPong: SwitchMaterial
    private lateinit var btnClearChat: ImageButton

    private lateinit var btnSpeakA: MaterialButton
    private lateinit var btnKeyboardInput: ImageButton
    private lateinit var btnSpeakB: MaterialButton
    private lateinit var tvBugReportLink: TextView
    private lateinit var adBannerContainer: FrameLayout

    private lateinit var adapter: ConversationAdapter
    private lateinit var engine: LiveSpeechEngine
    private var bannerAdView: AdView? = null

    private var langA: SupportedLanguage = SupportedLanguage.DEFAULT_A
    private var langB: SupportedLanguage = SupportedLanguage.DEFAULT_B
    private var defaultForeignSetting: String = SupportedLanguage.DEFAULT_B.code
    private var faceToFaceEnabled: Boolean = false
    private var pingPongEnabled: Boolean = true
    private var selectedTone: TranslationTone = TranslationTone.POLITE
    private var pronunciationEnabled: Boolean = false
    private var pendingSpeakSideAfterPermission: SpeakerSide? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private val billingListener: (InterpreterBillingManager.Entitlements) -> Unit = { ent ->
        applyEntitlementsUi(ent)
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pendingSide = pendingSpeakSideAfterPermission
        pendingSpeakSideAfterPermission = null
        if (granted && pendingSide != null) {
            beginSpeakWithGuards(pendingSide)
        } else if (!granted) {
            Toast.makeText(this, R.string.err_mic_permission, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        restoreUserPrefs(isFreshAppLaunch = (savedInstanceState == null))

        adapter = ConversationAdapter(
            onSpeakNormalClick = { msg -> engine.speak(msg.translatedText, msg.targetLang, rate = 1.0f, triggerSideForPingPong = null) },
            onSpeakSlowClick = { msg -> engine.speak(msg.translatedText, msg.targetLang, rate = 0.7f, triggerSideForPingPong = null) },
            onFullscreenClick = { msg ->
                FullscreenCardDialog.show(
                    activity = this,
                    langLabel = msg.targetLang.displayShort(currentUiLangCode()),
                    translatedText = msg.translatedText,
                    pronunciation = msg.pronunciation,
                    originalText = msg.originalText,
                    onSpeakNormal = { engine.speak(msg.translatedText, msg.targetLang, rate = 1.0f, triggerSideForPingPong = null) },
                    onSpeakSlow = { engine.speak(msg.translatedText, msg.targetLang, rate = 0.7f, triggerSideForPingPong = null) }
                )
            },
            onShareClick = { msg -> shareText(ConversationShareFormatter.formatSingle(msg)) },
            onEditOriginalClick = { msg -> showEditOriginalDialog(msg) },
            onRetryFailedClick = { msg -> retryFailedMessage(msg) }
        )
        rvMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        rvMessages.adapter = adapter

        // Restore recent local conversation history automatically
        val savedHistory = ConversationHistoryStore.load(this)
        if (savedHistory.isNotEmpty()) {
            adapter.submitList(savedHistory)
            emptyStateView.visibility = View.GONE
            rvMessages.scrollToPosition(savedHistory.lastIndex)
        }

        engine = LiveSpeechEngine(this, this)
        engine.setLanguagePair(langA, langB)

        setupListeners()
        refreshLanguageLabels()
        refreshToneAndPronUi()
        refreshFaceToFaceUi()

        InterpreterBillingManager.init(this)
        InterpreterBillingManager.addListener(billingListener)
        applyEntitlementsUi(InterpreterBillingManager.getEntitlements(this))

        InterpreterAdManager.preloadInterstitial(this)
    }

    private fun bindViews() {
        btnLangA = findViewById(R.id.btnLangA)
        btnLangB = findViewById(R.id.btnLangB)
        btnSwapLangs = findViewById(R.id.btnSwapLangs)
        btnDefaultForeignLang = findViewById(R.id.btnDefaultForeignLang)
        btnUiLanguage = findViewById(R.id.btnUiLanguage)
        btnFaceToFace = findViewById(R.id.btnFaceToFace)
        btnShareAll = findViewById(R.id.btnShareAll)
        btnProPlan = findViewById(R.id.btnProPlan)

        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        normalChatContainer = findViewById(R.id.normalChatContainer)
        rvMessages = findViewById(R.id.rvMessages)
        emptyStateView = findViewById(R.id.emptyStateView)
        tvLiveTranscript = findViewById(R.id.tvLiveTranscript)

        faceToFaceContainer = findViewById(R.id.faceToFaceContainer)
        faceTopPane = findViewById(R.id.faceTopPane)
        faceTopScroll = findViewById(R.id.faceTopScroll)
        faceTopTapArea = findViewById(R.id.faceTopTapArea)
        tvFaceTopLang = findViewById(R.id.tvFaceTopLang)
        tvFaceTopMain = findViewById(R.id.tvFaceTopMain)
        tvFaceTopSub = findViewById(R.id.tvFaceTopSub)

        faceBottomPane = findViewById(R.id.faceBottomPane)
        faceBottomScroll = findViewById(R.id.faceBottomScroll)
        faceBottomTapArea = findViewById(R.id.faceBottomTapArea)
        tvFaceBottomLang = findViewById(R.id.tvFaceBottomLang)
        tvFaceBottomMain = findViewById(R.id.tvFaceBottomMain)
        tvFaceBottomSub = findViewById(R.id.tvFaceBottomSub)

        btnTonePicker = findViewById(R.id.btnTonePicker)
        btnPronToggle = findViewById(R.id.btnPronToggle)
        switchPingPong = findViewById(R.id.switchPingPong)
        btnClearChat = findViewById(R.id.btnClearChat)

        btnSpeakA = findViewById(R.id.btnSpeakA)
        btnKeyboardInput = findViewById(R.id.btnKeyboardInput)
        btnSpeakB = findViewById(R.id.btnSpeakB)
        tvBugReportLink = findViewById(R.id.tvBugReportLink)
        adBannerContainer = findViewById(R.id.adBannerContainer)
    }

    private fun restoreUserPrefs(isFreshAppLaunch: Boolean) {
        val prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
        val sysCode = currentUiLangCode()
        val homeFallback = SupportedLanguage.findByCode(sysCode, SupportedLanguage.DEFAULT_A)
        val initialForeign = SupportedLanguage.defaultForeignForHome(homeFallback.code)

        // One-time v1.4.3 migration: replace old hardcoded Russian default with user-configurable startup default (English)
        if (!prefs.getBoolean(KEY_STARTUP_PREF_MIGRATED_V2, false)) {
            val existingDefault = prefs.getString(KEY_DEFAULT_FOREIGN_LANG, null)
            val resolvedDefault = existingDefault ?: initialForeign.code
            prefs.edit()
                .putString(KEY_DEFAULT_FOREIGN_LANG, resolvedDefault)
                .putString(KEY_LANG_A, homeFallback.code)
                .putString(KEY_LANG_B, resolvedDefault)
                .putBoolean(KEY_STARTUP_PREF_MIGRATED_V2, true)
                .apply()
        }

        defaultForeignSetting = prefs.getString(KEY_DEFAULT_FOREIGN_LANG, initialForeign.code) ?: initialForeign.code
        val savedA = prefs.getString(KEY_LANG_A, null)
        val savedB = prefs.getString(KEY_LANG_B, null)

        if (isFreshAppLaunch && defaultForeignSetting != VALUE_KEEP_LAST_FOREIGN) {
            val pinnedForeign = SupportedLanguage.findByCode(defaultForeignSetting, initialForeign)
            var resolvedA = SupportedLanguage.findByCode(savedA, homeFallback)
            if (resolvedA.code == pinnedForeign.code) {
                resolvedA = if (homeFallback.code != pinnedForeign.code) {
                    homeFallback
                } else {
                    SupportedLanguage.defaultForeignForHome(pinnedForeign.code)
                }
            }
            langA = resolvedA
            langB = pinnedForeign
        } else if (savedA == null && savedB == null) {
            langA = homeFallback
            langB = initialForeign
        } else {
            langA = SupportedLanguage.findByCode(savedA, homeFallback)
            langB = SupportedLanguage.findByCode(savedB, initialForeign)
            if (langA.code == langB.code) {
                langB = SupportedLanguage.defaultForeignForHome(langA.code)
            }
        }

        pingPongEnabled = prefs.getBoolean(KEY_PING_PONG, true)
        switchPingPong.isChecked = pingPongEnabled
        selectedTone = TranslationTone.fromApiValue(prefs.getString(KEY_TONE, TranslationTone.POLITE.apiValue))
        pronunciationEnabled = prefs.getBoolean(KEY_PRONUNCIATION, false)
        saveUserPrefs()
    }

    private fun saveUserPrefs() {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
            .putString(KEY_LANG_A, langA.code)
            .putString(KEY_LANG_B, langB.code)
            .putString(KEY_DEFAULT_FOREIGN_LANG, defaultForeignSetting)
            .putBoolean(KEY_STARTUP_PREF_MIGRATED_V2, true)
            .putBoolean(KEY_PING_PONG, pingPongEnabled)
            .putString(KEY_TONE, selectedTone.apiValue)
            .putBoolean(KEY_PRONUNCIATION, pronunciationEnabled)
            .apply()
    }

    private fun setupListeners() {
        btnLangA.setOnClickListener { showLanguagePicker(isSideA = true) }
        btnLangB.setOnClickListener { showLanguagePicker(isSideA = false) }
        btnSwapLangs.setOnClickListener {
            engine.stopListening()
            val prevA = langA
            langA = langB
            langB = prevA
            saveUserPrefs()
            refreshLanguageLabels()
            engine.setLanguagePair(langA, langB)
        }

        btnDefaultForeignLang.setOnClickListener { showDefaultForeignLangPicker() }
        btnUiLanguage.setOnClickListener { showUiLanguagePicker() }

        btnFaceToFace.setOnClickListener {
            faceToFaceEnabled = !faceToFaceEnabled
            refreshFaceToFaceUi()
        }

        btnShareAll.setOnClickListener {
            val formatted = ConversationShareFormatter.formatConversation(
                appTitle = getString(R.string.app_name),
                langA = langA,
                langB = langB,
                messages = adapter.currentItems(),
                uiLangCode = currentUiLangCode()
            )
            if (formatted.isBlank()) {
                Toast.makeText(this, R.string.share_empty_toast, Toast.LENGTH_SHORT).show()
            } else {
                shareText(formatted)
            }
        }

        btnProPlan.setOnClickListener { ProPlanDialog.show(this) }

        btnTonePicker.setOnClickListener {
            selectedTone = when (selectedTone) {
                TranslationTone.POLITE -> TranslationTone.CASUAL
                TranslationTone.CASUAL -> TranslationTone.BUSINESS
                TranslationTone.BUSINESS -> TranslationTone.POLITE
            }
            saveUserPrefs()
            refreshToneAndPronUi()
        }

        btnPronToggle.setOnClickListener {
            if (!InterpreterBillingManager.isPro(this)) {
                Toast.makeText(this, R.string.pronunciation_pro_only, Toast.LENGTH_SHORT).show()
                ProPlanDialog.show(this)
                return@setOnClickListener
            }
            pronunciationEnabled = !pronunciationEnabled
            saveUserPrefs()
            refreshToneAndPronUi()
        }

        switchPingPong.setOnCheckedChangeListener { _, isChecked ->
            pingPongEnabled = isChecked
            saveUserPrefs()
        }

        btnClearChat.setOnClickListener {
            engine.stopListening()
            engine.stopSpeaking()
            adapter.clearAll()
            ConversationHistoryStore.clear(this)
            emptyStateView.visibility = View.VISIBLE
            tvLiveTranscript.visibility = View.GONE
            resetFaceToFaceSubtitles()
            Toast.makeText(this, R.string.chat_cleared, Toast.LENGTH_SHORT).show()
        }

        btnSpeakA.setOnClickListener { handleSpeakTap(SpeakerSide.A) }
        btnSpeakB.setOnClickListener { handleSpeakTap(SpeakerSide.B) }
        btnKeyboardInput.setOnClickListener { showKeyboardTranslateDialog() }
        tvBugReportLink.setOnClickListener { AppFeedbackHelper.openBugReportEmail(this) }

        // Both outer panes and inner scrollable tap areas trigger mic for their respective side
        faceTopPane.setOnClickListener { handleSpeakTap(SpeakerSide.B) }
        faceTopTapArea.setOnClickListener { handleSpeakTap(SpeakerSide.B) }
        faceBottomPane.setOnClickListener { handleSpeakTap(SpeakerSide.A) }
        faceBottomTapArea.setOnClickListener { handleSpeakTap(SpeakerSide.A) }
    }

    private fun openEmergencyPhrasebook() {
        EmergencyPhrasebookDialog.show(
            activity = this,
            sourceLang = langA,
            targetLang = langB,
            uiLangCode = currentUiLangCode(),
            onSpeak = { text, lang, rate ->
                engine.speak(text, lang, rate = rate, triggerSideForPingPong = null)
            }
        )
    }

    private fun handleSpeakTap(side: SpeakerSide) {
        if (engine.getListeningSide() == side) {
            engine.stopListening()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            pendingSpeakSideAfterPermission = side
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        beginSpeakWithGuards(side)
    }

    private fun runWithOnlineQuotaAndAdGuards(onAllowed: () -> Unit) {
        val isPro = InterpreterBillingManager.isPro(this)

        // 1. Strict Quota Guard (Free: 30/day, Pro: 120/day & 1,500/month)
        val quota = InterpreterQuotaManager.checkQuota(this, isPro)
        if (!quota.allowed) {
            showQuotaBlockedDialog(quota)
            return
        }

        // 2. Strict Online + Zero-Bypass Ad Guard
        InterpreterAdManager.gateBeforeTranslate(
            activity = this,
            onProceed = {
                if (!isFinishing && !isDestroyed) {
                    onAllowed()
                }
            },
            onBlocked = { reason ->
                if (!isFinishing && !isDestroyed) {
                    showBlockedDialog(reason)
                }
            }
        )
    }

    private fun beginSpeakWithGuards(side: SpeakerSide) {
        runWithOnlineQuotaAndAdGuards {
            val isPro = InterpreterBillingManager.isPro(this)
            engine.startListening(
                side = side,
                isPro = isPro,
                tone = selectedTone,
                includePronunciation = isPro && pronunciationEnabled
            )
        }
    }

    private fun showBlockedDialog(reason: InterpreterAdManager.BlockReason) {
        if (reason == InterpreterAdManager.BlockReason.OFFLINE) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.offline_blocked_title)
                .setMessage(R.string.offline_blocked_message)
                .setPositiveButton(R.string.btn_open_phrasebook) { _, _ ->
                    openEmergencyPhrasebook()
                }
                .setNegativeButton(R.string.btn_close, null)
                .show()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ad_blocked_title)
                .setMessage(R.string.ad_blocked_message)
                .setPositiveButton(R.string.btn_pro_upgrade) { _, _ ->
                    ProPlanDialog.show(this)
                }
                .setNeutralButton(R.string.btn_retry_ad) { _, _ ->
                    InterpreterAdManager.preloadInterstitial(this)
                    Toast.makeText(this, R.string.ad_reloading_toast, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.btn_close, null)
                .show()
        }
    }

    private fun showQuotaBlockedDialog(quota: InterpreterQuotaManager.QuotaCheck) {
        when (quota.reason) {
            InterpreterQuotaManager.QuotaBlockReason.FREE_DAILY_REACHED -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.quota_free_title)
                    .setMessage(getString(R.string.quota_free_message, quota.dailyLimit))
                    .setPositiveButton(R.string.btn_pro_upgrade) { _, _ ->
                        ProPlanDialog.show(this)
                    }
                    .setNegativeButton(R.string.btn_close, null)
                    .show()
            }
            InterpreterQuotaManager.QuotaBlockReason.PRO_DAILY_REACHED -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.quota_pro_title)
                    .setMessage(getString(R.string.quota_pro_daily_message, quota.dailyLimit))
                    .setPositiveButton(R.string.btn_close, null)
                    .show()
            }
            InterpreterQuotaManager.QuotaBlockReason.PRO_MONTHLY_REACHED -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.quota_pro_title)
                    .setMessage(getString(R.string.quota_pro_monthly_message, quota.monthlyLimit))
                    .setPositiveButton(R.string.btn_close, null)
                    .show()
            }
            null -> Unit
        }
    }

    private fun showKeyboardTranslateDialog() {
        val isPro = InterpreterBillingManager.isPro(this)
        val maxChars = InterpreterQuotaManager.maxChars(isPro)
        val uiLang = currentUiLangCode()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        val rbA = RadioButton(this).apply {
            id = View.generateViewId()
            text = langA.displayShort(uiLang)
            isChecked = true
        }
        val rbB = RadioButton(this).apply {
            id = View.generateViewId()
            text = langB.displayShort(uiLang)
        }
        radioGroup.addView(rbA)
        radioGroup.addView(rbB)
        root.addView(radioGroup)

        val editText = EditText(this).apply {
            hint = getString(R.string.keyboard_input_hint, maxChars)
            filters = arrayOf(InputFilter.LengthFilter(maxChars))
            minLines = 2
            maxLines = 4
        }
        root.addView(editText)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.keyboard_dialog_title)
            .setView(root)
            .setPositiveButton(R.string.btn_translate_now) { _, _ ->
                val text = editText.text.toString().trim()
                if (text.isBlank()) return@setPositiveButton
                val side = if (rbB.isChecked) SpeakerSide.B else SpeakerSide.A
                runWithOnlineQuotaAndAdGuards {
                    val proNow = InterpreterBillingManager.isPro(this)
                    engine.translateAndSpeak(
                        side = side,
                        rawText = text,
                        isPro = proNow,
                        tone = selectedTone,
                        includePronunciation = proNow && pronunciationEnabled
                    )
                }
            }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun showEditOriginalDialog(msg: ConversationMessage) {
        val isPro = InterpreterBillingManager.isPro(this)
        val maxChars = InterpreterQuotaManager.maxChars(isPro)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val editText = EditText(this).apply {
            setText(msg.originalText)
            setSelection(msg.originalText.length)
            filters = arrayOf(InputFilter.LengthFilter(maxChars))
            minLines = 2
            maxLines = 4
        }
        box.addView(editText)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_bubble_title)
            .setView(box)
            .setPositiveButton(R.string.btn_retranslate) { _, _ ->
                val edited = editText.text.toString().trim()
                if (edited.isBlank()) return@setPositiveButton
                runWithOnlineQuotaAndAdGuards {
                    val proNow = InterpreterBillingManager.isPro(this)
                    engine.translateAndSpeak(
                        side = msg.side,
                        rawText = edited,
                        isPro = proNow,
                        tone = selectedTone,
                        includePronunciation = proNow && pronunciationEnabled,
                        sourceOverride = msg.sourceLang,
                        targetOverride = msg.targetLang,
                        replaceMessageId = msg.id
                    )
                }
            }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun retryFailedMessage(msg: ConversationMessage) {
        runWithOnlineQuotaAndAdGuards {
            val proNow = InterpreterBillingManager.isPro(this)
            engine.translateAndSpeak(
                side = msg.side,
                rawText = msg.originalText,
                isPro = proNow,
                tone = selectedTone,
                includePronunciation = proNow && pronunciationEnabled,
                sourceOverride = msg.sourceLang,
                targetOverride = msg.targetLang,
                replaceMessageId = msg.id
            )
        }
    }

    private fun currentUiLangCode(): String {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (!locales.isEmpty) {
            return locales[0]?.language ?: Locale.getDefault().language
        }
        return resources.configuration.locales[0]?.language ?: Locale.getDefault().language
    }

    private fun showUiLanguagePicker() {
        val options = listOf(
            "ko" to "🇰🇷 한국어",
            "en" to "🇺🇸 English",
            "zh" to "🇨🇳 中文 (简体)",
            "ja" to "🇯🇵 日本語",
            "hi" to "🇮🇳 हिन्दी",
            "ru" to "🇷🇺 Русский",
            "es" to "🇪🇸 Español",
            "pt" to "🇧🇷 Português",
            "vi" to "🇻🇳 Tiếng Việt",
            "th" to "🇹🇭 ไทย"
        )
        val current = currentUiLangCode()
        val checked = options.indexOfFirst { it.first.equals(current, ignoreCase = true) }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.pick_ui_language))
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), checked) { dialog, which ->
                val tag = options[which].first
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun showDefaultForeignLangPicker() {
        val uiLang = currentUiLangCode()
        val labels = mutableListOf<String>()
        val codes = mutableListOf<String>()

        labels.add(getString(R.string.default_foreign_keep_last))
        codes.add(VALUE_KEEP_LAST_FOREIGN)

        SupportedLanguage.ALL.forEach { lang ->
            labels.add(lang.displayFull(uiLang))
            codes.add(lang.code)
        }

        val checkedIndex = codes.indexOfFirst { it.equals(defaultForeignSetting, ignoreCase = true) }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.pick_default_foreign_title))
            .setSingleChoiceItems(labels.toTypedArray(), checkedIndex) { dialog, which ->
                val chosenCode = codes[which]
                defaultForeignSetting = chosenCode
                if (chosenCode == VALUE_KEEP_LAST_FOREIGN) {
                    saveUserPrefs()
                    Toast.makeText(this, R.string.toast_default_foreign_keep_last, Toast.LENGTH_SHORT).show()
                } else {
                    val picked = SupportedLanguage.findByCode(chosenCode, SupportedLanguage.DEFAULT_B)
                    if (langA.code == picked.code) {
                        val homeFallback = SupportedLanguage.findByCode(uiLang, SupportedLanguage.DEFAULT_A)
                        langA = if (homeFallback.code != picked.code) {
                            homeFallback
                        } else {
                            SupportedLanguage.defaultForeignForHome(picked.code)
                        }
                    }
                    langB = picked
                    saveUserPrefs()
                    refreshLanguageLabels()
                    engine.setLanguagePair(langA, langB)
                    Toast.makeText(
                        this,
                        getString(R.string.toast_default_foreign_saved, picked.displayShort(uiLang)),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun showLanguagePicker(isSideA: Boolean) {
        val uiLang = currentUiLangCode()
        val defaultBadge = getString(R.string.badge_default_lang)
        val items = SupportedLanguage.ALL.map { lang ->
            val base = lang.displayFull(uiLang)
            if (!isSideA && defaultForeignSetting.equals(lang.code, ignoreCase = true)) {
                "$base  $defaultBadge"
            } else {
                base
            }
        }.toTypedArray()

        val current = if (isSideA) langA else langB
        val checkedIndex = SupportedLanguage.ALL.indexOfFirst { it.code == current.code }.coerceAtLeast(0)

        var saveAsStartupDefaultSwitch: SwitchMaterial? = null
        val customTitleView = if (!isSideA) {
            val density = resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(18), dp(22), dp(6))
                val titleTv = TextView(this@MainActivity).apply {
                    text = getString(R.string.pick_lang_b)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                }
                addView(titleTv)
                val sw = SwitchMaterial(this@MainActivity).apply {
                    text = getString(R.string.switch_save_as_default_foreign)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.side_b_primary))
                    isChecked = (defaultForeignSetting != VALUE_KEEP_LAST_FOREIGN)
                    setPadding(0, dp(8), 0, 0)
                }
                saveAsStartupDefaultSwitch = sw
                addView(sw)
            }
        } else {
            null
        }

        val builder = MaterialAlertDialogBuilder(this)
        if (customTitleView != null) {
            builder.setCustomTitle(customTitleView)
        } else {
            builder.setTitle(getString(R.string.pick_lang_a))
        }

        builder
            .setSingleChoiceItems(items, checkedIndex) { dialog, which ->
                val picked = SupportedLanguage.ALL[which]
                if (isSideA) {
                    if (picked.code == langB.code) langB = langA
                    langA = picked
                } else {
                    if (picked.code == langA.code) langA = langB
                    langB = picked
                    if (saveAsStartupDefaultSwitch?.isChecked == true) {
                        defaultForeignSetting = picked.code
                        Toast.makeText(
                            this,
                            getString(R.string.toast_default_foreign_saved, picked.displayShort(uiLang)),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                saveUserPrefs()
                refreshLanguageLabels()
                engine.setLanguagePair(langA, langB)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun refreshLanguageLabels() {
        val uiLang = currentUiLangCode()
        btnLangA.text = langA.displayShort(uiLang)
        btnLangB.text = langB.displayShort(uiLang)
        tvFaceBottomLang.text = langA.displayShort(uiLang)
        tvFaceTopLang.text = langB.displayShort(uiLang)
        updateSpeakButtonsState(engine.getListeningSide())
        if (adapter.itemCount == 0) {
            resetFaceToFaceSubtitles()
        }
    }

    private fun refreshToneAndPronUi() {
        val toneLabel = when (selectedTone) {
            TranslationTone.POLITE -> getString(R.string.tone_polite)
            TranslationTone.CASUAL -> getString(R.string.tone_casual)
            TranslationTone.BUSINESS -> getString(R.string.tone_business)
        }
        btnTonePicker.text = toneLabel

        val isPro = InterpreterBillingManager.isPro(this)
        val activeBg = ContextCompat.getColorStateList(this, R.color.side_a_primary)
        val idleBg = ContextCompat.getColorStateList(this, R.color.chip_idle_bg)
        val white = ContextCompat.getColor(this, android.R.color.white)
        val dark = ContextCompat.getColor(this, R.color.text_primary)

        if (isPro && pronunciationEnabled) {
            btnPronToggle.text = getString(R.string.pron_toggle_on)
            btnPronToggle.backgroundTintList = activeBg
            btnPronToggle.setTextColor(white)
        } else {
            btnPronToggle.text = if (isPro) {
                getString(R.string.pron_toggle_off)
            } else {
                getString(R.string.pron_toggle_pro)
            }
            btnPronToggle.backgroundTintList = idleBg
            btnPronToggle.setTextColor(dark)
        }
    }

    private fun refreshFaceToFaceUi() {
        faceTopPane.rotation = 180f
        if (faceToFaceEnabled) {
            normalChatContainer.visibility = View.GONE
            faceToFaceContainer.visibility = View.VISIBLE
            btnFaceToFace.setBackgroundResource(R.drawable.bg_face_toggle_active)
            btnFaceToFace.setColorFilter(Color.parseColor("#0F172A"))
        } else {
            normalChatContainer.visibility = View.VISIBLE
            faceToFaceContainer.visibility = View.GONE
            btnFaceToFace.setBackgroundResource(R.drawable.bg_face_toggle_idle)
            btnFaceToFace.setColorFilter(Color.WHITE)
        }
    }

    private fun setFacePaneText(
        mainTv: TextView,
        subTv: TextView,
        scrollView: ScrollView,
        mainText: String,
        subText: String
    ) {
        mainTv.text = mainText
        subTv.text = subText
        subTv.visibility = if (subText.isBlank()) View.GONE else View.VISIBLE

        val mainLen = mainText.length
        val mainSp = when {
            mainLen <= 26 -> 23f
            mainLen <= 55 -> 19.5f
            mainLen <= 95 -> 16.5f
            else -> 14.5f
        }
        val subSp = if (subText.length > 75) 12f else 13f

        mainTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, mainSp)
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, subSp)
        scrollView.post { scrollView.scrollTo(0, 0) }
    }

    private fun resetFaceToFaceSubtitles() {
        val uiLang = currentUiLangCode()
        setFacePaneText(
            mainTv = tvFaceBottomMain,
            subTv = tvFaceBottomSub,
            scrollView = faceBottomScroll,
            mainText = getString(R.string.face_prompt_tap, langA.labelForUi(uiLang)),
            subText = ""
        )
        setFacePaneText(
            mainTv = tvFaceTopMain,
            subTv = tvFaceTopSub,
            scrollView = faceTopScroll,
            mainText = getString(R.string.face_prompt_tap, langB.labelForUi(uiLang)),
            subText = ""
        )
    }

    private fun applyEntitlementsUi(ent: InterpreterBillingManager.Entitlements) {
        if (ent.isPro) {
            btnProPlan.text = getString(R.string.btn_pro_active)
            btnProPlan.backgroundTintList = ContextCompat.getColorStateList(this, R.color.side_b_primary)
            bannerAdView?.pause()
            bannerAdView?.destroy()
            bannerAdView = null
            adBannerContainer.removeAllViews()
            adBannerContainer.visibility = View.GONE
        } else {
            btnProPlan.text = getString(R.string.btn_pro)
            btnProPlan.backgroundTintList = ContextCompat.getColorStateList(this, R.color.accent_amber)
            if (bannerAdView == null) {
                bannerAdView = InterpreterAdManager.attachBanner(this, adBannerContainer)
            }
        }
        refreshToneAndPronUi()
        refreshQuotaBanner()
    }

    private fun refreshQuotaBanner() {
        val isPro = InterpreterBillingManager.isPro(this)
        val q = InterpreterQuotaManager.checkQuota(this, isPro)
        tvStatusBanner.visibility = View.VISIBLE
        tvStatusBanner.text = if (isPro) {
            getString(R.string.banner_quota_pro, q.monthlyUsed, q.monthlyLimit)
        } else {
            getString(R.string.banner_quota_free, q.dailyUsed, q.dailyLimit, InterpreterQuotaManager.FREE_MAX_CHARS)
        }
    }

    private fun updateSpeakButtonsState(activeSide: SpeakerSide?) {
        val uiLang = currentUiLangCode()
        val red = ContextCompat.getColorStateList(this, R.color.recording_red)
        val blue = ContextCompat.getColorStateList(this, R.color.side_a_primary)
        val green = ContextCompat.getColorStateList(this, R.color.side_b_primary)

        val labelA = if (activeSide == SpeakerSide.A) {
            getString(R.string.btn_listening_stop)
        } else {
            getString(R.string.btn_speak_lang, langA.flag, langA.labelForUi(uiLang))
        }
        btnSpeakA.backgroundTintList = if (activeSide == SpeakerSide.A) red else blue
        btnSpeakA.text = labelA
        btnSpeakA.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (labelA.length > 11) 12.5f else 14f)

        val labelB = if (activeSide == SpeakerSide.B) {
            getString(R.string.btn_listening_stop)
        } else {
            getString(R.string.btn_speak_lang, langB.flag, langB.labelForUi(uiLang))
        }
        btnSpeakB.backgroundTintList = if (activeSide == SpeakerSide.B) red else green
        btnSpeakB.text = labelB
        btnSpeakB.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (labelB.length > 11) 12.5f else 14f)
    }

    private fun shareText(text: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.share_chooser_title)))
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // --- LiveSpeechEngine.Callback ---

    override fun onListeningStateChanged(activeSide: SpeakerSide?) {
        updateSpeakButtonsState(activeSide)
        if (activeSide != null) {
            val lang = if (activeSide == SpeakerSide.A) langA else langB
            val prompt = getString(R.string.live_listening_prompt, lang.flag, lang.labelForUi(currentUiLangCode()))
            tvLiveTranscript.visibility = View.VISIBLE
            tvLiveTranscript.text = prompt
            if (faceToFaceEnabled) {
                if (activeSide == SpeakerSide.A) {
                    tvFaceBottomSub.visibility = View.VISIBLE
                    tvFaceBottomSub.text = prompt
                } else {
                    tvFaceTopSub.visibility = View.VISIBLE
                    tvFaceTopSub.text = prompt
                }
            }
        } else {
            tvLiveTranscript.visibility = View.GONE
        }
    }

    override fun onTranslatingStateChanged(translating: Boolean) {
        if (translating) {
            tvLiveTranscript.visibility = View.VISIBLE
            tvLiveTranscript.text = getString(R.string.status_translating_ai)
        } else if (!engine.isListening()) {
            tvLiveTranscript.visibility = View.GONE
        }
    }

    override fun onPartialTranscript(side: SpeakerSide, text: String) {
        val lang = if (side == SpeakerSide.A) langA else langB
        tvLiveTranscript.visibility = View.VISIBLE
        tvLiveTranscript.text = "${lang.flag} $text"
        if (faceToFaceEnabled) {
            if (side == SpeakerSide.A) {
                tvFaceBottomSub.visibility = View.VISIBLE
                tvFaceBottomSub.text = text
            } else {
                tvFaceTopSub.visibility = View.VISIBLE
                tvFaceTopSub.text = text
            }
        }
    }

    override fun onInputTruncated(maxChars: Int) {
        Toast.makeText(this, getString(R.string.toast_text_clamped, maxChars), Toast.LENGTH_SHORT).show()
    }

    override fun onTranslationCompleted(message: ConversationMessage, replacedMessageId: Long?) {
        emptyStateView.visibility = View.GONE
        tvLiveTranscript.visibility = View.GONE
        adapter.addOrReplaceMessage(message, replacedMessageId)
        rvMessages.scrollToPosition(adapter.itemCount - 1)
        ConversationHistoryStore.save(this, adapter.currentItems())

        if (message.side == SpeakerSide.A) {
            setFacePaneText(
                mainTv = tvFaceBottomMain,
                subTv = tvFaceBottomSub,
                scrollView = faceBottomScroll,
                mainText = message.originalText,
                subText = ""
            )
            setFacePaneText(
                mainTv = tvFaceTopMain,
                subTv = tvFaceTopSub,
                scrollView = faceTopScroll,
                mainText = message.translatedText,
                subText = message.pronunciation.ifBlank { message.originalText }
            )
        } else {
            setFacePaneText(
                mainTv = tvFaceTopMain,
                subTv = tvFaceTopSub,
                scrollView = faceTopScroll,
                mainText = message.originalText,
                subText = ""
            )
            setFacePaneText(
                mainTv = tvFaceBottomMain,
                subTv = tvFaceBottomSub,
                scrollView = faceBottomScroll,
                mainText = message.translatedText,
                subText = message.pronunciation.ifBlank { message.originalText }
            )
        }

        // Persist quota + turn counter immediately to disk
        InterpreterQuotaManager.recordCompletedTranslation(this)
        InterpreterAdManager.recordCompletedTurn(this)
        refreshQuotaBanner()
    }

    override fun onTranslationFailed(failedMessage: ConversationMessage, replacedMessageId: Long?) {
        emptyStateView.visibility = View.GONE
        tvLiveTranscript.visibility = View.GONE
        adapter.addOrReplaceMessage(failedMessage, replacedMessageId)
        rvMessages.scrollToPosition(adapter.itemCount - 1)
        Toast.makeText(this, failedMessage.failureReason, Toast.LENGTH_SHORT).show()
    }

    override fun onSpeakingFinished(side: SpeakerSide) {
        if (isFinishing || isDestroyed) return
        if (InterpreterAdManager.isPendingAdDue(this)) {
            InterpreterAdManager.showAfterTurnIfDue(this) {
                maybeTriggerPingPong(side)
            }
        } else {
            if (!engine.isListening() && AppFeedbackHelper.recordSuccessAndMaybePrompt(this)) {
                return
            }
            maybeTriggerPingPong(side)
        }
    }

    private fun maybeTriggerPingPong(justSpokeSide: SpeakerSide) {
        if (!pingPongEnabled || isFinishing || isDestroyed) return
        // Do not auto-open mic if offline, quota reached, or owed ad is pending!
        val isPro = InterpreterBillingManager.isPro(this)
        if (!NetworkMonitor.isOnline(this) ||
            !InterpreterQuotaManager.checkQuota(this, isPro).allowed ||
            InterpreterAdManager.isPendingAdDue(this)
        ) {
            return
        }
        val nextSide = if (justSpokeSide == SpeakerSide.A) SpeakerSide.B else SpeakerSide.A
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && pingPongEnabled && !engine.isListening()) {
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted && NetworkMonitor.isOnline(this)) {
                    val proNow = InterpreterBillingManager.isPro(this)
                    engine.startListening(
                        side = nextSide,
                        isPro = proNow,
                        tone = selectedTone,
                        includePronunciation = proNow && pronunciationEnabled
                    )
                }
            }
        }, 420L)
    }

    override fun onError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        InterpreterBillingManager.refreshPurchases()
        refreshQuotaBanner()
        bannerAdView?.resume()
    }

    override fun onPause() {
        bannerAdView?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        InterpreterBillingManager.removeListener(billingListener)
        bannerAdView?.destroy()
        bannerAdView = null
        engine.release()
        super.onDestroy()
    }
}
