package com.gujiu.pdf.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.gujiu.pdf.data.model.InkPoint
import com.gujiu.pdf.data.model.InkStroke
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class AnnotationTool {
    BROWSE,
    PEN,
    HIGHLIGHTER,
    ERASER,
}

class PdfPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val rendererLock = Any()
    private val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val scaleDetector = ScaleGestureDetector(context, ScaleListener())
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onDoubleTap(event: MotionEvent): Boolean {
            resetZoom()
            return true
        }

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            onChromeTapped?.invoke()
            return true
        }

        override fun onFling(
            start: MotionEvent?,
            end: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            if (userScale > BASE_SCALE_EPSILON) return false
            val first = start ?: return false
            val delta = SwipeNavigation.pageDelta(
                deltaX = end.x - first.x,
                deltaY = end.y - first.y,
                velocityX = velocityX,
                minimumDistance = SWIPE_DISTANCE_DP * resources.displayMetrics.density,
                minimumVelocity = SWIPE_VELOCITY_DP * resources.displayMetrics.density,
            ) ?: return false
            onPageSwipe?.invoke(delta)
            return true
        }
    })

    private var descriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var bitmap: Bitmap? = null
    private var renderJob: Job? = null
    private var strokes: List<InkStroke> = emptyList()
    private var draftPoints: MutableList<InkPoint>? = null
    private var erasePoints: MutableList<InkPoint>? = null
    private var eraserScreenX = -1f
    private var eraserScreenY = -1f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var userScale = 1f
    private var panX = 0f
    private var panY = 0f

    var pageIndex: Int = 0
        private set
    var pageCount: Int = 0
        private set
    var tool: AnnotationTool = AnnotationTool.BROWSE
        private set
    var inkColor: Int = Color.RED
    var inkWidth: Float = DEFAULT_INK_WIDTH
    var onStrokeCommitted: ((InkStroke) -> Unit)? = null
    var onEraseCommitted: ((Int, List<InkPoint>, Float) -> Unit)? = null
    var onPageRendered: ((Int, Int) -> Unit)? = null
    var onRenderStateChanged: ((Boolean) -> Unit)? = null
    var onPageSwipe: ((Int) -> Unit)? = null
    var onChromeTapped: (() -> Unit)? = null

    fun open(file: File) {
        closeDocument()
        descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(requireNotNull(descriptor))
        pageCount = renderer?.pageCount ?: 0
        pageIndex = 0
        post { renderPage(0) }
    }

    fun showPage(index: Int) {
        if (index !in 0 until pageCount || index == pageIndex && bitmap != null) return
        pageIndex = index
        resetZoom()
        renderPage(index)
    }

    fun setStrokes(value: List<InkStroke>) {
        strokes = value.toList()
        invalidate()
    }

    fun setTool(value: AnnotationTool) {
        tool = value
        draftPoints = null
        erasePoints = null
        eraserScreenX = -1f
        eraserScreenY = -1f
        invalidate()
    }

    fun resetZoom() {
        userScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    private fun renderPage(index: Int) {
        if (width <= 0 || height <= 0) return
        renderJob?.cancel()
        val targetWidth = width
        renderJob = scope.launch {
            onRenderStateChanged?.invoke(true)
            val rendered = runCatching {
                withContext(Dispatchers.IO) {
                    synchronized(rendererLock) {
                        val localRenderer = requireNotNull(renderer)
                        localRenderer.openPage(index).use { page ->
                            val ratio = page.height.toFloat() / page.width.toFloat()
                            var bitmapWidth = max(1, (targetWidth * RENDER_WIDTH_MULTIPLIER).toInt())
                            var bitmapHeight = max(1, (bitmapWidth * ratio).toInt())
                            val pixels = bitmapWidth.toLong() * bitmapHeight.toLong()
                            if (pixels > MAX_RENDER_PIXELS) {
                                val factor = sqrt(MAX_RENDER_PIXELS.toDouble() / pixels.toDouble())
                                bitmapWidth = max(1, (bitmapWidth * factor).toInt())
                                bitmapHeight = max(1, (bitmapHeight * factor).toInt())
                            }
                            Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888).also {
                                it.eraseColor(Color.WHITE)
                                val renderMatrix = Matrix().apply {
                                    setScale(
                                        bitmapWidth.toFloat() / page.width.toFloat(),
                                        bitmapHeight.toFloat() / page.height.toFloat(),
                                    )
                                }
                                page.render(it, null, renderMatrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            }
            rendered.onSuccess { newBitmap ->
                ensureActive()
                bitmap?.recycle()
                bitmap = newBitmap
                onPageRendered?.invoke(pageIndex, pageCount)
                invalidate()
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
            }
            onRenderStateChanged?.invoke(false)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (renderer != null && w > 0 && (w != oldw || h != oldh)) renderPage(pageIndex)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pageBitmap = bitmap ?: return
        canvas.save()
        canvas.translate(width / 2f + panX, height / 2f + panY)
        canvas.scale(userScale, userScale)
        canvas.translate(-pageBitmap.width / 2f, -pageBitmap.height / 2f)
        canvas.drawBitmap(pageBitmap, 0f, 0f, pagePaint)
        drawStrokes(canvas, pageBitmap)
        canvas.restore()
        if (tool == AnnotationTool.ERASER && eraserScreenX >= 0f) {
            inkPaint.color = Color.WHITE
            inkPaint.style = Paint.Style.FILL
            canvas.drawCircle(eraserScreenX, eraserScreenY, ERASER_SCREEN_RADIUS, inkPaint)
            inkPaint.style = Paint.Style.STROKE
            inkPaint.strokeWidth = 2f
            inkPaint.color = Color.DKGRAY
            canvas.drawCircle(eraserScreenX, eraserScreenY, ERASER_SCREEN_RADIUS, inkPaint)
        }
    }

    private fun drawStrokes(canvas: Canvas, pageBitmap: Bitmap) {
        strokes.asSequence().filter { it.page == pageIndex }.forEach { drawStroke(canvas, pageBitmap, it) }
        draftPoints?.takeIf { it.size > 1 }?.let { points ->
            drawStroke(
                canvas,
                pageBitmap,
                InkStroke(pageIndex, activeStrokeColor(), activeStrokeWidth(), points),
            )
        }
    }

    private fun drawStroke(canvas: Canvas, pageBitmap: Bitmap, stroke: InkStroke) {
        if (stroke.points.size < 2) return
        inkPaint.color = stroke.color
        inkPaint.strokeWidth = max(1f, stroke.width * pageBitmap.width)
        val path = Path()
        stroke.points.forEachIndexed { index, point ->
            val x = point.x * pageBitmap.width
            val y = point.y * pageBitmap.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, inkPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (tool == AnnotationTool.BROWSE) gestureDetector.onTouchEvent(event)

        if (event.pointerCount > 1 || scaleDetector.isInProgress) {
            draftPoints = null
            return true
        }

        return when (tool) {
            AnnotationTool.BROWSE -> handlePan(event)
            AnnotationTool.PEN, AnnotationTool.HIGHLIGHTER -> handleInk(event)
            AnnotationTool.ERASER -> handleErase(event)
        }
    }

    private fun handleInk(event: MotionEvent): Boolean {
        val point = screenToPage(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (point != null) draftPoints = mutableListOf(point)
            }
            MotionEvent.ACTION_MOVE -> point?.let { draftPoints?.add(it) }
            MotionEvent.ACTION_UP -> {
                point?.let { draftPoints?.add(it) }
                val completed = draftPoints
                draftPoints = null
                if (completed != null && completed.size > 1) {
                    onStrokeCommitted?.invoke(
                        InkStroke(
                            pageIndex,
                            activeStrokeColor(),
                            activeStrokeWidth(),
                            completed.toList(),
                        ),
                    )
                }
            }
            MotionEvent.ACTION_CANCEL -> draftPoints = null
        }
        invalidate()
        return true
    }

    private fun handleErase(event: MotionEvent): Boolean {
        eraserScreenX = event.x
        eraserScreenY = event.y
        val point = screenToPage(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> erasePoints = point?.let { mutableListOf(it) }
            MotionEvent.ACTION_MOVE -> point?.let { erasePoints?.add(it) }
            MotionEvent.ACTION_UP -> {
                point?.let { erasePoints?.add(it) }
                val completed = erasePoints.orEmpty().toList()
                erasePoints = null
                eraserScreenX = -1f
                eraserScreenY = -1f
                if (completed.isNotEmpty()) {
                    val pageBitmap = bitmap
                    val radius = if (pageBitmap == null) {
                        ERASER_NORMALIZED_RADIUS
                    } else {
                        (ERASER_SCREEN_RADIUS / (pageBitmap.width * userScale))
                            .coerceAtLeast(ERASER_NORMALIZED_RADIUS)
                    }
                    onEraseCommitted?.invoke(pageIndex, completed, radius)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                erasePoints = null
                eraserScreenX = -1f
                eraserScreenY = -1f
            }
        }
        invalidate()
        return true
    }

    private fun activeStrokeColor(): Int = when (tool) {
        AnnotationTool.HIGHLIGHTER -> Color.argb(
            HIGHLIGHTER_ALPHA,
            Color.red(inkColor),
            Color.green(inkColor),
            Color.blue(inkColor),
        )
        else -> Color.rgb(Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
    }

    private fun activeStrokeWidth(): Float = when (tool) {
        AnnotationTool.HIGHLIGHTER -> inkWidth * HIGHLIGHTER_WIDTH_MULTIPLIER
        else -> inkWidth
    }

    private fun handlePan(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (userScale > BASE_SCALE_EPSILON) {
                    panX += event.x - lastTouchX
                    panY += event.y - lastTouchY
                    clampPan()
                    invalidate()
                }
                lastTouchX = event.x
                lastTouchY = event.y
            }
        }
        return true
    }

    private fun screenToPage(x: Float, y: Float): InkPoint? {
        val pageBitmap = bitmap ?: return null
        val pageX = (x - width / 2f - panX) / userScale + pageBitmap.width / 2f
        val pageY = (y - height / 2f - panY) / userScale + pageBitmap.height / 2f
        if (pageX !in 0f..pageBitmap.width.toFloat() || pageY !in 0f..pageBitmap.height.toFloat()) return null
        return InkPoint(pageX / pageBitmap.width, pageY / pageBitmap.height)
    }

    private fun clampPan() {
        val pageBitmap = bitmap ?: return
        val maxX = max(0f, (pageBitmap.width * userScale - width) / 2f) + PAN_OVERSCROLL
        val maxY = max(0f, (pageBitmap.height * userScale - height) / 2f) + PAN_OVERSCROLL
        panX = panX.coerceIn(-maxX, maxX)
        panY = panY.coerceIn(-maxY, maxY)
    }

    fun closeDocument() {
        renderJob?.cancel()
        synchronized(rendererLock) {
            renderer?.close()
            renderer = null
            descriptor?.close()
            descriptor = null
        }
        bitmap?.recycle()
        bitmap = null
        pageCount = 0
    }

    override fun onDetachedFromWindow() {
        closeDocument()
        scope.cancel()
        super.onDetachedFromWindow()
    }

    private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val oldScale = userScale
            val newScale = (oldScale * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
            if (newScale == oldScale) return true
            val worldX = (detector.focusX - width / 2f - panX) / oldScale
            val worldY = (detector.focusY - height / 2f - panY) / oldScale
            userScale = newScale
            panX = detector.focusX - width / 2f - worldX * newScale
            panY = detector.focusY - height / 2f - worldY * newScale
            clampPan()
            invalidate()
            return true
        }
    }

    private companion object {
        const val RENDER_WIDTH_MULTIPLIER = 1.15f
        const val MAX_RENDER_PIXELS = 2_000_000L
        const val DEFAULT_INK_WIDTH = 0.0045f
        const val HIGHLIGHTER_WIDTH_MULTIPLIER = 4f
        const val HIGHLIGHTER_ALPHA = 86
        const val ERASER_SCREEN_RADIUS = 22f
        const val ERASER_NORMALIZED_RADIUS = 0.02f
        const val MIN_SCALE = 1f
        const val MAX_SCALE = 4f
        const val PAN_OVERSCROLL = 48f
        const val BASE_SCALE_EPSILON = 1.01f
        const val SWIPE_DISTANCE_DP = 72f
        const val SWIPE_VELOCITY_DP = 320f
    }
}
