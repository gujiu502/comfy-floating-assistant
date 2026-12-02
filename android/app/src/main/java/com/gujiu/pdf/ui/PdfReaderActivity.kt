package com.gujiu.pdf.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.lifecycle.lifecycleScope
import com.gujiu.pdf.R
import com.gujiu.pdf.data.files.AnnotationGeometry
import com.gujiu.pdf.data.files.AnnotationStore
import com.gujiu.pdf.data.model.InkStroke
import com.gujiu.pdf.databinding.ActivityPdfReaderBinding
import com.gujiu.pdf.gujiuApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.util.ArrayDeque

class PdfReaderActivity : AppCompatActivity() {
    private lateinit var binding: ActivityPdfReaderBinding
    private lateinit var annotationStore: AnnotationStore
    private val strokes = mutableListOf<InkStroke>()
    private val undoHistory = ArrayDeque<List<InkStroke>>()
    private val redoHistory = ArrayDeque<List<InkStroke>>()
    private var toolsExpanded = false
    private var chromeVisible = true
    private var lastRenderedPage: Int? = null
    private val hidePageIndicator = Runnable {
        binding.pageText.animate()
            .alpha(0f)
            .setDuration(PAGE_INDICATOR_FADE_MS)
            .withEndAction { binding.pageText.visibility = View.GONE }
            .start()
    }

    private val toolButtons: List<AppCompatImageButton>
        get() = listOf(binding.toolBrowse, binding.toolPen, binding.toolHighlighter, binding.toolEraser)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveMode()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding = ActivityPdfReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.backButton.setOnClickListener { finish() }
        binding.readerReturn.setOnClickListener { finish() }
        val file = intent.getStringExtra(EXTRA_FILE)?.let(::File)
        if (file == null || !file.exists() || !gujiuApp.localLibrary.isInLibrary(file)) {
            showOpenError(getString(R.string.unknown_error))
            return
        }

