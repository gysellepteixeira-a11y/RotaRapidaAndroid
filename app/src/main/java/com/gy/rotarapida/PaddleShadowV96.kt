package com.gy.rotarapida

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.os.Build
import android.util.Log
import com.paddle.ocr.PaddleOCR
import com.paddle.ocr.PaddleOCRConfig
import com.paddle.ocr.EngineConfig
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PP-OCRv6 Tiny A/B logger. This class never passes Paddle output to sending.
 * Runs on a dedicated low-priority background worker only after the V91 route.
 */
internal class PaddleShadowV96(private val app: Context) {
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RR96-Paddle-Shadow").apply {
            priority = Thread.MIN_PRIORITY
        }
    }
    private val busy = AtomicBoolean(false)
    private var engine: PaddleOCR? = null
    private var initFailed = false

    fun sample(bitmap: Bitmap, originalBairro: String, copyMs: Long) {
        if (!busy.compareAndSet(false, true)) {
            bitmap.recycle()
            Log.i("RR96_PADDLE", "V96 PADDLE | pulado=OCUPADO | decisao=V91_ORIGINAL")
            return
        }
        try {
            worker.execute {
                try {
                    val initializedAt = SystemClock.elapsedRealtime()
                    if (engine == null && !initFailed) {
                        try {
                            // QuickBird OpenCV 4.5.3.0 is recommended over 4.5.3
                            // due to Android runtime issues; log its actual result.
                            val opencvStart = SystemClock.elapsedRealtime()
                            val nativeReady = org.opencv.android.OpenCVLoader.initDebug()
                            Log.i("RR96_PADDLE", "V96.1 PADDLE | opencvInit="+nativeReady+
                                " | opencvMs="+(SystemClock.elapsedRealtime()-opencvStart)+
                                " | abi="+Build.SUPPORTED_ABIS.joinToString(","))
                            require(nativeReady) { "OpenCVLoader.initDebug retornou false" }
                            engine = runBlocking {
                                PaddleOCR.create(
                                    app,
                                    PaddleOCRConfig(
                                        detLimitSideLen = 64,
                                        detLimitType = "min",
                                        recBatchSize = 1
                                    ),
                                    EngineConfig(numThreads = 2)
                                )
                            }
                            Log.i("RR96_PADDLE", "V96 PADDLE | init="+
                                (SystemClock.elapsedRealtime()-initializedAt)+
                                "ms | coldLoad="+(engine?.coldLoadTimeMs ?: 0L)+"ms")
                        } catch (error: Throwable) {
                            initFailed = true
                            Log.e("RR96_PADDLE", "V96 PADDLE | erroInit="+
                                error.javaClass.simpleName+" | mensagem="+error.message)
                        }
                    }
                    val client = engine
                    if (client == null) {
                        Log.i("RR96_PADDLE", "V96 PADDLE | indisponivel=true | decisao=V91_ORIGINAL")
                        return@execute
                    }
                    val at = SystemClock.elapsedRealtime()
                    val answer = runBlocking { client.recognize(bitmap) }
                    val wall = SystemClock.elapsedRealtime() - at
                    val lines = answer.results.map { it.text }
                    val candidate = lines.asSequence()
                        .mapNotNull { RouteParser.matchPriority(it) }
                        .minByOrNull { it.first }
                    val chosen = candidate?.second ?: "NONE"
                    val agrees = RouteParser.normalize(chosen) ==
                        RouteParser.normalize(originalBairro)
                    val preview = lines.take(5).joinToString(" / ") {
                        it.replace('|', ' ').replace('\n', ' ').take(50)
                    }
                    Log.i("RR96_PADDLE",
                        "V96 PADDLE | motor=PP-OCRv6_tiny_ONNX"+
                        " | original="+originalBairro+
                        " | candidato="+chosen+
                        " | igual="+agrees+
                        " | linhas="+answer.lineCount+
                        " | copia="+copyMs+"ms"+
                        " | tempo="+wall+"ms"+
                        " | det="+answer.detectionTimeMs+"ms"+
                        " | rec="+answer.recognitionTimeMs+"ms"+
                        " | detInfer="+answer.detInferenceMs+"ms"+
                        " | recInfer="+answer.recInferenceMs+"ms"+
                        " | texto="+preview+
                        " | decisao=V91_ORIGINAL")
                } catch (error: Throwable) {
                    Log.e("RR96_PADDLE", "V96 PADDLE | erro="+
                        error.javaClass.simpleName+" | mensagem="+error.message+
                        " | decisao=V91_ORIGINAL")
                } finally {
                    try { bitmap.recycle() } catch (_: Throwable) {}
                    busy.set(false)
                }
            }
        } catch (error: Throwable) {
            bitmap.recycle()
            busy.set(false)
            Log.e("RR96_PADDLE", "V96 PADDLE | erroWorker="+error.javaClass.simpleName)
        }
    }

    fun shutdown() {
        worker.shutdown()
    }
}
