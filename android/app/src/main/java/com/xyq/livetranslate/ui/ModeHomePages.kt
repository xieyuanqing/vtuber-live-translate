package com.xyq.livetranslate.ui

import android.content.Context
import android.content.Intent
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.xyq.livetranslate.CaptureService
import com.xyq.livetranslate.LiveTranslationProvider
import com.xyq.livetranslate.QwenSessionHints
import com.xyq.livetranslate.R
import com.xyq.livetranslate.SceneLibraryStore
import com.xyq.livetranslate.StatusBus
import com.xyq.livetranslate.TranslationLanguageCatalog
import com.xyq.livetranslate.TranslationMode
import com.xyq.livetranslate.TranslationPlanStore
import com.xyq.livetranslate.formatElapsedDuration

/** 一个模式主页的唯一 View 绑定。两个 controller 必须共享同一个实例。 */
internal data class ModeHomeViews(
    val idleContent: View,
    val runningContent: View,
    val homeScenes: ChipGroup,
    val busyRow: View,
    val busyStatus: TextView,
    val busyGoOtherButton: View,
    val runningStatus: TextView,
    val runningStatusDot: View,
    val runningSubStatus: TextView?,
    val elapsed: TextView,
    val runningMeta: TextView,
    val silenceTip: TextView,
    val confirmedList: LinearLayout,
    val subtitleScroll: NestedScrollView,
    val scrollLatestButton: MaterialButton,
    val openHistoryButton: View,
    val audioLevel: TextView,
    val audioProgress: ProgressBar,
    val startButton: View,
    val pauseButton: MaterialButton,
    val stopButton: MaterialButton,
    val targetLanguageLabel: TextView,
    val currentTranslation: TextView,
    val sourceTail: TextView,
    val sourceLanguage: MaterialAutoCompleteTextView,
    val targetLanguage: MaterialAutoCompleteTextView,
    val languageSwapButton: TextView,
    val planCard: View,
    val planSummary: TextView,
    val profileSummary: TextView,
    val openSceneLibraryButton: View,
    val sessionContextLayout: TextInputLayout,
    val sessionContext: TextInputEditText,
    val analyzeContextButton: MaterialButton,
    val analyzeContextStatus: TextView,
    val analyzeConfigureButton: View,
    val analyzeUndoButton: View,
    val analyzePreview: View,
    val analyzePreviewText: TextView,
    val analyzeApplyButton: MaterialButton,
    val analyzeDiscardButton: MaterialButton,
    val overlayPermissionRow: View?,
    val overlayPermissionDot: View?,
    val overlayPermissionStatus: TextView?,
    val overlayPermissionSettings: View?,
    val videoSessionUrl: TextInputEditText?,
) {
    companion object {
        fun bind(root: View, mode: TranslationMode): ModeHomeViews = when (mode) {
            TranslationMode.INTERPRETATION -> ModeHomeViews(
                idleContent = root.findViewById(R.id.interpIdleContent),
                runningContent = root.findViewById(R.id.interpRunningContent),
                homeScenes = root.findViewById(R.id.chipGroupInterpHomeScenes),
                busyRow = root.findViewById(R.id.rowInterpBusy),
                busyStatus = root.findViewById(R.id.tvInterpBusyStatus),
                busyGoOtherButton = root.findViewById(R.id.btnInterpBusyGoOther),
                runningStatus = root.findViewById(R.id.tvInterpRunningStatus),
                runningStatusDot = root.findViewById(R.id.viewInterpRunningStatusDot),
                runningSubStatus = null,
                elapsed = root.findViewById(R.id.tvInterpElapsed),
                runningMeta = root.findViewById(R.id.tvInterpRunningMeta),
                silenceTip = root.findViewById(R.id.tvInterpSilenceTip),
                confirmedList = root.findViewById(R.id.interpConfirmedList),
                subtitleScroll = root.findViewById(R.id.interpSubtitleScroll),
                scrollLatestButton = root.findViewById(R.id.btnInterpScrollLatest),
                openHistoryButton = root.findViewById(R.id.btnInterpOpenHistory),
                audioLevel = root.findViewById(R.id.tvInterpAudioLevel),
                audioProgress = root.findViewById(R.id.pbInterpAudio),
                startButton = root.findViewById(R.id.btnInterpToggle),
                pauseButton = root.findViewById(R.id.btnInterpPause),
                stopButton = root.findViewById(R.id.btnInterpStop),
                targetLanguageLabel = root.findViewById(R.id.tvInterpTargetLanguageLabel),
                currentTranslation = root.findViewById(R.id.tvInterpZh),
                sourceTail = root.findViewById(R.id.tvInterpJa),
                sourceLanguage = root.findViewById(R.id.acInterpSourceLang),
                targetLanguage = root.findViewById(R.id.acInterpTargetLang),
                languageSwapButton = root.findViewById(R.id.btnInterpSwapLang),
                planCard = root.findViewById(R.id.cardInterpPlan),
                planSummary = root.findViewById(R.id.tvInterpPlanSummary),
                profileSummary = root.findViewById(R.id.tvInterpProfile),
                openSceneLibraryButton = root.findViewById(R.id.btnInterpOpenPlanLibrary),
                sessionContextLayout = root.findViewById(R.id.tilInterpSessionContext),
                sessionContext = root.findViewById(R.id.etInterpSessionContext),
                analyzeContextButton = root.findViewById(R.id.btnInterpAnalyzeContext),
                analyzeContextStatus = root.findViewById(R.id.tvInterpAnalyzeStatus),
                analyzeConfigureButton = root.findViewById(R.id.btnInterpAnalyzeConfigure),
                analyzeUndoButton = root.findViewById(R.id.btnInterpUndoAnalysis),
                analyzePreview = root.findViewById(R.id.interpAnalyzePreview),
                analyzePreviewText = root.findViewById(R.id.tvInterpAnalyzePreview),
                analyzeApplyButton = root.findViewById(R.id.btnInterpApplyAnalysis),
                analyzeDiscardButton = root.findViewById(R.id.btnInterpDiscardAnalysis),
                overlayPermissionRow = null,
                overlayPermissionDot = null,
                overlayPermissionStatus = null,
                overlayPermissionSettings = null,
                videoSessionUrl = null,
            )
            TranslationMode.VIDEO -> ModeHomeViews(
                idleContent = root.findViewById(R.id.videoIdleContent),
                runningContent = root.findViewById(R.id.videoRunningContent),
                homeScenes = root.findViewById(R.id.chipGroupVideoHomeScenes),
                busyRow = root.findViewById(R.id.rowVideoBusy),
                busyStatus = root.findViewById(R.id.tvVideoBusyStatus),
                busyGoOtherButton = root.findViewById(R.id.btnVideoBusyGoOther),
                runningStatus = root.findViewById(R.id.tvHeroStatus),
                runningStatusDot = root.findViewById(R.id.viewVideoRunningStatusDot),
                runningSubStatus = root.findViewById(R.id.tvHeroSubStatus),
                elapsed = root.findViewById(R.id.tvVideoElapsed),
                runningMeta = root.findViewById(R.id.tvVideoRunningMeta),
                silenceTip = root.findViewById(R.id.tvVideoSilenceTip),
                confirmedList = root.findViewById(R.id.videoConfirmedList),
                subtitleScroll = root.findViewById(R.id.videoSubtitleScroll),
                scrollLatestButton = root.findViewById(R.id.btnVideoScrollLatest),
                openHistoryButton = root.findViewById(R.id.btnVideoOpenHistory),
                audioLevel = root.findViewById(R.id.tvAudioLevel),
                audioProgress = root.findViewById(R.id.pbAudio),
                startButton = root.findViewById(R.id.btnToggle),
                pauseButton = root.findViewById(R.id.btnVideoPause),
                stopButton = root.findViewById(R.id.btnVideoStop),
                targetLanguageLabel = root.findViewById(R.id.tvVideoTargetLanguageLabel),
                currentTranslation = root.findViewById(R.id.tvLiveZh),
                sourceTail = root.findViewById(R.id.tvLiveJa),
                sourceLanguage = root.findViewById(R.id.acVideoSourceLang),
                targetLanguage = root.findViewById(R.id.acVideoTargetLang),
                languageSwapButton = root.findViewById(R.id.btnVideoSwapLang),
                planCard = root.findViewById(R.id.cardVideoPlan),
                planSummary = root.findViewById(R.id.tvVideoPlanSummary),
                profileSummary = root.findViewById(R.id.tvCurrentProfile),
                openSceneLibraryButton = root.findViewById(R.id.btnVideoOpenPlanLibrary),
                sessionContextLayout = root.findViewById(R.id.tilVideoSessionContext),
                sessionContext = root.findViewById(R.id.etVideoSessionContext),
                analyzeContextButton = root.findViewById(R.id.btnVideoAnalyzeContext),
                analyzeContextStatus = root.findViewById(R.id.tvVideoAnalyzeStatus),
                analyzeConfigureButton = root.findViewById(R.id.btnVideoAnalyzeConfigure),
                analyzeUndoButton = root.findViewById(R.id.btnVideoUndoAnalysis),
                analyzePreview = root.findViewById(R.id.videoAnalyzePreview),
                analyzePreviewText = root.findViewById(R.id.tvVideoAnalyzePreview),
                analyzeApplyButton = root.findViewById(R.id.btnVideoApplyAnalysis),
                analyzeDiscardButton = root.findViewById(R.id.btnVideoDiscardAnalysis),
                overlayPermissionRow = root.findViewById(R.id.rowOverlayPermission),
                overlayPermissionDot = root.findViewById(R.id.viewOverlayPermissionDot),
                overlayPermissionStatus = root.findViewById(R.id.tvOverlayPermissionStatus),
                overlayPermissionSettings = root.findViewById(R.id.btnOverlayPermissionSettings),
                videoSessionUrl = root.findViewById(R.id.etVideoSessionUrl),
            )
        }
    }
}