        annotationStore = AnnotationStore(file)
        binding.toolsButton.setOnClickListener { setToolsExpanded(!toolsExpanded) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (toolsExpanded) setToolsExpanded(false) else finish()
            }
        })
        configureAnnotationTools()
        configureReaderCallbacks()

        lifecycleScope.launch {
            strokes.addAll(annotationStore.load())
            binding.pdfView.setStrokes(strokes)
            updateHistoryButtons()
            runCatching { binding.pdfView.open(file) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    showOpenError(error.message ?: getString(R.string.unknown_error))
                }
        }
    }

    private fun showOpenError(detail: String) {
        binding.pdfView.visibility = View.GONE
        binding.progress.visibility = View.GONE
        binding.toolsButton.visibility = View.GONE
        binding.errorPanel.visibility = View.VISIBLE
        binding.readerError.text = getString(R.string.pdf_open_failed, detail)
    }

    private fun configureReaderCallbacks() {
        binding.pdfView.onPageSwipe = ::navigatePage
        binding.pdfView.onChromeTapped = { setChromeVisible(!chromeVisible) }
        binding.pdfView.onPageRendered = { page, count ->
            val pageChanged = lastRenderedPage != null && lastRenderedPage != page
            lastRenderedPage = page
            if (pageChanged) showPageIndicator(page, count)
            updateHistoryButtons()
        }
        binding.pdfView.onRenderStateChanged = { loading ->
            binding.progress.visibility = if (loading) View.VISIBLE else View.GONE
        }
        binding.pdfView.onStrokeCommitted = { stroke ->
            snapshotBeforeChange()
            strokes.add(stroke)
            annotationsChanged()
        }
        binding.pdfView.onEraseCommitted = { page, path, radius ->
            val remaining = strokes.filterNot { stroke ->
                stroke.page == page && AnnotationGeometry.intersectsEraser(stroke, path, radius)
            }
            if (remaining.size != strokes.size) {
                snapshotBeforeChange()
                strokes.clear()
                strokes.addAll(remaining)
                annotationsChanged()
            }
        }
    }

    private fun configureAnnotationTools() {
        binding.toolBrowse.setOnClickListener { selectTool(binding.toolBrowse, AnnotationTool.BROWSE) }
        binding.toolPen.setOnClickListener { selectTool(binding.toolPen, AnnotationTool.PEN) }
        binding.toolHighlighter.setOnClickListener { selectTool(binding.toolHighlighter, AnnotationTool.HIGHLIGHTER) }
        binding.toolEraser.setOnClickListener { selectTool(binding.toolEraser, AnnotationTool.ERASER) }
        binding.colorButton.setOnClickListener { showColorMenu() }
        binding.widthButton.setOnClickListener { showWidthMenu() }
        binding.undoButton.setOnClickListener { undo() }
        binding.redoButton.setOnClickListener { redo() }
        binding.clearPageButton.setOnClickListener { clearCurrentPage() }
        binding.fitPageButton.setOnClickListener { binding.pdfView.resetZoom() }
        binding.pdfView.inkColor = Color.RED
        binding.pdfView.inkWidth = MEDIUM_WIDTH
        binding.colorButton.imageTintList = ColorStateList.valueOf(Color.rgb(224, 49, 49))
        selectTool(binding.toolBrowse, AnnotationTool.BROWSE)
    }

    private fun selectTool(selected: AppCompatImageButton, tool: AnnotationTool) {
        toolButtons.forEach { it.isSelected = it === selected }
        binding.pdfView.setTool(tool)
    }

    private fun navigatePage(delta: Int) {
        val target = binding.pdfView.pageIndex + delta
        if (target in 0 until binding.pdfView.pageCount) binding.pdfView.showPage(target)
    }

    private fun showPageIndicator(page: Int, count: Int) {
        binding.pageText.removeCallbacks(hidePageIndicator)
        binding.pageText.animate().cancel()
        binding.pageText.text = getString(R.string.page_indicator, page + 1, count)
        binding.pageText.alpha = 1f
        binding.pageText.visibility = View.VISIBLE
        binding.pageText.postDelayed(hidePageIndicator, PAGE_INDICATOR_VISIBLE_MS)
    }

    private fun setToolsExpanded(expanded: Boolean) {
        toolsExpanded = expanded
        binding.toolsButton.contentDescription = getString(if (expanded) R.string.hide_tools else R.string.show_tools)
        binding.toolsButton.animate().rotation(if (expanded) 90f else 0f).setDuration(CONTROL_ANIMATION_MS).start()
        if (expanded) {
            binding.toolPanel.visibility = View.VISIBLE
            binding.toolPanel.alpha = 0f
            binding.toolPanel.translationY = 20f * resources.displayMetrics.density
            binding.toolPanel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(CONTROL_ANIMATION_MS)
                .start()
        } else {
            binding.toolPanel.animate()
                .alpha(0f)
                .translationY(20f * resources.displayMetrics.density)
                .setDuration(CONTROL_ANIMATION_MS)
                .withEndAction { binding.toolPanel.visibility = View.GONE }
                .start()
        }
    }

    private fun setChromeVisible(visible: Boolean) {
        chromeVisible = visible
        if (!visible && toolsExpanded) setToolsExpanded(false)
        animateChrome(binding.backButton, visible)
        animateChrome(binding.toolsButton, visible)
    }

    private fun animateChrome(view: View, visible: Boolean) {
        view.animate().cancel()
        if (visible) {
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(CONTROL_ANIMATION_MS).start()
        } else {
            view.animate()
                .alpha(0f)
                .setDuration(CONTROL_ANIMATION_MS)
                .withEndAction { view.visibility = View.GONE }
                .start()
        }
    }

    private fun showColorMenu() {
        PopupMenu(this, binding.colorButton).apply {
            menu.add(0, COLOR_BLACK, 0, R.string.color_black)
            menu.add(0, COLOR_RED, 1, R.string.color_red)
            menu.add(0, COLOR_BLUE, 2, R.string.color_blue)
            menu.add(0, COLOR_YELLOW, 3, R.string.color_yellow)
            setOnMenuItemClickListener { item ->
                val color = when (item.itemId) {
                    COLOR_BLACK -> Color.BLACK
                    COLOR_BLUE -> Color.rgb(0, 102, 204)
                    COLOR_YELLOW -> Color.rgb(245, 190, 40)
                    else -> Color.rgb(224, 49, 49)
                }
                binding.pdfView.inkColor = color
                binding.colorButton.imageTintList = ColorStateList.valueOf(color)
                true
            }
            setOnDismissListener { enterImmersiveMode() }
            show()
        }
    }

    private fun showWidthMenu() {
        PopupMenu(this, binding.widthButton).apply {
            menu.add(0, WIDTH_THIN, 0, R.string.width_thin)
            menu.add(0, WIDTH_MEDIUM, 1, R.string.width_medium)
            menu.add(0, WIDTH_THICK, 2, R.string.width_thick)
            setOnMenuItemClickListener { item ->
                binding.pdfView.inkWidth = when (item.itemId) {
                    WIDTH_THIN -> THIN_WIDTH
                    WIDTH_THICK -> THICK_WIDTH
                    else -> MEDIUM_WIDTH
                }
                true
            }
            setOnDismissListener { enterImmersiveMode() }
            show()
        }
    }

    private fun snapshotBeforeChange() {
        undoHistory.addLast(strokes.toList())
        while (undoHistory.size > MAX_HISTORY) undoHistory.removeFirst()
        redoHistory.clear()
    }

    private fun undo() {
        if (undoHistory.isEmpty()) return
        redoHistory.addLast(strokes.toList())
        restoreSnapshot(undoHistory.removeLast())
    }

    private fun redo() {
        if (redoHistory.isEmpty()) return
        undoHistory.addLast(strokes.toList())
        restoreSnapshot(redoHistory.removeLast())
    }

    private fun clearCurrentPage() {
        val page = binding.pdfView.pageIndex
        if (strokes.none { it.page == page }) return
        snapshotBeforeChange()
        strokes.removeAll { it.page == page }
        annotationsChanged()
        AppToast.show(this, getString(R.string.page_cleared))
    }

    private fun restoreSnapshot(snapshot: List<InkStroke>) {
        strokes.clear()
        strokes.addAll(snapshot)
        annotationsChanged()
    }

    private fun annotationsChanged() {
        binding.pdfView.setStrokes(strokes)
        updateHistoryButtons()
        saveAnnotations()
    }

    private fun updateHistoryButtons() {
        binding.undoButton.isEnabled = undoHistory.isNotEmpty()
        binding.redoButton.isEnabled = redoHistory.isNotEmpty()
        binding.clearPageButton.isEnabled = strokes.any { it.page == binding.pdfView.pageIndex }
    }

    private fun saveAnnotations() {
        val snapshot = strokes.toList()
        lifecycleScope.launch {
            runCatching { annotationStore.save(snapshot) }
                .onFailure { error ->
                    AppToast.show(
                        this@PdfReaderActivity,
                        getString(R.string.file_operation_failed, error.message ?: getString(R.string.unknown_error)),
                        long = true,
                    )
                }
        }
    }

    private fun enterImmersiveMode() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onDestroy() {
        binding.pageText.removeCallbacks(hidePageIndicator)
        binding.pdfView.closeDocument()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_FILE = "pdf_file"
        private const val MAX_HISTORY = 40
        private const val THIN_WIDTH = 0.0025f
        private const val MEDIUM_WIDTH = 0.0045f
        private const val THICK_WIDTH = 0.008f
        private const val COLOR_BLACK = 1
        private const val COLOR_RED = 2
        private const val COLOR_BLUE = 3
        private const val COLOR_YELLOW = 4
        private const val WIDTH_THIN = 11
        private const val WIDTH_MEDIUM = 12
        private const val WIDTH_THICK = 13
        private const val PAGE_INDICATOR_VISIBLE_MS = 3_000L
        private const val PAGE_INDICATOR_FADE_MS = 220L
        private const val CONTROL_ANIMATION_MS = 180L
    }
}
