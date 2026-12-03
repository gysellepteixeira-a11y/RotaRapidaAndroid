"""S24 V85.1 controlled comparison: original V85.1 runtime, release build only."""
from pathlib import Path
from hashlib import sha256
import xml.etree.ElementTree as ET
import re

def swap(src, before, after):
    assert src.count(before) == 1, (before,src.count(before))
    return src.replace(before,after,1)

gradle_p=Path("app/build.gradle.kts")
strings_p=Path("app/src/main/res/values/strings.xml")
g=gradle_p.read_text(encoding="utf-8")
s=strings_p.read_text(encoding="utf-8")
source_dir=Path("app/src/main/java")
original_hashes={str(p):sha256(p.read_bytes()).hexdigest() for p in source_dir.rglob("*.kt")}
assert "versionCode =" in g and "versionName =" in g
assert "S24 V90" not in s and "S24 V91" not in s
assert 'implementation("com.google.mlkit:text-recognition:16.0.1")' in g
g=swap(g,'        release {\n            isMinifyEnabled = false','        release {\n            applicationIdSuffix = ".s24baselinev851"\n            isDebuggable = false\n            signingConfig = signingConfigs.getByName("debug")\n            isMinifyEnabled = false')
g,n=re.subn(r"(?m)^(\s*versionCode\s*=\s*)\d+\s*$",r"\g<1>851",g)
assert n==1
g,n=re.subn(r'(?m)^(\s*versionName\s*=\s*)"[^"]*"\s*
s,n=re.subn(r'(<string name="app_name">)[^<]*(</string>)',r'\\g<1>Rota Rápida (S24 BASE V85.1)\\g<2>',s)
assert n==1
s,n=re.subn(r'(<string name="service_name">)[^<]*(</string>)',r'\\g<1>Rota Rápida (S24 BASE V85.1) — WhatsApp\\g<2>',s)
assert n==1
ET.fromstring(s)
gradle_p.write_text(g,encoding="utf-8")
strings_p.write_text(s,encoding="utf-8")
assert original_hashes=={str(p):sha256(p.read_bytes()).hexdigest() for p in source_dir.rglob("*.kt")}, "Kotlin runtime changed!"
print("V85.1 SAME Kotlin logic; non-debuggable release, R8 off, isolated app ID.")
,r'\g<1>"85.1-s24baseline"',g)
assert n==1
s,n=re.subn(r'(<string name="app_name">)[^<]*(</string>)',r'\\g<1>Rota Rápida (S24 BASE V85.1)\\g<2>',s)
assert n==1
s,n=re.subn(r'(<string name="service_name">)[^<]*(</string>)',r'\\g<1>Rota Rápida (S24 BASE V85.1) — WhatsApp\\g<2>',s)
assert n==1
ET.fromstring(s)
gradle_p.write_text(g,encoding="utf-8")
strings_p.write_text(s,encoding="utf-8")
assert original_hashes=={str(p):sha256(p.read_bytes()).hexdigest() for p in source_dir.rglob("*.kt")}, "Kotlin runtime changed!"
print("V85.1 SAME Kotlin logic; non-debuggable release, R8 off, isolated app ID.")
