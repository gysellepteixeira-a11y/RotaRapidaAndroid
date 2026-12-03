"""Apply V91 after the complete V90 release patch chain.

Reuse the original decoded bitmap only when dense detection falls back to FULL.
Keep OCR inputs, detector, crop rules, parsing, sending and ultrathin logic.
Add dimensions measured from the actual bitmaps to the post-send diagnostic.
"""

from hashlib import sha256
from pathlib import Path
import re
import xml.etree.ElementTree as ET


def once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    assert count == 1, ("V91 anchor", old[:180], count)
    return source.replace(old, new, 1)


def read(path: Path) -> str:
    return path.read_bytes().decode("utf-8")


def digest(path: Path) -> str:
    return sha256(path.read_bytes()).hexdigest()


def section(source: str, start: str, end: str) -> str:
    assert source.count(start) == 1, start
    assert source.count(end) == 1, end
    left = source.index(start)
    right = source.index(end, left)
    return source[left:right]


gradle_path = Path("app/build.gradle.kts")
strings_path = Path("app/src/main/res/values/strings.xml")
service_path = Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
gradle_original = read(gradle_path)
strings_original = read(strings_path)
service_original = read(service_path)
assert "V91 IMAGEM |" not in service_original, "V91 already applied"
assert "predecodedV91" not in service_original, "V91 ownership already applied"
assert 'applicationIdSuffix = ".s24releasev90"' in gradle_original, "Apply V90 first"
assert 'V90 BUILD |' in service_original
assert "isDebuggable = false" in gradle_original
assert "isMinifyEnabled = false" in gradle_original
assert "isShrinkResources = false" in gradle_original

gradle = once(gradle_original, 'applicationIdSuffix = ".s24releasev90"', 'applicationIdSuffix = ".s24releasev91"')
gradle = once(gradle, "        versionCode = 90\n", "        versionCode = 91\n")
gradle = once(gradle, '        versionName = "90.0"\n', '        versionName = "91.0"\n')
assert gradle.split("dependencies {", 1)[1] == gradle_original.split("dependencies {", 1)[1]
assert gradle.count('applicationIdSuffix = ".s24latencyv89"') == 1

strings = once(strings_original, "Rota Rápida (S24 V90)</string>", "Rota Rápida (S24 V91)</string>")
strings = once(strings, "Rota Rápida (S24 V90) — WhatsApp", "Rota Rápida (S24 V91) — WhatsApp")
ET.fromstring(strings)

service = service_original
fields = '''    // V91: measured bitmap geometry; reset per image and formatted after send.
    private var v91SourceWidth = 0
    private var v91SourceHeight = 0
    private var v91DenseWidth = 0
    private var v91DenseHeight = 0
    private var v91CageCenterY = -1
    private var v91CageTop = -1
    private var v91CageWidth = 0
    private var v91CageHeight = 0
    private var v91CageOcrWidth = 0
    private var v91CageOcrHeight = 0
    private var v91FullReuseCount = 0
'''
field_anchor = '    private var v82DecodeMode="NOT_USED"\n'
service = once(service, field_anchor, fields + field_anchor)

record_helper = '''    private fun recordOriginalDimensionsV91(bitmap: Bitmap?): Bitmap? {
        if (bitmap != null) {
            v91SourceWidth = bitmap.width
            v91SourceHeight = bitmap.height
        }
        return bitmap
    }

'''
decode_start = "    private fun decodeMediaV82(media: MediaImage): Bitmap? {\n"
decode_end = "    private fun readMediaUltraThinV59(media: MediaImage) {\n"
decode_original = section(service_original, decode_start, decode_end)
decode = once(decode_original, "stream()?.let { return it }", "stream()?.let { return recordOriginalDimensionsV91(it) }")
decode = once(decode, "            return fd()\n", "            return recordOriginalDimensionsV91(fd())\n")
decode = once(decode, "fd()?.let { return it }", "fd()?.let { return recordOriginalDimensionsV91(it) }")
decode = once(decode, "        return stream()\n", "        return recordOriginalDimensionsV91(stream())\n")
service = once(service, decode_original, record_helper + decode)

# The V76 row guard may reject after allocating its candidate crop. It retains
# the original for the caller and releases only a distinct rejected crop.
detector_start = "    private fun detectLargeTableCrop(source: Bitmap): ColorTableCrop? {\n"
detector_end = "    private fun readMediaOriginal(media: MediaImage) {\n"
detector_original = section(service_original, detector_start, detector_end)
reject_cleanup = '''            if (crop !== source) {
                try { crop.recycle() } catch (_: Throwable) {}
            }
'''
reject_anchor = '            return v74RejectDense("V76_ESQUERDA_POUCAS_LINHAS")\n'
detector = once(detector_original, reject_anchor, reject_cleanup + reject_anchor)
assert detector.replace(reject_cleanup, "", 1) == detector_original
service = once(service, detector_original, detector)

