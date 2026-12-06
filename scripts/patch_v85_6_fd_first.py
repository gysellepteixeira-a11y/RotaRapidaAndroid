"""S24 V85.6: deterministic FD-first bitmap decode, STREAM fallback.
Based on clean V85.1 baseline; OCR/MLKit, parser, crops and sending unchanged.
"""
from pathlib import Path
import xml.etree.ElementTree as ET
from hashlib import sha256
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
r=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=r.read_text(encoding="utf-8")
def once(source,old,new):
    assert source.count(old)==1,(old,source.count(old))
    return source.replace(old,new,1)
# Preserve both decoder implementations and existing fallback behavior.
# Only prevent A/B alternation so FD is always selected first.
a=s.index("    private fun decodeMediaV82(")
b=s.index("\n    private fun ",a+24)
section=s[a:b]
assert 'val streamFirst=v84NextStream[media.height] ?: true' in section
assert 'v84NextStream[media.height]=!streamFirst' in section
assert 'v82DecodeMode="STREAM_FALLBACK"' in section
assert 'v82DecodeMode="FD"' in section
section=once(section,
'''        val streamFirst=v84NextStream[media.height] ?: true
        v84NextStream[media.height]=!streamFirst''',
'''        // V85.6 experiment: prefer the quicker observed FD decoder on S24.
        // Preserve STREAM on FD failure; do not change bitmap/crops/OCR.
        val streamFirst=false''')
s=s[:a]+section+s[b:]
gradle=once(gradle,'applicationIdSuffix = ".s24baselinev851"','applicationIdSuffix = ".s24fdv856"')
gradle=once(gradle,'versionCode = 851','versionCode = 856')
gradle=once(gradle,'versionName = "85.1-s24baseline"','versionName = "85.6-s24-fd-first"')
assert strings.count("Rota Rápida (S24 BASE V85.1)")==2
strings=strings.replace("Rota Rápida (S24 BASE V85.1)","Rota Rápida (S24 V85.6 FD FIRST)")
ET.fromstring(strings)
assert s.count("val streamFirst=false")==1
assert 'recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))' in s
for marker in ('verifySendResult(route, 0, 0)','ModalFilter.filter(','isFeuRosaRowV684','V69 GRUPO FECHADO','readMediaOriginalFull(media)'):
    assert marker in s,marker
assert 'sendSmsOnlyV664(' not in s
p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
r.write_text(strings,encoding="utf-8")
print("V85.6 FD-first with STREAM fallback; only decoder selection changed in Kotlin.")
