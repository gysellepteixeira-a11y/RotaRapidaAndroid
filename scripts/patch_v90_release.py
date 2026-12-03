"""Build-only V90 experiment, applied after the complete V89 patch chain.

V90 isolates a non-debuggable release build. R8 and resource shrinking stay OFF.
The debug signing certificate is used only for this isolated test package.
Run from the repository root; the CI workflow selects/tests assembleRelease.
"""

from hashlib import sha256
from pathlib import Path
import xml.etree.ElementTree as ET


def once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    assert count == 1, ("V90 anchor", old[:160], count)
    return source.replace(old, new, 1)


def read_utf8(path: Path) -> str:
    return path.read_bytes().decode("utf-8")


def fingerprint(path: Path) -> str:
    return sha256(path.read_bytes()).hexdigest()


gradle_path = Path("app/build.gradle.kts")
manifest_path = Path("app/src/main/AndroidManifest.xml")
strings_path = Path("app/src/main/res/values/strings.xml")
service_path = Path(
    "app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt"
)
parser_path = Path("app/src/main/java/com/gy/rotarapida/RouteParser.kt")
proguard_path = Path("app/proguard-rules.pro")

gradle_original = read_utf8(gradle_path)
manifest_original = read_utf8(manifest_path)
strings_original = read_utf8(strings_path)
service_original = read_utf8(service_path)
service_original_bytes = service_path.read_bytes()
parser_original = read_utf8(parser_path)
assert "-dontobfuscate" not in read_utf8(proguard_path), (
    "Unexpected ProGuard obfuscation override; V90 intentionally keeps R8 disabled"
)

assert ".s24releasev90" not in gradle_original, "V90 already applied"
assert "V90 BUILD |" not in service_original, "V90 diagnostic already present"
assert "matchPriorityNormalizedCachedV89(" in parser_original, "Apply V89 priority cache first"
assert "V89 EDITOR |" in service_original, "Apply V89 editor patch first"
assert "V89 PRIORITY CACHE |" in service_original
assert "android:debuggable" not in manifest_original, "Unexpected manifest debug override"
assert "isDebuggable" not in gradle_original, "Unexpected pre-existing debug override"
assert "isShrinkResources" not in gradle_original, "Unexpected pre-existing shrinking option"
assert "signingConfig =" not in gradle_original, "Review existing signing before applying V90"
assert "<profileable" not in manifest_original, "Review existing profiling declaration"

old_release = '''        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }'''
new_release = '''        release {
            applicationIdSuffix = ".s24releasev90"
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            // Isolated sideload test package; certificate does not enable debugging.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }'''

gradle = once(gradle_original, old_release, new_release)
gradle = once(gradle, "        versionCode = 89\n", "        versionCode = 90\n")
gradle = once(gradle, '        versionName = "89.0"\n', '        versionName = "90.0"\n')

# Keep the debug build type, dependencies, SDKs, compiler and plugin choices.
debug_block = '''        getByName("debug") {
            applicationIdSuffix = ".s24latencyv89"
        }'''
assert gradle_original.count(debug_block) == 1
assert gradle.count(debug_block) == 1
assert gradle.split("dependencies {", 1)[1] == gradle_original.split("dependencies {", 1)[1]
for unchanged in [
    '    namespace = "com.gy.rotarapida"',
    "    compileSdk = 35",
    '        applicationId = "com.gy.rotarapida"',
    "        minSdk = 30",
    "        targetSdk = 35",
    '    implementation("com.google.mlkit:text-recognition:16.0.1")',
    '                getDefaultProguardFile("proguard-android-optimize.txt"),',
]:
    assert gradle_original.count(unchanged) == 1, unchanged
    assert gradle.count(unchanged) == 1, unchanged
assert gradle.count("isMinifyEnabled = false") == 1
assert gradle.count("isShrinkResources = false") == 1
assert gradle.count("isDebuggable = false") == 1