full_start = "    private fun readMediaOriginalFull(media: MediaImage) {\n"
full_end = "    private data class BairroFirstHit(\n"
full_original = section(service_original, full_start, full_end)
full = once(full_original, full_start, "    private fun readMediaOriginalFull(media: MediaImage, predecodedV91: Bitmap? = null) {\n")
full = once(full, '''        if (!processing) return

        try {
            val rawBitmap = contentResolver.openInputStream(media.uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: throw IllegalStateException("Imagem nao decodificada")
''', '''        // Ownership of a supplied original transfers to this function.
        if (!processing) {
            try { predecodedV91?.recycle() } catch (_: Throwable) {}
            return
        }

        var ownedBitmapV91: Bitmap? = predecodedV91
        var submittedV91 = false
        try {
            val rawBitmap = predecodedV91 ?: contentResolver.openInputStream(media.uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: throw IllegalStateException("Imagem nao decodificada")
            ownedBitmapV91 = rawBitmap
            recordOriginalDimensionsV91(rawBitmap)
            if (predecodedV91 != null) v91FullReuseCount++
''')
full = once(full, '''                rawBitmap, rawBitmap, 0, Prefs.includeFake(this)
            )
            val input = InputImage.fromBitmap(filteredBitmap, 0)
''', '''                rawBitmap, rawBitmap, 0, Prefs.includeFake(this)
            )
            // ModalFilter may return the original or replace/recycle it.
            ownedBitmapV91 = filteredBitmap
            val input = InputImage.fromBitmap(filteredBitmap, 0)
''')
full = once(full, '''        recognizer.process(input)
                .addOnCompleteListener {
''', '''        val taskV91 = recognizer.process(input)
        // After process returns, only task completion may release its input.
        submittedV91 = true
        taskV91.addOnCompleteListener {
''')
full = once(full, '''        } catch (error: Throwable) {
            Prefs.setStatus(
''', '''        } catch (error: Throwable) {
            // A synchronous preparation failure has no in-flight OCR owner.
            if (!submittedV91) {
                try { ownedBitmapV91?.recycle() } catch (_: Throwable) {}
            }
            Prefs.setStatus(
''')
service = once(service, full_original, full)

large_start = "    private fun readMediaLargeColorCrop(media: MediaImage) {\n"
large_end = "    private fun readDenseCageOnly(\n"
large_original = section(service_original, large_start, large_end)
large = once(large_original, '''        if (detected == null) {
            try { source.recycle() } catch (_: Throwable) {}
            readMediaOriginalFull(media)
            return
        }
''', '''        if (detected == null) {
            // FULL receives the untouched original, avoiding a second decode.
            readMediaOriginalFull(media, source)
            return
        }
''')
large = once(large, '''            try { detected.bitmap.recycle() } catch (_: Throwable) {}
            try { source.recycle() } catch (_: Throwable) {}
            readMediaOriginalFull(media)
            return
''', '''            if (detected.bitmap !== source) {
                try { detected.bitmap.recycle() } catch (_: Throwable) {}
            }
            readMediaOriginalFull(media, source)
            return
''')
large = once(large, '''        readDenseBairroFirst(
            media = media,
            denseBitmap = crop,
''', '''        v91DenseWidth = crop.width
        v91DenseHeight = crop.height
        readDenseBairroFirst(
            media = media,
            denseBitmap = crop,
''')
service = once(service, large_original, large)

cage_start = "    private fun readDenseCageOnly(\n"
cage_end = "    private fun prepareEnhancedFileBitmap(source: Bitmap): Bitmap {\n"
cage_original = section(service_original, cage_start, cage_end)
cage = once(cage_original, "        val centerY = lastDensePriorityCenterY\n", "        val centerY = lastDensePriorityCenterY\n        v91CageCenterY = centerY\n")
cage = once(cage, '''        // O recorte e minúsculo; ampliar forte custa pouco e ajuda J-16/I-10 etc.
''', '''        v91CageTop = top
        v91CageWidth = slice.width
        v91CageHeight = slice.height
        // O recorte e minúsculo; ampliar forte custa pouco e ajuda J-16/I-10 etc.
''')
cage = once(cage, '''        val started = SystemClock.elapsedRealtime()
        val input = InputImage.fromBitmap(ocrSlice, 0)
''', '''        v91CageOcrWidth = ocrSlice.width
        v91CageOcrHeight = ocrSlice.height
        val started = SystemClock.elapsedRealtime()
        val input = InputImage.fromBitmap(ocrSlice, 0)
''')
service = once(service, cage_original, cage)

