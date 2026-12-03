"""Build-only comparison with the unmodified V85.1 OCR and dispatch logic."""
from pathlib import Path
from hashlib import sha256
import re
import xml.etree.ElementTree as ET

gradle_path = Path("app/build.gradle.kts")
strings_path = Path("app/src/main/res/values/strings.xml")
gradle = gradle_path.read_text(encoding="utf-8")
strings = strings_path.read_text(encoding="utf-8")
kt_hashes = {str(p): sha256(p.read_bytes()).hexdigest()
             for p in Path("app/src/main/java").rglob("*.kt")}

assert 'implementation("com.google.mlkit:text-recognition:16.0.1")' in gradle
assert 'applicationIdSuffix = ".pocotextv851"' in gradle
assert 'isDebuggable = false' not in gradle
assert 'signingConfig =' not in gradle
assert 'S24 V90' not in strings and 'S24 V91' not in strings
anchor = "        release {\n            isMinifyEnabled = false"
assert gradle.count(anchor) == 1
gradle = gradle.replace(anchor, '        release {\n            applicationIdSuffix = ".s24baselinev851"\n            isDebuggable = false\n            signingConfig = signingConfigs.getByName("debug")\n            isMinifyEnabled = false', 1)
gradle, n = re.subn(r'(?m)^(\s*versionCode\s*=\s*)\d+[ \t]*$', r'\g<1>851', gradle)
assert n == 1
gradle, n = re.subn(r'(?m)^(\s*versionName\s*=\s*)"[^"]*"[ \t]*$', r'\g<1>"85.1-s24baseline"', gradle)
assert n == 1
strings, n = re.subn(r'(<string name="app_name">)[^<]*(</string>)',
                     r'\g<1>Rota Rápida (S24 BASE V85.1)\g<2>', strings)
assert n == 1
strings, n = re.subn(r'(<string name="service_name">)[^<]*(</string>)',
                     r'\g<1>Rota Rápida (S24 BASE V85.1) — WhatsApp\g<2>', strings)
assert n == 1
ET.fromstring(strings)
gradle_path.write_text(gradle, encoding="utf-8")
strings_path.write_text(strings, encoding="utf-8")
assert kt_hashes == {str(p): sha256(p.read_bytes()).hexdigest()
                     for p in Path("app/src/main/java").rglob("*.kt")}
print("V85.1 runtime byte-identical; release debuggable=false; R8 off; separate package")
