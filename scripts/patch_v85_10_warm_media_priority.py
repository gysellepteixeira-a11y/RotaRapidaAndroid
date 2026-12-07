"""V85.10: when armed, let the existing MediaStore watcher arbitrate warm admission.
No extra MediaStore query and no cancellation of warm already in flight.
"""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")

def once(source, old, new):
    n=source.count(old)
    assert n==1,(old[:150],n)
    return source.replace(old,new,1)

# All synthetic-warm triggers must request admission rather than start a
# synthetic ML Kit task ahead of a possible already-available real image.
calls=len(re.findall(r'(?<!fun )runOcrWarmV66\(\)',s))
assert calls>=3,("unexpected warm trigger count",calls)
s,n=re.subn(r'(?<!fun )runOcrWarmV66\(\)','v8510RequestWarm()',s)
assert n==calls
assert "private fun runOcrWarmV66()" in s
hook='    private fun runOcrWarmV66() {'
helper='''    // V85.10: armed warms must follow the existing eligible watcher query.
    // One pending boolean, never a queue of synthetic OCR tasks.
    private var v8510PendingWarm=false
    private var v8510Deferred=0
    private var v8510MediaWon=0
    private var v8510IdleWarm=0

    private fun v8510RequestWarm() {
        if(!v84WarmAllowed()) return
        if(Prefs.isEnabled(this) && Prefs.searchArmed(this)) {
            if(!v8510PendingWarm) v8510Deferred++
            v8510PendingWarm=true
            return
        }
        // Preserve standby/off-armed warm policy (external power only).
        runOcrWarmV66()
    }

    private fun v8510MediaFound() {
        if(v8510PendingWarm) {
            v8510MediaWon++
            v8510PendingWarm=false
        }
    }

    private fun v8510WatcherEmpty() {
        if(!v8510PendingWarm) return
        v8510PendingWarm=false
        // Only an eligible, completed, empty watcher query grants admission.
        if(v84WarmAllowed() && Prefs.isEnabled(this) && Prefs.searchArmed(this)) {
            v8510IdleWarm++
            runOcrWarmV66()
        }
    }

'''
s=once(s,hook,helper+hook)
# Change just the watcher, not the other MediaStore read paths.
a=s.index("    private fun checkDirectMediaStoreImage() {")
b=s.index("\n    private fun ",a+25)
part=s[a:b]
assert part.count("val media = findNewestWhatsAppImage() ?: return")==1
part=part.replace("val media = findNewestWhatsAppImage() ?: return",
'''val media = findNewestWhatsAppImage() ?: run {
            v8510WatcherEmpty()
            return
        }
        v8510MediaFound()''',1)
s=s[:a]+part+s[b:]

# Keep diagnostics read-only, and reset pending intent on service shutdown.
s=once(s,"    override fun onDestroy() {","    override fun onDestroy() {\n        v8510PendingWarm=false")
a=s.index("    private fun idReport(route:RouteResult)")
b=s.index("\n    private fun ",a+25)
part=s[a:b]
assert part.count('            appendLine("RESUMO")')==1
part=part.replace('            appendLine("RESUMO")',
'''            appendLine("V85.10 WARM PRIORITY | pendente="+v8510PendingWarm+" | adiados="+v8510Deferred+" | midiaPrimeiro="+v8510MediaWon+" | warmAposVazio="+v8510IdleWarm)
            appendLine("RESUMO")''',1)
s=s[:a]+part+s[b:]

gradle=once(gradle,'applicationIdSuffix = ".s24turbov859"','applicationIdSuffix = ".s24warmv8510"')
gradle=once(gradle,'versionCode = 859','versionCode = 8510')
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"','versionName = "85.10-s24-warm-media-priority"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)","Rota Rápida (S24 V85.10 WARM PRIORITY)")
ET.fromstring(strings)
for marker in ("val streamFirst=false","setExecutor(v859OcrHintExecutor)",
    "v858ConfirmEditorItems(root)","verifySendResult(route, 0, 0)",
    "ModalFilter.filter(","isFeuRosaRowV684","V69 GRUPO FECHADO",
    "readMediaOriginalFull(media)","messageStillInEditor(items)"):
    assert marker in s,marker
assert s.count("private fun runOcrWarmV66()")==1
assert s.count("private fun v8510RequestWarm()")==1
assert s.count("v8510WatcherEmpty()")==2
assert s.count("v8510MediaFound()")==2
assert "sendSmsOnlyV664(" not in s
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.10: warm admitted after empty eligible watcher only; MediaStore image takes priority; no send/OCR pipeline change")
