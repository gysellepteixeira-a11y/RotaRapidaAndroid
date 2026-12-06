"""V85.4 diagnostics: floating toggle and OCR task scheduling. Decisions unchanged."""
from pathlib import Path
import xml.etree.ElementTree as ET
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gg=g.read_text(encoding="utf-8")
rr=r.read_text(encoding="utf-8")
def once(src,a,b):
    assert src.count(a)==1, (a[:90],src.count(a))
    return src.replace(a,b,1)
# These fields are written only on the main thread; button and OCR callbacks are
# already serialized there. Observe without resetting the original warm scheduler.
s=once(s,'    private var v853MatchWallNs=0L\n', '''    private var v854ToggleAt=0L
    private var v854ToggleState="NOT_TOGGLED"
    private var v854ToggleSeq=0
    private var v854LastRealOcrDispatch=0L
    private var v854LastOcrComplete=0L
    private var v854RouteToggleAge=0L
    private var v854RouteWarmAge=0L
    private var v854RouteWarmBusy=false
    private var v853MatchWallNs=0L
''')
s=once(s,'''    private fun toggleBotFromFloatingV52(){
        val activeSearch=Prefs.isEnabled(this) && Prefs.searchArmed(this)
''','''    private fun toggleBotFromFloatingV52(){
        val activeSearch=Prefs.isEnabled(this) && Prefs.searchArmed(this)
        v854ToggleAt=SystemClock.elapsedRealtime()
        v854ToggleSeq++
        v854ToggleState=if(activeSearch) "OFF" else "ON"
        android.util.Log.i("RR854_TOGGLE",
            "seq="+v854ToggleSeq+" | estado="+v854ToggleState+
            " | warmBusy="+ocrWarmBusyV66+" | warmAge="+
            (if(lastOcrWarmCompletedAtV66>0) v854ToggleAt-lastOcrWarmCompletedAtV66 else -1L)+
            "ms | ultimoOCR="+
            (if(v854LastOcrComplete>0) v854ToggleAt-v854LastOcrComplete else -1L)+
            "ms | service=ALIVE")
''')
s=once(s,'        v84WarmOverlapAtRoute=ocrWarmBusyV66\n', '''        v84WarmOverlapAtRoute=ocrWarmBusyV66
        v854RouteToggleAge=if(v854ToggleAt>0) SystemClock.elapsedRealtime()-v854ToggleAt else -1L
        v854RouteWarmAge=if(lastOcrWarmCompletedAtV66>0) SystemClock.elapsedRealtime()-lastOcrWarmCompletedAtV66 else -1L
        v854RouteWarmBusy=ocrWarmBusyV66
        android.util.Log.i("RR854_ROUTE",
            "toggleSeq="+v854ToggleSeq+" | ultimoToggle="+v854ToggleState+
            " | toggleAge="+v854RouteToggleAge+"ms | warmAge="+v854RouteWarmAge+
            "ms | warmBusy="+v854RouteWarmBusy+" | warmTipo="+v84WarmKind)
''')
# The V851 listener already captures end of task, wall and callback TID.
# Add a separate trace for elapsed duration between OCR task dispatches.
for label in ("BAIRRO","GAIOLA"):
    anchor='''                android.util.Log.i("RR_CPU_DIAG",
                    "V851 CPU | etapa='''+label
    assert anchor in s
    s=s.replace(anchor,'''                v854LastOcrComplete=SystemClock.elapsedRealtime()
                android.util.Log.i("RR854_OCR",
                    "etapa='''+label+'''"+" | wall="+cpuDiagWall+
                    "ms | toggleSeq="+v854ToggleSeq+" | toggle="+v854ToggleState+
                    " | toggleAge="+v854RouteToggleAge+"ms"+
                    " | warmAgeInicio="+v854RouteWarmAge+"ms"+
                    " | warmBusyInicio="+v854RouteWarmBusy+
                    " | threadDispatch="+cpuDiagThread+
                    " | threadCallback="+android.os.Process.myTid()+
                    " | observacao=wall_inclui_MLKit_e_espera")
'''+anchor,1)
report_start=s.index('    private fun idReport(')
s=s[:report_start]+once(s[report_start:],'            appendLine("RESUMO")\n','''            appendLine("V85.4 TOGGLE OCR | toggleSeq="+v854ToggleSeq+" | ultimoToggle="+v854ToggleState+" | toggleAge="+v854RouteToggleAge+"ms | warmAgeInicio="+v854RouteWarmAge+"ms | warmBusyInicio="+v854RouteWarmBusy+" | apenasDiagnostico=true")
            appendLine("RESUMO")
''')
assert gg.count('applicationIdSuffix = ".s24selectv853"')==2
gg=gg.replace('applicationIdSuffix = ".s24selectv853"','applicationIdSuffix = ".s24ocrdiagv854"')
assert "Rota Rápida (S24 V85.3 SELECAO)" in rr
rr=rr.replace("Rota Rápida (S24 V85.3 SELECAO)","Rota Rápida (S24 V85.4 OCR)")
ET.fromstring(rr)
for x in ['RR854_TOGGLE','RR854_ROUTE','RR854_OCR','V85.4 TOGGLE OCR','verifySendResult(route, 0, 0)','matchBairroFirstPriority(rawText)']:
    assert x in s
assert 'sendSmsOnlyV664(' not in s
p.write_text(s,encoding="utf-8");g.write_text(gg,encoding="utf-8");r.write_text(rr,encoding="utf-8")
print("V85.4: toggle and OCR diagnostics only, no changes to route/send rules.")
