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
    val route: RouteResult?, val reason: String, val geometryMs: Long, val ocrMs: Long, val profile: String
)

/** The V85.25 image path. It owns only crops it creates; the caller retains its input bitmap. */
internal class ExperimentalImagePipeline(private val recognizer: TextRecognizer, private val combined: Boolean) {
    private companion object {
        val geometryWorker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "v8525-image-geometry").apply { isDaemon = true }
        }
        val mainHandler = Handler(Looper.getMainLooper())
    }

    private val exactCode = Regex("""([A-Z])\s*[-‐‑–]?\s*([0-9]{2})""")

    fun run(bitmap: Bitmap, callback: (ExperimentalImageResult) -> Unit) {
        val queued = SystemClock.elapsedRealtimeNanos()
        geometryWorker.execute { runWorker(bitmap, queued, callback) }
    }

    private fun runWorker(bitmap: Bitmap, queued: Long, callback: (ExperimentalImageResult) -> Unit) {
        val spans = mutableListOf<String>()
        fun now() = SystemClock.elapsedRealtimeNanos()
        fun mark(label: String, start: Long, end: Long = now()) {
            spans += "$label=${(end-start)/1000}us@${Thread.currentThread().name}"
        }
        mark("workerQueue", queued)
        fun recognize(input: Bitmap, tag: String, success: (Text) -> Unit, failure: () -> Unit) {
            val start = now()
            val task = recognizer.process(InputImage.fromBitmap(input, 0))
            mark(tag + "Submit", start)
            val observed = java.util.concurrent.atomic.AtomicLong()
            task.addOnCompleteListener(java.util.concurrent.Executor { it.run() }) { observed.set(now()) }
            task.addOnCompleteListener { done ->
                val delivery = now()
                val ready = observed.get()
                if (ready in start..delivery) {
                    mark(tag + "Task", start, ready)
                    mark(tag + "Delivery", ready, delivery)
                }
                if (done.isSuccessful) success(done.result) else failure()
            }
        }
        val owned = Collections.newSetFromMap(IdentityHashMap<Bitmap, Boolean>())
        var geometryMs = 0L
        var ocrMs = 0L
        val sourceBitmap = bitmap
        fun own(bitmap: Bitmap): Bitmap { if (bitmap !== sourceBitmap) owned.add(bitmap); return bitmap }
        fun finish(route: RouteResult?, reason: String) {
            owned.forEach { if (!it.isRecycled) it.recycle() }
            val handoff = now()
            mainHandler.post {
                mark("handoff", handoff)
                callback(ExperimentalImageResult(route, reason, geometryMs, ocrMs, spans.joinToString(" ")))
            }
        }
        try {
            if (bitmap.isRecycled || bitmap.width < 200 || bitmap.height < 45 ||
                bitmap.width.toLong() * bitmap.height > 3_500_000L) {
                finish(null, "DIMENSOES")
                return
            }
            val geometryStart = SystemClock.elapsedRealtime()
            val allocation = now()
            val pixels = IntArray(bitmap.width * bitmap.height)
            mark("pixelAlloc", allocation)
            val copying = now()
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            mark("pixelCopy", copying)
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

            if (combined) {
                val prep = now()
                val plate = own(makePlate(bitmap, grid))
                mark("platePrep", prep)
                val begin = SystemClock.elapsedRealtime()
                recognize(plate, "combined", { result ->
                    ocrMs += SystemClock.elapsedRealtime() - begin
                    val parse = now()
                    val route = runCatching { plateRoute(result, raster, grid) }.getOrNull()
                    mark("jointParse", parse)
                    finish(route, if (route == null) "PLACA_INCONCLUSIVA" else "CANDIDATO")
                }, {
                    ocrMs += SystemClock.elapsedRealtime() - begin
                    finish(null, "OCR_PLACA_FALHOU")
                })
                return
            }
            val namesPrep = now()
            val namesBitmap = own(Bitmap.createBitmap(
                bitmap, grid.left, grid.top, grid.right - grid.left, bitmap.height - grid.top
            ))
            mark("namesPrep", namesPrep)
            val namesStart = SystemClock.elapsedRealtime()
            recognize(namesBitmap, "bairro", names@{ namesText ->
                    ocrMs += SystemClock.elapsedRealtime() - namesStart
                    if (bitmap.isRecycled || namesBitmap.isRecycled) {
                        finish(null, "BITMAP_INDISPONIVEL")
                        return@names
                    }
                    val parseStart = now()
                    val reading = reading(namesText)
                    val hit = bestHit(reading)
                    if (hit == null) {
                        finish(null, "BAIRRO_NAO_RECONHECIDO")
                        return@names
                    }
                    val centerY = grid.top + hit.y
                    val timing = Timing()
                    val row = try { cell(raster, grid, centerY, timing) } catch (_: Exception) { null }
                    if (row == null || !rowMatches(reading, grid.top, row, hit)) {
                        finish(null, "LINHA_AMBIGUA")
                        return@names
                    }
                    if (row.left < 0 || row.top < 0 || row.right > bitmap.width ||
                        row.bottom > bitmap.height || row.right <= row.left || row.bottom <= row.top) {
                        finish(null, "RECORTE_INVALIDO")
                        return@names
                    }

                    try {
                        mark("bairroParseRow", parseStart)
                        val prep = now()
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
                        mark("cageCropScalePad", prep)
                        val cageStart = SystemClock.elapsedRealtime()
                        recognize(padded, "gaiola", cageResult@{ cageText ->
                                val validation = now()
                                ocrMs += SystemClock.elapsedRealtime() - cageStart
                                try {
                                    val lines = cageText.textBlocks.flatMap { it.lines }
                                    if (lines.size != 1) {
                                        finish(null, "GAIOLA_AMBIGUA")
                                        return@cageResult
                                    }
                                    val match = exactCode.matchEntire(lines.single().text.trim().uppercase())
                                    if (match == null) {
                                        finish(null, "GAIOLA_INVALIDA")
                                        return@cageResult
                                    }
                                    val elements = lines.single().elements
                                    if (elements.isEmpty() || elements.any { it.boundingBox == null }) {
                                        finish(null, "SEM_CAIXAS_DA_GAIOLA")
                                        return@cageResult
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
                                        return@cageResult
                                    }
                                    mark("cageParseResidual", validation)
                                    val cage = (match.groupValues[1] + match.groupValues[2]).lowercase()
                                    finish(RouteResult(hit.name, cage, hit.priority), "CANDIDATO")
                                } catch (_: Exception) {
                                    finish(null, "GAIOLA_VALIDACAO_ERRO")
                                }
                            }, {
                                ocrMs += SystemClock.elapsedRealtime() - cageStart
                                finish(null, "OCR_GAIOLA_FALHOU")
                            })
                    } catch (_: Exception) {
                        finish(null, "PREPARO_GAIOLA_FALHOU")
                    }
                }, {
                    ocrMs += SystemClock.elapsedRealtime() - namesStart
                    finish(null, "OCR_BAIRRO_FALHOU")
                })
        } catch (_: Exception) {
            finish(null, "PREPARO_EXPERIMENTAL_FALHOU")
        }
    }

    private fun makePlate(source: Bitmap, grid: Grid): Bitmap {
        val w = grid.right-grid.left
        val cw = grid.cageRight-grid.cageLeft
        val h = source.height-grid.top
        val out = Bitmap.createBitmap(w+cw+3*PADDING, h+2*PADDING, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        fun column(left: Int, width: Int, dst: Int) {
            canvas.drawBitmap(source, Rect(left,grid.top,left+width,source.height),
                Rect(dst,PADDING,dst+width,PADDING+h), null)
        }
        column(grid.left,w,PADDING)
        column(grid.cageLeft,cw,2*PADDING+w)
        return out
    }

    private fun plateRoute(result: Text, raster: Raster, g: Grid): RouteResult? {
        val names = mutableListOf<Line>()
        val cages = mutableListOf<Text.Line>()
        val end = PADDING + g.right-g.left
        val codeStart = end + PADDING
        for (block in result.textBlocks) for (line in block.lines) {
            val b = line.boundingBox ?: return null
            if (b.left >= codeStart && b.right <= codeStart+g.cageRight-g.cageLeft) {
                cages += line
            } else if (b.left >= PADDING && b.right <= end) {
                fun local(rect: Rect?) = rect?.let { Box(it.left-PADDING,it.top-PADDING,it.width(),it.height()) }
                names += Line(line.text,local(b),line.elements.map { Word(it.text,local(it.boundingBox)) })
            } else return null
        }
        val reading = Reading("",names)
        val hit = bestHit(reading) ?: return null
        val row = cell(raster,g,g.top+hit.y,Timing()) ?: return null
        if (!rowMatches(reading,g.top,row,hit)) return null
        fun srcY(y: Int) = y-PADDING+g.top
        val line = cages.filter {
            val b = requireNotNull(it.boundingBox)
            srcY(b.top)<row.bottom && srcY(b.bottom)>row.top
        }.singleOrNull() ?: return null
        val code = exactCode.matchEntire(line.text.trim().uppercase()) ?: return null
        val boxes = line.elements.map {
            val b = it.boundingBox ?: return null
            val x = g.cageLeft+b.left-codeStart
            val y = srcY(b.top)
            if (x<row.left || x+b.width()>row.right || y<row.top || y+b.height()>row.bottom) return null
            Box(x,y,b.width(),b.height())
        }
        if (boxes.isEmpty() || residual(raster,row,boxes)) return null
        return RouteResult(hit.name,(code.groupValues[1]+code.groupValues[2]).lowercase(),hit.priority)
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
