"""V86.2: Give real route OCR priority over synthetic warm OCR.
Keep all image, pixel, priority, parser, fallback, send and confirmation code
byte-for-byte identical to V85.9. Only avoid synthetic OCR while armed.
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
    assert src.count(old)==1,("V86.2 anchor",old[:160],src.count(old))
    return src.replace(old,new,1)

def method(src,name):
    a=src.index("    private fun "+name+"(")
    b=src.find("\n    private fun ",a+25)
    if b<0: b=len(src)
    return src[a:b]

protected_names=("readDenseBairroFirst","readDenseCageOnly",
                 "sendRouteInCurrentChat","verifySendResult",
                 "detectLargeTableCrop","decodeMediaV82")
protected={name:method(s,name) for name in protected_names}

# V84 dispatch guard. Synthetic warm during the armed period can race the
# MediaStore watcher before processing=true. Withholding it while armed is the
# simplest no-extra-query test of scheduling contention.
old='''        if(Prefs.isEnabled(this) && Prefs.searchArmed(this)) return true
        val battery=registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))'''
new='''        // V86.2: while monitoring a group, reserve OCR capacity for real images.
        // No synthetic ML Kit inference may start while search is armed.
        // Still allow idle pre-warming while DISARMED and plugged in.
        if(Prefs.searchArmed(this)) {
            v862WarmSkippedArmed++
            return false
        }
        val battery=registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))'''
s=once(s,old,new)
s=once(s,"    private var v84Destroyed=false",
       "    private var v862WarmSkippedArmed=0\n    private var v84Destroyed=false")

# Use the original diagnosis, so every image is comparable with V85.9.
old='''            appendLine("V85.9 TURBO | ADPF="+v859HintStatus+" | tarefasOCRexecutor="+v859HintTasks+" | alvoJob=16ms")'''
new=old+'''
            appendLine("V86.2 WARM PRIORITY | politica=SEM_WARM_ARMADO | suprimidos="+v862WarmSkippedArmed+" | OCRreal=V85.9_INTACTO")'''
s=once(s,old,new)

assert 'v84WarmAllowed()' in s
assert 'val streamFirst=false' in s
assert "setExecutor(v859OcrHintExecutor)" in s
for name,original in protected.items():
    assert method(s,name)==original,("protected live method modified",name)
for needle in ("V69 GRUPO FECHADO","isFeuRosaRowV684",
               "ModalFilter.filter(","hasExactNativeRouteProofV70(",
               "readMediaOriginalFull(media)","v858ConfirmEditorItems(root)",
               "verifySendResult(route, 0, 0)"):
    assert needle in s,needle

gradle=once(gradle,'applicationIdSuffix = ".s24turbov859"',
            'applicationIdSuffix = ".s24warmpriorityv862"')
gradle=once(gradle,"versionCode = 859","versionCode = 862")
gradle=once(gradle,'versionName = "85.9-s24-adpf-ocr-hints"',
            'versionName = "86.2-s24-warm-priority"')
assert strings.count("Rota Rápida (S24 V85.9 TURBO ADPF)")==2
strings=strings.replace("Rota Rápida (S24 V85.9 TURBO ADPF)",
                        "Rota Rápida (S24 V86.2 WARM PRIORITY)")
ET.fromstring(strings)
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V86.2: armed synthetic warm suppressed; all live route/WhatsApp methods unchanged.")
