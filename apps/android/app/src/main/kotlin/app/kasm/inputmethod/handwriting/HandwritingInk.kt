package app.kasm.inputmethod.handwriting

/**
 * 一轮手写笔迹。参考 msime 的做法把点数、笔数设上限，并维护一个 revision：
 * 新一笔开始时 revision 变化，迟到的识别结果据此丢弃。
 */
class HandwritingInk {
    private val strokes = mutableListOf<MutableList<InkPoint>>()
    private var current: MutableList<InkPoint>? = null
    private var revision = 0L

    fun begin(x: Float, y: Float, width: Int, height: Int): Boolean {
        if (current != null || strokes.size >= MAX_STROKES || width <= 0 || height <= 0) return false
        val point = bounded(x, y, width, height)
        current = mutableListOf(point)
        revision++
        return true
    }

    fun append(x: Float, y: Float, width: Int, height: Int): Boolean {
        val stroke = current ?: return false
        if (stroke.size >= MAX_POINTS) return false
        val point = bounded(x, y, width, height)
        val previous = stroke.last()
        if (kotlin.math.hypot(previous.x - point.x, previous.y - point.y) < 1f) return false
        stroke += point
        revision++
        return true
    }

    fun finish() {
        val stroke = current ?: return
        if (stroke.size > 1) strokes += stroke
        current = null
        revision++
    }

    fun cancel() {
        if (current == null) return
        current = null
        revision++
    }

    fun undo(): Boolean {
        if (current != null) {
            current = null
            revision++
            return true
        }
        if (strokes.isEmpty()) return false
        strokes.removeAt(strokes.lastIndex)
        revision++
        return true
    }

    fun clear() {
        if (strokes.isEmpty() && current == null) return
        strokes.clear()
        current = null
        revision++
    }

    fun hasInk(): Boolean = strokes.isNotEmpty() || current != null

    fun revision(): Long = revision

    fun strokes(): List<List<InkPoint>> {
        val result = ArrayList<List<InkPoint>>(strokes.size + if (current != null) 1 else 0)
        strokes.forEach { result += it.toList() }
        current?.let { result += it.toList() }
        return result
    }

    private fun bounded(x: Float, y: Float, width: Int, height: Int): InkPoint =
        InkPoint(x.coerceIn(0f, width.toFloat()), y.coerceIn(0f, height.toFloat()))

    private companion object {
        const val MAX_STROKES = 64
        const val MAX_POINTS = 512
    }
}
