"""Patch the compiled V96 build label and package for safe V96.1 test."""
from pathlib import Path
import xml.etree.ElementTree as ET
def once(src,old,new):
    assert src.count(old)==1,(old,src.count(old))
    return src.replace(old,new,1)
p=Path("app/build.gradle.kts")
s=p.read_text(encoding="utf-8")
s=once(s,'applicationIdSuffix = ".s24paddlev96"','applicationIdSuffix = ".s24paddlev961"')
s=once(s,"        versionCode = 96\n","        versionCode = 961\n")
s=once(s,'        versionName = "96.0"\n','        versionName = "96.1"\n')
p.write_text(s,encoding="utf-8")
p=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
s=once(s,"Rota Rápida (S24 V96 PADDLE)</string>","Rota Rápida (S24 V96.1 PADDLE)</string>")
s=once(s,"Rota Rápida (S24 V96 PADDLE) — WhatsApp","Rota Rápida (S24 V96.1 PADDLE) — WhatsApp")
ET.fromstring(s)
p.write_text(s,encoding="utf-8")
assert "OpenCVLoader.initDebug()" in Path("app/src/main/java/com/gy/rotarapida/PaddleShadowV96.kt").read_text(encoding="utf-8")
print("V96.1 OpenCVLoader, separated package and diagnostic.")
