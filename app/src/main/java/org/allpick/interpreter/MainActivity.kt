package org.allpick.interpreter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.recyclerview.widget.LinearLayoutManager
import java.util.Locale
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.ads.AdView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity(), OfflineInterpreterEngine.Callback, OnlineAiInterpreterEngine.Listener {

    companion object {
        private const val PREFS_UI = "allpick_interpreter_ui"
        private const val KEY_LANG_A = "lang_a"
        private const val KEY_LANG_B = "lang_b"
        private const val KEY_PING_PONG = "ping_pong"
    }

    private lateinit var btnLangA: MaterialButton
    private lateinit var btnLangB: MaterialButton
    private lateinit var btnSwapLangs: ImageButton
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
    private lateinit var tvFaceTopLang: TextView
    private lateinit var tvFaceTopMain: TextView
    private lateinit var tvFaceTopSub: TextView
    private lateinit var tvFaceBottomLang: TextView
    private lateinit var tvFaceBottomMain: TextView
    private lateinit var tvFaceBottomSub: TextView

    private lateinit var btnModeOffline: MaterialButton
    private lateinit var btnModeAi: MaterialButton
    private lateinit var switchPingPong: SwitchMaterial
    private lateinit var btnClearChat: ImageButton

    private lateinit var twoButtonRow: LinearLayout
    private lateinit var btnSpeakA: MaterialButton
    private lateinit var btnSpeakB: MaterialButton
    private lateinit var btnSpeakAiAuto: MaterialButton
    private lateinit var adBannerContainer: FrameLayout

    private lateinit var adapter: ConversationAdapter
    private lateinit var engine: OfflineInterpreterEngine
    private var bannerAdView: AdView? = null

    private var langA: SupportedLanguage = SupportedLanguage.DEFAULT_A
    private var langB: SupportedLanguage = SupportedLanguage.DEFAULT_B
    private var faceToFaceEnabled: Boolean = false
    private var pingPongEnabled: Boolean = true
    private var aiModeSelected: Boolean = false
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
            beginSpeakWithAdGate(pendingSide)
        } else if (!granted) {
            Toast.makeText(this, R.string.err_mic_permission, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        restoreUserPrefs()

        adapter = ConversationAdapter(
            onSpeakClick = { msg -> engine.speak(msg.translatedText, msg.targetLang, null) },
            onShareClick = { msg -> shareText(ConversationShareFormatter.formatSingle(msg)) }
        )
        rvMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        rvMessages.adapter = adapter

        engine = OfflineInterpreterEngine(this, this)
        setupListeners()
        refreshLanguageLabels()
        refreshModeUi()
        refreshFaceToFaceUi()

        InterpreterBillingManager.init(this)
        InterpreterBillingManager.addListener(billingListener)
        applyEntitlementsUi(InterpreterBillingManager.getEntitlements(this))

        engine.prepareLanguagePair(langA, langB)
        InterpreterAdManager.preloadInterstitial(this)
    }

    private fun bindViews() {
        btnLangA = findViewById(R.id.btnLangA)
        btnLangB = findViewById(R.id.btnLangB)
        btnSwapLangs = findViewById(R.id.btnSwapLangs)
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
        tvFaceTopLang = findViewById(R.id.tvFaceTopLang)
        tvFaceTopMain = findViewById(R.id.tvFaceTopMain)
        tvFaceTopSub = findViewById(R.id.tvFaceTopSub)
        tvFaceBottomLang = findViewById(R.id.tvFaceBottomLang)
        tvFaceBottomMain = findViewById(R.id.tvFaceBottomMain)
        tvFaceBottomSub = findViewById(R.id.tvFaceBottomSub)

        btnModeOffline = findViewById(R.id.btnModeOffline)
        btnModeAi = findViewById(R.id.btnModeAi)
        switchPingPong = findViewById(R.id.switchPingPong)
        btnClearChat = findViewById(R.id.btnClearChat)

        twoButtonRow = findViewById(R.id.twoButtonRow)
        btnSpeakA = findViewById(R.id.btnSpeakA)
        btnSpeakB = findViewById(R.id.btnSpeakB)
        btnSpeakAiAuto = findViewById(R.id.btnSpeakAiAuto)
        adBannerContainer = findViewById(R.id.adBannerContainer)
    }

    private fun restoreUserPrefs() {
        val prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
        val savedA = prefs.getString(KEY_LANG_A, null)
        val savedB = prefs.getString(KEY_LANG_B, null)
        if (savedA == null && savedB == null) {
            // Auto-pick speaker A from the user's phone language on first launch!
            val sysCode = currentUiLangCode()
            val detectedA = SupportedLanguage.findByCode(sysCode, SupportedLanguage.DEFAULT_A)
            langA = detectedA
            langB = when (detectedA.code) {
                "ko" -> SupportedLanguage.DEFAULT_B // Korean phone -> Korean <-> Russian
                "en" -> SupportedLanguage.DEFAULT_A // English phone -> English <-> Korean
                else -> SupportedLanguage.findByCode("en", SupportedLanguage.DEFAULT_B) // Global -> Native <-> English
            }
        } else {
            langA = SupportedLanguage.findByCode(savedA, SupportedLanguage.DEFAULT_A)
            langB = SupportedLanguage.findByCode(savedB, SupportedLanguage.DEFAULT_B)
        }
        pingPongEnabled = prefs.getBoolean(KEY_PING_PONG, true)
        switchPingPong.isChecked = pingPongEnabled
    }

    private fun saveUserPrefs() {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
            .putString(KEY_LANG_A, langA.code)
            .putString(KEY_LANG_B, langB.code)
            .putBoolean(KEY_PING_PONG, pingPongEnabled)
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
            engine.prepareLanguagePair(langA, langB)
        }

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
                messages = adapter.currentItems()
            )
            if (formatted.isBlank()) {
                Toast.makeText(this, R.string.share_empty_toast, Toast.LENGTH_SHORT).show()
            } else {
                shareText(formatted)
            }
        }

        btnProPlan.setOnClickListener { ProPlanDialog.show(this) }

        btnModeOffline.setOnClickListener {
            aiModeSelected = false
            refreshModeUi()
        }

        btnModeAi.setOnClickListener {
            if (!InterpreterBillingManager.hasAiPro(this)) {
                ProPlanDialog.show(this)
                return@setOnClickListener
            }
            aiModeSelected = true
            refreshModeUi()
        }

        switchPingPong.setOnCheckedChangeListener { _, isChecked ->
            pingPongEnabled = isChecked
            saveUserPrefs()
        }

        btnClearChat.setOnClickListener {
            engine.stopListening()
            engine.stopSpeaking()
            OnlineAiInterpreterEngine.stopListening()
            OnlineAiInterpreterEngine.stopPlayback()
            adapter.clearAll()
            emptyStateView.visibility = View.VISIBLE
            tvLiveTranscript.visibility = View.GONE
            resetFaceToFaceSubtitles()
            Toast.makeText(this, R.string.chat_cleared, Toast.LENGTH_SHORT).show()
        }

        btnSpeakA.setOnClickListener { handleSpeakTap(SpeakerSide.A) }
        btnSpeakB.setOnClickListener { handleSpeakTap(SpeakerSide.B) }
        btnSpeakAiAuto.setOnClickListener {
            if (!InterpreterBillingManager.hasAiPro(this)) {
                ProPlanDialog.show(this)
                return@setOnClickListener
            }
            if (OnlineAiInterpreterEngine.isRecordingNow()) {
                OnlineAiInterpreterEngine.stopListening()
                return@setOnClickListener
            }
            if (!OnlineAiInterpreterEngine.isProxyConfigured()) {
                Toast.makeText(this, R.string.ai_online_proxy_pending, Toast.LENGTH_SHORT).show()
                handleSpeakTap(SpeakerSide.A)
                return@setOnClickListener
            }
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingSpeakSideAfterPermission = SpeakerSide.A
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                return@setOnClickListener
            }
            engine.stopListening()
            engine.stopSpeaking()
            OnlineAiInterpreterEngine.startAutoDetectCapture(this, langA, langB, this)
        }

        // In Face-to-Face mode, tapping top or bottom half also starts that speaker's mic!
        faceTopPane.setOnClickListener { handleSpeakTap(SpeakerSide.B) }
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
        beginSpeakWithAdGate(side)
    }

    private fun beginSpeakWithAdGate(side: SpeakerSide) {
        // Anti-bypass gate: Normal turns (1..9) start immediately; owed/dodged ads play first!
        InterpreterAdManager.gateBeforeSpeak(this) {
            if (!isFinishing && !isDestroyed) {
                engine.startListening(side)
            }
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

    private fun showLanguagePicker(isSideA: Boolean) {
        val uiLang = currentUiLangCode()
        val items = SupportedLanguage.ALL.map { it.displayFull(uiLang) }.toTypedArray()
        val current = if (isSideA) langA else langB
        val checkedIndex = SupportedLanguage.ALL.indexOfFirst { it.code == current.code }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(if (isSideA) R.string.pick_lang_a else R.string.pick_lang_b))
            .setSingleChoiceItems(items, checkedIndex) { dialog, which ->
                val picked = SupportedLanguage.ALL[which]
                if (isSideA) {
                    if (picked.code == langB.code) langB = langA
                    langA = picked
                } else {
                    if (picked.code == langA.code) langA = langB
                    langB = picked
                }
                saveUserPrefs()
                refreshLanguageLabels()
                engine.prepareLanguagePair(langA, langB)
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

    private fun refreshModeUi() {
        val activeBg = ContextCompat.getColorStateList(this, R.color.side_a_primary)
        val idleBg = ContextCompat.getColorStateList(this, R.color.chip_idle_bg)
        val white = ContextCompat.getColor(this, android.R.color.white)
        val dark = ContextCompat.getColor(this, R.color.text_primary)

        if (aiModeSelected) {
            btnModeOffline.backgroundTintList = idleBg
            btnModeOffline.setTextColor(dark)
            btnModeAi.backgroundTintList = activeBg
            btnModeAi.setTextColor(white)
            twoButtonRow.visibility = View.GONE
            btnSpeakAiAuto.visibility = View.VISIBLE
        } else {
            btnModeOffline.backgroundTintList = activeBg
            btnModeOffline.setTextColor(white)
            btnModeAi.backgroundTintList = idleBg
            btnModeAi.setTextColor(dark)
            twoButtonRow.visibility = View.VISIBLE
            btnSpeakAiAuto.visibility = View.GONE
        }
    }

    private fun refreshFaceToFaceUi() {
        faceTopPane.rotation = 180f
        if (faceToFaceEnabled) {
            normalChatContainer.visibility = View.GONE
            faceToFaceContainer.visibility = View.VISIBLE
            btnFaceToFace.setColorFilter(ContextCompat.getColor(this, R.color.accent_amber))
        } else {
            normalChatContainer.visibility = View.VISIBLE
            faceToFaceContainer.visibility = View.GONE
            btnFaceToFace.setColorFilter(ContextCompat.getColor(this, android.R.color.white))
        }
    }

    private fun resetFaceToFaceSubtitles() {
        val uiLang = currentUiLangCode()
        tvFaceBottomMain.text = getString(R.string.face_prompt_tap, langA.labelForUi(uiLang))
        tvFaceBottomSub.text = ""
        tvFaceTopMain.text = getString(R.string.face_prompt_tap, langB.labelForUi(uiLang))
        tvFaceTopSub.text = ""
    }

    private fun applyEntitlementsUi(ent: InterpreterBillingManager.Entitlements) {
        if (ent.isAdFree) {
            btnProPlan.text = if (ent.aiPro) {
                getString(R.string.btn_pro_ai_active)
            } else {
                getString(R.string.btn_pro_lifetime_active)
            }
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
    }

    private fun updateSpeakButtonsState(activeSide: SpeakerSide?) {
        val uiLang = currentUiLangCode()
        val red = ContextCompat.getColorStateList(this, R.color.recording_red)
        val blue = ContextCompat.getColorStateList(this, R.color.side_a_primary)
        val green = ContextCompat.getColorStateList(this, R.color.side_b_primary)

        if (activeSide == SpeakerSide.A) {
            btnSpeakA.backgroundTintList = red
            btnSpeakA.text = getString(R.string.btn_listening_stop)
        } else {
            btnSpeakA.backgroundTintList = blue
            btnSpeakA.text = getString(R.string.btn_speak_lang, langA.flag, langA.labelForUi(uiLang))
        }

        if (activeSide == SpeakerSide.B) {
            btnSpeakB.backgroundTintList = red
            btnSpeakB.text = getString(R.string.btn_listening_stop)
        } else {
            btnSpeakB.backgroundTintList = green
            btnSpeakB.text = getString(R.string.btn_speak_lang, langB.flag, langB.labelForUi(uiLang))
        }

        btnSpeakAiAuto.text = if (activeSide != null) {
            getString(R.string.btn_listening_stop)
        } else {
            getString(R.string.btn_speak_ai_auto, langA.labelForUi(uiLang), langB.labelForUi(uiLang))
        }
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

    // --- OfflineInterpreterEngine.Callback ---

    override fun onModelStatusChanged(ready: Boolean, downloading: Boolean, errorMessage: String?) {
        when {
            downloading -> {
                tvStatusBanner.visibility = View.VISIBLE
                tvStatusBanner.text = getString(R.string.status_downloading_pack)
            }
            !ready && !errorMessage.isNullOrBlank() -> {
                tvStatusBanner.visibility = View.VISIBLE
                tvStatusBanner.text = getString(R.string.err_model_download_failed)
            }
            else -> {
                tvStatusBanner.visibility = View.GONE
            }
        }
    }

    override fun onListeningStateChanged(activeSide: SpeakerSide?) {
        updateSpeakButtonsState(activeSide)
        if (activeSide != null) {
            val lang = if (activeSide == SpeakerSide.A) langA else langB
            tvLiveTranscript.visibility = View.VISIBLE
            tvLiveTranscript.text = getString(R.string.live_listening_prompt, lang.flag, lang.labelForUi(currentUiLangCode()))
        } else {
            tvLiveTranscript.visibility = View.GONE
        }
    }

    override fun onPartialTranscript(side: SpeakerSide, text: String) {
        val lang = if (side == SpeakerSide.A) langA else langB
        tvLiveTranscript.visibility = View.VISIBLE
        tvLiveTranscript.text = "${lang.flag} $text"
        if (faceToFaceEnabled) {
            if (side == SpeakerSide.A) {
                tvFaceBottomSub.text = text
            } else {
                tvFaceTopSub.text = text
            }
        }
    }

    override fun onTranslationCompleted(message: ConversationMessage) {
        emptyStateView.visibility = View.GONE
        tvLiveTranscript.visibility = View.GONE
        adapter.addMessage(message)
        rvMessages.scrollToPosition(adapter.itemCount - 1)

        // Update Face-to-Face giant readable panes
        if (message.side == SpeakerSide.A) {
            tvFaceBottomSub.text = message.originalText
            tvFaceBottomMain.text = message.originalText
            tvFaceTopMain.text = message.translatedText
            tvFaceTopSub.text = message.originalText
        } else {
            tvFaceTopSub.text = message.originalText
            tvFaceTopMain.text = message.originalText
            tvFaceBottomMain.text = message.translatedText
            tvFaceBottomSub.text = message.originalText
        }

        // Persist turn count immediately to disk (anti-bypass: survives force-kill!)
        InterpreterAdManager.recordCompletedTurn(this)
    }

    override fun onSpeakingFinished(side: SpeakerSide) {
        if (isFinishing || isDestroyed) return
        // If 10 cumulative turns reached, safely show interstitial right after TTS ends (never during!)
        if (InterpreterAdManager.isPendingAdDue(this)) {
            InterpreterAdManager.showAfterTurnIfDue(this) {
                maybeTriggerPingPong(side)
            }
        } else {
            maybeTriggerPingPong(side)
        }
    }

    private fun maybeTriggerPingPong(justSpokeSide: SpeakerSide) {
        if (!pingPongEnabled || isFinishing || isDestroyed) return
        if (aiModeSelected && InterpreterBillingManager.hasAiPro(this) && OnlineAiInterpreterEngine.isProxyConfigured()) {
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed && pingPongEnabled && !OnlineAiInterpreterEngine.isRecordingNow()) {
                    val granted = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        OnlineAiInterpreterEngine.startAutoDetectCapture(this, langA, langB, this)
                    }
                }
            }, 350L)
            return
        }
        val nextSide = if (justSpokeSide == SpeakerSide.A) SpeakerSide.B else SpeakerSide.A
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && pingPongEnabled && !engine.isListening()) {
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    engine.startListening(nextSide)
                }
            }
        }, 350L)
    }

    // --- OnlineAiInterpreterEngine.Listener (Phase 2 Premium AI Online) ---

    override fun onAiListeningChanged(listening: Boolean) {
        val uiLang = currentUiLangCode()
        btnSpeakAiAuto.backgroundTintList = ContextCompat.getColorStateList(
            this,
            if (listening) R.color.recording_red else R.color.side_a_primary
        )
        btnSpeakAiAuto.text = if (listening) {
            getString(R.string.btn_listening_stop)
        } else {
            getString(R.string.btn_speak_ai_auto, langA.labelForUi(uiLang), langB.labelForUi(uiLang))
        }
        if (listening) {
            tvLiveTranscript.visibility = View.VISIBLE
            tvLiveTranscript.text = getString(R.string.live_listening_prompt, "✨", "${langA.labelForUi(uiLang)} ↔ ${langB.labelForUi(uiLang)}")
        } else {
            tvLiveTranscript.visibility = View.GONE
        }
    }

    override fun onAiProcessingChanged(processing: Boolean) {
        if (processing) {
            tvLiveTranscript.visibility = View.VISIBLE
            tvLiveTranscript.text = "✨ AI..."
        } else {
            tvLiveTranscript.visibility = View.GONE
        }
    }

    override fun onAiNoiseIgnored() {
        tvLiveTranscript.visibility = View.GONE
        Toast.makeText(this, R.string.err_no_speech, Toast.LENGTH_SHORT).show()
    }

    override fun onAiTranslationCompleted(
        message: ConversationMessage,
        aiAudioBase64: String?,
        aiAudioMime: String?
    ) {
        onTranslationCompleted(message)
        if (!aiAudioBase64.isNullOrBlank()) {
            OnlineAiInterpreterEngine.playNaturalAiAudio(
                context = this,
                audioBase64 = aiAudioBase64,
                side = message.side,
                onFinished = { finishedSide -> onAiPlaybackFinished(finishedSide) },
                onFallbackToTts = { engine.speak(message.translatedText, message.targetLang, message.side) }
            )
        } else {
            engine.speak(message.translatedText, message.targetLang, message.side)
        }
    }

    override fun onAiPlaybackFinished(side: SpeakerSide) {
        onSpeakingFinished(side)
    }

    override fun onAiError(message: String) {
        onError(message)
    }

    override fun onError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        InterpreterBillingManager.refreshPurchases()
        bannerAdView?.resume()
    }

    override fun onPause() {
        bannerAdView?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        OnlineAiInterpreterEngine.stopListening()
        OnlineAiInterpreterEngine.stopPlayback()
        InterpreterBillingManager.removeListener(billingListener)
        bannerAdView?.destroy()
        bannerAdView = null
        engine.release()
        super.onDestroy()
    }
}
