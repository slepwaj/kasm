package app.kasm.inputmethod.handwriting

import android.content.Context
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 一笔手写点；坐标是画布像素。 */
data class InkPoint(val x: Float, val y: Float)

/**
 * 本机手写识别：ochwpro ONNX（和 CyIME 使用的同一模型）+ char_index.json。
 *
 * 输入是 200×5 的笔迹序列（x、y、dx、dy、抬笔位），另加 200 位 mask；
 * 模型只在后台加载一次，识别不在主线程跑。默认完全离线。
 */
object HandwritingEngine {
    private const val FIXED_LEN = 200
    private const val FEATURE_DIM = 5
    private const val MODEL_DIR = "handwriting"
    private const val MODEL_ASSET = "handwriting/ochwpro.onnx"
    private const val CHARS_ASSET = "handwriting/char_index.json"

    private val lock = Any()
    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var chars: List<String> = emptyList()

    @Volatile
    var lastError: String? = null
        private set

    val ready: Boolean get() = session != null

    /** 后台预热；模型读失败只记错误，键盘照常可用。 */
    fun warmUp(context: Context) {
        if (ready) return
        Thread({ ensure(context.applicationContext) }, "kasm-handwriting-load").start()
    }

    /** 在调用线程识别；调用方负责放到后台线程。 */
    fun recognize(context: Context, strokes: List<List<InkPoint>>, topK: Int = 8): List<String> {
        if (!ensure(context.applicationContext) || strokes.isEmpty()) return emptyList()
        return try {
            val simplified = simplify(strokes)
            if (simplified.isEmpty()) return emptyList()
            val (values, length) = sequence(simplified)
            val localEnvironment = environment ?: return emptyList()
            val localSession = session ?: return emptyList()

            val data = OnnxTensor.createTensor(
                localEnvironment,
                FloatBuffer.wrap(values),
                longArrayOf(1, FIXED_LEN.toLong(), FEATURE_DIM.toLong()),
            )
            val mask = OnnxTensor.createTensor(
                localEnvironment,
                maskBuffer(length),
                longArrayOf(1, FIXED_LEN.toLong()),
                OnnxJavaType.BOOL,
            )
            data.use { dataTensor ->
                mask.use { maskTensor ->
                    val names = localSession.inputNames.toList()
                    val inputs = mutableMapOf<String, OnnxTensor>()
                    for (name in names) {
                        val type = (localSession.inputInfo[name]?.info as? TensorInfo)?.type
                        if (type == OnnxJavaType.BOOL) inputs[name] = maskTensor else inputs[name] = dataTensor
                    }
                    localSession.run(inputs).use { result ->
                        val output = result.get(0) as? OnnxTensor ?: return emptyList()
                        val buffer = output.floatBuffer
                        val scores = FloatArray(buffer.remaining())
                        buffer.get(scores)
                        decodeTop(scores, output.info.shape.last().toInt(), topK)
                    }
                }
            }
        } catch (error: Throwable) {
            lastError = error.message
            emptyList()
        }
    }

    private fun ensure(context: Context): Boolean {
        if (ready) return true
        synchronized(lock) {
            if (ready) return true
            return try {
                val directory = File(context.filesDir, MODEL_DIR).apply { mkdirs() }
                val model = File(directory, "ochwpro.onnx")
                val labels = File(directory, "char_index.json")
                copyIfMissing(context, MODEL_ASSET, model)
                copyIfMissing(context, CHARS_ASSET, labels)
                chars = readChars(labels)
                val env = OrtEnvironment.getEnvironment()
                environment = env
                session = env.createSession(model.absolutePath, OrtSession.SessionOptions())
                lastError = null
                true
            } catch (error: Throwable) {
                lastError = error.message
                session = null
                false
            }
        }
    }

    private fun copyIfMissing(context: Context, asset: String, target: File) {
        if (target.isFile && target.length() > 0) return
        context.assets.open(asset).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun readChars(file: File): List<String> {
        val json = JSONObject(file.readText().trimStart('\uFEFF'))
        val array: JSONArray = when {
            json.has("chars") -> json.getJSONArray("chars")
            json.has("labels") -> json.getJSONArray("labels")
            else -> {
                val indexed = json.keys().asSequence().map { it to json.getInt(it) }.sortedBy { it.second }
                return indexed.toList().map { it.first }
            }
        }
        return (0 until array.length()).map { array.optString(it, "") }
    }

    /** 和 CyIME 的训练输入一致：普通笔迹每笔均匀取 8 点。 */
    private fun simplify(strokes: List<List<InkPoint>>): List<List<InkPoint>> = strokes.mapNotNull { stroke ->
        if (stroke.isEmpty()) return@mapNotNull null
        if (stroke.size <= 8) stroke else {
            val step = (stroke.size - 1).toFloat() / 7f
            (0..7).map { i -> stroke[(i * step).roundToInt().coerceIn(0, stroke.lastIndex)] }
        }
    }.filter { it.isNotEmpty() }

    private fun sequence(strokes: List<List<InkPoint>>): Pair<FloatArray, Int> {
        val points = mutableListOf<InkPoint>()
        val penDown = mutableListOf<Int>()
        strokes.forEach { stroke ->
            stroke.forEach { points += it; penDown += 1 }
            if (penDown.isNotEmpty()) penDown[penDown.lastIndex] = 0
        }
        val output = FloatArray(FIXED_LEN * FEATURE_DIM)
        if (points.isEmpty()) return output to 0
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val rangeX = max(maxX - minX, 1f)
        val rangeY = max(maxY - minY, 1f)
        val length = min(points.size, FIXED_LEN)
        for (i in 0 until length) {
            val point = points[i]
            val previous = points.getOrNull(i - 1) ?: point
            val base = i * FEATURE_DIM
            output[base] = (point.x - minX) / rangeX
            output[base + 1] = (point.y - minY) / rangeY
            output[base + 2] = (point.x - previous.x) / rangeX
            output[base + 3] = (point.y - previous.y) / rangeY
            output[base + 4] = penDown[i].toFloat()
        }
        return output to length
    }

    private fun maskBuffer(length: Int): ByteBuffer =
        ByteBuffer.allocateDirect(FIXED_LEN).order(ByteOrder.nativeOrder()).apply {
            for (i in 0 until FIXED_LEN) put(if (i < length) 1 else 0)
            rewind()
        }

    private fun decodeTop(values: FloatArray, vocabulary: Int, topK: Int): List<String> {
        if (vocabulary <= 0 || values.size < vocabulary || chars.isEmpty()) return emptyList()
        val offset = values.size - vocabulary
        var maximum = values[offset]
        for (i in 1 until vocabulary) maximum = max(maximum, values[offset + i])
        val probabilities = FloatArray(vocabulary)
        var sum = 0f
        for (i in 0 until vocabulary) {
            probabilities[i] = exp((values[offset + i] - maximum).toDouble()).toFloat()
            sum += probabilities[i]
        }
        if (sum <= 0f) return emptyList()
        return (0 until vocabulary)
            .sortedByDescending { probabilities[it] }
            .take(topK.coerceAtMost(32))
            .mapNotNull { index -> chars.getOrNull(index)?.takeIf { it.isNotEmpty() } }
            .distinct()
    }
}
