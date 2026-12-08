package app.kasm.inputmethod.association

import android.content.Context
import java.util.zip.GZIPInputStream

/**
 * 提交后的本地下一词联想：CyIME 的 LCCC-base 表（`context<TAB>candidate<TAB>count<TAB>total`）。
 * 只读、不联网；表随包分发，LCCC MIT / OpenSubtitles 许可见 assets/association。
 */
object AssociationEngine {
    private const val ASSET = "association/lccc-base-v1.bin"
    private const val MAX_PER_CONTEXT = 16

    private var rows: Map<String, List<Pair<String, Float>>>? = null
    private var loading = false

    @Synchronized
    fun warmUp(context: Context) {
        if (rows != null || loading) return
        loading = true
        Thread({
            try {
                val text = context.assets.open(ASSET).use { input ->
                    GZIPInputStream(input).bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
                val table = HashMap<String, MutableList<Pair<String, Float>>>()
                text.lineSequence().forEach { line ->
                    if (line.isBlank() || line.startsWith("#")) return@forEach
                    val fields = line.split('\t')
                    if (fields.size != 4) return@forEach
                    val count = fields[2].toIntOrNull() ?: return@forEach
                    val total = fields[3].toIntOrNull() ?: return@forEach
                    if (count <= 0 || total < count) return@forEach
                    val list = table.getOrPut(fields[0]) { mutableListOf() }
                    if (list.size < MAX_PER_CONTEXT) list += fields[1] to (count.toFloat() / total)
                }
                rows = table
            } catch (_: Throwable) {
                rows = emptyMap()
            } finally {
                loading = false
            }
        }, "kasm-association-load").start()
    }

    /**
     * [context] 是刚上屏的文字；取尾部 1–4 个汉字，最长上下文优先。
     * 返回最多 [topK] 个候选，不返回单个英文字母或纯标点。
     */
    fun predict(context: String, topK: Int = 3): List<String> {
        val table = rows ?: return emptyList()
        if (table.isEmpty() || topK <= 0) return emptyList()
        val tail = context.takeLastWhile(::isHan).takeLast(4)
        if (tail.isEmpty()) return emptyList()
        for (length in tail.length downTo 1) {
            val hit = table[tail.takeLast(length)] ?: continue
            return hit.asSequence()
                .map { it.first }
                .filter { candidate -> candidate.isNotEmpty() && candidate.all(::isHan) }
                .distinct()
                .take(topK)
                .toList()
        }
        return emptyList()
    }

    private fun isHan(character: Char): Boolean = character in '\u3400'..'\u9fff'
}
