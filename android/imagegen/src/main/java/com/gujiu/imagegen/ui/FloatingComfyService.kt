package com.gujiu.imagegen.ui

import android.Manifest
import android.content.pm.PackageManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.ViewConfiguration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.gujiu.imagegen.R
import com.gujiu.imagegen.data.media.ScreenshotCandidate
import com.gujiu.imagegen.data.media.ScreenshotFinder
import com.gujiu.imagegen.data.translate.TranslateClient
import com.gujiu.imagegen.data.workflow.WorkflowTemplate
import com.gujiu.imagegen.databinding.ViewFloatingBubbleBinding
import com.gujiu.imagegen.databinding.ViewFloatingPanelBinding
import com.gujiu.imagegen.imageGenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.ArrayDeque

class FloatingComfyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private val themedContext by lazy { ContextThemeWrapper(this, R.style.Theme_ComfyFloat) }

    private var bubbleBinding: ViewFloatingBubbleBinding? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelBinding: ViewFloatingPanelBinding? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var workflows: List<WorkflowTemplate> = emptyList()
    private var selectedWorkflow: WorkflowTemplate? = null
    private val selectedImages = MutableList<Uri?>(3) { null }
    private var pendingScreenshot: ScreenshotCandidate? = null
    private var currentOutput: File? = null
    private var turboMode = true
    private var historyVisible = false
    private val runQueue = ArrayDeque<QueuedRun>()
    private var runningRun: QueuedRun? = null
    private var nextRunId = 0
    private var lastStatusText: String? = null
    private var lastStatusTone = UiTone.NEUTRAL
    private var refreshing = false
    private var translating = false

    private data class QueuedRun(
        val id: Int,
        val template: WorkflowTemplate,
        val prompt: String,
        val imageUris: List<Uri?>,
        val turboMode: Boolean,
        var progressPercent: Int = 0,
        var progressText: String = "",
    )

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForeground(NOTIFICATION_ID, notification())
        runCatching { showBubble() }
            .onSuccess { runningState.value = true }
            .onFailure { stopSelf() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_IMAGE_PICKED) {
            val slot = intent.getIntExtra(EXTRA_SLOT_INDEX, 0).coerceIn(0, 2)
            val uri = intent.getStringExtra(EXTRA_IMAGE_URI)?.let(Uri::parse)
            if (uri != null) {
                selectedImages[slot] = uri
            }
            if (panelBinding == null) showPanel()
            updateImageSlots()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        removePanel()
        bubbleBinding?.root?.let { runCatching { windowManager.removeView(it) } }
        bubbleBinding = null
        runningState.value = false
        scope.cancel()
        super.onDestroy()
    }

    private fun showBubble() {
        if (bubbleBinding != null) return
        val binding = ViewFloatingBubbleBinding.inflate(LayoutInflater.from(themedContext))
        val params = WindowManager.LayoutParams(
            resources.getDimensionPixelSize(R.dimen.floating_ball_size),
            resources.getDimensionPixelSize(R.dimen.floating_ball_size),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleX(imageGenApp.settingsStore.bubbleX)
            y = bubbleY(imageGenApp.settingsStore.bubbleY)
        }

        attachDragBehavior(binding.root, params)
        windowManager.addView(binding.root, params)
        bubbleBinding = binding
        bubbleParams = params
    }

    private fun attachDragBehavior(view: View, params: WindowManager.LayoutParams) {
        var startX = 0
        var startY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        view.setOnClickListener { togglePanel() }
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) moved = true
                    if (moved) {
                        params.x = bubbleX(startX + dx)
                        params.y = bubbleY(startY + dy)
                        windowManager.updateViewLayout(view, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    imageGenApp.settingsStore.bubbleX = params.x
                    imageGenApp.settingsStore.bubbleY = params.y
                    if (!moved) view.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun togglePanel() {
        if (panelBinding == null) showPanel() else removePanel()
    }

    private fun showPanel() {
        if (panelBinding != null) return
        val binding = ViewFloatingPanelBinding.inflate(LayoutInflater.from(themedContext))
        val bubble = bubbleParams
        val panelWidth = panelWidth()
        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = panelX(bubble?.x ?: imageGenApp.settingsStore.bubbleX, panelWidth)
            val preferred = (bubble?.y ?: imageGenApp.settingsStore.bubbleY) + resources.getDimensionPixelSize(R.dimen.floating_ball_size) + dp(8)
            y = preferred.coerceIn(dp(36), maxOf(dp(36), resources.displayMetrics.heightPixels / 5))
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            binding.root.maxHeightPx = (resources.displayMetrics.heightPixels - y - dp(74)).coerceAtLeast(dp(120))
        }
        if (runCatching { windowManager.addView(binding.root, params) }.isFailure) return
        panelBinding = binding
        panelParams = params
        bindPanel(binding)
        if (workflows.isEmpty()) refreshWorkflows()
        maybeAskForScreenshot()
    }

    private fun bindPanel(binding: ViewFloatingPanelBinding) {
        binding.closeButton.setOnClickListener { removePanel() }
        binding.refreshButton.setOnClickListener { refreshWorkflows() }
        binding.historyButton.setOnClickListener { toggleHistory() }
        binding.turboButton.isChecked = turboMode
        binding.turboButton.setOnCheckedChangeListener { _, checked ->
            turboMode = checked
            setStatus(getString(if (checked) R.string.turbo_on else R.string.turbo_off))
        }
        binding.translateButton.isEnabled = !translating
        binding.refreshButton.isEnabled = !refreshing
        binding.runButton.setOnClickListener { runSelectedWorkflow() }
        binding.translateButton.setOnClickListener { translatePrompt() }
        binding.saveOutputButton.setOnClickListener { saveOutput() }
        binding.shareButton.setOnClickListener { shareOutput() }
        binding.promptInput.setText(imageGenApp.settingsStore.lastPrompt)
        binding.promptInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                imageGenApp.settingsStore.lastPrompt = s?.toString().orEmpty()
            }
        })
        binding.useScreenshotButton.setOnClickListener {
            pendingScreenshot?.let { selectedImages[0] = it.uri }
            pendingScreenshot = null
            binding.screenshotPromptGroup.visibility = View.GONE
            updateImageSlots()
        }
        binding.rejectScreenshotButton.setOnClickListener {
            pendingScreenshot?.let { imageGenApp.settingsStore.rejectedScreenshotUri = it.uri.toString() }
            pendingScreenshot = null
            binding.screenshotPromptGroup.visibility = View.GONE
            openImagePicker(0)
        }

        imageSlotViews(binding).forEachIndexed { index, view ->
            view.setOnClickListener { openImagePicker(index) }
            view.setOnLongClickListener {
                selectedImages[index] = null
                updateImageSlots()
                true
            }
        }
        updateWorkflowSpinner()
        updateImageSlots()
        updateOutput(currentOutput)
        binding.historyGroup.visibility = if (historyVisible) View.VISIBLE else View.GONE
        updateHistory(binding)
        restoreStatus(binding)
    }

    private fun refreshWorkflows() {
        val binding = panelBinding ?: return
        if (refreshing) return
        refreshing = true
        binding.refreshButton.isEnabled = false
        setStatus(getString(R.string.status_loading_workflows))
        scope.launch {
            runCatching { imageGenApp.workflowRepository.refreshWorkflows() }
                .onSuccess {
                    workflows = it
                    if (runningRun != null || runQueue.isNotEmpty()) {
                        updateQueueStatus()
                    } else {
                        setStatus(
                            if (it.isEmpty()) {
                                getString(R.string.workflow_empty)
                            } else {
                                getString(R.string.workflow_count, it.size)
                            },
                        )
                    }
                    updateWorkflowSpinner()
                    maybeAskForScreenshot()
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    setStatus(getString(R.string.workflow_error, it.message ?: it.javaClass.simpleName), UiTone.ERROR)
                }
            refreshing = false
            panelBinding?.refreshButton?.isEnabled = true
        }
    }

    private fun updateWorkflowSpinner() {
        val binding = panelBinding ?: return
        if (workflows.isEmpty() && selectedWorkflow == null && !refreshing) workflows = imageGenApp.workflowRepository.cached()
        selectedWorkflow = null
        val labels = if (workflows.isEmpty()) listOf(getString(R.string.status_no_workflow)) else workflows.map { it.summary.path.substringAfterLast('/').removeSuffix(".json") }
        binding.workflowSpinner.isEnabled = workflows.isNotEmpty()
        binding.workflowSpinner.adapter = ArrayAdapter(themedContext, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val lastPath = imageGenApp.settingsStore.lastWorkflowPath
        val selectedIndex = workflows.indexOfFirst { it.summary.path == lastPath }.takeIf { it >= 0 } ?: 0
        if (workflows.isNotEmpty()) {
            binding.workflowSpinner.setSelection(selectedIndex)
            selectedWorkflow = workflows[selectedIndex]
        }
        binding.workflowSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedWorkflow = workflows.getOrNull(position)
                selectedWorkflow?.let { imageGenApp.settingsStore.lastWorkflowPath = it.summary.path }
                updateWorkflowMeta()
                updateImageSlots()
                maybeAskForScreenshot()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        updateWorkflowMeta()
        updateImageSlots()
    }

    private fun updateWorkflowMeta() {
        val binding = panelBinding ?: return
        val workflow = selectedWorkflow
        binding.workflowMetaText.text = when {
            workflow == null -> getString(R.string.status_no_workflow)
            workflow.summary.runnable -> "${workflow.summary.displayMode()} · ${workflow.summary.path}"
            else -> getString(R.string.unsupported_workflow, workflow.summary.message)
        }
        binding.runButton.isEnabled = workflow?.summary?.runnable == true
    }

    private fun maybeAskForScreenshot() {
        val binding = panelBinding ?: return
        val workflow = selectedWorkflow
        if (workflow == null || workflow.summary.requiredImageCount == 0 || selectedImages[0] != null) {
            pendingScreenshot = null
            binding.screenshotPromptGroup.visibility = View.GONE
            return
        }
        val candidate = runCatching { ScreenshotFinder(this).latestScreenshot(
            rejectedUri = imageGenApp.settingsStore.rejectedScreenshotUri,
        ) }.getOrNull() ?: run {
            pendingScreenshot = null
            binding.screenshotPromptGroup.visibility = View.GONE
            return
        }
        pendingScreenshot = candidate
        binding.screenshotPromptGroup.visibility = View.VISIBLE
        binding.screenshotPreview.setImageURI(candidate.uri)
    }

    private fun updateImageSlots() {
        val binding = panelBinding ?: return
        val slots = selectedWorkflow?.summary?.imageSlots.orEmpty()
        binding.imageSlots.visibility = if (slots.isEmpty()) View.GONE else View.VISIBLE
        binding.imageSlotsLabel.visibility = binding.imageSlots.visibility
        imageSlotViews(binding).forEachIndexed { index, view ->
            val slot = slots.getOrNull(index)
            view.visibility = if (slot != null) View.VISIBLE else View.GONE
            val selected = selectedImages[index]
            view.text = if (selected == null) {
                getString(
                    if (slot?.required == true) R.string.slot_label_required else R.string.slot_label_optional,
                    index + 1,
                )
            } else {
                getString(R.string.slot_selected, index + 1)
            }
            view.contentDescription = view.text
        }
    }

    private fun runSelectedWorkflow() {
        val binding = panelBinding ?: return
        val workflow = selectedWorkflow
        if (workflow == null || !workflow.summary.runnable) {
            setStatus(getString(R.string.status_no_workflow))
            return
        }
        val imageUris = selectedImages.take(workflow.summary.imageSlots.size).toList()
        val missing = workflow.summary.imageSlots.withIndex()
            .firstOrNull { (index, slot) -> slot.required && imageUris.getOrNull(index) == null }
            ?.index ?: -1
        if (missing >= 0) {
            setStatus(getString(R.string.missing_image, missing + 1), UiTone.ERROR)
            openImagePicker(missing)
            return
        }

        val run = QueuedRun(
            id = ++nextRunId,
            template = workflow,
            prompt = binding.promptInput.text?.toString().orEmpty(),
            imageUris = imageUris,
            turboMode = turboMode,
        )
        runQueue.addLast(run)
        historyVisible = true
        binding.historyGroup.visibility = View.VISIBLE
        setStatus(getString(R.string.queue_added, runQueue.size))
        updateHistory(binding)
        processRunQueue()
    }

    private fun processRunQueue() {
        if (runningRun != null) {
            updateQueueStatus()
            return
        }
        val next = runQueue.pollFirst() ?: return
        runningRun = next
        next.progressPercent = 0
        next.progressText = getString(R.string.status_queueing)
        updateQueueStatus()
        updateHistory()
        scope.launch {
            val result = runCatching {
                imageGenApp.comfyClient.runWorkflow(
                    template = next.template,
                    prompt = next.prompt,
                    imageUris = next.imageUris,
                    turboMode = next.turboMode,
                    onProgress = { message ->
                        mainHandler.post {
                            if (runningRun?.id == next.id) {
                                updateRunProgress(next, message)
                            }
                        }
                    },
                ).let { file -> withContext(Dispatchers.IO) { imageGenApp.generatedHistoryStore.remember(file) } }
            }
            if (runningRun?.id != next.id) return@launch
            result.onSuccess { historyFile ->
                currentOutput = historyFile
                next.progressPercent = 100
                next.progressText = getString(R.string.status_ready)
                updateOutput(historyFile, reveal = true)
                setStatus(if (runQueue.isEmpty()) getString(R.string.queue_done) else getString(R.string.queue_next, runQueue.size), UiTone.SUCCESS)
            }.onFailure {
                if (it is CancellationException) throw it
                setStatus(getString(R.string.queue_failed, it.message ?: it.javaClass.simpleName), UiTone.ERROR)
            }
            runningRun = null
            updateHistory()
            processRunQueue()
        }
    }

    private fun updateRunProgress(run: QueuedRun, message: String) {
        run.progressText = message
        progressPercent(message)?.let { run.progressPercent = it }
        val percent = if (run.progressPercent > 0) " ${run.progressPercent}%" else ""
        val waiting = if (runQueue.isEmpty()) "" else " · " + getString(R.string.queue_waiting_count, runQueue.size)
        setStatus("$message$percent$waiting")
        updateQueueList()
    }

    private fun progressPercent(message: String): Int? {
        val match = Regex("""(\d+)\s*/\s*(\d+)""").find(message) ?: return null
        val value = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
        val max = match.groupValues.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return ((value * 100f) / max).toInt().coerceIn(0, 100)
    }

    private fun setStatus(message: String, tone: UiTone = UiTone.NEUTRAL) {
        lastStatusText = message
        lastStatusTone = tone
        panelBinding?.statusText?.showStudioStatus(message, tone)
    }

    private fun restoreStatus(binding: ViewFloatingPanelBinding) {
        binding.statusText.showStudioStatus(lastStatusText ?: getString(R.string.status_ready), lastStatusTone)
        updateQueueList(binding)
    }

    private fun updateQueueStatus() {
        val running = runningRun
        when {
            running != null && runQueue.isNotEmpty() -> {
                setStatus(getString(R.string.queue_running_waiting, running.id, running.progressPercent, runQueue.size))
            }
            running != null -> {
                setStatus(getString(R.string.queue_running_percent, running.id, running.progressPercent))
            }
            runQueue.isNotEmpty() -> {
                setStatus(getString(R.string.queue_added, runQueue.size))
            }
        }
        updateQueueList()
    }

    private fun updateQueueList(panel: ViewFloatingPanelBinding? = panelBinding) {
        val binding = panel ?: return
        val entries = mutableListOf<QueuedRun>()
        runningRun?.let(entries::add)
        entries.addAll(runQueue.toList())
        binding.queueList.removeAllViews()
        binding.queueList.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        entries.forEach { run ->
            val row = queueRow(run, isRunning = runningRun?.id == run.id)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(8)
            }
            binding.queueList.addView(row, params)
        }
    }

    private fun queueRow(run: QueuedRun, isRunning: Boolean): View {
        val titleText = if (isRunning) {
            getString(R.string.queue_running_percent, run.id, run.progressPercent)
        } else {
            getString(R.string.queue_waiting_item, run.id)
        }
        val promptText = run.prompt.trim().ifBlank { run.template.summary.path }
        return LinearLayout(themedContext).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_status)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(TextView(themedContext).apply {
                text = titleText
                setTextColor(ContextCompat.getColor(this@FloatingComfyService, R.color.charcoal))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(themedContext).apply {
                text = promptText
                setTextColor(ContextCompat.getColor(this@FloatingComfyService, R.color.slate))
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(ProgressBar(themedContext, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = if (isRunning) run.progressPercent else 0
                isIndeterminate = isRunning && run.progressPercent == 0
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6),
            ).apply {
                topMargin = dp(6)
            })
        }
    }

    private fun translatePrompt() {
        val binding = panelBinding ?: return
        val original = binding.promptInput.text?.toString().orEmpty().trim()
        if (original.isBlank()) {
            setStatus(getString(R.string.translate_empty))
            return
        }
        if (!TranslateClient.hasChinese(original)) {
            setStatus(getString(R.string.translate_no_chinese))
            return
        }

        if (translating) return
        translating = true
        binding.translateButton.isEnabled = false
        setStatus(getString(R.string.status_translating))
        scope.launch {
            runCatching { imageGenApp.translateClient.zhToEn(original) }
                .onSuccess { translated ->
                    if (imageGenApp.settingsStore.lastPrompt.trim() == original) {
                        imageGenApp.settingsStore.lastPrompt = translated
                        panelBinding?.promptInput?.apply { setText(translated); setSelection(translated.length) }
                        setStatus(getString(R.string.status_translated), UiTone.SUCCESS)
                    } else setStatus(getString(R.string.translate_conflict))
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    setStatus(getString(R.string.translate_error, it.message ?: it.javaClass.simpleName), UiTone.ERROR)
                }
            translating = false
            panelBinding?.translateButton?.isEnabled = true
        }
    }

    private fun saveOutput() {
        val binding = panelBinding ?: return
        val file = currentOutput
        if (file == null) {
            setStatus(getString(R.string.status_no_output))
            return
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            setStatus(getString(R.string.legacy_save_permission), UiTone.ERROR)
            return
        }
        binding.saveOutputButton.isEnabled = false
        setStatus(getString(R.string.save_busy))
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { imageGenApp.imageStore.saveToGallery(file) } }
                .onSuccess { setStatus(getString(R.string.status_saved), UiTone.SUCCESS) }
                .onFailure {
                    if (it is CancellationException) throw it
                    setStatus(it.message ?: it.javaClass.simpleName, UiTone.ERROR)
                }
            panelBinding?.saveOutputButton?.isEnabled = true
        }
    }

    private fun shareOutput() {
        val binding = panelBinding ?: return
        val file = currentOutput
        if (file == null) {
            setStatus(getString(R.string.status_no_output))
            return
        }
        runCatching {
            startActivity(Intent.createChooser(imageGenApp.imageStore.shareIntent(file), getString(R.string.share_output)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            setStatus(it.message ?: it.javaClass.simpleName)
        }
    }

    private fun updateOutput(file: File?, reveal: Boolean = false) {
        val binding = panelBinding ?: return
        binding.outputLabel.visibility = if (file == null) View.GONE else View.VISIBLE
        if (file == null) {
            binding.outputPreview.visibility = View.GONE
            binding.outputActions.visibility = View.GONE
        } else {
            binding.outputPreview.visibility = View.VISIBLE
            binding.outputActions.visibility = View.VISIBLE
            binding.outputPreview.setImageURI(Uri.fromFile(file))
            if (reveal) binding.root.post { binding.root.smoothScrollTo(0, binding.outputLabel.top) }
        }
    }

    private fun toggleHistory() {
        val binding = panelBinding ?: return
        if (binding.historyGroup.visibility == View.VISIBLE) {
            binding.historyGroup.visibility = View.GONE
            historyVisible = false
        } else {
            updateHistory(binding)
            binding.historyGroup.visibility = View.VISIBLE
            historyVisible = true
        }
    }

    private fun updateHistory(panel: ViewFloatingPanelBinding? = panelBinding) {
        val binding = panel ?: return
        val images = imageGenApp.generatedHistoryStore.images().take(HISTORY_LIMIT)
        val hasQueue = runningRun != null || runQueue.isNotEmpty()
        updateQueueList(binding)
        binding.historyStrip.removeAllViews()
        binding.historyEmptyText.visibility = if (images.isEmpty() && !hasQueue) View.VISIBLE else View.GONE
        binding.historyScroll.visibility = if (images.isEmpty()) View.GONE else View.VISIBLE
        images.forEachIndexed { index, file ->
            val thumbnail = ImageView(themedContext).apply {
                setBackgroundResource(R.drawable.bg_preview)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = getString(R.string.history_image, index + 1)
                alpha = if (file == currentOutput) 1f else 0.76f
                setImageURI(Uri.fromFile(file))
                setOnClickListener {
                    currentOutput = file
                    updateOutput(file, reveal = true)
                    setStatus(getString(R.string.history_selected), UiTone.SUCCESS)
                    for (child in 0 until binding.historyStrip.childCount) {
                        binding.historyStrip.getChildAt(child).alpha = if (child == index) 1f else 0.76f
                    }
                }
            }
            val params = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                marginEnd = dp(8)
            }
            binding.historyStrip.addView(thumbnail, params)
        }
    }

    private fun openImagePicker(slotIndex: Int) {
        val intent = Intent(this, PickerProxyActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_SLOT_INDEX, slotIndex)
        removePanel()
        runCatching { startActivity(intent) }.onFailure {
            showPanel()
            setStatus(it.message ?: it.javaClass.simpleName, UiTone.ERROR)
        }
    }

    private fun removePanel() {
        panelBinding?.root?.let { runCatching { windowManager.removeView(it) } }
        panelBinding = null
        panelParams = null
    }

    private fun notification(): android.app.Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.floating_notification_title))
            .setContentText(getString(R.string.floating_notification_text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun imageSlotViews(binding: ViewFloatingPanelBinding): List<TextView> =
        listOf(binding.imageSlot1, binding.imageSlot2, binding.imageSlot3)

    private fun panelWidth(): Int {
        val maxWidth = resources.displayMetrics.widthPixels - dp(32)
        return minOf(resources.getDimensionPixelSize(R.dimen.floating_panel_width), maxWidth).coerceAtLeast(dp(180))
    }

    private fun panelX(anchorX: Int, panelWidth: Int): Int {
        val margin = dp(8)
        val maxX = (resources.displayMetrics.widthPixels - panelWidth - margin).coerceAtLeast(margin)
        return anchorX.coerceIn(margin, maxX)
    }

    private fun bubbleX(value: Int): Int = value.coerceIn(0, (resources.displayMetrics.widthPixels - dp(56)).coerceAtLeast(0))
    private fun bubbleY(value: Int): Int = value.coerceIn(dp(28), (resources.displayMetrics.heightPixels - dp(100)).coerceAtLeast(dp(28)))

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private val runningState = MutableStateFlow(false)
        val running = runningState.asStateFlow()

        const val ACTION_IMAGE_PICKED = "com.gujiu.imagegen.action.IMAGE_PICKED"
        const val EXTRA_SLOT_INDEX = "slot_index"
        const val EXTRA_IMAGE_URI = "image_uri"

        private const val CHANNEL_ID = "comfy_float"
        private const val NOTIFICATION_ID = 5028
        private const val HISTORY_LIMIT = 50
    }
}
