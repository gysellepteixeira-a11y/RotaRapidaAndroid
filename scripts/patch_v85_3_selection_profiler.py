"""V85.3: measure V79 neighborhood selection without modifying decisions or OCR."""
from pathlib import Path
import xml.etree.ElementTree as ET

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gg=g.read_text(encoding="utf-8")
rr=r.read_text(encoding="utf-8")
def once(source,old,new):
    assert source.count(old)==1,("V853 anchor",old[:140],source.count(old))
    return source.replace(old,new,1)

# Profiling applies only to original V79 branch, no alternate route or OCR.
s=once(s,"    private var v79MatchRequests=0\n",
'''    private var v853MatchWallNs=0L
    private var v853FeuWallNs=0L
    private var v853Uncached=0
    private var v853FeuChecks=0
    private var v853SelectionCpuMs=0L
    private var v79MatchRequests=0
''')
s=once(s,"        v79MatchRequests=0\n",
'''        v853MatchWallNs=0L
        v853FeuWallNs=0L
        v853Uncached=0
        v853FeuChecks=0
        v853SelectionCpuMs=0L
        v79MatchRequests=0
''')

a=s.index("    private fun readDenseBairroFirst(")
b=s.index("\n    private fun readDenseFullFallback(",a)
t=s[a:b]

t=once(t,"                val v78BairroSelectAt=SystemClock.elapsedRealtime()\n",
"""                val v78BairroSelectAt=SystemClock.elapsedRealtime()
                val v853SelectionCpuAt=SystemClock.currentThreadTimeMillis()
""")
# Only measure actual matcher on uncached inputs. Keep exact old function.
t=once(t,"                        matchBairroFirstPriority(rawText).also { v79Matches[rawText]=it }\n",
"""                        val v853CallAt=SystemClock.elapsedRealtimeNanos()
                        val v853Result=matchBairroFirstPriority(rawText)
                        v853MatchWallNs+=SystemClock.elapsedRealtimeNanos()-v853CallAt
                        v853Uncached++
                        v853Result.also { v79Matches[rawText]=it }
""")
t=once(t,"                        if (v79FeuRows.getOrPut(line.text) { RouteParser.isFeuRosaRowV684(line.text) }) continue\n",
"""                        val v853FeuAt=SystemClock.elapsedRealtimeNanos()
                        val v853FeuResult=v79FeuRows.getOrPut(line.text) { RouteParser.isFeuRosaRowV684(line.text) }
                        v853FeuWallNs+=SystemClock.elapsedRealtimeNanos()-v853FeuAt
                        v853FeuChecks++
                        if (v853FeuResult) continue
""")
t=once(t,"                v78BairroSelectMs+=SystemClock.elapsedRealtime()-v78BairroSelectAt\n",
"""                v78BairroSelectMs+=SystemClock.elapsedRealtime()-v78BairroSelectAt
                v853SelectionCpuMs+=SystemClock.currentThreadTimeMillis()-v853SelectionCpuAt
                android.util.Log.i("RR853_SELECT",
                    "bairroSelecao="+v78BairroSelectMs+"ms"+
                    " | cpuThread="+v853SelectionCpuMs+"ms"+
                    " | matcher="+(v853MatchWallNs/1000000.0)+"ms"+
                    " | feu="+(v853FeuWallNs/1000000.0)+"ms"+
                    " | consultas="+v79MatchRequests+
                    " | hits="+v79CacheHits+
                    " | unicos="+v853Uncached+
                    " | feuChecks="+v853FeuChecks+
                    " | diagnostico=SIM | decisao=V79_ORIGINAL")
""")
s=s[:a]+t+s[b:]

a=s.index("    private fun idReport(route:RouteResult){")
b=s.find("\n    private fun ",a+20)
t=s[a:b if b!=-1 else len(s)]
t=once(t,'            appendLine("RESUMO")\n',
'''            appendLine("V85.3 SELECAO | total="+v78BairroSelectMs+"ms | cpuThread="+v853SelectionCpuMs+"ms | matcher="+(v853MatchWallNs/1000000.0)+"ms | feu="+(v853FeuWallNs/1000000.0)+"ms | consultas="+v79MatchRequests+" | hits="+v79CacheHits+" | unicos="+v853Uncached+" | feuChecks="+v853FeuChecks+" | decisao=ORIGINAL")
            appendLine("RESUMO")
''')
s=s[:a]+t+s[b if b!=-1 else len(s):]

assert gg.count('applicationIdSuffix = ".s24cpudiagv851"')==2
gg=gg.replace('applicationIdSuffix = ".s24cpudiagv851"','applicationIdSuffix = ".s24selectv853"')
assert "Rota Rápida (S24 V85.1 CPU)" in rr
rr=rr.replace("Rota Rápida (S24 V85.1 CPU)","Rota Rápida (S24 V85.3 SELECAO)")
ET.fromstring(rr)
for marker in ['hasExactNativeRouteProofV70(', 'verifySendResult(route, 0, 0)', 'readDenseCageOnly(', 'ModalFilter.filter(', 'matchBairroFirstPriority(rawText)', 'RR853_SELECT']:
    assert marker in s,marker
assert "sendSmsOnlyV664(" not in s
assert s.count("RR853_SELECT")==1
p.write_text(s,encoding="utf-8")
g.write_text(gg,encoding="utf-8")
r.write_text(rr,encoding="utf-8")
print("V85.3 selection profiler: unchanged V79 route decisions; matcher, FEU, total wall/CPU timings.")
