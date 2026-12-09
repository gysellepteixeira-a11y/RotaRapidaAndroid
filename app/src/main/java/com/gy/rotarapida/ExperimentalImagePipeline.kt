package com.gy.rotarapida

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognizer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal data class ExperimentalImageResult(
    val route: RouteResult?, val reason: String, val geometryMs: Long, val ocrMs: Long
)

/** The V85.25 image path. It owns only crops it creates; the caller retains its input bitmap. */
internal class ExperimentalImagePipeline(private val recognizer: TextRecognizer) {
    private companion object {
        val geometryWorker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "v8525-image-geometry").apply { isDaemon = true }
        }
        val mainHandler = Handler(Looper.getMainLooper())
    }

    private val exactCode = Regex("""([A-Z])\s*[-‐‑–]?\s*([0-9]{2})""")

    fun run(bitmap: Bitmap, callback: (ExperimentalImageResult) -> Unit) {
        geometryWorker.execute { runWorker(bitmap, callback) }
    }

    private fun runWorker(bitmap: Bitmap, callback: (ExperimentalImageResult) -> Unit) {
        val owned = Collections.newSetFromMap(IdentityHashMap<Bitmap, Boolean>())
        var geometryMs = 0L
        var ocrMs = 0L
        fun own(bitmap: Bitmap): Bitmap { owned.add(bitmap); return bitmap }
        fun finish(route: RouteResult?, reason: String) {
            owned.forEach { if (!it.isRecycled) it.recycle() }
            val result = ExperimentalImageResult(route, reason, geometryMs, ocrMs)
            mainHandler.post { callback(result) }
        }
        try {
            if (bitmap.isRecycled || bitmap.width < 200 || bitmap.height < 45 ||
                bitmap.width.toLong() * bitmap.height > 3_500_000L) {
                finish(null, "DIMENSOES")
                return
            }
            val geometryStart = SystemClock.elapsedRealtime()
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val raster = Raster(bitmap.width, bitmap.height, pixels)
            val grid = try {
                geometry(raster, Arm.B)
            } catch (e: Unproven) {
                geometryMs += SystemClock.elapsedRealtime() - geometryStart
                finish(null, e.reason)
                return
            } catch (_: Exception) {
                geometryMs += SystemClock.elapsedRealtime() - geometryStart
                finish(null, "GEOMETRIA_ERRO")
                return
            }
            geometryMs += SystemClock.elapsedRealtime() - geometryStart

            val namesBitmap = own(Bitmap.createBitmap(
                bitmap, grid.left, grid.top, grid.right - grid.left, bitmap.height - grid.top
            ))
            val namesStart = SystemClock.elapsedRealtime()
            recognizer.process(InputImage.fromBitmap(namesBitmap, 0))
                .addOnSuccessListener { namesText ->
                    ocrMs += SystemClock.elapsedRealtime() - namesStart
                    if (bitmap.isRecycled || namesBitmap.isRecycled) {
                        finish(null, "BITMAP_INDISPONIVEL")
                        return@addOnSuccessListener
                    }
                    val reading = reading(namesText)
                    val hit = bestHit(reading)
                    if (hit == null) {
                        finish(null, "BAIRRO_NAO_RECONHECIDO")
                        return@addOnSuccessListener
                    }
                    val centerY = grid.top + hit.y
                    val timing = Timing()
                    val row = try { cell(raster, grid, centerY, timing) } catch (_: Exception) { null }
                    if (row == null || !rowMatches(reading, grid.top, row, hit)) {
                        finish(null, "LINHA_AMBIGUA")
                        return@addOnSuccessListener
                    }
                    if (row.left < 0 || row.top < 0 || row.right > bitmap.width ||
                        row.bottom > bitmap.height || row.right <= row.left || row.bottom <= row.top) {
                        finish(null, "RECORTE_INVALIDO")
                        return@addOnSuccessListener
                    }

                    try {
                        val slice = own(Bitmap.createBitmap(bitmap, row.left, row.top,
                            row.right - row.left, row.bottom - row.top))
                        val scale = minOf(3.8f, (850f / slice.width).coerceAtLeast(1f))
                        val enlarged = if (scale > 1.05f) own(Bitmap.createScaledBitmap(
                            slice, (slice.width * scale).toInt().coerceAtLeast(1),
                            (slice.height * scale).toInt().coerceAtLeast(1), true
                        )) else slice
                        val padded = own(Bitmap.createBitmap(
                            enlarged.width + 2 * PADDING, enlarged.height + 2 * PADDING,
                            Bitmap.Config.ARGB_8888
                        ).also { out ->
                            Canvas(out).apply {
                                drawColor(Color.WHITE)
                                drawBitmap(enlarged, null, Rect(PADDING, PADDING,
                                    PADDING + enlarged.width, PADDING + enlarged.height), null)
                            }
                        })
                        val cageStart = SystemClock.elapsedRealtime()
                        recognizer.process(InputImage.fromBitmap(padded, 0))
                            .addOnSuccessListener { cageText ->
                                ocrMs += SystemClock.elapsedRealtime() - cageStart
                                try {
                                    val lines = cageText.textBlocks.flatMap { it.lines }
                                    if (lines.size != 1) {
                                        finish(null, "GAIOLA_AMBIGUA")
                                        return@addOnSuccessListener
                                    }
                                    val match = exactCode.matchEntire(lines.single().text.trim().uppercase())
                                    if (match == null) {
                                        finish(null, "GAIOLA_INVALIDA")
                                        return@addOnSuccessListener
                                    }
                                    val elements = lines.single().elements
                                    if (elements.isEmpty() || elements.any { it.boundingBox == null }) {
                                        finish(null, "SEM_CAIXAS_DA_GAIOLA")
                                        return@addOnSuccessListener
                                    }
                                    val sx = enlarged.width.toDouble() / slice.width
                                    val sy = enlarged.height.toDouble() / slice.height
                                    val boxes = elements.map { element ->
                                        val b = requireNotNull(element.boundingBox)
                                        Box(
                                            row.left + ((b.left - PADDING) / sx).roundToInt(),
                                            row.top + ((b.top - PADDING) / sy).roundToInt(),
                                            (b.width() / sx).roundToInt(),
                                            (b.height() / sy).roundToInt()
                                        )
                                    }
                                    if (residual(raster, row, boxes)) {
                                        finish(null, "TINTA_FORA_DO_CODIGO")
                                        return@addOnSuccessListener
                                    }
                                    val cage = (match.groupValues[1] + match.groupValues[2]).lowercase()
                                    finish(RouteResult(hit.name, cage, hit.priority), "CANDIDATO")
                                } catch (_: Exception) {
                                    finish(null, "GAIOLA_VALIDACAO_ERRO")
                                }
                            }
                            .addOnFailureListener {
                                ocrMs += SystemClock.elapsedRealtime() - cageStart
                                finish(null, "OCR_GAIOLA_FALHOU")
                            }
                    } catch (_: Exception) {
                        finish(null, "PREPARO_GAIOLA_FALHOU")
                    }
                }
                .addOnFailureListener {
                    ocrMs += SystemClock.elapsedRealtime() - namesStart
                    finish(null, "OCR_BAIRRO_FALHOU")
                }
        } catch (_: Exception) {
            finish(null, "PREPARO_EXPERIMENTAL_FALHOU")
        }
    }

    private fun reading(text: Text): Reading = Reading(text.text, text.textBlocks.flatMap { block ->
        block.lines.map { line ->
            Line(line.text, line.boundingBox?.asBox(), line.elements.map { Word(it.text, it.boundingBox?.asBox()) })
        }
    })

    private fun Rect.asBox() = Box(left, top, width(), height())

    private fun bestHit(reading: Reading): Hit? {
        var winner: Hit? = null
        fun consider(value: String, box: Box?) {
            if (box == null) return
            val (priority, name) = RouteParser.matchPriority(value) ?: return
            val hit = Hit(name, priority, box.centerY())
            val old = winner
            if (old == null || priority < old.priority || (priority == old.priority && hit.y > old.y)) winner = hit
        }
        reading.lines.forEach { line ->
            consider(line.text, line.box)
            line.words.forEach { consider(it.text, it.box) }
        }
        return winner
    }

    private fun rowMatches(reading: Reading, top: Int, cell: Cell, hit: Hit): Boolean {
        val found = reading.lines.filter { line -> line.box?.let { top + it.centerY() in cell.top until cell.bottom } == true }
            .flatMap { line -> (listOf(line.text) + line.words.map { it.text })
                .mapNotNull { RouteParser.matchPriority(it)?.second } }
            .toSet()
        return found == setOf(hit.name)
    }
}

internal enum class Arm { B }
internal class Timing {
    var recoveries = 0
    fun <T> recover(block: () -> T): T { recoveries++; return block() }
}
internal data class Box(val x: Int, val y: Int, val w: Int, val h: Int) {
    fun centerY() = y + h / 2
}
internal data class Word(val text: String, val box: Box?)
internal data class Line(val text: String, val box: Box?, val words: List<Word>)
internal data class Reading(val text: String, val lines: List<Line>)
internal data class Hit(val name: String, val priority: Int, val y: Int)
