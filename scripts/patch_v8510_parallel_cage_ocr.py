"""V85.10: start a separate cage-column OCR while Bairro OCR runs.
Strict row matching; if ambiguous/late, use the proven original cage OCR.
No changes to WhatsApp send, priority, UI, or crop of Bairro.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(src,old,new):
    count=src.count(old)
    assert count==1,(old[:110],count)
    return src.replace(old,new,1)

# ML Kit recognizer independently schedules the second OCR, avoiding the V85.9
# executor's single worker queue. Inference may still contend for CPU internally.
pos=s.index("    private fun readDenseBairroFirst(")
helpers=r'''    // V85.10: sidecar recognizer and instrumentation; image-path only.
    private val v8510CageRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private var v8510CageParallelUsed = 0
    private var v8510CageParallelFallback = 0
    private var v8510CageParallelLastMs = 0L
    private var v8510CageParallelLastReason = "NONE"

    private fun v8510StartCageColumnOcr(
        bitmap: Bitmap,
        widthRatio: Float
    ): com.google.android.gms.tasks.Task<Text>? {
        val safeRatio = widthRatio.coerceIn(0.42f, 0.90f)
        val agency = idAgencyRatioV64
        val bandRatio = if (agency > 0.55f) {
            minOf(0.115f, (0.052f / safeRatio).coerceAtLeast(0.055f))
        } else 0.115f
        val width = maxOf(52, (bitmap.width * bandRatio).toInt())
            .coerceAtMost(bitmap.width)
        val column = try {
            Bitmap.createBitmap(bitmap, 0, 0, width, bitmap.height)
        } catch (_: Throwable) { return null }
        val scale = 2.2f
        val scaled = try {
            Bitmap.createScaledBitmap(
                column,
                (column.width * scale).toInt().coerceAtLeast(1),
                (column.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } catch (_: Throwable) { column }
        if (scaled !== column) {
            try { column.recycle() } catch (_: Throwable) {}
        }
        val task = try {
            v8510CageRecognizer.process(InputImage.fromBitmap(scaled, 0))
        } catch (_: Throwable) {
            try { scaled.recycle() } catch (_: Throwable) {}
            return null
        }
        task.addOnCompleteListener {
            try { scaled.recycle() } catch (_: Throwable) {}
        }
        return task
    }

    private fun v8510CompleteFromParallelOrFallback(
        media: MediaImage,
        denseBitmap: Bitmap,
        rowCount: Int,
        decodeMs: Long,
        scanMs: Long,
        bairroOcrMs: Long,
        task: com.google.android.gms.tasks.Task<Text>?,
        parallelStartedAt: Long
    ) {
        var decided = false
        fun fallback(reason: String) {
            if (decided) return
            decided = true
            v8510CageParallelFallback++
            v8510CageParallelLastReason = reason
            readDenseCageOnly(
                media = media, denseBitmap = denseBitmap,
                rowCount = rowCount, decodeMs = decodeMs,
                scanMs = scanMs, denseOcrMs = bairroOcrMs,
                denseParseMs = 0L
            )
        }
        if (task == null) {
            fallback("START_FAILED")
            return
        }
        val deadline = Runnable { fallback("TIMEOUT") }
        handler.postDelayed(deadline, 55L)
        task.addOnCompleteListener { completed ->
            if (decided) return@addOnCompleteListener
            handler.removeCallbacks(deadline)
            if (!processing) {
                decided = true
                try { denseBitmap.recycle() } catch (_: Throwable) {}
                return@addOnCompleteListener
            }
            if (!completed.isSuccessful) {
                fallback("OCR_FAILED")
                return@addOnCompleteListener
            }
            val result = completed.result
            val pitch = denseBitmap.height.toFloat() / rowCount.coerceAtLeast(1)
            // Restrict the matching to a single row (no adjacent cages).
            val center = lastDensePriorityCenterY.toFloat()
            val candidates = mutableListOf<String>()
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val bounds = line.boundingBox ?: continue
                    val lineCenter = (bounds.top + bounds.bottom) / 2f / 2.2f
                    if (kotlin.math.abs(lineCenter - center) > pitch * 0.31f) continue
                    val cage = RouteParser.extractCage(line.text) ?: continue
                    candidates.add(cage)
                }
            }
            val unique = candidates.distinct()
            if (unique.size != 1) {
                fallback("ROW_AMBIGUOUS_" + unique.size)
                return@addOnCompleteListener
            }
            // Require a recognized priority selected by the existing Bairro OCR.
            if (lastDensePriorityIndex < 0 || lastDensePriorityNeighborhood.isBlank()) {
                fallback("NO_PRIORITY")
                return@addOnCompleteListener
            }
            decided = true
            v8510CageParallelUsed++
            v8510CageParallelLastMs = SystemClock.elapsedRealtime() - parallelStartedAt
            v8510CageParallelLastReason = "ROW_MATCH"
            val route = RouteResult(
                neighborhood = lastDensePriorityNeighborhood,
                cage = unique.single(),
                priorityIndex = lastDensePriorityIndex
            )
            try { denseBitmap.recycle() } catch (_: Throwable) {}
            if (isDuplicate(route)) {
                finishFileOnlyFailure("Arquivo repetido ignorado | V85.10 paralelo")
            } else {
                sendRouteInCurrentChat(route)
            }
        }
    }

'''
s=s[:pos]+helpers+s[pos:]

# The parallel task is started just before the Bairro recognizer inference.
anchor='''        v78BairroWidth=bairroBitmap.width
        v78BairroHeight=bairroBitmap.height
        v78BairroPrepMs+=SystemClock.elapsedRealtime()-v78BairroPrepAt
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
'''
repl='''        v78BairroWidth=bairroBitmap.width
        v78BairroHeight=bairroBitmap.height
        v78BairroPrepMs+=SystemClock.elapsedRealtime()-v78BairroPrepAt
        val v8510ParallelStartedAt = SystemClock.elapsedRealtime()
        val v8510ParallelTask = v8510StartCageColumnOcr(denseBitmap, widthRatio)
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
'''
s=once(s,anchor,repl)

# Only replace the fast Bairro -> cage handoff. All other OCR and fallbacks remain.
a=s.index("    private fun readDenseBairroFirst(")
b=s.index("    private fun readDenseFullFallback(",a)
section=s[a:b]
needle='''                readDenseCageOnly(
                    media = media,
                    denseBitmap = denseBitmap,
                    rowCount = rowCount,
                    decodeMs = decodeMs,
                    scanMs = scanMs,
                    denseOcrMs = bairroOcrMs,
                    denseParseMs = 0L
                )'''
replacement='''                v8510CompleteFromParallelOrFallback(
                    media = media, denseBitmap = denseBitmap,
                    rowCount = rowCount, decodeMs = decodeMs,
                    scanMs = scanMs, bairroOcrMs = bairroOcrMs,
                    task = v8510ParallelTask,
                    parallelStartedAt = v8510ParallelStartedAt
                )'''
assert section.count(needle)==1,section.count(needle)
section=section.replace(needle,replacement,1)
s=s[:a]+section+s[b:]
s=once(s,'        v857OcrExecutor.shutdown()','''        try { v8510CageRecognizer.close() } catch (_: Throwable) {}
        v857OcrExecutor.shutdown()''')
reportStart=s.index("    private fun idReport(")
reportEnd=s.index("    private fun ",reportStart+25)
report=s[reportStart:reportEnd]
report=once(report,'            appendLine("RESUMO")','''            appendLine("V85.10 PARALLEL | aceitos="+v8510CageParallelUsed+" | fallback="+v8510CageParallelFallback+" | ultimo="+v8510CageParallelLastReason+" | duracao="+v8510CageParallelLastMs+"ms")
            appendLine("RESUMO")''')
s=s[:reportStart]+report+s[reportEnd:]
gradle=once(gradle,'applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24parallelv8510"')
gradle=once(gradle,'versionCode = 859','versionCode = 8510')
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "85.10-s24-parallel-cage-ocr"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (S24 V85.10 PARALLEL)")
ET.fromstring(strings)
assert "v859OcrHintExecutor" in s
assert "readDenseCageOnly(" in s
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.10 Parallel Cage OCR with strict row matching + original fallback applied")
