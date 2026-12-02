from pathlib import Path
import re

# V86 diagnostics only: preserve watcher interval, OCR, guard, send and confirmation.
p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s=p.read_text(encoding="utf-8")
def once(src,old,new):
    if src.count(old)!=1:
        raise SystemExit("V86 anchor not unique: "+old[:150]+" count="+str(src.count(old)))
    return src.replace(old,new,1)

anchor="    private fun trySendPendingRouteIfChatOpen(): Boolean {\n"
start=s.index(anchor)
end=s.index("    private fun sendRouteInCurrentChat(",start)
block=s[start:end]
state=r'''    private var v86Route: RouteResult? = null
    private var v86Attempts = 0
    private var v86RootMisses = 0
    private var v86EditorMisses = 0
    private var v86FirstAt = 0L
    private var v86LastAt = 0L
    private var v86MaxGap = 0L
    private var v86LastMissAt = 0L
    private var v86GapAtHit = -1L
    private var v86SinceMissAtHit = -1L
    private var v86RootMs = -1L
    private var v86Source = "NONE"
    private var v86EventLag = -1L
    private var v86WatchAttempts = 0
    private var v86EventAttempts = 0
    private var v86EditorAt = 0L
    private var v86ClickAt = 0L

    private fun v86Report(): String {
        val observedWait = if (v86FirstAt > 0L && v86EditorAt >= v86FirstAt) v86EditorAt - v86FirstAt else -1L
        val editorToClick = if (v86EditorAt > 0L && v86ClickAt >= v86EditorAt) v86ClickAt - v86EditorAt else -1L
        return "V86 GRUPO TRACE | trigger=$v86Source | attempts=$v86Attempts | watch=$v86WatchAttempts | events=$v86EventAttempts | rootMiss=$v86RootMisses | editorMiss=$v86EditorMisses | firstProbeToEditor="+observedWait+"ms | maxProbeGap="+v86MaxGap+"ms | lastProbeGap="+v86GapAtHit+"ms | lastMissToEditor="+v86SinceMissAtHit+"ms | root="+v86RootMs+"ms | eventDispatchLag="+v86EventLag+"ms | editorToClick="+editorToClick+"ms | releaseServerTime=UNKNOWN"
    }

'''
block=once(block,anchor,'    private fun trySendPendingRouteIfChatOpen(v86Trigger: String = "OTHER", v86EventUptime: Long = -1L): Boolean {\n')
old='''        val root = rootInActiveWindow ?: return false
        val lookupStartedAtV69 = SystemClock.elapsedRealtime()
        val editor = findPendingEditorFastV69(root) ?: return false

        val releasedAt = SystemClock.elapsedRealtime()'''
new=r'''        val v86Now = SystemClock.elapsedRealtime()
        if (v86Route !== route) {
            v86Route = route
            v86Attempts = 0; v86RootMisses = 0; v86EditorMisses = 0
            v86FirstAt = v86Now; v86LastAt = 0L; v86MaxGap = 0L; v86LastMissAt = 0L
            v86GapAtHit = -1L; v86SinceMissAtHit = -1L; v86RootMs = -1L
            v86Source = "NONE"; v86EventLag = -1L
            v86WatchAttempts = 0; v86EventAttempts = 0; v86EditorAt = 0L; v86ClickAt = 0L
        }
        val v86Gap = if (v86LastAt > 0L) v86Now - v86LastAt else -1L
        if (v86Gap > v86MaxGap) v86MaxGap = v86Gap
        v86LastAt = v86Now
        v86Attempts++
        if (v86Trigger == "WATCH") v86WatchAttempts++
        if (v86Trigger == "EVENT") v86EventAttempts++
        val v86DispatchLag = if (v86EventUptime >= 0L) (SystemClock.uptimeMillis() - v86EventUptime).coerceAtLeast(0L) else -1L
        val root = rootInActiveWindow ?: run {
            v86RootMisses++
            v86LastMissAt = SystemClock.elapsedRealtime()
            return false
        }
        val lookupStartedAtV69 = SystemClock.elapsedRealtime()
        val editor = findPendingEditorFastV69(root) ?: run {
            v86EditorMisses++
            v86LastMissAt = SystemClock.elapsedRealtime()
            return false
        }

        val releasedAt = SystemClock.elapsedRealtime()
        v86Source = v86Trigger
        v86EventLag = v86DispatchLag
        v86RootMs = lookupStartedAtV69 - v86Now
        v86GapAtHit = v86Gap
        v86SinceMissAtHit = if (v86LastMissAt > 0L) releasedAt - v86LastMissAt else -1L
        v86EditorAt = releasedAt'''
block=once(block,old,new)
s=s[:start]+state+block+s[end:]
w=s.index("private val pendingRouteSendWatchRunnable")
we=s.index("override fun onServiceConnected",w)
wb=s[w:we]
wb=once(wb,"trySendPendingRouteIfChatOpen()",'trySendPendingRouteIfChatOpen("WATCH")')
s=s[:w]+wb+s[we:]
a=s.index("override fun onAccessibilityEvent(")
b=s.find("\n    private fun ",a)
if b<0: raise SystemExit("V86 event boundary")
eb=s[a:b]
eb=once(eb,"trySendPendingRouteIfChatOpen()",'trySendPendingRouteIfChatOpen("EVENT", event.eventTime)')
s=s[:a]+eb+s[b:]
s=once(s,"val clickedAtV69 = SystemClock.elapsedRealtime()","val clickedAtV69 = SystemClock.elapsedRealtime()\n                v86ClickAt = clickedAtV69")
pattern=r'(adminUltraTotalMsV69 = if \(adminUltraCycleStartAtV69 > 0L\) \{\s*clickedAtV69 - adminUltraCycleStartAtV69\s*\} else \{\s*clickedAtV69 - startedAt\s*\})'
# Output only in existing final image report; no extra IPC or logging on click.
assert len(re.findall(pattern,s))==1,"V86 click report anchor"
line=next((x for x in s.splitlines() if 'appendLine("V69 GRUPO FECHADO | total=' in x),None)
assert line is not None
s=once(s,line,line+'\n                appendLine(v86Report())')
for marker in ['PENDING_ROUTE_SEND_WATCH_MS = 10L','hasExactNativeRouteProofV70(', 'V69 GRUPO FECHADO','V84 WARM','verifyAdminUltraFast(', 'clickNodeOrParent(sendNode)']:
    assert marker in s,marker
p.write_text(s,encoding="utf-8")
print("V86 diagnostic-only instrumentation applied; watcher interval and original send preserved")
