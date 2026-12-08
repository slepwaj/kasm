package app.kasm.inputmethod.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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
import app.kasm.inputmethod.handwriting.InkPoint
import app.kasm.inputmethod.keyboard.Haptics
import app.kasm.inputmethod.theme.Palette

/**
 * 键盘内手写板：画布收笔迹，停笔后交给本机 ochwpro 识别，候选点选后走现有上屏入口。
 * 不接管拼音输入；返回键/左上角回到键盘。
 */
@SuppressLint("ViewConstructor")
class HandwritingPanel(
    context: Context,
    private val palette: Palette,
    private val actions: PanelActions,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val headerHeight = 54f * density
    private val canvasView = InkCanvas(context)
    private val status = label(context, "", 13f, palette.gloss)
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
        // 候选放在画布上方，和普通候选条同一个位置；没识别结果时让出空间给画布。
        addView(resultScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(62)))
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, dp(28)))
        clearCandidates()
        showStatus(context.getString(R.string.handwriting_hint))
        HandwritingEngine.warmUp(context)
    }

    private fun buildHeader(): View = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        addView(label(context, "‹", 30f, palette.text).apply {
            gravity = Gravity.CENTER
            setOnClickListener { actions.closePanel() }
        }, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        addView(label(context, context.getString(R.string.handwriting_title), 17f, palette.text, bold = true).apply {
            gravity = Gravity.CENTER
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(label(context, context.getString(R.string.handwriting_clear), 14f, palette.brand).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                canvasView.clear()
                clearCandidates()
                showStatus(context.getString(R.string.handwriting_hint))
            }
        }, LayoutParams(dp(64), LayoutParams.MATCH_PARENT))
    }

    private fun recognize() {
        val strokes = canvasView.strokes()
        if (strokes.isEmpty()) return
        generation += 1
        val request = generation
        showStatus(context.getString(R.string.handwriting_recognizing))
        Thread({
            val result = HandwritingEngine.recognize(context, strokes)
            handler.post {
                if (request != generation || !isAttachedToWindow) return@post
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
        // 识别成功后清掉这一轮笔迹，下一笔从空白开始；候选仍留在上面供点选。
        canvasView.clear()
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
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.text
            style = Paint.Style.STROKE
            strokeWidth = 7f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.faint
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        private val grid = RectF()
        private val path = Path()
        private val all = mutableListOf<MutableList<InkPoint>>()

        /** 已完成的笔迹 + 当前笔；识别时取 completed()+current。 */
        fun strokes(): List<List<InkPoint>> {
            val completed = all.map { it.toList() }
            val active = if (current.isNotEmpty()) listOf(current.toList()) else emptyList()
            return completed + active
        }

        private var current = mutableListOf<InkPoint>()

        fun clear() {
            all.clear()
            current = mutableListOf()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            grid.set(dp(8).toFloat(), dp(8).toFloat(), width - dp(8).toFloat(), height - dp(8).toFloat())
            canvas.drawRoundRect(grid, dp(14).toFloat(), dp(14).toFloat(), guide)
            for (stroke in all + listOf(current)) {
                if (stroke.isEmpty()) continue
                path.rewind()
                path.moveTo(stroke[0].x, stroke[0].y)
                for (point in stroke.drop(1)) path.lineTo(point.x, point.y)
                if (stroke.size == 1) canvas.drawPoint(stroke[0].x, stroke[0].y, ink)
                else canvas.drawPath(path, ink)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    current = mutableListOf(InkPoint(event.x, event.y))
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until event.historySize) {
                        current.add(InkPoint(event.getHistoricalX(i), event.getHistoricalY(i)))
                    }
                    current.add(InkPoint(event.x, event.y))
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (current.isNotEmpty()) {
                        current.add(InkPoint(event.x, event.y))
                        all.add(current)
                        current = mutableListOf()
                        invalidate()
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            handler.removeCallbacksAndMessages(null)
                            handler.postDelayed({ recognize() }, 550L)
                        }
                    }
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return true
        }
    }
}
