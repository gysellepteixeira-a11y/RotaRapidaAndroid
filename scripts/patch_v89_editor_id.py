"""Add an image-only editor lookup before the original V48 traversal.

Run after patch_v89_priority_cache.py on the reconstructed V88 sources.
The returned node belongs to the current root/window. No node is cached.
"""
from pathlib import Path

root = Path("app/src/main/java/com/gy/rotarapida")
service = root / "WhatsRouteAccessibilityService.kt"
s = service.read_text(encoding="utf-8")


def once(src, old, new):
    assert src.count(old) == 1, ("V89 editor anchor", old, src.count(old))
    return src.replace(old, new, 1)


anchor = "    private fun findMessageEditorFastV48(root: AccessibilityNodeInfo): EditorFastHitV48? {"
s = once(s, anchor, '''    private var v89EditorSource = "NOT_USED"
    private var v89EditorIdMs = 0L

    private fun findImageEditorByIdV89(root: AccessibilityNodeInfo): EditorFastHitV48? {
        val started = SystemClock.elapsedRealtime()
        v89EditorSource = "V48"
        try {
            val pkg = root.packageName?.toString().orEmpty()
            if (!MessageEditorPolicyV89.isSupportedPackage(pkg)) return null
            val wantedId = "$pkg:id/entry"
            val nodes = root.findAccessibilityNodeInfosByViewId(wantedId) ?: return null
            if (nodes.size != 1) {
                v89EditorSource = if (nodes.isEmpty()) "ID_AUSENTE>V48" else "ID_AMBIGUO>V48"
                return null
            }
            val node = nodes[0]
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val candidate = MessageEditorPolicyV89.Candidate(
                packageName = node.packageName?.toString().orEmpty(),
                viewId = node.viewIdResourceName.orEmpty(),
                windowId = node.windowId,
                editable = node.isEditable,
                editTextClass = node.className?.toString() == "android.widget.EditText",
                visible = node.isVisibleToUser,
                enabled = node.isEnabled,
                left = rect.left, top = rect.top, right = rect.right, bottom = rect.bottom
            )
            if (!MessageEditorPolicyV89.accepts(
                    pkg, root.windowId, resources.displayMetrics.heightPixels,
                    nodes.size, candidate
                )) {
                v89EditorSource = "ID_REJEITADO>V48"
                return null
            }
            v89EditorSource = "ID_UNICO"
            return EditorFastHitV48(node, rect, 1)
        } catch (_: Exception) {
            v89EditorSource = "ID_ERRO>V48"
            return null
        } finally {
            v89EditorIdMs += SystemClock.elapsedRealtime() - started
        }
    }

''' + anchor)

s = once(s, "        val fastEditorV48 = findMessageEditorFastV48(root)\n", '''        val directEditorV89 = if (idOn && !tdOn) findImageEditorByIdV89(root) else null
        val fastEditorV48 = directEditorV89 ?: findMessageEditorFastV48(root)
''')
s = once(s, "    private fun idBegin(start:Long, found:Long, mediaMs:Long, height:Int){\n", '''    private fun idBegin(start:Long, found:Long, mediaMs:Long, height:Int){
        v89EditorSource="NOT_USED"
        v89EditorIdMs=0L
''')
anchor = '            appendLine("V88 SAFE | ADPF="+v88HintState+" | target=50ms | parser=EXACT_SHARED_NORMALIZE | OCR=UNCHANGED | fallback=UNCHANGED")\n'
s = once(s, anchor, anchor + '''            appendLine("V89 EDITOR | fonte="+v89EditorSource+" | consultaId="+v89EditorIdMs+"ms | lookupTotal="+idEditorLookupMsV48+"ms | fallback=V48_PRESERVADO")
''')

for marker in [
    "UltraThinProofV80.accept(route,screenItems)", "ModalFilter.filter(",
    "V69 GRUPO FECHADO", "hasExactNativeRouteProofV70(",
    "readMediaOriginalFull(media)", "readDenseCageOnly(",
    "verifySendResult(route, 0, 0)", "findMessageEditor(collectNodeItems(root))",
]:
    assert marker in s, marker
service.write_text(s, encoding="utf-8")

