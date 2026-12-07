package com.xyq.livetranslate

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.xyq.livetranslate.ui.ModeHomeController
import com.xyq.livetranslate.ui.ModeHomeViews
import com.xyq.livetranslate.ui.PendingSessionSnapshot
import com.xyq.livetranslate.ui.UiRuntimeStatus
import java.util.Calendar
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowPopupMenu
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class MainActivityStartupTest {
    @Before fun disableUnrelatedNetworkChecks() {
        SettingsStore.saveAutoCheckUpdate(androidx.test.core.app.ApplicationProvider.getApplicationContext(), false)
    }
    @After
    fun resetStatusBus() {
        StatusBus.serviceRunning = false
        StatusBus.captureMode = ""
        StatusBus.reset()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
        listOf(
            "scene_library_v1",
            "translation_plans_v3",
            "settings",
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
        HistoryStore.list(context).forEach { HistoryStore.delete(context, it.fileName) }
    }

    @Test
    fun qwenProviderSwitchKeepsIndependentConnectionSettings() = withActivity { activity ->
        assertEquals(SettingsStore.LIVE_GEMINI, SettingsStore.liveProvider(activity))
        val key = activity.findViewById<android.widget.EditText>(R.id.etApiKeys)
        val host = activity.findViewById<android.widget.EditText>(R.id.etQwenHost)
        selectLiveProvider(activity, LiveTranslationProvider.QWEN)
        assertEquals(SettingsStore.LIVE_QWEN, SettingsStore.liveProvider(activity))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tilQwenHost).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.geminiConnectionOptionsCard).visibility)
        key.setText("test-qwen-key")
        host.setText("workspace.cn-beijing.maas.aliyuncs.com")
        selectLiveProvider(activity, LiveTranslationProvider.GEMINI)
        assertEquals("", key.text.toString())
        assertEquals("workspace.cn-beijing.maas.aliyuncs.com", SettingsStore.qwenWorkspaceHost(activity))
        assertEquals(SettingsStore.DEFAULT_BASE_URL, host.text.toString())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.geminiConnectionOptionsCard).visibility)
        host.setText("wss://gemini.example.test")
        val prefs = activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
        // Robolectric 无 AndroidKeyStore 时 encrypt 失败，saveEncrypted 不会存入伪造空密文。
        assertFalse(prefs.contains("qwenApiKeyEnc"))
        assertFalse(prefs.all.values.contains("test-qwen-key"))
        selectLiveProvider(activity, LiveTranslationProvider.QWEN)
        assertEquals("workspace.cn-beijing.maas.aliyuncs.com", host.text.toString())
        assertEquals("wss://gemini.example.test", SettingsStore.baseUrl(activity))
        selectLiveProvider(activity, LiveTranslationProvider.GEMINI)
        assertEquals("wss://gemini.example.test", host.text.toString())
    }

    @Test
    fun launchesWithoutCrashingAndBindsFinalUi() = withActivity { activity ->
        listOf(
            // MainNavigatorViews.bind(root) 必须覆盖完整 shell，且每个 page root 只有这一处绑定真源。
            R.id.toolbar,
            R.id.bottomNav,
            R.id.pageContainer,
            R.id.pageInterp,
            R.id.pageVideo,
            R.id.pageHistory,
            R.id.pageSettings,
            R.id.pageHistoryDetail,
            R.id.pageSettingsTranslate,
            R.id.pageSettingsSubtitle,
            R.id.pageSettingsProfileAi,
            R.id.pageSettingsDiagnostics,
            R.id.pageSettingsAbout,
            R.id.btnCheckUpdate,
            R.id.swAutoCheckUpdate,
            R.id.pageSceneLibrary,
            // 各 controller 的关键控件仍必须可绑定。
            R.id.rowSetSceneLibrary,
            R.id.sceneLibraryList,
            R.id.fabNewScene,
            R.id.btnInterpOpenPlanLibrary,
            R.id.interpIdleContent,
            R.id.interpRunningContent,
            R.id.videoIdleContent,
            R.id.videoRunningContent,
            R.id.etHistorySearch,
            R.id.viewInterpRunningStatusDot,
            R.id.viewVideoRunningStatusDot,
            // 占用说明、AI 结果预览、连通性自检与预览底色都必须能绑定。
            R.id.rowInterpBusy,
            R.id.rowVideoBusy,
            R.id.interpAnalyzePreview,
            R.id.videoAnalyzePreview,
            R.id.btnInterpScrollLatest,
            R.id.btnVideoScrollLatest,
            R.id.toggleSecondAiFormat,
            R.id.btnTestSecondAi,
            R.id.subtitlePreviewStage,
            R.id.tvSettingsTranslateValue,
            R.id.tvSceneLibraryProviderHint,
        ).forEach { id ->
            require(activity.findViewById<View>(id) != null) { "缺少视图 id=$id" }
        }
    }

    @Test
    fun historyContextUsesCardRadiusInsteadOfLanguagePill() = withActivity { activity ->
        val context = activity.findViewById<android.widget.TextView>(R.id.tvHistoryDetailContext)
        val background = context.background as GradientDrawable

        assertEquals(
            activity.resources.getDimension(R.dimen.field_radius),
            background.cornerRadius,
            0.1f,
        )
    }

    @Test
    fun historyTabReloadsSessionsCreatedAfterStartup() = withActivity { activity ->
        val historyList = activity.historyList()
        assertEquals(0, historyList.adapter!!.itemCount)

        HistoryStore.save(
            activity,
            HistorySession(
                id = "reload-after-startup",
                title = "切入历史后可见",
                mode = TranslationMode.INTERPRETATION,
                sourceLanguageCode = "ja",
                targetLanguageCode = "zh",
                scenePresetId = "scene-history-test",
                sceneLabel = "历史测试场景",
                contextSummary = "",
                startedAt = 1_000L,
                endedAt = 2_000L,
                segments = listOf(TranscriptSegment(500L, "こんにちは", "你好")),
            ),
        )

        activity.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(
            R.id.bottomNav,
        ).selectedItemId = R.id.nav_history

        // 日期分组头 + 会话卡
        assertEquals(2, historyList.adapter!!.itemCount)
        val sessionCard = historyList.renderedChild(1)
        assertEquals(
            "历史测试场景",
            sessionCard.findViewById<android.widget.TextView>(R.id.tvHistoryItemTitle).text,
        )

        sessionCard.performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageHistoryDetail).visibility)

        val deleteButton = activity.findViewById<android.widget.Button>(R.id.btnDeleteHistory)
        assertEquals(activity.getColor(R.color.error), deleteButton.currentTextColor)
        deleteButton.performClick()

        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertTrue(dialog.isShowing)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(HistoryStore.list(activity).isEmpty())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageHistory).visibility)
        assertEquals(0, historyList.adapter!!.itemCount)
    }

    @Test
    fun activeHistoryCannotBeDeletedWhileLoggerMayStillWrite() = withActivity { activity ->
        StatusBus.activeHistoryId = "active-session"
        HistoryStore.save(
            activity,
            HistorySession(
                id = "active-session",
                title = "正在翻译",
                mode = TranslationMode.INTERPRETATION,
                sourceLanguageCode = "ja",
                targetLanguageCode = "zh-Hans",
                scenePresetId = "general",
                sceneLabel = "通用",
                contextSummary = "",
                startedAt = 1_000L,
                endedAt = null,
                segments = listOf(TranscriptSegment(500L, "原文", "译文")),
            ),
        )

        activity.findViewById<View>(R.id.nav_history).performClick()
        activity.historyList().renderedChild(1).performClick()
        activity.findViewById<View>(R.id.btnDeleteHistory).performClick()

        assertEquals(activity.getString(R.string.rt_toast_cannot_delete_active_session), ShadowToast.getTextOfLatestToast())
        assertEquals(1, HistoryStore.list(activity).size)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageHistoryDetail).visibility)
    }

    @Test
    fun orphanHistoryWithoutEndedAtCanBeDeletedWhenNothingIsLive() = withActivity { activity ->
        StatusBus.activeHistoryId = null
        HistoryStore.save(
            activity,
            HistorySession(
                id = "killed-session",
                title = "被系统杀掉",
                mode = TranslationMode.INTERPRETATION,
                sourceLanguageCode = "ja",
                targetLanguageCode = "zh-Hans",
                scenePresetId = "general",
                sceneLabel = "通用",
                contextSummary = "",
                startedAt = 1_000L,
                endedAt = null,
                segments = listOf(TranscriptSegment(500L, "原文", "译文")),
            ),
        )

        activity.findViewById<View>(R.id.nav_history).performClick()
        activity.historyList().renderedChild(1).performClick()
        activity.findViewById<View>(R.id.btnDeleteHistory).performClick()

        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        assertTrue(dialog.isShowing)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(HistoryStore.list(activity).isEmpty())
    }

    @Test
    fun languageDropdownsOpenOnTap() = withActivity { activity ->
        // endIconMode=none 的下拉没有下拉委托，必须自己接 onClick → showDropDown，
        // 否则语言胶囊点了没反应、根本切换不了语言。
        listOf(
            R.id.acInterpSourceLang,
            R.id.acInterpTargetLang,
            R.id.acVideoSourceLang,
            R.id.acVideoTargetLang,
        ).forEach { id ->
            assertTrue(
                "语言下拉 id=$id 缺少点击监听，点击无法弹出选项",
                activity.findViewById<View>(id).hasOnClickListeners(),
            )
        }
    }

    @Test
    fun fourSessionButtonsAndModeSpecificEntriesDelegateCorrectly() = withActivity { activity ->
        val inflated = LayoutInflater.from(activity).inflate(R.layout.activity_main, null)
        val root = inflated.findViewById<View>(R.id.rootLayout)
        val toggles = mutableListOf<String>()
        val sceneEntries = mutableListOf<Pair<TranslationMode, Int>>()
        val openedTabs = mutableListOf<Int>()
        var overlayEntries = 0
        val interp = ModeHomeController(
            context = activity,
            mode = TranslationMode.INTERPRETATION,
            views = ModeHomeViews.bind(root, TranslationMode.INTERPRETATION),
            toggleSession = toggles::add,
            openSceneLibrary = { mode, tab -> sceneEntries += mode to tab },
            openOverlaySettings = { overlayEntries++ },
            openMainTab = { tabId -> openedTabs += tabId },
        )
        val video = ModeHomeController(
            context = activity,
            mode = TranslationMode.VIDEO,
            views = ModeHomeViews.bind(root, TranslationMode.VIDEO),
            toggleSession = toggles::add,
            openSceneLibrary = { mode, tab -> sceneEntries += mode to tab },
            openOverlaySettings = { overlayEntries++ },
            openMainTab = { tabId -> openedTabs += tabId },
        )
        interp.setup()
        video.setup()

        // 开始按钮直接切换；停止按钮需确认对话框，不在此直接触发 toggle。
        listOf(R.id.btnInterpToggle, R.id.btnToggle)
            .forEach { root.findViewById<View>(it).performClick() }
        listOf(
            R.id.cardInterpPlan,
            R.id.btnInterpOpenPlanLibrary,
            R.id.cardVideoPlan,
            R.id.btnVideoOpenPlanLibrary,
        ).forEach { root.findViewById<View>(it).performClick() }
        root.findViewById<View>(R.id.rowOverlayPermission).performClick()
        root.findViewById<View>(R.id.btnOverlayPermissionSettings).performClick()
        // 被另一模式占用时的跳转，和运行页的「查看本次记录」都要真接到导航上。
        root.findViewById<View>(R.id.btnInterpBusyGoOther).performClick()
        root.findViewById<View>(R.id.btnVideoBusyGoOther).performClick()
        root.findViewById<View>(R.id.btnInterpOpenHistory).performClick()

        assertEquals(
            listOf(StatusBus.MODE_MIC, StatusBus.MODE_VIDEO),
            toggles,
        )
        assertEquals(listOf(R.id.nav_video, R.id.nav_interp, R.id.nav_history), openedTabs)
        // 暂停按钮存在并可点击（不校验 Service 副作用）。
        root.findViewById<View>(R.id.btnInterpPause).performClick()
        root.findViewById<View>(R.id.btnVideoPause).performClick()
        root.findViewById<View>(R.id.btnInterpSwapLang).performClick()
        root.findViewById<View>(R.id.btnVideoSwapLang).performClick()
        assertEquals(
            listOf(
                TranslationMode.INTERPRETATION to R.id.nav_interp,
                TranslationMode.INTERPRETATION to R.id.nav_interp,
                TranslationMode.VIDEO to R.id.nav_video,
                TranslationMode.VIDEO to R.id.nav_video,
            ),
            sceneEntries,
        )
        assertEquals(2, overlayEntries)
    }

    @Test
    fun homeSceneGroupsAlwaysKeepOneSelection() = withActivity { activity ->
        listOf(R.id.chipGroupInterpHomeScenes, R.id.chipGroupVideoHomeScenes).forEach { id ->
            val group = activity.findViewById<com.google.android.material.chip.ChipGroup>(id)
            assertTrue(group.isSelectionRequired)
            assertTrue(group.checkedChipId != View.NO_ID)
        }
    }

    @Test
    fun homeSceneSelectionFallsBackAfterDeleteAndReturnsAfterReset() = withActivity { activity ->
        val mode = TranslationMode.INTERPRETATION
        val group = activity.findViewById<com.google.android.material.chip.ChipGroup>(
            R.id.chipGroupInterpHomeScenes,
        )
        val originalId = TranslationPlanStore.loadDraft(activity, mode).scenePresetId

        assertTrue(SceneLibraryStore.delete(activity, mode, originalId))
        refreshHomeScenes(activity, mode, group)
        assertTrue(group.checkedChipId != View.NO_ID)
        assertEquals(
            SceneLibraryStore.default(activity, mode).label,
            group.findViewById<com.google.android.material.chip.Chip>(group.checkedChipId).text.toString(),
        )

        SceneLibraryStore.reset(activity, mode)
        refreshHomeScenes(activity, mode, group)
        assertEquals(
            SceneLibraryStore.resolve(activity, mode, originalId).label,
            group.findViewById<com.google.android.material.chip.Chip>(group.checkedChipId).text.toString(),
        )
    }

    @Test
    fun sceneLibrarySettingsEntryOpensSeededLibrary() = withActivity { activity ->
        activity.findViewById<View>(R.id.rowSetSceneLibrary).performClick()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageSceneLibrary).visibility)
        val list = activity.findViewById<android.widget.LinearLayout>(R.id.sceneLibraryList)
        assertEquals(DefaultSceneCatalog.defaults(TranslationMode.INTERPRETATION).size, list.childCount)
    }

    @Test
    fun homeCardOpensUnifiedSceneLibrary() = withActivity { activity ->
        activity.findViewById<View>(R.id.cardInterpPlan).performClick()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageSceneLibrary).visibility)
        assertEquals(
            R.id.btnSceneLibraryInterp,
            activity.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(
                R.id.toggleSceneLibraryMode,
            ).checkedButtonId,
        )

        activity.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageInterp).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.pageSceneLibrary).visibility)
    }

    @Test
    fun sceneUseRefreshesHomeDependentsThroughControllerCallback() = withActivity { activity ->
        val mode = TranslationMode.INTERPRETATION
        val created = requireNotNull(
            SceneLibraryStore.create(activity, mode, "回调接线场景", "验证场景变更会刷新主页"),
        )
        activity.openSceneLibrary(mode, R.id.nav_interp)

        val list = activity.findViewById<android.widget.LinearLayout>(R.id.sceneLibraryList)
        val card = (0 until list.childCount)
            .map(list::getChildAt)
            .first {
                it.findViewById<android.widget.TextView>(R.id.tvSceneName).text.toString() == created.label
            }
        card.performClick()

        assertEquals(created.id, TranslationPlanStore.loadDraft(activity, mode).scenePresetId)
        val group = activity.findViewById<com.google.android.material.chip.ChipGroup>(
            R.id.chipGroupInterpHomeScenes,
        )
        assertEquals(
            created.label,
            group.findViewById<com.google.android.material.chip.Chip>(group.checkedChipId).text.toString(),
        )
        assertTrue(
            activity.findViewById<android.widget.TextView>(R.id.tvInterpPlanSummary)
                .text
                .startsWith(created.label),
        )
    }

    @Test
    fun videoSceneLibrarySurvivesRecreateAndReturnsToVideoHome() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val interpOnly = requireNotNull(
                SceneLibraryStore.create(
                    activity,
                    TranslationMode.INTERPRETATION,
                    "仅同传 Bundle 场景",
                    "不应在恢复后的视频列表出现",
                ),
            )
            val videoOnly = requireNotNull(
                SceneLibraryStore.create(
                    activity,
                    TranslationMode.VIDEO,
                    "仅视频 Bundle 场景",
                    "应由 controller Bundle 模式恢复",
                ),
            )
            activity.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(
                R.id.bottomNav,
            ).selectedItemId = R.id.nav_video
            activity.openSceneLibrary(TranslationMode.VIDEO, R.id.nav_video)

            // 禁用 Toggle 及子按钮的 View 状态保存，确保恢复来源只能是 controller Bundle。
            activity.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(
                R.id.toggleSceneLibraryMode,
            ).apply {
                isSaveEnabled = false
                (0 until childCount).forEach { index -> getChildAt(index).isSaveEnabled = false }
            }

            controller.recreate()
            val recreated = controller.get()
            assertEquals(View.VISIBLE, recreated.findViewById<View>(R.id.pageSceneLibrary).visibility)
            assertEquals(
                R.id.btnSceneLibraryVideo,
                recreated.findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(
                    R.id.toggleSceneLibraryMode,
                ).checkedButtonId,
            )
            val list = recreated.findViewById<android.widget.LinearLayout>(R.id.sceneLibraryList)
            val labels = (0 until list.childCount).map { index ->
                list.getChildAt(index)
                    .findViewById<android.widget.TextView>(R.id.tvSceneName)
                    .text
                    .toString()
            }
            assertTrue(videoOnly.label in labels)
            assertFalse(interpOnly.label in labels)

            recreated.onBackPressed()
            assertEquals(View.VISIBLE, recreated.findViewById<View>(R.id.pageVideo).visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun idleStateShowsConfigurationAndHidesRunningPanels() = withActivity { activity ->
        renderStatus(activity)

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.interpIdleContent).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.interpRunningContent).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.videoIdleContent).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.videoRunningContent).visibility)
    }

    @Test
    fun microphoneModeOnlyShowsInterpretationRunningPanel() {
        StatusBus.serviceRunning = true
        StatusBus.captureMode = StatusBus.MODE_MIC
        StatusBus.startSession(TranslationPlan.default(TranslationMode.INTERPRETATION), 1_000L)
        withActivity { activity ->
            renderStatus(activity)

            assertEquals(View.GONE, activity.findViewById<View>(R.id.interpIdleContent).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.interpRunningContent).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.videoIdleContent).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.videoRunningContent).visibility)
            assertFalse(activity.findViewById<View>(R.id.btnToggle).isEnabled)
        }
    }

    @Test
    fun videoModeOnlyShowsVideoRunningPanel() {
        StatusBus.serviceRunning = true
        StatusBus.captureMode = StatusBus.MODE_VIDEO
        StatusBus.startSession(TranslationPlan.default(TranslationMode.VIDEO), 1_000L)
        withActivity { activity ->
            renderStatus(activity)

            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.interpIdleContent).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.interpRunningContent).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.videoIdleContent).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.videoRunningContent).visibility)
            assertFalse(activity.findViewById<View>(R.id.btnInterpToggle).isEnabled)
        }
    }

    @Test
    fun blockedModeExplainsWhyStartIsDisabled() {
        StatusBus.serviceRunning = true
        StatusBus.captureMode = StatusBus.MODE_MIC
        StatusBus.startSession(TranslationPlan.default(TranslationMode.INTERPRETATION), 1_000L)
        withActivity { activity ->
            renderStatus(activity)

            val banner = activity.findViewById<View>(R.id.rowVideoBusy)
            assertEquals(View.VISIBLE, banner.visibility)
            assertEquals(
                activity.getString(R.string.rt_busy_mic_running),
                activity.findViewById<android.widget.TextView>(R.id.tvVideoBusyStatus).text,
            )
            // 自己这一侧空闲时不该出现占用横幅。
            assertEquals(View.GONE, activity.findViewById<View>(R.id.rowInterpBusy).visibility)
        }
    }

    @Test
    fun idleModesHideBusyBanners() = withActivity { activity ->
        renderStatus(activity)

        assertEquals(View.GONE, activity.findViewById<View>(R.id.rowInterpBusy).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.rowVideoBusy).visibility)
    }

    @Test
    fun settingDefaultSceneKeepsTheSceneUsedThisTime() = withActivity { activity ->
        val mode = TranslationMode.INTERPRETATION
        val scenes = SceneLibraryStore.list(activity, mode)
        val defaultId = SceneLibraryStore.default(activity, mode).id
        // 没手动选过时草稿本就跟随默认项，那种情况下一起变是对的；
        // 这里先显式「使用」一个场景，再把另一个设为默认，验证本次选择不被顺手改掉。
        val inUse = scenes.first { it.id != defaultId }
        val newDefault = scenes.first { it.id != defaultId && it.id != inUse.id }
        TranslationPlanStore.saveDraft(
            activity,
            TranslationPlanStore.loadDraft(activity, mode).copy(scenePresetId = inUse.id),
        )
        activity.openSceneLibrary(mode, R.id.nav_interp)

        val list = activity.findViewById<android.widget.LinearLayout>(R.id.sceneLibraryList)
        val card = (0 until list.childCount)
            .map(list::getChildAt)
            .first {
                it.findViewById<android.widget.TextView>(R.id.tvSceneName).text.toString() == newDefault.label
            }
        card.findViewById<View>(R.id.btnSceneMore).performClick()
        // 菜单项 2 = 设为默认，见 SceneLibraryController.buildSceneCard。
        val popup = requireNotNull(ShadowPopupMenu.getLatestPopupMenu()) { "没有弹出场景菜单" }
        assertTrue(popup.menu.performIdentifierAction(2, 0))

        assertEquals(newDefault.id, SceneLibraryStore.default(activity, mode).id)
        assertEquals(inUse.id, TranslationPlanStore.loadDraft(activity, mode).scenePresetId)
    }

    @Test
    fun runtimeStatusCopiesAllDiagnosticsAndMutableSessionData() {
        StatusBus.serviceRunning = true
        StatusBus.captureMode = StatusBus.MODE_VIDEO
        StatusBus.connState = "ready"
        StatusBus.currentKeyLabel = "Key 2/3"
        StatusBus.transcriptPath = "/private/session.json"
        StatusBus.audioLevelPct = 73
        StatusBus.chunksSent.set(44)
        StatusBus.jaTail = "source-tail"
        StatusBus.zhTail = "target-tail"
        StatusBus.startSession(TranslationPlan.default(TranslationMode.VIDEO), 1_000L, "冻结场景")
        StatusBus.updateSessionSubtitles(listOf("第一行", "第二行"), "当前行", "原文尾巴")

        val status = UiRuntimeStatus.capture(overlayAllowed = true, sampledAtMs = 5_000L)
        val diagnostics = status.toDiagnostics()
        StatusBus.updateSessionSubtitles(listOf("后来行"), "后来当前行", "后来原文")

        assertEquals(listOf("第一行", "第二行"), status.confirmedTranslations)
        assertEquals("当前行", status.currentTranslation)
        assertEquals("原文尾巴", status.sourceTail)
        assertEquals("Key 2/3", diagnostics.currentKeyLabel)
        assertEquals("/private/session.json", diagnostics.transcriptPath)
        assertEquals(44L, diagnostics.chunksSent)
        assertEquals("source-tail", diagnostics.jaTail)
        assertEquals("target-tail", diagnostics.zhTail)
    }

    @Test
    fun sessionContextAndVideoUrlRestoreFromControllerBundle() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.get().findViewById<android.widget.EditText>(R.id.etInterpSessionContext).apply {
                isSaveEnabled = false
                setText("同传 Bundle 上下文")
            }
            controller.get().findViewById<android.widget.EditText>(R.id.etVideoSessionContext).apply {
                isSaveEnabled = false
                setText("视频 Bundle 上下文")
            }
            controller.get().findViewById<android.widget.EditText>(R.id.etVideoSessionUrl).apply {
                isSaveEnabled = false
                setText("https://youtu.be/bundle")
            }

            controller.recreate()

            assertEquals(
                "同传 Bundle 上下文",
                controller.get().findViewById<android.widget.EditText>(R.id.etInterpSessionContext).text.toString(),
            )
            assertEquals(
                "视频 Bundle 上下文",
                controller.get().findViewById<android.widget.EditText>(R.id.etVideoSessionContext).text.toString(),
            )
            assertEquals(
                "https://youtu.be/bundle",
                controller.get().findViewById<android.widget.EditText>(R.id.etVideoSessionUrl).text.toString(),
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun captureIntentCarriesCompleteFrozenSessionSnapshotWithoutPlaintextCredentials() =
        withActivity { activity ->
            val snapshot = distinctPendingSnapshot()
            setPendingSnapshot(activity, snapshot)

            assertCaptureIntentMatches(snapshot, captureStartIntentForPendingMode(activity))
        }

    @Test
    fun pendingSessionSnapshotSurvivesActivityRecreation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val snapshot = distinctPendingSnapshot()
            setPendingSnapshot(controller.get(), snapshot)
            assertCaptureIntentMatches(snapshot, captureStartIntentForPendingMode(controller.get()))

            controller.recreate()

            assertCaptureIntentMatches(snapshot, captureStartIntentForPendingMode(controller.get()))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun prepareSessionSettingsPersistsControllerDraftInputs() = withActivity { activity ->
        selectLiveProvider(activity, LiveTranslationProvider.GEMINI)
        val settingsPrefs = activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
        settingsPrefs.edit().remove("apiKeysEnc").commit()
        activity.findViewById<android.widget.EditText>(R.id.etApiKeys).setText("[REDACTED]")
        activity.findViewById<android.widget.EditText>(R.id.etQwenHost)
            .setText("https://draft.example.test")

        activity.prepareSessionSettingsForTest(StatusBus.MODE_MIC)

        // Robolectric 没有 AndroidKeyStore，加密失败时不写入空密文冒充已保存。
        assertFalse(settingsPrefs.contains("apiKeysEnc"))
        assertEquals("https://draft.example.test", SettingsStore.baseUrl(activity))
    }

    @Test
    fun settingsAdvancedSectionsAreCollapsedAndCanBeToggled() = withActivity { activity ->
        listOf(
            R.id.btnTranslateAdvanced to R.id.translateAdvanced,
            R.id.btnSubtitleAdvanced to R.id.subtitleAdvanced,
        ).forEach { (buttonId, contentId) ->
            val button = activity.findViewById<com.google.android.material.button.MaterialButton>(buttonId)
            val content = activity.findViewById<View>(contentId)
            // 折叠行不再拼「· 展开」文案，状态只由行尾 chevron 表达，图标必须真的换。
            val collapsedIcon = button.icon
            assertEquals(View.GONE, content.visibility)
            button.performClick()
            assertEquals(View.VISIBLE, content.visibility)
            assertTrue("展开后 chevron 未切换", button.icon !== collapsedIcon)
            button.performClick()
            assertEquals(View.GONE, content.visibility)
        }
    }

    @Test
    fun subtitlePreviewFollowsSlidersAndReset() = withActivity { activity ->
        val preview = activity.findViewById<android.widget.TextView>(R.id.tvSubtitlePreview)
        activity.findViewById<com.google.android.material.slider.Slider>(R.id.slFont).value = 24f
        activity.findViewById<com.google.android.material.slider.Slider>(R.id.slLines).value = 1f
        activity.findViewById<com.google.android.material.slider.Slider>(R.id.slOpacity).value = 90f
        assertEquals(24f * activity.resources.displayMetrics.scaledDensity, preview.textSize, 0.1f)
        assertEquals(1, preview.maxLines)
        val background = preview.background as android.graphics.drawable.GradientDrawable
        assertEquals(229, android.graphics.Color.alpha(requireNotNull(background.color).defaultColor))
        activity.findViewById<View>(R.id.btnResetSubtitle).performClick()
        assertEquals(SettingsStore.DEFAULT_OVERLAY_LINES, preview.maxLines)
        assertEquals(SettingsStore.DEFAULT_FONT_SP, SettingsStore.fontSizeSp(activity))
        assertEquals(SettingsStore.DEFAULT_BG_OPACITY, SettingsStore.bgOpacityPct(activity))
    }

    @Test
    fun resetTranslateParametersKeepsLanguageAndSceneDrafts() = withActivity { activity ->
        TranslationMode.entries.forEach { mode ->
            TranslationPlanStore.saveDraft(
                activity,
                TranslationPlanStore.loadDraft(activity, mode).copy(
                    sourceLanguageCode = "ja",
                    targetLanguageCode = "en",
                    scenePresetId = SceneLibraryStore.list(activity, mode).last().id,
                ),
            )
        }
        val before = TranslationMode.entries.associateWith { TranslationPlanStore.loadDraft(activity, it) }
        activity.findViewById<View>(R.id.btnResetTranslate).performClick()
        before.forEach { (mode, draft) ->
            assertEquals(draft, TranslationPlanStore.loadDraft(activity, mode))
        }
    }

    @Test
    fun overlayOpenIntentColdStartLandsOnSessionHomePage() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_SESSION_TAB, StatusBus.MODE_VIDEO)
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            // 视频会话的悬浮窗点「打开主应用」应落视频页，而不是默认同传页。
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageVideo).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.pageInterp).visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun overlayOpenIntentSwitchesHomePageOnNewIntent() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageInterp).visibility)

            // 通过 controller 投递新意图（onNewIntent 为 protected，真实系统由框架调用）。
            controller.newIntent(
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_SESSION_TAB, StatusBus.MODE_VIDEO),
            )
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageVideo).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.pageInterp).visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun historyRecyclerGroupsFiltersAndShares() = withActivity { activity ->
        HistoryStore.save(activity, historySession("today-live", TranslationMode.INTERPRETATION, "课堂", atHour(0, 15)))
        HistoryStore.save(activity, historySession("yesterday-video", TranslationMode.VIDEO, "直播", atHour(-1, 11)))

        activity.findViewById<View>(R.id.nav_history).performClick()
        val list = activity.historyList()
        assertEquals(4, list.adapter!!.itemCount)
        assertEquals(
            activity.getString(R.string.rt_date_today),
            list.renderedChild(0).findViewById<android.widget.TextView>(R.id.tvHistoryDayHeader).text,
        )
        assertEquals(
            "课堂",
            list.renderedChild(1).findViewById<android.widget.TextView>(R.id.tvHistoryItemTitle).text,
        )

        activity.findViewById<android.widget.EditText>(R.id.etHistorySearch).setText("直播")
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, list.adapter!!.itemCount)
        assertEquals(
            "直播",
            list.renderedChild(1).findViewById<android.widget.TextView>(R.id.tvHistoryItemTitle).text,
        )

        activity.findViewById<android.widget.EditText>(R.id.etHistorySearch).setText("")
        activity.findViewById<View>(R.id.chipHistoryVideo).performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, list.adapter!!.itemCount)
        assertEquals(
            "直播",
            list.renderedChild(1).findViewById<android.widget.TextView>(R.id.tvHistoryItemTitle).text,
        )

        list.renderedChild(1).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.pageHistoryDetail).visibility)
        assertEquals("直播", activity.findViewById<android.widget.TextView>(R.id.tvHistoryTitle).text.toString())
        activity.findViewById<View>(R.id.btnShareHistory).performClick()
        val chooser = Shadows.shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    }

    private fun historySession(
        id: String,
        mode: TranslationMode,
        scene: String,
        startedAt: Long,
    ) = HistorySession(
        id = id,
        title = "",
        mode = mode,
        sourceLanguageCode = "ja",
        targetLanguageCode = "zh",
        scenePresetId = id,
        sceneLabel = scene,
        contextSummary = "",
        startedAt = startedAt,
        endedAt = startedAt + 60_000L,
        segments = listOf(TranscriptSegment(1_000L, "原文", scene)),
    )

    private fun atHour(dayOffset: Int, hour: Int): Long {
        val calendar = Calendar.getInstance()
        calendar.add(Calendar.DATE, dayOffset)
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private fun MainActivity.historyList(): RecyclerView = findViewById(R.id.historyList)

    private fun RecyclerView.renderedChild(index: Int): View {
        measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        return getChildAt(index)
            ?: error("history row $index missing, children=$childCount items=${adapter?.itemCount}")
    }

    private fun withActivity(block: (MainActivity) -> Unit) {
        val controller: ActivityController<MainActivity> =
            Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            block(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun selectLiveProvider(activity: MainActivity, provider: LiveTranslationProvider) {
        val picker = activity.findViewById<android.widget.AutoCompleteTextView>(R.id.liveProviderPicker)
        picker.onItemClickListener!!.onItemClick(null, null, LiveTranslationProvider.entries.indexOf(provider), 0L)
    }

    private fun renderStatus(activity: MainActivity) {
        activity.renderStatusForTest()
    }

    private fun distinctPendingSnapshot(): PendingSessionSnapshot = PendingSessionSnapshot(
        captureMode = StatusBus.MODE_MIC,
        prompt = "frozen-prompt",
        sourceLanguageCode = "ja",
        targetLanguageCode = "zh",
        scenePresetId = "frozen-scene-id",
        sceneLabel = "frozen-scene-label",
        sessionTitle = "frozen-session-title",
        sessionContext = "frozen-session-context",
    ).also { snapshot ->
        val values = listOf(
            snapshot.captureMode,
            snapshot.prompt,
            snapshot.sourceLanguageCode,
            snapshot.targetLanguageCode,
            snapshot.scenePresetId,
            snapshot.sceneLabel,
            snapshot.sessionTitle,
            snapshot.sessionContext,
        )
        check(values.distinct().size == values.size)
    }

    private fun setPendingSnapshot(activity: MainActivity, snapshot: PendingSessionSnapshot) {
        activity.installPendingSessionForTest(snapshot)
    }

    private fun captureStartIntentForPendingMode(activity: MainActivity): Intent =
        activity.captureStartIntentForTest()

    private fun assertCaptureIntentMatches(snapshot: PendingSessionSnapshot, intent: Intent) {
        assertEquals(CaptureService.ACTION_START, intent.action)
        assertEquals(snapshot.captureMode, intent.getStringExtra(CaptureService.EXTRA_MODE))
        assertEquals(snapshot.prompt, intent.getStringExtra(CaptureService.EXTRA_SESSION_PROMPT))
        assertEquals(snapshot.sourceLanguageCode, intent.getStringExtra(CaptureService.EXTRA_SOURCE_LANGUAGE))
        assertEquals(snapshot.targetLanguageCode, intent.getStringExtra(CaptureService.EXTRA_TARGET_LANGUAGE))
        assertEquals(snapshot.scenePresetId, intent.getStringExtra(CaptureService.EXTRA_SCENE_PRESET))
        assertEquals(snapshot.sceneLabel, intent.getStringExtra(CaptureService.EXTRA_SCENE_LABEL))
        assertEquals(snapshot.sessionTitle, intent.getStringExtra(CaptureService.EXTRA_SESSION_TITLE))
        assertEquals(snapshot.sessionContext, intent.getStringExtra(CaptureService.EXTRA_SESSION_CONTEXT))
        assertEquals(snapshot.liveProvider, intent.getStringExtra(CaptureService.EXTRA_LIVE_PROVIDER))
        assertEquals(snapshot.liveEndpoint, intent.getStringExtra(CaptureService.EXTRA_LIVE_ENDPOINT))
        assertEquals(snapshot.liveKeysEnc, intent.getStringExtra(CaptureService.EXTRA_LIVE_KEYS_ENC))
        assertEquals(snapshot.echoTargetLanguage, intent.getBooleanExtra(CaptureService.EXTRA_ECHO_TARGET, !snapshot.echoTargetLanguage))
        assertEquals(snapshot.rotateAfterMs, intent.getLongExtra(CaptureService.EXTRA_ROTATE_MS, -1))
        assertEquals(snapshot.liveSetupJson, intent.getStringExtra(CaptureService.EXTRA_LIVE_SETUP))
        assertEquals(snapshot.livePhrasesJson, intent.getStringExtra(CaptureService.EXTRA_LIVE_PHRASES))
        assertEquals(snapshot.stabilizerIdleMs, intent.getLongExtra(CaptureService.EXTRA_STAB_IDLE_MS, -1))
        assertEquals(snapshot.stabilizerMaxChars, intent.getIntExtra(CaptureService.EXTRA_STAB_MAX_CHARS, -1))

        val extraKeys = requireNotNull(intent.extras).keySet()
        assertEquals(
            setOf(
                CaptureService.EXTRA_MODE,
                CaptureService.EXTRA_SESSION_PROMPT,
                CaptureService.EXTRA_SOURCE_LANGUAGE,
                CaptureService.EXTRA_TARGET_LANGUAGE,
                CaptureService.EXTRA_SCENE_PRESET,
                CaptureService.EXTRA_SCENE_LABEL,
                CaptureService.EXTRA_SESSION_TITLE,
                CaptureService.EXTRA_SESSION_CONTEXT,
                CaptureService.EXTRA_LIVE_PROVIDER,
                CaptureService.EXTRA_LIVE_ENDPOINT,
                CaptureService.EXTRA_LIVE_KEYS_ENC,
                CaptureService.EXTRA_ECHO_TARGET,
                CaptureService.EXTRA_ROTATE_MS,
                CaptureService.EXTRA_LIVE_SETUP,
                CaptureService.EXTRA_LIVE_PHRASES,
                CaptureService.EXTRA_STAB_IDLE_MS,
                CaptureService.EXTRA_STAB_MAX_CHARS,
            ),
            extraKeys,
        )
        assertFalse(
            "启动 Intent 不应携带明文 key/token extra",
            extraKeys.any { key ->
                (key.contains("key", ignoreCase = true) && key != CaptureService.EXTRA_LIVE_KEYS_ENC) || key.contains("token", ignoreCase = true)
            },
        )
    }

    @Test
    fun stage1SettingsViewsAndSecondAiServiceSwitching() = withActivity { activity ->
        // 验证翻译服务控件绑定：申请入口已并入教程对话框，页面只剩教程链接 + 粘贴 + 测试。
        val btnTutorial = activity.findViewById<View>(R.id.btnViewApiKeyTutorial)
        val btnPaste = activity.findViewById<View>(R.id.btnPasteApiKey)
        val btnTestTranslate = activity.findViewById<View>(R.id.btnTestTranslateConnection)
        val tvStatus = activity.findViewById<View>(R.id.tvTranslateTestStatus)

        assertTrue(btnTutorial != null && btnPaste != null && btnTestTranslate != null && tvStatus != null)

        // 验证第二 AI 服务切换
        val btnCustom = activity.findViewById<View>(R.id.btnSecondAiServiceCustom)
        val btnGemini = activity.findViewById<View>(R.id.btnSecondAiServiceGemini)
        val containerGemini = activity.findViewById<View>(R.id.containerGeminiActions)
        val containerCustom = activity.findViewById<View>(R.id.containerCustomFormat)
        val rowKey = activity.findViewById<View>(R.id.rowSecondAiKey)
        val tilKey = activity.findViewById<View>(R.id.tilSecondAiKey)
        val tilUrl = activity.findViewById<View>(R.id.tilSecondAiUrl)

        // 初始为 Gemini 服务
        assertEquals(View.VISIBLE, containerGemini.visibility)
        assertEquals(View.GONE, containerCustom.visibility)
        assertEquals(View.VISIBLE, tilKey.visibility)
        assertEquals(View.VISIBLE, tilUrl.visibility)
        assertEquals(View.VISIBLE, rowKey.visibility)

        // 切换到自定义模式：仍要填 Key，但 Gemini 专属的申请/复用链接隐藏
        btnCustom.performClick()
        assertEquals(View.GONE, containerGemini.visibility)
        assertEquals(View.VISIBLE, containerCustom.visibility)
        assertEquals(View.VISIBLE, tilKey.visibility)
        assertEquals(View.VISIBLE, tilUrl.visibility)
        assertEquals(View.VISIBLE, rowKey.visibility)
        assertEquals(SettingsStore.SERVICE_CUSTOM, SettingsStore.secondAiService(activity))

        // 切回 Gemini 模式
        btnGemini.performClick()
        assertEquals(View.VISIBLE, containerGemini.visibility)
        assertEquals(View.GONE, containerCustom.visibility)
        assertEquals(SettingsStore.SERVICE_GEMINI, SettingsStore.secondAiService(activity))
    }

    /** 模型不指望手输：模型框右侧的刷新图标在两种服务下都必须可见可点。 */
    @Test
    fun fetchModelsButtonStaysVisibleForEveryService() = withActivity { activity ->
        val btnFetch = activity.findViewById<View>(R.id.btnRefreshSecondAiModels)
        listOf(
            R.id.btnSecondAiServiceGemini,
            R.id.btnSecondAiServiceCustom,
        ).forEach { serviceId ->
            activity.findViewById<View>(serviceId).performClick()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.tilSecondAiModel).visibility)
            assertEquals(View.VISIBLE, btnFetch.visibility)
            assertTrue(btnFetch.isEnabled)
        }
    }

    /**
     * 拉到模型后就地下拉：必须列出全部模型（不能被输入框里已有的模型名筛掉，
     * 否则永远换不到别的系列），点一行即填入字段。
     */
    @Test
    fun modelDropdownListsEveryModelAndFillsTheField() = withActivity { activity ->
        val controller = activity.settingsControllerForTest()
        val models = listOf("gemini-flash-latest", "gpt-4o-mini", "claude-haiku")
        controller.setPrivate("cachedSecondAiModels", models)
        activity.findViewById<android.widget.EditText>(R.id.etSecondAiModel).setText("gemini-flash-latest")

        controller.invokePrivate("showModelPicker")

        val popup = controller.getPrivate<android.widget.ListPopupWindow>("modelPopup")
        assertTrue(popup.isShowing)
        assertEquals(models.size, requireNotNull(popup.listView).adapter.count)

        popup.performItemClick(1)
        assertEquals(
            "gpt-4o-mini",
            activity.findViewById<android.widget.EditText>(R.id.etSecondAiModel).text.toString(),
        )
        assertNull(controller.getPrivate<android.widget.ListPopupWindow?>("modelPopup"))
    }

    /** 离开设置页必须收掉下拉，否则它会挂在 WindowManager 上悬在别的页面。 */
    @Test
    fun modelDropdownIsDismissedWhenLeavingTheSettingsPage() = withActivity { activity ->
        val controller = activity.settingsControllerForTest()
        controller.setPrivate("cachedSecondAiModels", listOf("gemini-flash-latest"))
        controller.invokePrivate("showModelPicker")
        assertTrue(controller.getPrivate<android.widget.ListPopupWindow>("modelPopup").isShowing)

        controller.persistDraftInputs()

        assertNull(controller.getPrivate<android.widget.ListPopupWindow?>("modelPopup"))
    }

    private fun MainActivity.settingsControllerForTest(): com.xyq.livetranslate.ui.SettingsController {
        val field = MainActivity::class.java.getDeclaredField("settingsController").apply {
            isAccessible = true
        }
        return field.get(this) as com.xyq.livetranslate.ui.SettingsController
    }

    private fun Any.setPrivate(name: String, value: Any?) {
        javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.getPrivate(name: String): T =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

    private fun Any.invokePrivate(name: String) {
        javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(this)
    }

    private fun refreshHomeScenes(
        activity: MainActivity,
        mode: TranslationMode,
        group: com.google.android.material.chip.ChipGroup,
    ) {
        activity.refreshHomeScenesForTest(mode)
        check(group.childCount > 0)
    }
}
