from pathlib import Path

p=Path("app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt")
s=p.read_text(encoding="utf-8")
def once(src,old,new):
    if src.count(old)!=1:
        raise SystemExit("V86.1 anchor not unique: "+old[:150]+" count="+str(src.count(old)))
    return src.replace(old,new,1)
def section(src,start,end):
    a=src.index(start)
    b=src.index(end,a+len(start))
    return a,b,src[a:b]

# Shorter delay only while an already-recognized route is actually pending.
# Keep existing single main-thread handler; no new workers, no busy loop.
a,b,w=section(s,"private val pendingRouteSendWatchRunnable","override fun onServiceConnected")
w=once(w,"handler.postDelayed(this, PENDING_ROUTE_SEND_WATCH_MS)",'''handler.postDelayed(this, if (pendingRoute != null && !processing && !alertSequenceRunning && Prefs.isEnabled(this@WhatsRouteAccessibilityService)) 5L else PENDING_ROUTE_SEND_WATCH_MS)''')
s=s[:a]+w+s[b:]

# Search the ID of the currently visible WhatsApp variant, not both variants.
# Unknown package retains original two IDs in the shared helper; pending path
# itself refuses non-WhatsApp roots. Existing geometry, BFS and text fallback remain.
a,b,e=section(s,"    private fun findPendingEditorFastV69(","    private var v86Route:")
e=once(e,'val viewIds = arrayOf("com.whatsapp:id/entry", "com.whatsapp.w4b:id/entry")','''val viewIds = when (root.packageName?.toString()) {
            "com.whatsapp" -> arrayOf("com.whatsapp:id/entry")
            "com.whatsapp.w4b" -> arrayOf("com.whatsapp.w4b:id/entry")
            else -> arrayOf("com.whatsapp:id/entry", "com.whatsapp.w4b:id/entry")
        }''')
s=s[:a]+e+s[b:]

# Cache the Bundle for this pending route and current editable profile.
# Rebuild on profile change; never reuse an accessibility node.
s=once(s,"    private var v86Route: RouteResult? = null",'''    private var v861PreparedRoute: RouteResult? = null
    private var v861PreparedName = ""
    private var v861PreparedId = ""
    private var v861PreparedModal = ""
    private var v861PreparedArgs: Bundle? = null
    private var v861PrepAt = 0L
    private var v861PrepReuse = false
    private var v861ProbeWorkTotal = 0L
    private var v861ProbeWorkMax = 0L

    private fun v861Prepare(route: RouteResult): Bundle {
        val cached = v861PreparedArgs
        if (cached != null && v861PreparedRoute === route &&
            v861PreparedName == messageNameV56 && v861PreparedId == messageIdV56 &&
            v861PreparedModal == messageModalV56) {
            return cached
        }
        v861PreparedRoute = route
        v861PreparedName = messageNameV56
        v861PreparedId = messageIdV56
        v861PreparedModal = messageModalV56
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, buildMessage(route.cage))
        }
        v861PreparedArgs = args
        v861PrepAt = SystemClock.elapsedRealtime()
        return args
    }

    private fun v861RecordProbe(start: Long) {
        val duration = SystemClock.elapsedRealtime() - start
        v861ProbeWorkTotal += duration
        if (duration > v861ProbeWorkMax) v861ProbeWorkMax = duration
    }

    private fun v861Report(): String {
        val avg = if (v86Attempts > 0) v861ProbeWorkTotal.toDouble() / v86Attempts else 0.0
        return "V86.1 GRUPO FAST | pendingWatch=5ms | idleWatch=10ms | preparedBeforeEditor="+v861PrepReuse+" | probeWorkAvg="+avg+"ms | probeWorkMax="+v861ProbeWorkMax+"ms | packageId=true | freshRoot=true"
    }

    private var v86Route: RouteResult? = null''')
a,b,t=section(s,"    private fun trySendPendingRouteIfChatOpen(","    private fun sendRouteInCurrentChat(")
t=once(t,"v86WatchAttempts = 0; v86EventAttempts = 0; v86EditorAt = 0L; v86ClickAt = 0L",'''v86WatchAttempts = 0; v86EventAttempts = 0; v86EditorAt = 0L; v86ClickAt = 0L
            v861ProbeWorkTotal = 0L; v861ProbeWorkMax = 0L; v861PrepReuse = false
            v861PreparedRoute = null; v861PreparedArgs = null
            v861Prepare(route)''')
t=once(t,"""            v86LastMissAt = SystemClock.elapsedRealtime()
            return false
        }
        val lookupStartedAtV69""","""            v86LastMissAt = SystemClock.elapsedRealtime()
            v861RecordProbe(v86Now)
            return false
        }
        val v861Pkg = root.packageName?.toString()
        if (v861Pkg != "com.whatsapp" && v861Pkg != "com.whatsapp.w4b") {
            v86RootMisses++
            v86LastMissAt = SystemClock.elapsedRealtime()
            v861RecordProbe(v86Now)
            return false
        }
        val lookupStartedAtV69""")
t=once(t,"""            v86EditorMisses++
            v86LastMissAt = SystemClock.elapsedRealtime()
            return false""","""            v86EditorMisses++
            v86LastMissAt = SystemClock.elapsedRealtime()
            v861RecordProbe(v86Now)
            return false""")
t=once(t,"        v86EditorAt = releasedAt","""        v86EditorAt = releasedAt
        v861RecordProbe(v86Now)""")
t=once(t,'''        val message = buildMessage(route.cage)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                message
            )
        }''','''        val args = v861Prepare(route)
        v861PrepReuse = v861PrepAt < releasedAt''')
s=s[:a]+t+s[b:]

# Limit the send-ID optimization to the pending flow; keep direct image/text
# callers identical and do not reuse stale root or click coordinates.
a,b,f=section(s,"    private fun findAdminUltraSendNodeFast(","    private fun verifyAdminUltraFast(")
f=once(f,"editorRect: Rect\n","editorRect: Rect,\n        pendingFastV861: Boolean = false\n")
f=once(f,'val sendIds = arrayOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")','''val sendIds = if (pendingFastV861) {
            when (root.packageName?.toString()) {
                "com.whatsapp" -> arrayOf("com.whatsapp:id/send")
                "com.whatsapp.w4b" -> arrayOf("com.whatsapp.w4b:id/send")
                else -> arrayOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")
            }
        } else arrayOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")''')
s=s[:a]+f+s[b:]
a=s.index("    private fun waitForAdminUltraSendReady(")
b=s.index("\n    private fun ",a+1)
f=s[a:b]
f=once(f,"findAdminUltraSendNodeFast(root, editorRect)","findAdminUltraSendNodeFast(root, editorRect, pendingFastV861 = true)")
s=s[:a]+f+s[b:]
s=once(s,"                appendLine(v86Report())","                appendLine(v86Report())\n                appendLine(v861Report())")

for marker in ['PENDING_ROUTE_SEND_WATCH_MS = 10L','hasExactNativeRouteProofV70(', 'V69 GRUPO FECHADO','V86 GRUPO TRACE','V86.1 GRUPO FAST','V84 WARM','verifyAdminUltraFast(', 'clickNodeOrParent(sendNode)', 'findMessageEditorFastV48(root)', 'verifySendResult(route, 0, 0)']:
    assert marker in s,marker
p.write_text(s,encoding="utf-8")
print("V86.1 pending-only 5ms watcher, package-specific ID search, profile-aware prepared Bundle; original click and fallback retained")