/** 同一份实现按 mode 隔离 Store、文案与动作。 */
internal class ModeHomeController(
    private val context: Context,
    private val mode: TranslationMode,
    internal val views: ModeHomeViews,
    private val toggleSession: (captureMode: String) -> Unit,
    private val openSceneLibrary: (mode: TranslationMode, returnTabId: Int) -> Unit,
    private val openOverlaySettings: () -> Unit,
    private val openMainTab: (tabId: Int) -> Unit,
) {
    private companion object {
        /** 静音多久才算「可能没接到声音」；正常停顿不该触发排查提示。 */
        const val SILENCE_TIP_DELAY_MS = 12_000L
    }

    private val captureMode = UiRuntimeStatus.captureMode(mode)
    private val returnTabId = when (mode) {
        TranslationMode.INTERPRETATION -> R.id.nav_interp
        TranslationMode.VIDEO -> R.id.nav_video
    }
    private val otherTabId = when (mode) {
        TranslationMode.INTERPRETATION -> R.id.nav_video
        TranslationMode.VIDEO -> R.id.nav_interp
    }
    private var renderedConfirmedTranslations: List<String>? = null
    private var silenceSinceMs = 0L
    private var renderedProvider: LiveTranslationProvider? = null

    fun setup() {
        setupLanguageControls()
        views.sessionContext.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!LiveTranslationProvider.selected(context).supportsInstructions) updatePlanSummary()
            }
        })
        views.planCard.setOnClickListener { openSceneLibrary(mode, returnTabId) }
        views.openSceneLibraryButton.setOnClickListener { openSceneLibrary(mode, returnTabId) }
        views.startButton.setOnClickListener { toggleSession(captureMode) }
        views.pauseButton.setOnClickListener {
            context.startService(
                Intent(context, CaptureService::class.java).setAction(CaptureService.ACTION_TOGGLE_PAUSE),
            )
        }
        views.stopButton.setOnClickListener { confirmStop() }
        views.languageSwapButton.setOnClickListener { swapLanguages() }
        views.overlayPermissionRow?.setOnClickListener { openOverlaySettings() }
        views.overlayPermissionSettings?.setOnClickListener { openOverlaySettings() }
        views.busyGoOtherButton.setOnClickListener { openMainTab(otherTabId) }
        views.openHistoryButton.setOnClickListener { openMainTab(R.id.nav_history) }
        setupSubtitleScroll()
        refreshConfiguration()
    }

    /** 上滑回看时不再强行拉回底部，改为给一个明确的「回到最新」入口。 */
    private fun setupSubtitleScroll() {
        views.subtitleScroll.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> renderScrollLatestButton() },
        )
        views.scrollLatestButton.setOnClickListener {
            views.subtitleScroll.post {
                views.subtitleScroll.fullScroll(View.FOCUS_DOWN)
                renderScrollLatestButton()
            }
        }
    }

    private fun renderScrollLatestButton() {
        views.scrollLatestButton.visibility = if (isNearBottom()) View.GONE else View.VISIBLE
    }

    private fun confirmStop() {
        val label = if (mode == TranslationMode.INTERPRETATION) {
            context.getString(R.string.rt_mode_interpretation)
        } else {
            context.getString(R.string.rt_mode_video)
        }
        val message = if (mode == TranslationMode.INTERPRETATION) {
            context.getString(R.string.rt_dialog_stop_interp_message)
        } else {
            context.getString(R.string.rt_dialog_stop_video_message)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.rt_dialog_stop_mode_title, label))
            .setMessage(message)
            .setNegativeButton(context.getString(R.string.rt_action_cancel), null)
            .setPositiveButton(context.getString(R.string.rt_action_stop)) { _, _ -> toggleSession(captureMode) }
            .show()
    }

    private fun swapLanguages() {
        if (!LiveTranslationProvider.selected(context).supportsSourceLanguage) return
        if (StatusBus.serviceRunning) {
            Toast.makeText(context, context.getString(R.string.rt_toast_cannot_swap_language_running), Toast.LENGTH_SHORT).show()
            return
        }
        val plan = TranslationPlanStore.loadDraft(context, mode)
        if (plan.sourceLanguageCode.equals("auto", ignoreCase = true)) {
            Toast.makeText(context, context.getString(R.string.rt_toast_cannot_swap_auto_source), Toast.LENGTH_SHORT).show()
            return
        }
        val sourceAsTarget = TranslationLanguageCatalog.targets.any {
            it.code.equals(plan.sourceLanguageCode, ignoreCase = true)
        }
        val targetAsSource = TranslationLanguageCatalog.sources.any {
            it.code.equals(plan.targetLanguageCode, ignoreCase = true)
        }
        if (!sourceAsTarget || !targetAsSource) {
            Toast.makeText(context, context.getString(R.string.rt_toast_direction_not_reversible), Toast.LENGTH_SHORT).show()
            return
        }
        TranslationPlanStore.saveDraft(
            context,
            plan.copy(
                sourceLanguageCode = plan.targetLanguageCode,
                targetLanguageCode = plan.sourceLanguageCode,
            ),
        )
        renderLanguageControls()
    }

    fun refreshConfiguration() {
        setupHomeSceneChips()
        renderLanguageControls()
    }

    internal fun refreshHomeScenesForTest() = setupHomeSceneChips()

    private fun setupHomeSceneChips() {
        val current = TranslationPlanStore.loadDraft(context, mode)
        val selectedSceneId = SceneLibraryStore.resolve(context, mode, current.scenePresetId).id
        views.homeScenes.removeAllViews()
        SceneLibraryStore.list(context, mode).forEach { scene ->
            views.homeScenes.addView(Chip(context).apply {
                text = scene.label
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = scene.id == selectedSceneId
                minHeight = resources.getDimensionPixelSize(R.dimen.touch_target)
                chipBackgroundColor = context.getColorStateList(R.color.selector_scene_chip_bg)
                setTextColor(context.getColorStateList(R.color.selector_scene_chip_text))
                chipStrokeWidth = 0f
                setOnClickListener {
                    val latest = TranslationPlanStore.loadDraft(context, mode)
                    TranslationPlanStore.saveDraft(context, latest.copy(scenePresetId = scene.id))
                    updatePlanSummary()
                }
            })
        }
    }

    private fun setupLanguageControls() {
        views.sourceLanguage.setSimpleItems(TranslationLanguageCatalog.sources.map { it.label }.toTypedArray())
        views.targetLanguage.setSimpleItems(TranslationLanguageCatalog.targets.map { it.label }.toTypedArray())
        listOf(views.sourceLanguage, views.targetLanguage).forEach { dropdown ->
            dropdown.setOnClickListener { dropdown.showDropDown() }
        }
        views.sourceLanguage.setOnItemClickListener { _, _, position, _ ->
            if (!LiveTranslationProvider.selected(context).supportsSourceLanguage) return@setOnItemClickListener
            val code = TranslationLanguageCatalog.sources.getOrNull(position)?.code
                ?: return@setOnItemClickListener
            val current = TranslationPlanStore.loadDraft(context, mode)
            TranslationPlanStore.saveDraft(context, current.copy(sourceLanguageCode = code))
            renderLanguageControls()
        }
        views.targetLanguage.setOnItemClickListener { _, _, position, _ ->
            val code = TranslationLanguageCatalog.targets.getOrNull(position)?.code
                ?: return@setOnItemClickListener
            val current = TranslationPlanStore.loadDraft(context, mode)
            TranslationPlanStore.saveDraft(context, current.copy(targetLanguageCode = code))
            renderLanguageControls()
        }
    }

    private fun renderLanguageControls() {
        val plan = TranslationPlanStore.loadDraft(context, mode)
        val provider = LiveTranslationProvider.selected(context)
        renderedProvider = provider
        val sourceCode = if (provider.supportsSourceLanguage) plan.sourceLanguageCode else "auto"
        views.sourceLanguage.setText(TranslationLanguageCatalog.source(sourceCode).label, false)
        views.sourceLanguage.isEnabled = !StatusBus.serviceRunning && provider.supportsSourceLanguage
        views.sourceLanguage.alpha = if (views.sourceLanguage.isEnabled) 1f else 0.45f
        views.languageSwapButton.isEnabled = !StatusBus.serviceRunning && provider.supportsSourceLanguage
        views.languageSwapButton.alpha = if (views.languageSwapButton.isEnabled) 1f else 0.35f
        views.sessionContextLayout.apply {
            hint = context.getString(if (provider.supportsPhraseHints) R.string.live_qwen_context_label else R.string.hint_session_context)
            helperText = context.getString(when {
                provider.supportsPhraseHints -> R.string.live_qwen_context_hint
                mode == TranslationMode.INTERPRETATION -> R.string.helper_interp_context
                else -> R.string.helper_video_context
            })
        }
        val targetLabel = TranslationLanguageCatalog.target(plan.targetLanguageCode).label
        views.targetLanguage.setText(targetLabel, false)
        views.targetLanguage.isEnabled = !StatusBus.serviceRunning
        views.targetLanguage.alpha = if (views.targetLanguage.isEnabled) 1f else 0.45f
        views.targetLanguageLabel.text = context.getString(R.string.rt_label_target_language, targetLabel)
        updatePlanSummary()
    }

    private fun updatePlanSummary() {
        val plan = TranslationPlanStore.loadDraft(context, mode)
        val scene = SceneLibraryStore.resolve(context, mode, plan.scenePresetId)
        val provider = LiveTranslationProvider.selected(context)
        // 主页只显示场景名与语言方向；千问不消费场景提示词时将场景区淡化。
        views.planCard.alpha = if (provider.supportsInstructions) 1f else 0.55f
        val sourceCode = if (provider.supportsSourceLanguage) plan.sourceLanguageCode else "auto"
        val direction = "${TranslationLanguageCatalog.source(sourceCode).label} → " +
            TranslationLanguageCatalog.target(plan.targetLanguageCode).label
        views.planSummary.text = "${scene.label} · $direction"
        val targetSupported = provider.supportsTargetLanguage(plan.targetLanguageCode)
        views.profileSummary.visibility =
            if (provider.supportsInstructions && targetSupported) View.GONE else View.VISIBLE
        if (views.profileSummary.visibility == View.VISIBLE) {
            views.profileSummary.setBackgroundResource(
                if (targetSupported) R.drawable.bg_history_context else R.drawable.bg_warning_banner,
            )
            views.profileSummary.setTextColor(
                context.getColor(if (targetSupported) R.color.text_secondary else R.color.warning),
            )
        }
        views.profileSummary.text = buildString {
            if (!provider.supportsInstructions) {
                if (provider.supportsPhraseHints) append(context.getString(
                    R.string.rt_live_capabilities_qwen,
                    context.getString(provider.labelRes),
                    QwenSessionHints.parse(views.sessionContext.text?.toString().orEmpty()).size,
                )) else append(context.getString(provider.descriptionRes))
            }
            if (!targetSupported) {
                if (isNotEmpty()) append("\n")
                append(context.getString(
                    R.string.rt_live_unsupported_target,
                    context.getString(provider.labelRes),
                    TranslationLanguageCatalog.target(plan.targetLanguageCode).label,
                ))
            }
        }
    }

    fun render(status: UiRuntimeStatus) {
        val provider = LiveTranslationProvider.selected(context)
        if (provider != renderedProvider) renderLanguageControls()
        val active = status.serviceRunning && status.captureMode == captureMode
        val blockedByOther = status.serviceRunning && !active
        views.idleContent.visibility = if (active) View.GONE else View.VISIBLE
        views.runningContent.visibility = if (active) View.VISIBLE else View.GONE
        views.sourceLanguage.isEnabled = !status.serviceRunning && provider.supportsSourceLanguage
        views.sourceLanguage.alpha = if (views.sourceLanguage.isEnabled) 1f else 0.45f
        views.languageSwapButton.isEnabled = !status.serviceRunning && provider.supportsSourceLanguage
        views.languageSwapButton.alpha = if (views.languageSwapButton.isEnabled) 1f else 0.35f
        views.targetLanguage.isEnabled = !status.serviceRunning
        views.targetLanguage.alpha = if (views.targetLanguage.isEnabled) 1f else 0.45f
        views.startButton.isEnabled = !status.serviceRunning

        // 开始按钮被禁用时必须说清原因，并给出去看正在运行的那一边的入口。
        views.busyRow.visibility = if (blockedByOther) View.VISIBLE else View.GONE
        if (blockedByOther) {
            views.busyStatus.text = if (mode == TranslationMode.INTERPRETATION) {
                context.getString(R.string.rt_busy_video_running)
            } else {
                context.getString(R.string.rt_busy_mic_running)
            }
        }
        if (mode == TranslationMode.VIDEO) renderOverlayPermission(status.overlayAllowed)
        if (!active) {
            silenceSinceMs = 0L
            return
        }

        val plan = TranslationPlanStore.loadDraft(context, mode)
        val sourceCode = status.sourceLanguageCode.ifBlank { plan.sourceLanguageCode }
        val targetCode = status.targetLanguageCode.ifBlank { plan.targetLanguageCode }
        val sceneId = status.scenePresetId.ifBlank { plan.scenePresetId }
        val direction = "${TranslationLanguageCatalog.source(sourceCode).label} → " +
            TranslationLanguageCatalog.target(targetCode).label
        val scene = status.sceneLabel.ifBlank {
            SceneLibraryStore.resolve(context, mode, sceneId).label
        }
        views.runningStatus.setText(status.activeStatusRes)
        ViewCompat.setBackgroundTintList(
            views.runningStatusDot,
            context.getColorStateList(status.activeStatusColorRes),
        )
        views.pauseButton.text = if (status.paused) {
            context.getString(R.string.rt_action_resume)
        } else {
            context.getString(R.string.rt_action_pause)
        }
        if (mode == TranslationMode.VIDEO) {
            views.runningSubStatus?.text = buildString {
                append(context.getString(R.string.rt_substatus_other_app_audio_prefix))
                append(if (status.overlayAllowed) context.getString(R.string.rt_substatus_overlay_enabled) else context.getString(R.string.rt_substatus_overlay_unauthorized))
                if (status.currentKeyLabel.isNotEmpty()) append(" · ").append(status.currentKeyLabel)
                val hint = listeningHint(status)
                if (hint != null) append(" · ").append(hint)
            }
            views.runningMeta.text = if (provider.supportsInstructions) "$direction · $scene" else direction
        } else {
            // 同传运行态副状态：静音/聆听提示（C7）。
            views.runningMeta.text = buildString {
                val providerName = status.currentKeyLabel.ifBlank { context.getString(provider.labelRes) }
                append(if (provider.supportsInstructions) "$providerName · $direction · $scene" else "$providerName · $direction")
                val hint = listeningHint(status)
                if (hint != null) append(" · ").append(hint)
            }
        }
        renderSilenceTip(status)
        views.elapsed.text = formatRunningElapsed(status.startedAtMs, status.sampledAtMs)
        views.audioLevel.text = "${status.audioLevelPct}%"
        views.audioProgress.progress = status.audioLevelPct
        val currentTrimmed = status.currentTranslation.trim()
        val confirmedForList = if (currentTrimmed.isBlank() && status.confirmedTranslations.isNotEmpty()) {
            status.confirmedTranslations.dropLast(1)
        } else {
            status.confirmedTranslations
        }
        renderConfirmedTranslations(confirmedForList)
        views.currentTranslation.text = currentTrimmed
            .ifBlank { status.confirmedTranslations.lastOrNull().orEmpty() }
            .ifBlank { context.getString(R.string.rt_waiting_translation) }
        views.sourceTail.text = status.sourceTail.trim().ifBlank { context.getString(R.string.rt_waiting_voice_detected) }
    }

    private fun renderOverlayPermission(allowed: Boolean) {
        // 已授权时整行隐藏，缺权限时显示警告横幅。
        views.overlayPermissionRow?.visibility = if (allowed) View.GONE else View.VISIBLE
        if (allowed) return
        views.overlayPermissionStatus?.text = context.getString(R.string.rt_overlay_unauthorized)
        views.overlayPermissionSettings?.visibility = View.VISIBLE
    }

    private fun renderConfirmedTranslations(translations: List<String>) {
        // 展示 StatusBus 提供的全部确认行（当前上限 80），不再截成 6 条。
        val visible = translations.map(String::trim).filter(String::isNotEmpty)
        if (visible == renderedConfirmedTranslations) return
        val shouldFollow = renderedConfirmedTranslations == null || isNearBottom()
        if (visible.isEmpty()) {
            views.confirmedList.removeAllViews()
            views.confirmedList.addView(
                createConfirmedTranslationCard(context.getString(R.string.rt_waiting_voice), 14f, R.color.text_muted),
            )
            renderedConfirmedTranslations = emptyList()
            return
        }

        val old = renderedConfirmedTranslations.orEmpty()
        when {
            old.isNotEmpty() && visible.size >= old.size && visible.subList(0, old.size) == old -> {
                visible.drop(old.size).forEach(::appendConfirmedTranslation)
            }
            old.isNotEmpty() && old.size == visible.size && old.drop(1) == visible.dropLast(1) -> {
                views.confirmedList.removeViewAt(0)
                appendConfirmedTranslation(visible.last())
            }
            else -> {
                views.confirmedList.removeAllViews()
                visible.forEach(::appendConfirmedTranslation)
            }
        }
        renderedConfirmedTranslations = visible.toList()

        // 用户原本就在底部时才继续跟随；上滑回看后由「回到最新」按钮接管。
        views.confirmedList.post {
            if (shouldFollow) views.subtitleScroll.fullScroll(View.FOCUS_DOWN)
            renderScrollLatestButton()
        }
    }

    private fun appendConfirmedTranslation(line: String) {
        // 已确认的历史行保持清楚可读，只靠字号和颜色和当前行拉开层级，不再按新旧渐隐。
        views.confirmedList.addView(
            createConfirmedTranslationCard(
                text = line,
                textSize = 16f,
                colorRes = R.color.text_secondary,
            ),
        )
    }

    private fun isNearBottom(): Boolean {
        val child = views.subtitleScroll.getChildAt(0) ?: return true
        val distance = child.height - (views.subtitleScroll.scrollY + views.subtitleScroll.height)
        return distance <= context.resources.getDimensionPixelSize(R.dimen.touch_target)
    }

    private fun listeningHint(status: UiRuntimeStatus): String? {
        if (status.paused) return null
        if (status.connState != "ready") return null
        if (status.audioLevelPct <= 2) return context.getString(R.string.rt_listening_silent)
        val lastChange = status.lastSubtitleAtMs.takeIf { it > 0L } ?: status.startedAtMs
        if (lastChange > 0L && status.sampledAtMs - lastChange >= 8_000L) return context.getString(R.string.rt_listening_active)
        return null
    }

    /** 「静音中」只说了现象；真的一直没声音时要给出可以照做的排查步骤。 */
    private fun renderSilenceTip(status: UiRuntimeStatus) {
        if (status.paused || status.audioLevelPct > 2) {
            silenceSinceMs = 0L
            views.silenceTip.visibility = View.GONE
            return
        }
        if (silenceSinceMs == 0L) silenceSinceMs = status.sampledAtMs
        if (status.sampledAtMs - silenceSinceMs < SILENCE_TIP_DELAY_MS) {
            views.silenceTip.visibility = View.GONE
            return
        }
        views.silenceTip.text = if (mode == TranslationMode.INTERPRETATION) {
            context.getString(R.string.rt_silence_tip_mic)
        } else {
            context.getString(R.string.rt_silence_tip_video)
        }
        views.silenceTip.visibility = View.VISIBLE
    }

    private fun createConfirmedTranslationCard(
        text: String,
        textSize: Float,
        colorRes: Int,
    ): TextView = TextView(context).apply {
        this.text = text
        this.textSize = textSize
        setTextColor(context.getColor(colorRes))
        val padding = resources.getDimensionPixelSize(R.dimen.grid_4)
        setPadding(0, padding, 0, padding)
    }

    private fun formatRunningElapsed(startedAtMs: Long, sampledAtMs: Long): String {
        if (startedAtMs <= 0L) return "00:00"
        return formatElapsedDuration(sampledAtMs - startedAtMs)
    }
}
