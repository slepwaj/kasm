package app.kasm.inputmethod.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.kasm.inputmethod.R
import app.kasm.inputmethod.handwriting.HandwritingEngine
import app.kasm.inputmethod.handwriting.HandwritingInk
import app.kasm.inputmethod.handwriting.InkPoint
import app.kasm.inputmethod.keyboard.Haptics
import app.kasm.inputmethod.settings.Settings
import app.kasm.inputmethod.theme.CustomBackground
import app.kasm.inputmethod.theme.Palette

/**
 * 键盘内手写区，布局按 msime 的 Android 手写键盘：
 * 上方候选行（默认叠写时不出）、中间整行书写卡、底栏「键盘 / ， / 空格 / 。 / 重写 / ⌫ / 回车」。
 *
 * 识别仍是 KASM 的 ochwpro，但笔迹、撤销、迟到结果丢弃和默认叠写上屏都按 msime 的流程。
 */
@SuppressLint("ViewConstructor")
class HandwritingPanel(
    context: Context,
    private val palette: Palette,
    private val actions: PanelActions,
    private val autoCommit: Boolean,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val canvasView = InkCanvas(context)
    private val candidates = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), 0, dp(6), 0)
    }
    private val resultScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        setBackgroundColor(palette.surface)
        setPadding(dp(8), 0, dp(8), 0)
        addView(candidates, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        visibility = View.GONE
    }
    private var generation = 0
    private val handler = Handler(Looper.getMainLooper())

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        addView(resultScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(56)))
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(buildActionRow(), LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        clearCandidates()
        showHint(context.getString(R.string.handwriting_hint))
        canvasView.onStrokeStarted = {
            handler.removeCallbacksAndMessages(null)
            clearCandidates()
            showHint(context.getString(R.string.handwriting_writing))
        }
        canvasView.onStrokeFinished = {
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({ recognize() }, RECOGNIZE_DELAY_MS)
        }
        HandwritingEngine.warmUp(context)
    }

    private fun buildActionRow(): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(3), dp(3), dp(3), dp(3))
        fun addKey(text: String, weight: Float, click: () -> Unit) {
            addView(actionKey(text, click), LayoutParams(0, LayoutParams.MATCH_PARENT, weight))
        }
        addKey(context.getString(R.string.handwriting_back), 1.2f) { actions.closePanel() }
        addKey("，", 0.9f) { commit("，") }
        addKey(context.getString(R.string.handwriting_space), 2.4f) { commit(" ") }
        addKey("。", 0.9f) { commit("。") }
        addKey(context.getString(R.string.handwriting_rewrite), 1.5f) {
            canvasView.clear()
            clearCandidates()
            showHint(context.getString(R.string.handwriting_hint))
        }
        addKey("\u232B", 1.2f) {
            if (canvasView.hasInk()) {
                canvasView.undo()
                clearCandidates()
                showHint(
                    if (canvasView.hasInk()) context.getString(R.string.handwriting_writing)
                    else context.getString(R.string.handwriting_hint),
                )
            } else {
                actions.deleteBackward()
            }
        }
        addKey("\u23CE", 1.4f) { actions.enter() }
    }

    private fun actionKey(text: String, click: () -> Unit): TextView =
        label(context, text, 14f, palette.text).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(palette.functionalKey)
            setOnClickListener { Haptics.tap(context); click() }
        }

    private fun commit(text: String) {
        Haptics.tap(context)
        actions.commitText(text)
    }

    private fun recognize() {
        val strokes = canvasView.strokes()
        if (strokes.isEmpty()) return
        val revision = canvasView.revision()
        generation += 1
        val request = generation
        showHint(context.getString(R.string.handwriting_recognizing))
        Thread({
            val result = HandwritingEngine.recognize(context, strokes)
            handler.post {
                if (request != generation || revision != canvasView.revision() || !isAttachedToWindow) {
                    return@post
                }
                onRecognized(result)
            }
        }, "kasm-handwriting").start()
    }

    private fun onRecognized(values: List<String>) {
        clearCandidates()
        if (values.isEmpty()) {
            showHint(context.getString(R.string.handwriting_unavailable))
            return
        }
        if (autoCommit) {
            // msime 默认「叠写」：首选直接上屏，画布清空，状态提示已上屏的字。
            val first = values.first()
            actions.commitText(first)
            canvasView.clear()
            showHint(context.getString(R.string.handwriting_committed, first))
            handler.postDelayed({
                if (!canvasView.hasInk()) showHint(context.getString(R.string.handwriting_hint))
            }, COMMITTED_NOTICE_MS)
            return
        }
        showHint("")
        resultScroll.visibility = View.VISIBLE
        values.forEachIndexed { index, value ->
            val button = label(context, value, 24f, palette.text).apply {
                gravity = Gravity.CENTER
                minWidth = dp(58)
                setPadding(dp(12), 0, dp(12), 0)
                setOnClickListener {
                    Haptics.tap(context)
                    actions.commitText(value)
                    canvasView.clear()
                    clearCandidates()
                    showHint(context.getString(R.string.handwriting_hint))
                }
            }
            candidates.addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            if (index == 0) button.setTextColor(palette.brand)
        }
    }

    private fun clearCandidates() {
        candidates.removeAllViews()
        resultScroll.visibility = View.GONE
    }

    private fun showHint(text: String) {
        canvasView.showHint(text)
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    private fun label(context: Context, text: String, sp: Float, color: Int, bold: Boolean = false) =
        TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

    private inner class InkCanvas(context: Context) : View(context) {
        private val ink = HandwritingInk()
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.text
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.faint
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.TRANSPARENT
            style = Paint.Style.FILL
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.gloss
            textSize = 13f * density
            textAlign = Paint.Align.CENTER
        }
        private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val backgroundSource = Rect()
        private val backgroundDestination = RectF()
        private val backgroundBitmap = CustomBackground.load(context, Settings.KEY_KEYBOARD_BACKGROUND)
        private val grid = RectF()
        private val path = Path()
        private var lastWidth = 0
        private var lastHeight = 0
        private var hint = ""
        var onStrokeStarted: (() -> Unit)? = null
        var onStrokeFinished: (() -> Unit)? = null

        fun strokes(): List<List<InkPoint>> = ink.strokes()
        fun revision(): Long = ink.revision()
        fun hasInk(): Boolean = ink.hasInk()

        fun showHint(value: String) {
            hint = value
            invalidate()
        }

        fun undo() {
            ink.undo()
            invalidate()
        }

        fun clear() {
            ink.clear()
            invalidate()
        }

        override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
            super.onSizeChanged(width, height, oldWidth, oldHeight)
            // 候选行出现/隐藏会让画布变高变矮，不能因此清掉刚写的笔迹。
            lastWidth = width
            lastHeight = height
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // 透明手写层：优先铺用户给键盘选的背景图；没有图就完全透明。
            backgroundBitmap?.let { bitmap ->
                if (width > 0 && height > 0) {
                    val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                    val sourceWidth = (width / scale).coerceAtMost(bitmap.width.toFloat())
                    val sourceHeight = (height / scale).coerceAtMost(bitmap.height.toFloat())
                    val left = (bitmap.width - sourceWidth) / 2f
                    val top = (bitmap.height - sourceHeight) / 2f
                    backgroundSource.set(left.toInt(), top.toInt(), (left + sourceWidth).toInt(), (top + sourceHeight).toInt())
                    backgroundDestination.set(0f, 0f, width.toFloat(), height.toFloat())
                    canvas.drawBitmap(bitmap, backgroundSource, backgroundDestination, backgroundPaint)
                }
            }
            // 不画卡片、不画辅助线、不画中心提示，只留笔迹。
            grid.set(0f, 0f, width.toFloat(), height.toFloat())
            for (points in ink.strokes()) {
                if (points.isEmpty()) continue
                path.rewind()
                path.moveTo(points[0].x, points[0].y)
                for (point in points.drop(1)) path.lineTo(point.x, point.y)
                if (points.size == 1) canvas.drawPoint(points[0].x, points[0].y, stroke)
                else canvas.drawPath(path, stroke)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (lastWidth <= 0 || lastHeight <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!ink.begin(event.x, event.y, lastWidth, lastHeight)) return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onStrokeStarted?.invoke()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until event.historySize) {
                        ink.append(event.getHistoricalX(i), event.getHistoricalY(i), lastWidth, lastHeight)
                    }
                    ink.append(event.x, event.y, lastWidth, lastHeight)
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    ink.append(event.x, event.y, lastWidth, lastHeight)
                    ink.finish()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    onStrokeFinished?.invoke()
                }
                MotionEvent.ACTION_CANCEL -> {
                    ink.cancel()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                }
            }
            return true
        }
    }

    private companion object {
        const val RECOGNIZE_DELAY_MS = 550L
        const val COMMITTED_NOTICE_MS = 1200L
    }
}