application_anchor = '        android:theme="@style/Theme.RotaRapida">\n'
profileable_line = '        <profileable android:shell="true" />\n'
manifest = once(
    manifest_original,
    application_anchor,
    application_anchor + "\n" + profileable_line,
)
assert manifest.replace("\n" + profileable_line, "", 1) == manifest_original
android_ns = "{http://schemas.android.com/apk/res/android}"
manifest_tree = ET.fromstring(manifest)
applications = manifest_tree.findall("application")
assert len(applications) == 1
profileable = applications[0].findall("profileable")
assert len(profileable) == 1
assert profileable[0].attrib == {android_ns + "shell": "true"}
assert applications[0].get(android_ns + "debuggable") is None

strings = once(
    strings_original,
    '<string name="app_name">Rota Rápida (S24 V89)</string>',
    '<string name="app_name">Rota Rápida (S24 V90)</string>',
)
strings = once(
    strings,
    '<string name="service_name">Rota Rápida TESTE MODAL — WhatsApp</string>',
    '<string name="service_name">Rota Rápida (S24 V90) — WhatsApp</string>',
)
strings_tree = ET.fromstring(strings)
for name, expected in [
    ("app_name", "Rota Rápida (S24 V90)"),
    ("service_name", "Rota Rápida (S24 V90) — WhatsApp"),
]:
    nodes = [node for node in strings_tree.findall("string") if node.get("name") == name]
    assert len(nodes) == 1
    assert nodes[0].text == expected

# Read the real installed application flag only in the existing post-send
# diagnostic report. No BuildConfig generation or OCR-path change is required.
report_anchor = '            appendLine("V89 PRIORITY CACHE | scope=IMAGE_MATCH_ONLY | consultas="+v89PriorityQueries+" | cacheHits="+v89PriorityHits+" | entradas="+v89PriorityEntries+" | limite=256 | maxChars=512 | regras=V88_EXACT | pixels=UNCHANGED")\n'
build_diagnostic = '            appendLine("V90 BUILD | debuggable="+((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)+" | R8=OFF | base=V89")\n'
service = once(service_original, report_anchor, report_anchor + build_diagnostic)
assert service.count(build_diagnostic) == 1
assert service.replace(build_diagnostic, "", 1).encode("utf-8") == service_original_bytes

planned_outputs = {
    gradle_path: gradle,
    manifest_path: manifest,
    strings_path: strings,
    service_path: service,
}

# Protect all remaining source, tests, assets and resources plus project-wide
# build configuration. In particular, ProGuard and every other Kotlin file are
# untouched; the service is checked by removing its one added reporting line.
protected = {
    path for path in Path("app/src").rglob("*")
    if path.is_file() and path not in planned_outputs
}
for path in [
    proguard_path, Path("build.gradle.kts"), Path("settings.gradle.kts"),
    Path("gradle.properties"),
]:
    assert path.is_file(), path
    protected.add(path)
before = {path: fingerprint(path) for path in protected}
assert parser_path in before
assert proguard_path in before

# All expected anchors and XML structures were verified before the first write.
for path, source in planned_outputs.items():
    path.write_bytes(source.encode("utf-8"))

after = {path: fingerprint(path) for path in protected}
assert after == before, "V90 altered protected sources/resources/configuration"
assert read_utf8(service_path).replace(build_diagnostic, "", 1).encode(
    "utf-8"
) == service_original_bytes, "Only the V90 post-send build diagnostic may change"
print(
    "V90 RELEASE: version 90.0/code 90; package com.gy.rotarapida.s24releasev90; "
    "debuggable=false; R8=OFF; resource shrinking=OFF; profileable shell=true."
)
print(
    "Isolated test APK uses the debug signing certificate. All V89 Kotlin, OCR "
    "and geometry preserved except one post-send installed-build diagnostic."
)
print("Preserved protected files: " + str(len(protected)))