(root / "MessageEditorPolicyV89.kt").write_text('''package com.gy.rotarapida

/** Authorizes only the optional ID shortcut; rejection uses the original V48 path. */
internal object MessageEditorPolicyV89 {
    data class Candidate(
        val packageName: String,
        val viewId: String,
        val windowId: Int,
        val editable: Boolean,
        val editTextClass: Boolean,
        val visible: Boolean,
        val enabled: Boolean,
        val left: Int, val top: Int, val right: Int, val bottom: Int
    )

    fun isSupportedPackage(pkg: String): Boolean =
        pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b"

    fun accepts(
        rootPackage: String,
        rootWindowId: Int,
        screenHeight: Int,
        count: Int,
        candidate: Candidate
    ): Boolean {
        if (!isSupportedPackage(rootPackage) || count != 1) return false
        if (rootWindowId < 0 || screenHeight <= 0) return false
        if (candidate.packageName != rootPackage || candidate.windowId != rootWindowId) return false
        if (candidate.viewId != "$rootPackage:id/entry") return false
        if (!candidate.editable && !candidate.editTextClass) return false
        if (!candidate.visible || !candidate.enabled) return false
        if (candidate.left >= candidate.right || candidate.top >= candidate.bottom) return false
        // Keep V48's lower-screen threshold, not V69's different 50% threshold.
        return candidate.bottom >= (screenHeight * 0.58f).toInt()
    }
}
''', encoding="utf-8")

tests = Path("app/src/test/java/com/gy/rotarapida")
tests.mkdir(parents=True, exist_ok=True)
(tests / "MessageEditorPolicyV89Test.kt").write_text('''package com.gy.rotarapida

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageEditorPolicyV89Test {
    private fun editor(pkg: String = "com.whatsapp") = MessageEditorPolicyV89.Candidate(
        packageName = pkg, viewId = "$pkg:id/entry", windowId = 7,
        editable = true, editTextClass = true, visible = true, enabled = true,
        left = 10, top = 800, right = 700, bottom = 900
    )

    private fun accepted(c: MessageEditorPolicyV89.Candidate, count: Int = 1) =
        MessageEditorPolicyV89.accepts("com.whatsapp", 7, 1000, count, c)

    @Test fun currentComposerInBothSupportedApps() {
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            assertTrue(MessageEditorPolicyV89.accepts(pkg, 7, 1000, 1, editor(pkg)))
        }
        assertTrue(accepted(editor().copy(editable = false)))
        assertTrue(accepted(editor().copy(editTextClass = false)))
    }

    @Test fun missingOrAmbiguousQueryMustUseFallback() {
        for (count in listOf(0, 2, 3)) assertFalse(accepted(editor(), count))
        assertFalse(accepted(editor().copy(viewId = "com.whatsapp:id/search_src_text")))
        assertFalse(accepted(editor().copy(viewId = "com.whatsapp.w4b:id/entry")))
    }

    @Test fun unrelatedAppOrWindowMustUseFallback() {
        assertFalse(accepted(editor().copy(packageName = "com.other.app")))
        assertFalse(accepted(editor().copy(windowId = 8)))
        assertFalse(MessageEditorPolicyV89.accepts("com.whatsapp", -1, 1000, 1, editor()))
        assertFalse(MessageEditorPolicyV89.accepts("com.clone.app", 7, 1000, 1, editor("com.clone.app")))
    }

    @Test fun hiddenDisabledOrNonEditableViewsMustUseFallback() {
        assertFalse(accepted(editor().copy(visible = false)))
        assertFalse(accepted(editor().copy(enabled = false)))
        assertFalse(accepted(editor().copy(editable = false, editTextClass = false)))
    }

    @Test fun preserveV48GeometryIncludingBoundary() {
        assertTrue(accepted(editor().copy(top = 500, bottom = 580)))
        assertFalse(accepted(editor().copy(top = 500, bottom = 579)))
        assertFalse(accepted(editor().copy(right = 10)))
        assertFalse(accepted(editor().copy(bottom = 800)))
        assertFalse(MessageEditorPolicyV89.accepts("com.whatsapp", 7, 0, 1, editor()))
    }
}
''', encoding="utf-8")

gradle = Path("app/build.gradle.kts")
g = gradle.read_text(encoding="utf-8")
g = once(g, 'applicationIdSuffix = ".s24safev88"', 'applicationIdSuffix = ".s24latencyv89"')
g = once(g, "versionCode = 6", "versionCode = 89")
g = once(g, 'versionName = "0.19-bairro-first"', 'versionName = "89.0"')
gradle.write_text(g, encoding="utf-8")
strings = Path("app/src/main/res/values/strings.xml")
strings.write_text(once(strings.read_text(encoding="utf-8"),
                       "Rota Rápida (S24 V88)", "Rota Rápida (S24 V89)"), encoding="utf-8")
print("V89: current-window editor ID shortcut; original V48 fallback and send sequence retained")
