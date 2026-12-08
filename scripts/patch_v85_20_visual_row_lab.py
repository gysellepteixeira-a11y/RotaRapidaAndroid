"""V85.20: offline visual-row feature lab on gallery images.
Feature: normalized 32x12 binary ink descriptor of OCR-selected bairro row.
Leave-one-image-out nearest-neighbor check excludes the SAME source image,
even across its ABBA repeats. This measures whether an OCR-free detector
is plausible, not deployed and not proof of accuracy against human labels.
The live WhatsApp and original OCR paths remain untouched.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
q=Path("app/src/main/java/com/gy/rotarapida/MainActivity.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
a=q.read_text(encoding="utf-8")
grad=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(src,old,new):
    n=src.count(old)
    assert n==1,(old[:110],n)
    return src.replace(old,new,1)
# Descriptor is intentionally a crude visual baseline to test whether
# text appearance can be matched without executing MLKit at inference.
helper=r'''
    private fun v8520RowDescriptor(bitmap:Bitmap,x:Int,y:Int,width:Int,height:Int)
        :Pair<String,Long> {
        val at=SystemClock.elapsedRealtimeNanos()
        val output=ByteArray(48)
        for(iy in 0 until 12) {
            val sy=(y+(iy*height+height/2)/12).coerceIn(0,bitmap.height-1)
            for(ix in 0 until 32) {
                val sx=(x+(ix*width+width/2)/32).coerceIn(0,bitmap.width-1)
                val px=bitmap.getPixel(sx,sy)
                val gray=(android.graphics.Color.red(px)*299+
                    android.graphics.Color.green(px)*587+
                    android.graphics.Color.blue(px)*114)/1000
                if(gray<170) {
                    val bit=iy*32+ix
                    val byteIndex=bit/8
                    output[byteIndex]=(output[byteIndex].toInt() or
                        (1 shl (7-bit%8))).toByte()
                }
            }
        }
        val ms=(SystemClock.elapsedRealtimeNanos()-at)/1000000L
        return android.util.Base64.encodeToString(output,
            android.util.Base64.NO_WRAP) to ms
    }

'''
s=once(s,"    // V85.19: compute an actual single-first wall time.",helper+"    // V85.19: compute an actual single-first wall time.")
# After OCR reference locates winner, create a single row descriptor.
s=once(s,
    '                    val bottom=(best.y+half+1).coerceIn(top+1,crop.height)\n                    val slice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)',
    '''                    val bottom=(best.y+half+1).coerceIn(top+1,crop.height)
                    val pixelDescriptor=v8520RowDescriptor(crop,x1,top,
                        x2-x1,bottom-top)
                    val slice=Bitmap.createBitmap(crop,0,top,cageWidth,bottom-top)''')
s=once(s,
    '''                            "|"+(SystemClock.elapsedRealtime()-allAt))
                    }
                }
            }
        } catch(error:Throwable) {
            finish("ERRO|"+error.javaClass.simpleName)
        }
    }''',
    '''                            "|"+(SystemClock.elapsedRealtime()-allAt)+
                            "|"+pixelDescriptor.first+"|"+pixelDescriptor.second+
                            "|"+best.y+"|"+detected.rowCount)
                    }
                }
            }
        } catch(error:Throwable) {
            finish("ERRO|"+error.javaClass.simpleName)
        }
    }''')
# Service descriptor is never in active sending path.
a=once(a,
    'v8513BatchButton.text="V85.19: OCR UNICO + FALLBACK OFFLINE"',
    'v8513BatchButton.text="V85.20: TESTAR ASSINATURAS VISUAIS"')
a=once(a,
    '"RotaRapida-V8519-FastFirst.csv"',
    '"RotaRapida-V8520-Assinaturas-Visuais.csv"')
# Change 11-column CSV to 15-column CSV for feature and timing.
a=once(a,
    '''                    "ocr_gaiola_ref_ms;tempo_validacao_total_ms"''',
    '''                    "ocr_gaiola_ref_ms;tempo_validacao_total_ms;"+
                    "assinatura_visual;tempo_assinatura_ms;y_linha;linhas_detectadas"''')
a=once(a,
    '''                        v.getOrElse(8){""}).joinToString(";"){v8513CsvCell(it)}''',
    '''                        v.getOrElse(8){""},v.getOrElse(9){""},
                        v.getOrElse(10){""},v.getOrElse(11){""},
                        v.getOrElse(12){""}).joinToString(";"){v8513CsvCell(it)}''')
# In addition to raw descriptor, report cross-image nearest-neighbor
# classification, excluding every repetition of the same file.
marker='''                v8512Report.text="V85.19 FAST FIRST OFFLINE\\n"+'''
addition=r'''                val samples=v8513Results.mapNotNull { (tag,result) ->
                    val file=tag.split("|",limit=3).getOrNull(2) ?: return@mapNotNull null
                    val parts=result.split("|")
                    if(parts.getOrNull(0)!="OK") return@mapNotNull null
                    val route=parts.getOrNull(3).orEmpty()
                    val encoded=parts.getOrNull(9).orEmpty()
                    if(!route.contains(" -> ") || encoded.isBlank()) return@mapNotNull null
                    try {
                        Triple(file,route.substringBefore(" -> "),
                            android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP))
                    } catch (_:Exception) { null }
                }
                fun distance(left:ByteArray,right:ByteArray):Int {
                    if(left.size!=right.size) return Int.MAX_VALUE
                    var bits=0
                    for(i in left.indices) bits+=java.lang.Integer.bitCount(
                        (left[i].toInt() xor right[i].toInt()) and 0xff)
                    return bits
                }
                // One held-out row per file, no source-image leakage.
                val holdouts=samples.distinctBy { it.first }
                var tested=0
                var agreed=0
                var confident=0
                val visualNotes=ArrayList<String>()
                for(sample in holdouts) {
                    val others=holdouts.filter { it.first!=sample.first }
                        .map { it to distance(sample.third,it.third) }
                        .filter { it.second<Int.MAX_VALUE }
                        .sortedBy { it.second }
                    val first=others.firstOrNull()
                    if(first!=null) {
                        tested++
                        val matched=first.first.second==sample.second
                        if(matched) agreed++
                        val gap=if(others.size>1) others[1].second-first.second else 0
                        if(matched && first.second<=40 && gap>=12) confident++
                        visualNotes.add(sample.first+" | referencia="+sample.second+
                            " | vizinho="+first.first.second+
                            " | distancia="+first.second+
                            " | diferenca_segundo="+gap+
                            " | acordo="+matched)
                    }
                }
                val visualSummary="\nV85.20 PIXEL 32x12 LOO: amostras="+holdouts.size+
                    " | avaliadas="+tested+" | acordo="+agreed+
                    " | candidatos_confiantes="+confident+
                    "\nTreino/teste separados por ARQUIVO; rotulos OCR, nao humanos."+
                    "\nNao valida prioridade global, gaiola nem producao."+
                    "\n"+visualNotes.joinToString("\n")
'''
assert marker in a
a=a.replace(marker,addition+'                v8512Report.text="V85.20 VISUAL ROW LAB\\n"+',1)
a=once(a,
    r'''                    "\nExporte o CSV e envie para analise."+''',
    r'''                    "\nExporte o CSV e envie para analise."+visualSummary+''')
grad=once(grad,'applicationIdSuffix = ".s24fastfirstv8519"',
          'applicationIdSuffix = ".s24visualrowv8520"')
grad=once(grad,"versionCode = 8519","versionCode = 8520")
grad=once(grad,'versionName = "85.19-s24-fast-first-offline"',
         'versionName = "85.20-s24-visual-row-offline"')
assert strings.count("Rota Rápida (V85.19 FAST FIRST)")==2
strings=strings.replace("Rota Rápida (V85.19 FAST FIRST)",
    "Rota Rápida (V85.20 VISUAL ROW LAB)")
ET.fromstring(strings)
for mark in ("fun v8520RowDescriptor(","v8519FastFirst(uri,modeB)",
             "verifySendResult(route, 0, 0)","readDenseCageOnly("):
    assert mark in s+a,mark
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")
q.write_text(a,encoding="utf-8")
g.write_text(grad,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.20: offline OCR reference + 32x12 visual row features, cross-image LOO, CSV; no live sending changes.")
