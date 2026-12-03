"""S24 V85.1 controlled comparison: original V85.1 runtime, release build only."""
from pathlib import Path
from hashlib import sha256
import xml.etree.ElementTree as ET

def swap(src, before, after):
    assert src.count(before) == 1, (before,src.count(before))
    return src.replace(before,after,1)

gradle_p=Path("app/build.gradle.kts")
strings_p=Path("app/src/main/res/values/strings.xml")
g=gradle_p.read_text(encoding="utf-8")
s=strings_p.read_text(encoding="utf-8")
source_dir=Path("app/src/main/java")
original_hashes={str(p):sha256(p.read_bytes()).hexdigest() for p in source_dir.rglob("*.kt")}
assert 'versionCode = 85' in g and 'versionName = "85.1"' in g, "Not built from V85.1"
assert 'implementation("com.google.mlkit:text-recognition:16.0.1")' in g
g=swap(g,'        release {\n            isMinifyEnabled = false','        release {\n            applicationIdSuffix = ".s24baselinev851"\n            isDebuggable = false\n            signingConfig = signingConfigs.getByName("debug")\n            isMinifyEnabled = false')
g=swap(g,'        versionCode = 85\n','        versionCode = 851\n')
g=swap(g,'        versionName = "85.1"\n','        versionName = "85.1-s24baseline"\n')
s=swap(s,'<string name="app_name">Rota Rápida','<string name="app_name">Rota Rápida (S24 BASE V85.1)')
s=swap(s,'<string name="service_name">Rota Rápida — WhatsApp</string>','<string name="service_name">Rota Rápida (S24 BASE V85.1) — WhatsApp</string>')
ET.fromstring(s)
gradle_p.write_text(g,encoding="utf-8")
strings_p.write_text(s,encoding="utf-8")
assert original_hashes=={str(p):sha256(p.read_bytes()).hexdigest() for p in source_dir.rglob("*.kt")}, "Kotlin runtime changed!"
print("V85.1 SAME Kotlin logic; non-debuggable release, R8 off, isolated app ID.")
