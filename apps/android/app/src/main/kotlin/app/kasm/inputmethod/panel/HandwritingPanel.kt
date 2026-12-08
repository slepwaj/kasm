package app.kasm.inputmethod.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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
import app.kasm.inputmethod.theme.Palette

/**
 * 键盘内手写板：画布收笔迹，停笔后交给本机 ochwpro 识别，候选点选后走现有上屏入口。
 * 笔迹参考 msime：笔数/点数有上限、revision 丢弃迟到结果、支持撤销和十字辅助线。
 */
@SuppressLint("ViewConstructor")
class HandwritingPanel(
    context: Context,
    private val palette: Palette,
    private val actions: PanelActions,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val headerHeight = 48f * density
    private val canvasView = InkCanvas(context)
    private val status = label(context, "", 12f, palette.gloss)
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
        setBackgroundColor(palette.board)
        addView(buildHeader(), LayoutParams(LayoutParams.MATCH_PARENT, headerHeight.toInt()))
        // 候选放在画布上方，和普通候选条同一位置；没识别结果时让出空间给画布。
        addView(resultScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(60)))
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        clearCandidates()
        showStatus(context.getString(R.string.handwriting_hint))
        canvasView.onStrokeStarted = {
            handler.removeCallbacksAndMessages(null)
            clearCandidates()
            showStatus(context.getString(R.string.handwriting_writing))
        }
        canvasView.onStrokeFinished = {
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({ recognize() }, RECOGNIZE_DELAY_MS)
        }
        HandwritingEngine.warmUp(context)
    }

    private fun buildHeader(): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        addView(label(context, "\u2039", 28f, palette.text).apply {
            gravity = Gravity.CENTER
            setOnClickListener { actions.closePanel() }
        }, LayoutParams(dp(42), LayoutParams.MATCH_PARENT))
        addView(label(context, context.getString(R.string.handwriting_title), 16f, palette.text, bold = true).apply {
            gravity = Gravity.CENTER
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(label(context, context.getString(R.string.handwriting_undo), 13f, palette.brand).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                canvasView.undo()
                clearCandidates()
                showStatus(
                    if (canvasView.hasInk()) context.getString(R.string.handwriting_writing)
                    else context.getString(R.string.handwriting_hint),
                )
            }
        }, LayoutParams(dp(56), LayoutParams.MATCH_PARENT))
        addView(label(context, context.getString(R.string.handwriting_clear), 13f, palette.brand).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                canvasView.clear()
                clearCandidates()
                showStatus(context.getString(R.string.handwriting_hint))
            }
        }, LayoutParams(dp(56), LayoutParams.MATCH_PARENT))
    }

    private fun recognize() {
        val strokes = canvasView.strokes()
        if (strokes.isEmpty()) return
        val revision = canvasView.revision()
        generation += 1
        val request = generation
        showStatus(context.getString(R.string.handwriting_recognizing))
        Thread({
            val result = HandwritingEngine.recognize(context, strokes)
            handler.post {
                if (request != generation || revision != canvasView.revision() || !isAttachedToWindow) {
                    return@post
                }
                showCandidates(result)
            }
        }, "kasm-handwriting").start()
    }

    private fun showCandidates(values: List<String>) {
        clearCandidates()
        if (values.isEmpty()) {
            showStatus(context.getString(R.string.handwriting_unavailable))
            return
        }
        showStatus("")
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
                    showStatus(context.getString(R.string.handwriting_hint))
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

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.INVISIBLE else View.VISIBLE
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
            color = palette.surface
            style = Paint.Style.FILL
        }
        private val grid = RectF()
        private val path = Path()
        private var lastWidth = 0
        private var lastHeight = 0
        var onStrokeStarted: (() -> Unit)? = null
        var onStrokeFinished: (() -> Unit)? = null

        fun strokes(): List<List<InkPoint>> = ink.strokes()
        fun revision(): Long = ink.revision()
        fun hasInk(): Boolean = ink.hasInk()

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
            // 候选行出现/隐藏会让画布变高变矮，不能因此清掉刚写的笔迹；只更新笔迹边界。
            lastWidth = width
            lastHeight = height
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            grid.set(dp(6).toFloat(), dp(6).toFloat(), width - dp(6).toFloat(), height - dp(6).toFloat())
            val radius = dp(12).toFloat()
            canvas.drawRoundRect(grid, radius, radius, card)
            guide.color = palette.faint
            canvas.drawRoundRect(grid, radius, radius, guide)
            // 十字辅助线，和 msime 的手写卡一致；只做提示，不限制书写。
            val cx = grid.centerX()
            val cy = grid.centerY()
            canvas.drawLine(cx, grid.top, cx, grid.bottom, guide)
            canvas.drawLine(grid.left, cy, grid.right, cy, guide)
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
                        ink.append(
                            event.getHistoricalX(i),
                            event.getHistoricalY(i),
                            lastWidth,
                            lastHeight,
                        )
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
    }
}
