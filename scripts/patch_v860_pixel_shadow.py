"""V86.0 pixel-shadow: deterministic, no neural model in the new path.
Original V85.9 OCR, priorities, WhatsApp send and confirmation are untouched.
This first real-world test records pixel descriptors; it does not trust
unvalidated descriptors to send routes.
"""
from pathlib import Path
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s=p.read_text(encoding="utf-8")
anchor='''        // O recorte e minúsculo; ampliar forte custa pouco e ajuda J-16/I-10 etc.'''
assert s.count(anchor)==1,("cage anchor missing",s.count(anchor))
injection='''        // V86 PIXEL SHADOW: deterministic geometry signature of the REAL chosen cage.
        // Never changes the selected route or skips the working OCR.
        try {
            val t0 = SystemClock.elapsedRealtimeNanos()
            val pixelResult = PixelCageShadow.measure(slice)
            val elapsed = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000.0
            android.util.Log.i("RR_PIXEL_SHADOW",
                "V86 PIXEL | bairro=" + lastDensePriorityNeighborhood +
                " | faixa=" + slice.width + "x" + slice.height +
                " | " + pixelResult + " | ms=" + elapsed)
        } catch (error: Throwable) {
            android.util.Log.w("RR_PIXEL_SHADOW", "V86 PIXEL FAILED", error)
        }

'''
s=s.replace(anchor,injection+anchor,1)
p.write_text(s,encoding="utf-8")
helper=Path("app/src/main/java/com/gy/rotarapida/PixelCageShadow.kt")
assert not helper.exists()
helper.write_text('''package com.gy.rotarapida

import android.graphics.Bitmap

/** Deterministic image geometry profiler, using only RGB arithmetic.
 * Produces a stable, comparable signature and vertical ink projection.
 * SHADOW ONLY: this intentionally makes no route decision.
 */
internal object PixelCageShadow {
    fun measure(image: Bitmap): String {
        val width=image.width
        val height=image.height
        if (width<12 || height<8) return "INVALID_SIZE"
        val xstep=maxOf(1,width/96)
        val ystep=maxOf(1,height/48)
        // Adaptive binary threshold from sampled intensities.
        var sum=0L
        var count=0
        var min=255
        var max=0
        for (y in 0 until height step ystep) {
            for (x in 0 until width step xstep) {
                val c=image.getPixel(x,y)
                val gray=(((c shr 16) and 255)*77 +
                    ((c shr 8) and 255)*150+(c and 255)*29) shr 8
                sum+=gray
                count++
                if(gray<min)min=gray
                if(gray>max)max=gray
            }
        }
        val mean=(sum/count.coerceAtLeast(1)).toInt()
        val threshold=((mean+min)/2).coerceIn(25,220)
        val histogram=IntArray(16)
        var ink=0
        var total=0
        var hash=0xcbf29ce484222325UL.toLong()
        for(y in 0 until height step ystep) {
            for(x in 0 until width step xstep) {
                val c=image.getPixel(x,y)
                val gray=(((c shr 16) and 255)*77 +
                    ((c shr 8) and 255)*150+(c and 255)*29) shr 8
                val bit=if(gray<threshold)1 else 0
                ink+=bit
                total++
                histogram[((x.toLong()*16)/width).toInt().coerceIn(0,15)]+=bit
                hash=(hash xor bit.toLong())*1099511628211L
            }
        }
        val signature=java.lang.Long.toHexString(hash)
        return "signature="+signature+" ink="+ink+"/"+total+
            " range="+min+"-"+max+" threshold="+threshold+
            " columns="+histogram.joinToString(",")
    }
}
''',encoding="utf-8")
g=Path("app/build.gradle.kts")
gradle=g.read_text(encoding="utf-8")
assert 'applicationIdSuffix = ".s24turbov859"' in gradle
assert 'versionCode = 859' in gradle
gradle=gradle.replace('applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24pixelshadowv860"')
gradle=gradle.replace('versionCode = 859','versionCode = 860')
gradle=gradle.replace('versionName = "85.9-s24-adpf-ocr-hints"','versionName = "86.0-pixel-shadow-test"')
g.write_text(gradle,encoding="utf-8")
r=Path("app/src/main/res/values/strings.xml")
strings=r.read_text(encoding="utf-8")
assert 'Rota Rápida (S24 V85.9 TURBO ADPF)' in strings
strings=strings.replace('Rota Rápida (S24 V85.9 TURBO ADPF)','Rota Rápida (S24 V86 PIXEL TESTE)')
r.write_text(strings,encoding="utf-8")
print("V86 PIXEL SHADOW INJECTED: original WhatsApp send and ML Kit path preserved")