reset = '''        v91SourceWidth = 0
        v91SourceHeight = 0
        v91DenseWidth = 0
        v91DenseHeight = 0
        v91CageCenterY = -1
        v91CageTop = -1
        v91CageWidth = 0
        v91CageHeight = 0
        v91CageOcrWidth = 0
        v91CageOcrHeight = 0
        v91FullReuseCount = 0
'''
begin_anchor = "    private fun idBegin(start:Long, found:Long, mediaMs:Long, height:Int){\n"
service = once(service, begin_anchor, begin_anchor + reset)
old_build_diag = '            appendLine("V90 BUILD | debuggable="+((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)+" | R8=OFF | base=V89")\n'
new_build_diag = '            appendLine("V91 BUILD | debuggable="+((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)+" | R8=OFF | base=V90")\n'
geometry_diag = '            appendLine("V91 IMAGEM | original="+v91SourceWidth+"x"+v91SourceHeight+" | densa="+v91DenseWidth+"x"+v91DenseHeight+" | fullReusos="+v91FullReuseCount+" | gaiolaCentro="+v91CageCenterY+" | gaiolaTop="+v91CageTop+" | gaiolaROI="+v91CageWidth+"x"+v91CageHeight+" | gaiolaOCR="+v91CageOcrWidth+"x"+v91CageOcrHeight+" | preparo=V90_PRESERVADO")\n'
service = once(service, old_build_diag, new_build_diag + geometry_diag)

# Prove that the OCR/parser/send callback body in FULL is unchanged.
callback_start = "                .addOnSuccessListener { visionText ->\n"
callback_end = "        } catch (error: Throwable) {\n"
assert section(full, callback_start, callback_end) == section(full_original, callback_start, callback_end)
assert full.count("ModalFilter.filter(") == full_original.count("ModalFilter.filter(") == 1
assert full.count("recognizer.process(input)") == full_original.count("recognizer.process(input)") == 1
assert full.count("filteredBitmap.recycle()") == full_original.count("filteredBitmap.recycle()") == 1
assert full.index("submittedV91 = true") < full.index("taskV91.addOnCompleteListener")
assert large.count("readMediaOriginalFull(media, source)") == 2
assert large.count("readMediaOriginalFull(media)\n") == 1  # Decode failure stays unchanged.

# Every existing service member except the seven listed below is byte-identical.
# Strip the new field/helper members before splitting at top-level declarations.
service_for_members = service.replace(fields, "", 1).replace(record_helper, "", 1)
member_pattern = re.compile(r"(?m)^    (?:(?:private|internal|override|protected|public)\s+)*(?:@Synchronized\s+)?(fun|val|var|data class|class|companion object)\s+([^\s(:=]+)")


def members(source: str) -> dict[str, str]:
    matches = list(member_pattern.finditer(source))
    result = {}
    for index, match in enumerate(matches):
        name = match.group(1) + ":" + match.group(2)
        assert name not in result, ("duplicate member", name)
        end = matches[index + 1].start() if index + 1 < len(matches) else len(source)
        result[name] = source[match.start():end]
    return result


before_members = members(service_original)
after_members = members(service_for_members)
assert before_members.keys() == after_members.keys()
changed = {name for name in before_members if before_members[name] != after_members[name]}
assert changed == {"fun:" + name for name in ["detectLargeTableCrop", "decodeMediaV82", "readMediaOriginalFull", "readMediaLargeColorCrop", "readDenseCageOnly", "idBegin", "idReport"]}, changed
assert "        val wantedScale = 3.8f\n" in cage

planned = {gradle_path: gradle, strings_path: strings, service_path: service}
protected = {path for path in Path("app/src").rglob("*") if path.is_file() and path not in planned}
protected.update(Path(name) for name in ["app/proguard-rules.pro", "build.gradle.kts", "settings.gradle.kts", "gradle.properties"])
fingerprints = {path: digest(path) for path in protected}
assert Path("app/src/main/java/com/gy/rotarapida/RouteParser.kt") in fingerprints
assert Path("app/src/main/java/com/gy/rotarapida/ModalFilter.kt") in fingerprints
assert Path("app/src/main/AndroidManifest.xml") in fingerprints

# Write only after every anchor, ownership invariant and preservation check passed.
for path, output in planned.items():
    path.write_bytes(output.encode("utf-8"))
assert {path: digest(path) for path in protected} == fingerprints
print("V91: package com.gy.rotarapida.s24releasev91, version91.0/code91; release configuration preserved.")
print("FULL reuses the decoded original only after rejected/too-small dense detection; no scale change.")
print("Preserved service members: " + str(len(before_members) - len(changed)) + "; protected files: " + str(len(protected)))
