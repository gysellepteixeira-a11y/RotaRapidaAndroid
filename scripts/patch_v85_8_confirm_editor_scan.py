"""V85.8: image direct-send confirmation only, preserving V85.7 logic.
Read the same editor node in DFS order without creating a NodeItem for every
message in the conversation. Poll intervals and proof are unchanged.
"""
from pathlib import Path
import xml.etree.ElementTree as ET

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
g=Path("app/build.gradle.kts")
res=Path("app/src/main/res/values/strings.xml")
s=p.read_text(encoding="utf-8")
gradle=g.read_text(encoding="utf-8")
strings=res.read_text(encoding="utf-8")

def once(source, old, new):
    assert source.count(old)==1,(old[:100],source.count(old))
    return source.replace(old,new,1)

# Insert next to verifySendResult. Exactly same max depth (80), DFS node order,
# candidate predicate and maxByOrNull tie rule (the first node wins).
anchor="    private fun verifySendResult("
assert s.count(anchor)==1
helper='''    // V85.8: same editor as collectNodeItems() + findMessageEditor(),
    // without reading messages or allocating NodeItems for non-editors.
    // Preserve order, depth limit and tie selection; never change send proof.
    private fun v858ConfirmEditorItems(root: AccessibilityNodeInfo): List<NodeItem> {
        var best: AccessibilityNodeInfo? = null
        var bestBottom = Int.MIN_VALUE
        var bestRect: Rect? = null
        var bestClass = ""
        var bestEditable = false

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 80) return
            val editable = node.isEditable
            val className = node.className?.toString().orEmpty()
            if (editable || className == "android.widget.EditText") {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (best == null || rect.bottom > bestBottom) {
                    best = node
                    bestBottom = rect.bottom
                    bestRect = rect
                    bestClass = className
                    bestEditable = editable
                }
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                visit(child, depth + 1)
            }
        }
        visit(root, 0)
        val node = best ?: return emptyList()
        val mergedText = buildString {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { append(it) }
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append(" | ")
                append(it)
            }
        }
        return listOf(NodeItem(
            text = mergedText,
            rect = bestRect!!,
            className = bestClass,
            clickable = node.isClickable,
            editable = bestEditable,
            node = node
        ))
    }

'''
s=once(s,anchor,helper+anchor)
a=s.index(anchor)
b=s.index("    private fun scheduleNextSendAttempt(",a)
part=s[a:b]
assert part.count("        val items = collectNodeItems(root)")==1
part=part.replace("        val items = collectNodeItems(root)","        val items = if (idOn && speedDiagnosticSendMethod == \"IMAGE_DIRECT_V8\")\n            v858ConfirmEditorItems(root) else collectNodeItems(root)",1)
s=s[:a]+part+s[b:]

gradle=once(gradle,'applicationIdSuffix = ".s24ocrv857"','applicationIdSuffix = ".s24confirmv858"')
gradle=once(gradle,'versionCode = 857','versionCode = 858')
gradle=once(gradle,'versionName = "85.7-s24-ocr-foreground"','versionName = "85.8-s24-confirm-editor-scan"')
assert strings.count("Rota Rápida (S24 V85.7 OCR FOREGROUND)")==2
strings=strings.replace("Rota Rápida (S24 V85.7 OCR FOREGROUND)","Rota Rápida (S24 V85.8 CONFIRM EDITOR)")
ET.fromstring(strings)
for key in ("val streamFirst=false","setExecutor(v857OcrExecutor)",
    "verifySendResult(route, 0, 0)",'ModalFilter.filter(',
    "isFeuRosaRowV684","V69 GRUPO FECHADO","readMediaOriginalFull(media)"):
    assert key in s,key
assert "sendSmsOnlyV664(" not in s
assert s.count("v858ConfirmEditorItems(root)")==1
assert "val maxPolls = 8" in part
assert "val pollDelayMs = 30L" in part
assert "messageStillInEditor(items)" in part
assert "markSent(route)" in part

p.write_text(s,encoding="utf-8")
g.write_text(gradle,encoding="utf-8")
res.write_text(strings,encoding="utf-8")
print("V85.8: only IMAGE_DIRECT_V8 confirmation editor scan changed; existing proof and polling retained")
