package com.gy.rotarapida

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.app.NotificationChannel
import android.app.NotificationManager
import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

class WhatsRouteAccessibilityService : AccessibilityService() {

    companion object {
        private const val WHATSAPP = "com.whatsapp"
        private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"

        // Começamos conservador. Depois do primeiro teste no Poco F4
        // podemos reduzir esse valor.
        private const val IMAGE_OPEN_DELAY_MS = 140L

        private const val IMAGE_RETRY_DELAY_MS = 180L
        private const val SEND_BUTTON_DELAY_MS = 20L
        private const val DEDUP_MS = 8_000L
        private const val OCR_WARM_INTERVAL_V66_MS = 15_000L
        private const val OCR_WARM_MIN_GAP_V66_MS = 12_000L
        private const val KEEP_OCR_WARM_INTERVAL_MS = 15_000L
        private const val PENDING_ROUTE_SEND_WATCH_MS = 10L
        private const val DIRECT_MEDIASTORE_WATCH_MS = 10L
        private const val ROUTE_ALERT_CHANNEL_ID = "rota_enviada_20"
        private const val ROUTE_ALERT_COUNT = 20
        private const val ROUTE_ALERT_INTERVAL_MS = 2_000L
        private const val ROUTE_ALERT_BASE_ID = 9100
        private const val MEDIASTORE_RETRY_MS = 60L
        private const val MEDIASTORE_MAX_ATTEMPTS = 26
        private const val MEDIASTORE_TRIGGER_TOLERANCE_MS = 2_500L
        private const val LARGE_FILE_HEIGHT_PX = 2_200
        private const val DENSE_MIN_ROWS = 8
        private const val SEND_RETRY_DELAY_MS = 35L
        private const val SEND_MAX_ATTEMPTS = 0
        private const val IMAGE_REOPEN_COOLDOWN_MS = 15_000L
        private const val IMAGE_MIN_DOWNLOAD_WAIT_MS = 450L
        private const val IMAGE_DOWNLOAD_POLL_MS = 70L
        private const val IMAGE_DOWNLOAD_TIMEOUT_MS = 8_000L
    }

    private data class NodeItem(
        val text: String,
        val rect: Rect,
        val className: String,
        val clickable: Boolean,
        val editable: Boolean,
        val node: AccessibilityNodeInfo
    )

    private data class MediaImage(
        val uri: Uri,
        val id: Long,
        val displayName: String,
        val relativePath: String,
        val dateAddedMs: Long,
        val height: Int
    )

    private val handler = Handler(Looper.getMainLooper())
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private var v84Destroyed=false
    private var v84LastFullAt=0L
    private var v84WarmScanMs=0L
    private var v84WarmScanOk=false
    private var v84WarmFullCount=0
    private var v84WarmCount=0
    private var v84WarmOverlapAtRoute=false
    private var v84WarmKind="NONE"
    private var v84Requested="NOT_USED"
    private val v84NextStream=HashMap<Int,Boolean>()
    private var ocrWarmBusyV66 = false
    private var lastOcrWarmCompletedAtV66 = 0L
    private var lastOcrWarmDurationV66 = 0L

    private val ocrWarmRunnableV66 = object : Runnable {
        override fun run() {
            try {
                if (
                    !v84Destroyed && !processing &&
                    !analyzeScheduled && !ocrWarmBusyV66
                ) {
                    runOcrWarmV66()
                }
            } catch (_: Throwable) {
                // Warm-up e opcional e jamais pode bloquear a rota real.
            } finally {
                handler.postDelayed(this, OCR_WARM_INTERVAL_V66_MS)
            }
        }
    }

    private var keepWarmBusy = false

    private val keepOcrWarmRunnable = object : Runnable {
        override fun run() {
            try {
                if (
                    Prefs.isEnabled(this@WhatsRouteAccessibilityService) &&
                    Prefs.searchArmed(this@WhatsRouteAccessibilityService) &&
                    !processing &&
                    !keepWarmBusy
                ) {
                    keepOcrEngineWarm()
                }
            } catch (_: Throwable) {
                // Aquecimento e opcional; nunca pode interferir na rota real.
            } finally {
                handler.postDelayed(this, KEEP_OCR_WARM_INTERVAL_MS)
            }
        }
    }

    private var analyzeScheduled = false
    private var processing = false
    private var adminLockedConversationActive = false
    private var rmV37AdminLockSource="NONE"
    private var tdV37AdminLockSource="NONE"
    private var primed = false

    private var previousTexts: Set<String> = emptySet()
    private var previousFastTexts: Set<String> = emptySet()
    private var previousImageFingerprints: Set<String> = emptySet()
    private var imageHintUntil = 0L
    private var lastOpenedImageFingerprint = ""
    private var lastOpenedImageAt = 0L

    private var lastSentSignature = ""
    private var lastSentAt = 0L
    private var currentStartedAt = 0L
    private var speedDiagnosticSendStartedAt = 0L
    private var speedDiagnosticSendAttempts = 0
    private var speedDiagnosticSendMethod = "nenhum"
    private var tdCandidate=0L; private var tdOn=false; private var tdEvent=0L
    private var tdAnalyze=0L; private var tdCollectDone=0L; private var tdCollect=0L; private var tdParse=0L; private var tdRoute=0L
    private var tdStatusTexto=0L; private var tdStatusTextoDone=0L
    private var tdSend=0L; private var tdSendCollect=0L; private var tdEditor=0L; private var tdSet=0L; private var tdFilled=0L
    private var tdStatusEnvio=0L; private var tdStatusEnvioDone=0L
    private var tdReady=0L; private var tdReadyCollect=0L; private var tdReadyFound=0L; private var tdReadyPoll=0
    private var tdStatusReady=0L; private var tdStatusReadyDone=0L
    private var tdClick=0L; private var tdClickCollect=0L; private var tdCandidateSend=0L; private var tdAction=0L; private var tdClicked=0L
    private var tdConfirmCollect=0L; private var tdConfirmPoll=0; private var tdConfirmed=0L; private var tdNewItems=0
    private var tdHeld=0L; private var tdReleased=0L
    private var rmPending=false; private var rmCarry=false; private var rmUsed=false
    private var rmStarted=0L; private var rmClicked=0L; private var rmExpanded=0L
    private var rmClickMs=0L; private var rmPolls=0; private var rmMethod=""
    private var tdReadMoreUsed=false; private var tdReadMoreClicked=0L; private var tdReadMoreExpanded=0L
    private var tdReadMoreClickMs=0L; private var tdReadMorePolls=0; private var tdReadMoreMethod=""
    private var rmNodeChainV16:List<AccessibilityNodeInfo> = emptyList()
    private var rmParseSourceV16=""; private var rmParseItemsV16=0; private var rmParseRetriesV16=0
    private var rmTargetRectV17=Rect(); private var rmAnchorV17=""
    private var rmBeforeAnchorLenV18=0; private var rmGestureStageV18=0; private var rmProofV18=""
    private var tdReadMoreParseSourceV16=""; private var tdReadMoreParseItemsV16=0
    private var tdReadMoreProofV18=""
    private var rmDescWaitMsV20=0L; private var rmDescWaitPollsV20=0
    private var tdReadMoreDescWaitMsV20=0L; private var tdReadMoreDescWaitPollsV20=0
    private var rmDescWaitGenerationV21=0L; private var rmDescWaitActiveGenerationV21=0L
    private var tdV22BatchActive=false
    private var tdV22BatchEvent=0L
    private var tdV22FirstScheduleAt=0L
    private var tdV22FirstHandlerAt=0L
    private var tdV22RequestedDelay=0L
    private var tdV22ScheduleCount=0
    private var tdV22HandlerCount=0
    private var tdV22EventsWhilePending=0
    private var tdV22FirstLate=-1L
    private var tdV22LastLate=-1L
    private var tdV22MaxLate=0L
    private var rmV23CurrentScanned=0
    private var rmV23ProofCalls=0
    private var rmV23ProofTotalMs=0L
    private var rmV23ProofMaxMs=0L
    private var rmV23Proof0Ms=-1L
    private var rmV23Proof1Ms=-1L
    private var rmV23ScannedTotal=0
    private var rmV23ScannedMax=0
    private var rmV23Scanned0=-1
    private var rmV23Scanned1=-1
    private var rmV23LastPostAt=0L
    private var rmV23PollGap1=-1L
    private var rmV23PollLate1=-1L
    private var tdV23ProofCalls=0
    private var tdV23ProofTotalMs=0L
    private var tdV23ProofMaxMs=0L
    private var tdV23Proof0Ms=-1L
    private var tdV23Proof1Ms=-1L
    private var tdV23ScannedTotal=0
    private var tdV23ScannedMax=0
    private var tdV23Scanned0=-1
    private var tdV23Scanned1=-1
    private var tdV23PollGap1=-1L
    private var tdV23PollLate1=-1L
    private var rmV25ProofConfirmedAt=0L
    private var rmV25ReanalyzeAt=0L
    private var rmV25CollectDoneAt=0L
    private var rmV25ParserStartAt=0L
    private var rmV25ParserDoneAt=0L
    private var tdV25ProofConfirmedAt=0L
    private var tdV25ReanalyzeAt=0L
    private var tdV25CollectDoneAt=0L
    private var tdV25ParserStartAt=0L
    private var tdV25ParserDoneAt=0L
    private var tdV25RouteAt=0L
    private var rmV26AnalyzeAt=0L
    private var rmV26CollectDoneAt=0L
    private var rmV26CollectMs=0L
    private var rmV26NewItems=0
    private var rmV26DirectParseMs=0L
    private var rmV26ProofTextChars=0
    private var rmV26Fallback=false
    private var tdV26DirectUsed=false
    private var tdV26DirectParseMs=0L
    private var tdV26ProofTextChars=0
    private var tdV26Fallback=false
    private var rmV27TailReadyAt=0L
    private var rmV27DescStartAt=0L
    private var rmV27DescNewMs=0L
    private var rmV27DescRootMs=0L
    private var rmV27TargetScanMs=0L
    private var rmV27BandMs=0L
    private var rmV27ClickDoneAt=0L
    private var rmV27RetrySearchCalls=0
    private var rmV27RetrySearchTotalMs=0L
    private var rmV27RetrySearchMaxMs=0L
    private var rmV27RetryBandMs=0L
    private var tdV27CollectDoneAt=0L
    private var tdV27TailReadyAt=0L
    private var tdV27DescStartAt=0L
    private var tdV27DescNewMs=0L
    private var tdV27DescRootMs=0L
    private var tdV27TargetScanMs=0L
    private var tdV27BandMs=0L
    private var tdV27ClickDoneAt=0L
    private var tdV27RetrySearchCalls=0
    private var tdV27RetrySearchTotalMs=0L
    private var tdV27RetrySearchMaxMs=0L
    private var tdV27RetryBandMs=0L
    private var rmV33AnchorDepth=-1
    private var rmV33LocalCalls=0
    private var rmV33LocalTotalMs=0L
    private var rmV33LocalMaxMs=0L
    private var rmV33LocalWins=0
    private var rmV33BfsFallbacks=0
    private var rmV33LocalRefreshOk=false
    private var rmV33LocalChars=0
    private var rmV33LocalTruncated=true
    private var tdV33AnchorDepth=-1
    private var tdV33LocalCalls=0
    private var tdV33LocalTotalMs=0L
    private var tdV33LocalMaxMs=0L
    private var tdV33LocalWins=0
    private var tdV33BfsFallbacks=0
    private var tdV33LocalRefreshOk=false
    private var tdV33LocalChars=0
    private var tdV33LocalTruncated=true
    private var tdV34ParserDiag=""
    private var tdV36NormalizeDiag=""
    private var rmV29EditorStartAt=0L
    private var rmV29EditorDoneAt=0L
    private var rmV29EditorMs=0L
    private var rmV29AdminMs=0L
    private var rmV29AdminSkipped=false
    private var rmV29TailLoopStartAt=0L
    private var rmV29TailLoopDoneAt=0L
    private var rmV29TailLoopMs=0L
    private var tdV29EditorStartAt=0L
    private var tdV29EditorDoneAt=0L
    private var tdV29EditorMs=0L
    private var tdV29AdminMs=0L
    private var tdV29AdminSkipped=false
    private var tdV29TailLoopStartAt=0L
    private var tdV29TailLoopDoneAt=0L
    private var tdV29TailLoopMs=0L
    // V67: diagnostics only; no OCR calls, gestures or delays added.
    // V75: shadow-only color-band investigation, never changes send decisions.
    private var v77ShortCandidate=false
    private var v77EffectiveMinRows=8
    private var v76LeftShiftAccepted=false
    private var v76LeftShiftReason="NAO_AVALIADO"
    private var v76LeftShiftRows=0
    private var v76BairroAnchorExtended=false

    private var v75OriginalAgencyRatio=-1f
    private var v75OriginalPeakHits=0
    private var v75OtherAgencyRatio=-1f
    private var v75OtherPeakHits=0
    private var v75OtherStatus="NAO_NECESSARIA"

    private data class V75RivalBand(
        val ratio:Float,
        val hits:Int,
        val status:String
    )

    // Inspect only the already-created histogram when the original gate fails.
    // No new bitmap reads, OCR requests, crop changes, or accepted fallbacks.
    private fun v75InspectRivalAgencyBand(
        histogram:IntArray,
        originalBestBin:Int,
        originalBestHits:Int,
        minimumColumnHits:Int,
        xStart:Int,
        sampleStep:Int,
        bitmapWidth:Int
    ):V75RivalBand {
        if(bitmapWidth<=0 || sampleStep<=0 || originalBestBin<0)
            return V75RivalBand(-1f,0,"SEM_DADOS")

        val excludeBins=maxOf(8, (bitmapWidth*0.07f/sampleStep).toInt())
        var candidateBin=-1
        var candidateHits=0

        for(bin in histogram.indices){
            if(kotlin.math.abs(bin-originalBestBin)<excludeBins)continue
            val count=histogram[bin]
            if(count<minimumColumnHits)continue
            if(count>candidateHits){
                candidateHits=count
                candidateBin=bin
            }
        }
        if(candidateBin<0)return V75RivalBand(-1f,0,"SEM_PICO_RIVAL_FORTE")

        // Apply the exact same left-edge expansion as the original detector.
        val threshold=maxOf(4,(candidateHits*0.22f).toInt())
        var leftBin=candidateBin
        var consecutiveGaps=0
        var i=candidateBin-1
        while(i>=0){
            if(histogram[i]>=threshold){
                leftBin=i
                consecutiveGaps=0
            }else{
                consecutiveGaps++
                if(consecutiveGaps>=3)break
            }
            i--
        }

        val leftRatio=(xStart+leftBin*sampleStep).toFloat()/bitmapWidth
        val separated=kotlin.math.abs(candidateBin-originalBestBin)>=excludeBins
        val strong=candidateHits>=maxOf(minimumColumnHits,(originalBestHits*0.65f).toInt())

        // This label is NOT proof that a crop is correct. Additional independent
        // checks and real-image comparison are required before ever using it.
        val status=if(
            separated && strong && leftRatio in 0.42f..0.90f
        )"RIVAL_PLAUSIVEL_SOMENTE_DIAGNOSTICO" else "RIVAL_INCONCLUSIVO"

        return V75RivalBand(leftRatio,candidateHits,status)
    }

    private var v74DenseWhy="NAO_TENTADO"
    private var v74DetectedRows=0
    private var v74AgencyRatio=0f
    private var v74FallbackReason=""

    private var tracePathV67=""
    private var v81PixelBuffer:IntArray?=null
    private var v81PixelCount=0
    private var v81BufferReused=false
    private var v81AllocMs=0L
    private var v81AllocCpuMs=0L
    private var v81CopyMs=0L
    private var v81CopyCpuMs=0L
    private var v81ThinInput="0x0"
    private var v81SingleDim="0x0"
    private var v81ThinExpanded=false
    private var v82DecodeMode="NOT_USED"
    private var v82FdMs=0L
    private var v82StreamMs=0L
    private var v83RootMs=0L
    private var v83LookupMs=0L
    private var v83SendSource="NOT_USED"
    private var v80ThinMode="NOT_USED"
    private var v80SingleOcrMs=0L
    private var v79MatchRequests=0
    private var v79CacheHits=0
    private var v78ThinDecodeMs=0L
    private var v78ThinPlanMs=0L
    private var v78ThinPrepMs=0L
    private var v78ThinOcrMs=0L
    private var v78ThinExtractMs=0L
    private var v78ThinParseMs=0L
    private var v78DenseScanCpuMs=0L
    private var v78BairroPrepMs=0L
    private var v78BairroSelectMs=0L
    private var v78ThinTiles=0
    private var v78ThinCalls=0
    private var v78ThinErrors=0
    private var v78BairroHeight=0
    private var v78BairroWidth=0
    private var traceDecodeMsV67=0L
    private var traceScanMsV67=0L
    private var tracePrepMsV67=0L
    private var traceOcrMsV67=0L
    private var traceParseMsV67=0L

    private fun tracePathV67(stage:String) {
        tracePathV67=if(tracePathV67.isEmpty()) stage else tracePathV67+">"+stage
    }

    // POCO V70: require each textual route to be independently proven by ONE
    // freshly changed message-sized native accessibility field.
    // The older parser may pair a neighborhood from one node with a cage from
    // another during WhatsApp deletions, re-layouts and screen rebuilds.
    // Keep that parser, but do not permit sending without a same-source proof.
    private fun isDeletedEventTextV70(raw: String): Boolean {
        val n=RouteParser.normalize(raw)
        return "mensagem apagada" in n ||
            "mensagem excluida" in n ||
            "voce apagou esta mensagem" in n ||
            "essa mensagem foi apagada" in n ||
            "this message was deleted" in n ||
            "you deleted this message" in n
    }

    private val v85SeenRows = LinkedHashSet<String>()
    private var v85GuardDecision = "NOT_EVALUATED"

    private fun v85RememberRow(key:String) {
        v85SeenRows.add(key)
        if(v85SeenRows.size > 4096) {
            val iterator=v85SeenRows.iterator()
            if(iterator.hasNext()) { iterator.next(); iterator.remove() }
        }
    }

    private fun v85RememberBaseline(texts:Collection<String>) {
        for(raw in texts) {
            if(raw.indexOf("AT", ignoreCase=true)<0) continue
            for(row in TextOfferGuardV85.rows(raw)) v85RememberRow(row.key)
        }
    }

    private fun v85Matches(row:TextOfferGuardV85.Row, route:RouteResult):Boolean {
        val matched=RouteParser.matchPriority(row.neighborhood) ?: return false
        return matched.first==route.priorityIndex && matched.second==route.neighborhood &&
            row.cage.equals(route.cage.replace("-",""),ignoreCase=true)
    }

    private fun v85Log(reason:String,source:String) {
        v85GuardDecision=reason+" | source="+source
        android.util.Log.i("RotaRapidaV85",v85GuardDecision)
    }

    private fun v85AcceptRows(rows:List<TextOfferGuardV85.Row>, route:RouteResult, source:String):Boolean {
        val matching=rows.filter { v85Matches(it,route) }
        val fresh=matching.firstOrNull { it.key !in v85SeenRows }
        if(fresh==null) {
            v85Log(if(matching.isEmpty()) "BLOCK_NO_VALID_ROW" else "BLOCK_SEEN_ROW",source)
            return false
        }
        for(row in rows) v85RememberRow(row.key)
        v85Log("ACCEPT_VALID_ROW",source)
        return true
    }

    // The strict expanded-message proof is kept; never join different rows.
    private fun v85StrictProofRoute(raw:String):RouteResult? {
        return TextOfferGuardV85.rows(raw).asSequence()
            .filter { it.key !in v85SeenRows }
            .mapNotNull { row ->
                val match=RouteParser.matchPriority(row.neighborhood) ?: return@mapNotNull null
                RouteResult(match.second,row.cage,match.first)
            }.minByOrNull { it.priorityIndex }
    }

    private fun hasExactNativeRouteProofV70(fresh: List<NodeItem>, route: RouteResult): Boolean {
        val sw=resources.displayMetrics.widthPixels
        val sh=resources.displayMetrics.heightPixels
        val rows=ArrayList<TextOfferGuardV85.Row>()
        for(item in fresh) {
            val rect=item.rect
            if(item.editable || rect.isEmpty || rect.width()>sw*0.96f || rect.height()>sh*0.70f) continue
            val cls=item.className
            if(cls.contains("RecyclerView",ignoreCase=true) || cls.contains("ScrollView",ignoreCase=true)) continue
            val nativeFields=arrayOf(
                try { item.node.text?.toString().orEmpty() } catch(_:Throwable) { "" },
                try { item.node.contentDescription?.toString().orEmpty() } catch(_:Throwable) { "" }
            )
            for(raw in nativeFields) {
                if(raw.length !in 5..8000 || isDeletedEventTextV70(raw)) continue
                rows.addAll(TextOfferGuardV85.rows(raw))
            }
        }
        return v85AcceptRows(rows,route,"NATIVE_TEXT")
    }

    private var photoSuppressedTextV68=false
    private var photoEvidenceV68=""

    private var idOn=false; private var idStart=0L; private var idMediaFound=0L; private var idMediaStore=0L
    private var idDecode=0L; private var idScan=0L; private var idBairro=0L; private var idBairroOcr=0L
    private var idCage=0L; private var idCageOcr=0L; private var idRoute=0L
    private var idSend=0L; private var idSendCollect=0L; private var idEditor=0L; private var idSet=0L; private var idFilled=0L
    private var idReady=0L; private var idReadyFound=0L; private var idReadyPoll=0
    private var idClicked=0L; private var idAction=0L; private var idConfirmCollect=0L; private var idConfirmPoll=0; private var idConfirmed=0L
    private var idNeighborhood=""; private var idCageText=""; private var idHeight=0
    private var idEditorFastV48=false; private var idEditorFallbackV48=false
    private var idEditorVisitedV48=0; private var idEditorLookupMsV48=0L
    private var idAgencyAnchorV64=false; private var idAgencyRatioV64=0f; private var idBairroBandPxV64=0
    private var lastDenseWidthRatioV65=0f; private var idCageBandPxV65=0; private var idCageDenseRatioV65=0f
    private var idCageModeV66=""
    private var lastDenseRecoveryDebug = ""
    private var lastDensePriorityNeighborhood = ""
    private var lastDensePriorityIndex = -1
    private var lastDensePriorityCenterY = -1
    private var lastDensePriorityText = ""
    private var pendingRoute: RouteResult? = null
    private var alertSequenceRunning = false
    private var currentImageWallTimeMs = 0L
    private var lastMediaImageId = -1L


    private val pendingRouteSendWatchRunnable = object : Runnable {
        override fun run() {
            try {
                if (
                    Prefs.isEnabled(this@WhatsRouteAccessibilityService) &&
                    pendingRoute != null &&
                    !processing &&
                    !alertSequenceRunning
                ) {
                    trySendPendingRouteIfChatOpen()
                }
            } catch (_: Throwable) {
                // Nunca perde pendingRoute por causa do watcher.
            } finally {
                handler.postDelayed(this, PENDING_ROUTE_SEND_WATCH_MS)
            }
        }
    }


    private val directMediaStoreWatchRunnable = object : Runnable {
        override fun run() {
            try {
                checkDirectMediaStoreImage()
            } catch (_: Throwable) {
                // O watcher nunca pode derrubar o AccessibilityService.
            } finally {
                handler.postDelayed(this, DIRECT_MEDIASTORE_WATCH_MS)
            }
        }
    }

    // v52: botao flutuante via TYPE_ACCESSIBILITY_OVERLAY.
    // Nao exige permissao de "aparecer sobre outros apps": usa o proprio
    // AccessibilityService. Nao cria polling novo; so reage a toque/arraste
    // e a mudancas do SharedPreferences "enabled".
    private var floatingToggleV52: android.widget.TextView? = null
    private var floatingParamsV52: android.view.WindowManager.LayoutParams? = null
    private var floatingWindowManagerV52: android.view.WindowManager? = null

    @Volatile private var messageNameV56 = "Felipe lima de Castilho"
    @Volatile private var messageIdV56 = "1347515"
    @Volatile private var messageModalV56 = "Passeio"

    private fun refreshMessageProfileV56() {
        messageNameV56 = Prefs.messageName(this)
        messageIdV56 = Prefs.messageId(this)
        messageModalV56 = Prefs.messageModal(this)
    }

    private val floatingPrefsV52 by lazy {
        getSharedPreferences("rota_rapida", android.content.Context.MODE_PRIVATE)
    }

    private val floatingPrefsListenerV52 =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when(key){
                "enabled", "search_armed" ->
                    handler.post {
                        updateFloatingToggleAppearanceV52()
                        if(Prefs.isEnabled(this) && Prefs.searchArmed(this)) {
                            runOcrWarmV66()
                        }
                    }
                "floating_overlay_enabled" ->
                    handler.post {
                        if(Prefs.floatingOverlayEnabled(this))
                            showFloatingToggleV52()
                        else
                            removeFloatingToggleV52()
                    }
                "neighborhoods_v55" ->
                    handler.post {
                        RouteParser.configurePriorities(Prefs.neighborhoods(this))
                    }
                "message_name_v56", "message_id_v56", "message_modal_v56" ->
                    handler.post { refreshMessageProfileV56() }
            }
        }

    private fun dpV52(value:Int):Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun floatingBackgroundV52(enabled:Boolean):android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            shape=android.graphics.drawable.GradientDrawable.OVAL
            setColor(
                if(enabled)
                    android.graphics.Color.argb(225,46,125,50)
                else
                    android.graphics.Color.argb(210,75,75,75)
            )
            setStroke(dpV52(2),android.graphics.Color.argb(230,255,255,255))
        }
    }

    private fun updateFloatingToggleAppearanceV52(){
        val button=floatingToggleV52 ?: return
        val activeSearch=Prefs.isEnabled(this) && Prefs.searchArmed(this)
        button.text=if(activeSearch) "ON" else "OFF"
        button.contentDescription=
            if(activeSearch)
                "Rota Rapida procurando rota. Toque para parar."
            else
                "Rota Rapida parada. Toque para procurar novamente."
        button.background=floatingBackgroundV52(activeSearch)
    }

    private fun toggleBotFromFloatingV52(){
        val activeSearch=Prefs.isEnabled(this) && Prefs.searchArmed(this)

        if(activeSearch){
            Prefs.setSearchArmed(this,false)
            Prefs.setEnabled(this,false)
            processing=false
            pendingRoute=null
            analyzeScheduled=false
            Prefs.setStatus(this,"Automacao parada pelo botao flutuante.")
        }else{
            Prefs.setEnabled(this,true)
            Prefs.setSearchArmed(this,true)
            Prefs.setNeedsPrime(this,false)

            primed=false
            Prefs.setStatus(
                this,
                if(Prefs.groupName(this).isBlank())
                    "Automacao ligada pelo botao flutuante, mas falta configurar o grupo."
                else
                    "Procurar novamente ativado pelo botao flutuante."
            )
            handler.postDelayed({
                if(Prefs.isEnabled(this) && Prefs.searchArmed(this)) primeCurrentScreen()
            },80L)
        }

        updateFloatingToggleAppearanceV52()
    }

    private fun showFloatingToggleV52(){
        if(floatingToggleV52!=null)return

        val wm=getSystemService(android.content.Context.WINDOW_SERVICE)
            as? android.view.WindowManager ?: return
        floatingWindowManagerV52=wm

        val size=dpV52(48)
        val metrics=resources.displayMetrics
        val defaultX=(metrics.widthPixels-size-dpV52(10)).coerceAtLeast(0)
        val defaultY=(metrics.heightPixels/3).coerceAtLeast(0)

        val params=android.view.WindowManager.LayoutParams(
            size,
            size,
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply{
            gravity=android.view.Gravity.TOP or android.view.Gravity.START
            x=floatingPrefsV52.getInt("floating_x_v52",defaultX)
            y=floatingPrefsV52.getInt("floating_y_v52",defaultY)
        }
        floatingParamsV52=params

        val button=android.widget.TextView(this).apply{
            gravity=android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,10f)
            typeface=android.graphics.Typeface.DEFAULT_BOLD
            elevation=dpV52(6).toFloat()
            includeFontPadding=false
            setPadding(0,0,0,0)
        }
        floatingToggleV52=button
        updateFloatingToggleAppearanceV52()

        var downRawX=0f
        var downRawY=0f
        var startX=0
        var startY=0
        var dragged=false
        val dragThreshold=dpV52(6)

        button.setOnTouchListener { _, event ->
            when(event.actionMasked){
                android.view.MotionEvent.ACTION_DOWN -> {
                    downRawX=event.rawX
                    downRawY=event.rawY
                    startX=params.x
                    startY=params.y
                    dragged=false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx=(event.rawX-downRawX).toInt()
                    val dy=(event.rawY-downRawY).toInt()
                    if(!dragged && (kotlin.math.abs(dx)>dragThreshold || kotlin.math.abs(dy)>dragThreshold)){
                        dragged=true
                    }
                    if(dragged){
                        val maxX=(resources.displayMetrics.widthPixels-size).coerceAtLeast(0)
                        val maxY=(resources.displayMetrics.heightPixels-size).coerceAtLeast(0)
                        params.x=(startX+dx).coerceIn(0,maxX)
                        params.y=(startY+dy).coerceIn(0,maxY)
                        try{wm.updateViewLayout(button,params)}catch(_:Throwable){}
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if(dragged){
                        floatingPrefsV52.edit()
                            .putInt("floating_x_v52",params.x)
                            .putInt("floating_y_v52",params.y)
                            .apply()
                    }else{
                        toggleBotFromFloatingV52()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }

        try{
            wm.addView(button,params)
        }catch(_:Throwable){
            floatingToggleV52=null
            floatingParamsV52=null
            floatingWindowManagerV52=null
        }
    }

    private fun removeFloatingToggleV52(){
        val button=floatingToggleV52
        val wm=floatingWindowManagerV52
        if(button!=null && wm!=null){
            try{wm.removeView(button)}catch(_:Throwable){}
        }
        floatingToggleV52=null
        floatingParamsV52=null
        floatingWindowManagerV52=null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        RouteParser.configurePriorities(Prefs.neighborhoods(this))
        refreshMessageProfileV56()
        try{floatingPrefsV52.registerOnSharedPreferenceChangeListener(floatingPrefsListenerV52)}catch(_:Throwable){}
        if(Prefs.floatingOverlayEnabled(this)) showFloatingToggleV52()
        Prefs.setStatus(this, "Serviço de acessibilidade conectado.")
        createRouteAlertChannel()
        handler.post { runOcrWarmV66() }
        handler.removeCallbacks(ocrWarmRunnableV66)
        handler.postDelayed(ocrWarmRunnableV66, OCR_WARM_INTERVAL_V66_MS)
        handler.removeCallbacks(keepOcrWarmRunnable)
        handler.removeCallbacks(pendingRouteSendWatchRunnable)
        handler.postDelayed(pendingRouteSendWatchRunnable, PENDING_ROUTE_SEND_WATCH_MS)
        handler.removeCallbacks(directMediaStoreWatchRunnable)
        handler.postDelayed(directMediaStoreWatchRunnable, 80L)
        handler.postDelayed({ primeCurrentScreen() }, 350)
    }

    private fun isAdminLockedGroup(items: List<NodeItem>): Boolean {
        val allVisibleText = items.asSequence()
            .map { RouteParser.normalize(it.text) }
            .filter { it.isNotBlank() }
            .joinToString(" ")

        if (allVisibleText.isNotBlank()) {
            val directRestricted =
                allVisibleText.contains("somente admin") ||
                allVisibleText.contains("somente os admin") ||
                allVisibleText.contains("somente administrador") ||
                allVisibleText.contains("apenas admin") ||
                allVisibleText.contains("apenas os admin") ||
                allVisibleText.contains("so admin") ||
                allVisibleText.contains("so os admin") ||
                allVisibleText.contains("only admin") ||
                allVisibleText.contains("only administrators")

            val directSendMessage =
                allVisibleText.contains("enviar mensagens") ||
                allVisibleText.contains("enviar mensagem") ||
                (allVisibleText.contains("podem enviar") && allVisibleText.contains("mensagem")) ||
                allVisibleText.contains("send messages") ||
                allVisibleText.contains("send message")

            val explicitlyOpen =
                allVisibleText.contains("todos os membros podem enviar") ||
                allVisibleText.contains("todos podem enviar") ||
                allVisibleText.contains("all participants can send") ||
                allVisibleText.contains("everyone can send")

            if (directRestricted && directSendMessage && !explicitlyOpen) {
                rmV37AdminLockSource="DIRECT_BANNER"
                return true
            }
        }

        val latest = items.asSequence()
            .map { item ->
                val own = RouteParser.normalize(item.text)
                val text = if (isGroupSettingsSystemText(own)) {
                    own
                } else {
                    val cls = item.className
                    val genericContainer =
                        cls.contains("View", ignoreCase = true) ||
                        cls.contains("Frame", ignoreCase = true) ||
                        cls.contains("Layout", ignoreCase = true)
                    if (genericContainer) {
                        subtreeNormalizedText(item.node, maxDepth = 5)
                    } else {
                        ""
                    }
                }
                item to text
            }
            .filter { (_, text) -> isGroupSettingsSystemText(text) }
            .maxByOrNull { (item, _) -> item.rect.bottom }

        if (latest == null) {
            rmV37AdminLockSource="NONE"
            return false
        }

        val text = latest.second
        val openedForEveryone =
            text.contains("todos os membros") ||
            text.contains("all participants") ||
            text.contains("everyone")

        if (openedForEveryone) {
            rmV37AdminLockSource="CONFIG_OPEN"
            return false
        }

        val locked =
            text.contains("somente admin") ||
            text.contains("apenas admin") ||
            text.contains("only admin")

        rmV37AdminLockSource=if(locked) "CONFIG_LOCKED" else "NONE"
        return locked
    }

    private fun checkDirectMediaStoreImage() {
        if (
            !Prefs.isEnabled(this) ||
            !Prefs.searchArmed(this) ||
            processing ||
            pendingRoute != null ||
            alertSequenceRunning ||
            !hasImageReadPermission()
        ) return

        val root = rootInActiveWindow ?: return
        val packageName = root.packageName?.toString().orEmpty()
        val configuredGroup = Prefs.groupName(this)
        if (configuredGroup.isBlank() || !isTargetGroup(collectNodeItems(root), configuredGroup)) return

        // Para IMAGEM nao usamos mais editor nem mensagens de "somente admins".
        // Essas informacoes oscilam muito quando o admin abre/fecha o grupo varias
        // vezes. Se o WhatsApp esta em primeiro plano e a busca esta armada, um
        // arquivo novo do WhatsApp deve ser analisado normalmente.
        val whatsAppForeground =
            packageName == "com.whatsapp" ||
            packageName == "com.whatsapp.w4b"

        if (!whatsAppForeground) return

        // A janela de findNewestWhatsAppImage e curta de proposito. Atualizando o
        // horario em cada tick, pegamos somente arquivo realmente recente.
        val mediaStoreStarted = SystemClock.elapsedRealtime()
        currentImageWallTimeMs = System.currentTimeMillis()
        val media = findNewestWhatsAppImage() ?: return
        val mediaStoreMs = SystemClock.elapsedRealtime() - mediaStoreStarted
        idBegin(mediaStoreStarted, SystemClock.elapsedRealtime(), mediaStoreMs, media.height)

        // Reserva o arquivo antes de iniciar OCR para nenhum outro evento pegar o
        // mesmo ID em paralelo.
        lastMediaImageId = media.id
        currentStartedAt = SystemClock.elapsedRealtime()
        processing = true
        analyzeScheduled = false

        readMediaOriginal(media)
    }

    private fun keepOcrEngineWarm() {
        if (keepWarmBusy || processing || !Prefs.searchArmed(this)) return

        keepWarmBusy = true
        var tiny: Bitmap? = null

        try {
            tiny = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            val input = InputImage.fromBitmap(tiny, 0)

            recognizer.process(input)
                .addOnCompleteListener {
                    try {
                        tiny?.recycle()
                    } catch (_: Throwable) {}
                    keepWarmBusy = false
                }
        } catch (_: Throwable) {
            try {
                tiny?.recycle()
            } catch (_: Throwable) {}
            keepWarmBusy = false
        }
    }

    // Allow idle warming while disarmed only on external power. Never arm,
    // send or consume a real image from this routine.
    private fun v84WarmAllowed():Boolean {
        if(v84Destroyed || processing || analyzeScheduled || ocrWarmBusyV66) return false
        if(android.os.Build.VERSION.SDK_INT>=29) {
            val pm=getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
            if(pm!=null && pm.currentThermalStatus>=3) return false
        }
        if(Prefs.isEnabled(this) && Prefs.searchArmed(this)) return true
        val battery=registerReceiver(null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        return (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,0) ?: 0)!=0
    }

    private fun v84WarmDetector() {
        val saved_v74DenseWhy=v74DenseWhy
        val saved_v75OriginalAgencyRatio=v75OriginalAgencyRatio
        val saved_v75OriginalPeakHits=v75OriginalPeakHits
        val saved_v75OtherAgencyRatio=v75OtherAgencyRatio
        val saved_v75OtherPeakHits=v75OtherPeakHits
        val saved_v75OtherStatus=v75OtherStatus
        val saved_v76LeftShiftAccepted=v76LeftShiftAccepted
        val saved_v76LeftShiftReason=v76LeftShiftReason
        val saved_v76LeftShiftRows=v76LeftShiftRows
        val saved_v81AllocCpuMs=v81AllocCpuMs
        val saved_v81AllocMs=v81AllocMs
        val saved_v81BufferReused=v81BufferReused
        val saved_v81CopyCpuMs=v81CopyCpuMs
        val saved_v81CopyMs=v81CopyMs
        val saved_v81PixelCount=v81PixelCount
        val at=SystemClock.elapsedRealtime()
        var fixture:Bitmap?=null
        var crop:Bitmap?=null
        v84WarmScanOk=false
        try {
            val image=Bitmap.createBitmap(1384,523,Bitmap.Config.ARGB_8888)
            fixture=image
            val canvas=android.graphics.Canvas(image)
            canvas.drawColor(android.graphics.Color.WHITE)
            val paint=android.graphics.Paint()
            paint.color=android.graphics.Color.rgb(255,153,0)
            for(i in 0 until 29) {
                val y=12f+i*17f
                canvas.drawRect(750f,y,880f,y+13f,paint)
            }
            val detected=detectLargeTableCrop(image)
            crop=detected?.bitmap
            v84WarmScanOk=detected!=null
        } finally {
            if(crop!=null && crop!==fixture) crop.recycle()
            fixture?.recycle()
            v74DenseWhy=saved_v74DenseWhy
            v75OriginalAgencyRatio=saved_v75OriginalAgencyRatio
            v75OriginalPeakHits=saved_v75OriginalPeakHits
            v75OtherAgencyRatio=saved_v75OtherAgencyRatio
            v75OtherPeakHits=saved_v75OtherPeakHits
            v75OtherStatus=saved_v75OtherStatus
            v76LeftShiftAccepted=saved_v76LeftShiftAccepted
            v76LeftShiftReason=saved_v76LeftShiftReason
            v76LeftShiftRows=saved_v76LeftShiftRows
            v81AllocCpuMs=saved_v81AllocCpuMs
            v81AllocMs=saved_v81AllocMs
            v81BufferReused=saved_v81BufferReused
            v81CopyCpuMs=saved_v81CopyCpuMs
            v81CopyMs=saved_v81CopyMs
            v81PixelCount=saved_v81PixelCount
            v84WarmScanMs=SystemClock.elapsedRealtime()-at
        }
    }

    private fun runOcrWarmV66() {
        if(!v84WarmAllowed()) return
        val now=SystemClock.elapsedRealtime()
        if(lastOcrWarmCompletedAtV66>0L &&
            now-lastOcrWarmCompletedAtV66<OCR_WARM_MIN_GAP_V66_MS) return
        ocrWarmBusyV66=true
        var bitmap:Bitmap?=null
        val full=v84LastFullAt==0L || now-v84LastFullAt>=60_000L
        try {
            if(full) {
                v84WarmDetector()
                v84LastFullAt=SystemClock.elapsedRealtime()
            }
            val sample=Bitmap.createBitmap(if(full) 387 else 160,if(full) 812 else 64,Bitmap.Config.ARGB_8888)
            bitmap=sample
            val canvas=android.graphics.Canvas(sample)
            canvas.drawColor(android.graphics.Color.WHITE)
            val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.color=android.graphics.Color.BLACK
            paint.textSize=18f
            val names=arrayOf("Mata da Praia","Morada de Laranjeiras","Rosario","Manoel Plaza","Eurico","Praia da Baleia")
            for(i in 0 until (if(full) 29 else 2)) {
                canvas.drawText(names[i%names.size],8f,22f+i*27f,paint)
            }
            v84WarmKind=if(full) "FULL_SYNTHETIC" else "SMALL_TEXT"
            val started=SystemClock.elapsedRealtime()
            recognizer.process(InputImage.fromBitmap(sample,0))
                .addOnCompleteListener { task ->
                    try {
                        if(task.isSuccessful && !processing && !v84Destroyed) {
                            // Pure normalization only: no route acceptance or sending.
                            for(block in task.result.textBlocks) {
                                for(line in block.lines) RouteParser.normalize(line.text)
                            }
                        }
                    } finally {
                        sample.recycle()
                        lastOcrWarmDurationV66=SystemClock.elapsedRealtime()-started
                        lastOcrWarmCompletedAtV66=SystemClock.elapsedRealtime()
                        if(task.isSuccessful) {
                            v84WarmCount++
                            if(full) v84WarmFullCount++
                        }
                        ocrWarmBusyV66=false
                    }
                }
        } catch(_:Throwable) {
            bitmap?.recycle()
            ocrWarmBusyV66=false
        }
    }


    private fun warmUpRecognizer() {
        try {
            val tiny = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            val input = InputImage.fromBitmap(tiny, 0)

            recognizer.process(input)
                .addOnCompleteListener {
                    tiny.recycle()
                }
        } catch (_: Throwable) {
            // O aquecimento é opcional; o OCR real ainda tentará normalmente.
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!Prefs.isEnabled(this)) return

        val pkg = event.packageName?.toString().orEmpty()
        if (pkg != WHATSAPP && pkg != WHATSAPP_BUSINESS) return

        // Uma rota que JA foi encontrada continua pendente ate conseguir enviar.
        // Isso funciona mesmo se o grupo configurado tiver sido fechado.
        if (!processing && pendingRoute != null) {
            trySendPendingRouteIfChatOpen()
            return
        }

        // Depois de um envio confirmado, o bot fica PARADO indefinidamente.
        // So o botao PROCURAR NOVAMENTE rearma a busca.
        if (!Prefs.searchArmed(this)) return

        if (processing) return
        if (rmPending) return
        if (!analyzeScheduled) {
            tdCandidate = SystemClock.elapsedRealtime()
            if (!rmCarry) {
                rmUsed=false; rmStarted=0L; rmClicked=0L; rmExpanded=0L; rmClickMs=0L; rmPolls=0; rmMethod=""
            }
        }
        val tdV22Now=SystemClock.elapsedRealtime()
        if(!tdV22BatchActive || tdV22BatchEvent<=0L || tdV22Now-tdV22BatchEvent>1500L){
            tdV22BatchActive=true
            tdV22BatchEvent=tdV22Now
            tdV22FirstScheduleAt=0L
            tdV22FirstHandlerAt=0L
            tdV22RequestedDelay=0L
            tdV22ScheduleCount=0
            tdV22HandlerCount=0
            tdV22EventsWhilePending=0
            tdV22FirstLate=-1L
            tdV22LastLate=-1L
            tdV22MaxLate=0L
        }else if(analyzeScheduled){
            tdV22EventsWhilePending++
        }
        scheduleAnalyze(12L)
    }

    override fun onInterrupt() {
        Prefs.setStatus(this, "Serviço de acessibilidade interrompido.")
    }

    override fun onDestroy() {
        v84Destroyed=true
        handler.removeCallbacks(ocrWarmRunnableV66)
        try{floatingPrefsV52.unregisterOnSharedPreferenceChangeListener(floatingPrefsListenerV52)}catch(_:Throwable){}
        removeFloatingToggleV52()
        handler.removeCallbacks(keepOcrWarmRunnable)
        handler.removeCallbacks(pendingRouteSendWatchRunnable)
        handler.removeCallbacks(directMediaStoreWatchRunnable)
        recognizer.close()
        super.onDestroy()
    }

    private fun scheduleAnalyze(delayMs: Long) {
        if (analyzeScheduled) return
        analyzeScheduled = true

        val tdV22ScheduledAt=SystemClock.elapsedRealtime()
        if(tdV22BatchActive){
            tdV22ScheduleCount++
            if(tdV22FirstScheduleAt==0L){
                tdV22FirstScheduleAt=tdV22ScheduledAt
                tdV22RequestedDelay=delayMs
            }
        }
        handler.postDelayed({
            val tdV22RanAt=SystemClock.elapsedRealtime()
            if(tdV22BatchActive){
                tdV22HandlerCount++
                if(tdV22FirstHandlerAt==0L) tdV22FirstHandlerAt=tdV22RanAt
                val tdV22Late=(tdV22RanAt-tdV22ScheduledAt-delayMs).coerceAtLeast(0L)
                if(tdV22FirstLate<0L) tdV22FirstLate=tdV22Late
                tdV22LastLate=tdV22Late
                if(tdV22Late>tdV22MaxLate) tdV22MaxLate=tdV22Late
            }
            analyzeScheduled = false
            analyzeCurrentWindow()
        }, delayMs)
    }

    private fun primeCurrentScreen() {
        val root = rootInActiveWindow ?: return
        val items = collectNodeItems(root)

        previousTexts = textSignatures(items)
        previousFastTexts = items.asSequence()
            .map { it.text }
            .filter { it.isNotBlank() }
            .toSet()
        primed = true
    }

    private fun analyzeCurrentWindow() {
        if (rmPending) return
        if (processing || !Prefs.isEnabled(this)) return

        val tdAnalyzeLocal = SystemClock.elapsedRealtime()
        if(rmCarry && rmV25ProofConfirmedAt>0L && rmV25ReanalyzeAt==0L){
            rmV25ReanalyzeAt=tdAnalyzeLocal
        }
        val root = rootInActiveWindow ?: return
        val tdCollectStart = SystemClock.elapsedRealtime()
        val items = collectNodeItems(root)
        val configuredGroup = Prefs.groupName(this)
        if (configuredGroup.isBlank() || !isTargetGroup(items, configuredGroup)) {
            val reason = if (configuredGroup.isBlank()) {
                "BLOQUEADO: nome do grupo de testes vazio. Abra o app e toque em Salvar grupo de testes."
            } else {
                "BLOQUEADO: conversa atual não corresponde ao grupo de testes configurado."
            }
            if (Prefs.status(this) != reason) Prefs.setStatus(this, reason)
            previousTexts = textSignatures(items)
            previousFastTexts = items.asSequence().map { it.text }.filter { it.isNotBlank() }.toSet()
            primed = true
            return
        }
        val tdCollectDoneLocal = SystemClock.elapsedRealtime()
        if(rmCarry && rmV25ProofConfirmedAt>0L && rmV25CollectDoneAt==0L){
            rmV25CollectDoneAt=tdCollectDoneLocal
        }
        val tdCollectLocal = tdCollectDoneLocal - tdCollectStart

        // Conversa normal: tem editor. Grupo fechado pelo admin: nao tem editor,
        // mas exibe a faixa dizendo que somente admins podem enviar. Nos dois casos
        // a tela e uma conversa valida e deve continuar lendo TEXTO e IMAGEM.
        rmV29EditorStartAt=SystemClock.elapsedRealtime()
        val messageEditorAvailable = findMessageEditor(items) != null
        rmV29EditorDoneAt=SystemClock.elapsedRealtime()
        rmV29EditorMs=rmV29EditorDoneAt-rmV29EditorStartAt

        val v29AdminStart=SystemClock.elapsedRealtime()
        val adminLockedGroupNow = if(messageEditorAvailable){
            rmV29AdminSkipped=true
            rmV37AdminLockSource="EDITOR"
            false
        }else{
            rmV29AdminSkipped=false
            isAdminLockedGroup(items)
        }
        rmV29AdminMs=SystemClock.elapsedRealtime()-v29AdminStart

        if (messageEditorAvailable) {
            // O admin liberou o grupo (ou estamos em uma conversa normal).
            adminLockedConversationActive = false
        } else if (adminLockedGroupNow) {
            // Memoriza o bloqueio porque o aviso pode sumir da arvore em eventos
            // seguintes mesmo continuando na mesma conversa.
            adminLockedConversationActive = true
        }

        if (!messageEditorAvailable && !adminLockedConversationActive) {
            previousTexts = textSignatures(items)
        previousFastTexts = items.asSequence()
            .map { it.text }
            .filter { it.isNotBlank() }
            .toSet()
            primed = true
            return
        }

        if (!Prefs.searchArmed(this)) return

        // TEXT TAIL DELTA v6 A/B:
        // Uma mensagem nova do WhatsApp aparece no fim da conversa. Para uma rota
        // textual valida, evita percorrer/hashear TODA a arvore: varre de baixo para
        // cima e para depois de encontrar o bloco novo + 6 textos antigos consecutivos.
        // Se nao achar rota, o fallback logo abaixo reconstrui o baseline completo.
        rmV29TailLoopStartAt=SystemClock.elapsedRealtime()
        v85RememberBaseline(previousFastTexts)
        val tfNewItemsReverse = ArrayList<NodeItem>(8)
        val tfNewKeys = LinkedHashSet<String>(8)
        var tfSawNew = false
        var tfOldAfterNew = 0
        if (primed) {
            for (i in items.indices.reversed()) {
                val item = items[i]
                val key = item.text
                if (key.isBlank()) continue

                if (key !in previousFastTexts) {
                    tfSawNew = true
                    tfOldAfterNew = 0
                    tfNewItemsReverse.add(item)
                    tfNewKeys.add(key)
                    // Limite defensivo: uma rota textual normal usa poucos nos.
                    if (tfNewItemsReverse.size >= 32) break
                } else if (tfSawNew) {
                    tfOldAfterNew++
                    if (tfOldAfterNew >= 6) break
                }
            }
        }
        val tfNewItems = tfNewItemsReverse.asReversed()

        // New image MUST reach the image OCR. The accessibility tree may
        // contain flattened captions that mix Rosário with another cage.
        val photoIncomingV68 = if (primed && tfNewItems.isNotEmpty()) {
            val hintV68 = SystemClock.elapsedRealtime() < imageHintUntil
            val newItemsV68 = tfNewItems.toSet()
            val newVisualV68 = findImageCandidates(items).any { image ->
                image in newItemsV68 && imageFingerprint(image) !in previousImageFingerprints
            }
            if (hintV68 || newVisualV68) {
                val last = tfNewItems.last()
                val nativeLength = try {
                    last.node.text?.length ?: 0
                } catch (_: Throwable) { 0 }
                val descLength = try {
                    last.node.contentDescription?.length ?: 0
                } catch (_: Throwable) { 0 }
                photoEvidenceV68 =
                    "hint=$hintV68 visual=$newVisualV68 " +
                    "nodes=${tfNewItems.size} raw=$nativeLength desc=$descLength"
                true
            } else {
                photoEvidenceV68="text-only"
                false
            }
        } else {
            false
        }
        photoSuppressedTextV68 = photoIncomingV68

        rmV29TailLoopDoneAt=SystemClock.elapsedRealtime()
        rmV29TailLoopMs=rmV29TailLoopDoneAt-rmV29TailLoopStartAt
        if(primed && tfNewItems.isNotEmpty()) rmV27TailReadyAt=SystemClock.elapsedRealtime()

        // READ MORE FAST v10: nunca escolhe prioridade usando balao novo truncado.
        // Mensagens sem Ler mais seguem direto para o parser v6.
        if (primed && Prefs.searchArmed(this) && tfNewItems.isNotEmpty() && !rmPending && !rmCarry) {
            rmV27DescStartAt=SystemClock.elapsedRealtime()
            rmV27DescRootMs=0L
            rmV27TargetScanMs=0L
            val v27DescNewStart=SystemClock.elapsedRealtime()
            val descTargetNew=findReadMoreDescFromNewItemsV15(tfNewItems)
            rmV27DescNewMs=SystemClock.elapsedRealtime()-v27DescNewStart

            val v30TargetStart=SystemClock.elapsedRealtime()
            val readMoreTarget=if(descTargetNew==null){
                findNewestReadMoreTargetV12(tfNewItems)
            }else null
            rmV27TargetScanMs=SystemClock.elapsedRealtime()-v30TargetStart

            val descTarget=if(descTargetNew!=null){
                descTargetNew
            }else if(readMoreTarget!=null){
                // v30: message is visibly truncated; skip the expensive whole-root
                // scan and enter the existing tokenized DESC_WAIT below.
                null
            }else{
                val v27RootStart=SystemClock.elapsedRealtime()
                val v27RootTarget=findNewestReadMoreDescTargetV14()
                rmV27DescRootMs=SystemClock.elapsedRealtime()-v27RootStart
                v27RootTarget
            }
            if(descTarget!=null){
                rmV26AnalyzeAt=tdAnalyzeLocal
                rmV26CollectDoneAt=tdCollectDoneLocal
                rmV26CollectMs=tdCollectLocal
                rmV26NewItems=tfNewItems.size
                rememberReadMoreChainV16(descTarget.node)
                val before=ReadMoreBandStatsV12(0,0,false,false)
                rmV27BandMs=0L
                val t=SystemClock.elapsedRealtime()
                val ok=try{descTarget.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)}catch(_:Throwable){false}
                val done=SystemClock.elapsedRealtime()
                if(ok){
                    rmV27ClickDoneAt=done
                    rmUsed=true; rmPending=true; rmCarry=true; rmStarted=t; rmClicked=done
                    rmClickMs=done-t; rmExpanded=0L; rmPolls=0
                    rmDescWaitGenerationV21++
                    rmDescWaitActiveGenerationV21=0L
                    rmDescWaitMsV20=0L; rmDescWaitPollsV20=0
                    rmMethod=if(descTargetNew!=null) "DESC_NEWITEM" else "DESC_ROOT"
                    waitForReadMoreExpansionV12(descTarget.rect,before,t,0,false)
                    return
                }
            }
            if(readMoreTarget!=null){
                rmV26AnalyzeAt=tdAnalyzeLocal
                rmV26CollectDoneAt=tdCollectDoneLocal
                rmV26CollectMs=tdCollectLocal
                rmV26NewItems=tfNewItems.size
                // Do NOT use GESTURE/G2/G3/G4/G5. The M52 trace proved those can
                // miss the inline label. Wait briefly for WhatsApp to expose the
                // actual clickable contentDescription="Ler mais" node instead.
                val waitStart=SystemClock.elapsedRealtime()
                rmDescWaitGenerationV21++
                val waitGeneration=rmDescWaitGenerationV21
                rmDescWaitActiveGenerationV21=waitGeneration
                rmPending=true; rmCarry=false; rmUsed=false
                rmDescWaitMsV20=0L; rmDescWaitPollsV20=0
                handler.postDelayed({waitForReadMoreDescV20(waitStart,1,waitGeneration)},5L)
                return
            }
        }

        // Tenta a rota textual antes de qualquer varredura global/preparo de imagem.
        // Se nao houver rota textual valida, o fluxo antigo de imagem continua
        // exatamente abaixo.
        if (primed && Prefs.searchArmed(this) && tfNewItems.isNotEmpty() && !photoIncomingV68) {
            val tfScreenHeight = resources.displayMetrics.heightPixels
            val tfParseStart = SystemClock.elapsedRealtime()
            if(rmCarry && rmV25ProofConfirmedAt>0L) rmV25ParserStartAt=tfParseStart
            val tfRoute = if(rmCarry){
                parseExpandedReadMoreBubbleV16(tfScreenHeight)
            }else{
                RouteParser.parseScreenTexts(
                    tfNewItems.map {
                        ScreenText(
                            text = it.text,
                            left = it.rect.left,
                            top = it.rect.top,
                            right = it.rect.right,
                            bottom = it.rect.bottom
                        )
                    },
                    tfScreenHeight
                ) ?: RouteParser.parsePlainTexts(tfNewItems.map { it.text })
            }
            val tfParseDone = SystemClock.elapsedRealtime()
            if(rmCarry && rmV25ProofConfirmedAt>0L) rmV25ParserDoneAt=tfParseDone

            if(rmCarry && tfRoute==null){
                rmParseRetriesV16++
                if(rmParseRetriesV16<=25){
                    handler.postDelayed({analyzeCurrentWindow()},8L)
                }else{
                    // Never freeze on a failed Read-more parse. Also absorb the
                    // expanded message into the baseline so a later accessibility
                    // event cannot send Rosario (or another partial tail) by mistake.
                    previousFastTexts = items.asSequence()
                        .map { it.text }
                        .filter { it.isNotBlank() }
                        .toSet()
                    rmPending=false; rmCarry=false
                    val anchorInfo=if(rmAnchorV17.isBlank()) "sem-anchor" else "anchor-ok"
                    Prefs.setStatus(this,"TEXT v17: Ler mais abriu, mas a mensagem completa nao foi isolada apos ${rmParseRetriesV16} tentativas ($anchorInfo). Nenhuma rota parcial foi enviada; aguardando a proxima rota.")
                }
                return
            }

            val deletedNewTextV70=tfNewItems.any { isDeletedEventTextV70(it.text) }
            val nativeProvenV70= !deletedNewTextV70 &&
                tfRoute != null && hasExactNativeRouteProofV70(tfNewItems, tfRoute)
            if (nativeProvenV70 && tfRoute != null && !isDuplicate(tfRoute)) {
                // Durante a corrida, atualiza somente com o pequeno bloco novo.
                // O app para apos enviar; ao rearmar, o baseline completo e refeito.
                if (tfNewKeys.isNotEmpty()) {
                    previousFastTexts = previousFastTexts + tfNewKeys
                }
                currentStartedAt = SystemClock.elapsedRealtime()
                if(rmV25ProofConfirmedAt>0L){
                    tdV25ProofConfirmedAt=rmV25ProofConfirmedAt
                    tdV25ReanalyzeAt=rmV25ReanalyzeAt
                    tdV25CollectDoneAt=rmV25CollectDoneAt
                    tdV25ParserStartAt=rmV25ParserStartAt
                    tdV25ParserDoneAt=rmV25ParserDoneAt
                    tdV25RouteAt=currentStartedAt
                }
                if(rmV26Fallback){
                    tdV26DirectUsed=false
                    tdV26DirectParseMs=rmV26DirectParseMs
                    tdV26ProofTextChars=rmV26ProofTextChars
                    tdV26Fallback=true
                }
                tdBegin(
                    if (tdCandidate > 0L) tdCandidate else tdAnalyzeLocal,
                    tdAnalyzeLocal,
                    tdCollectDoneLocal,
                    tdCollectLocal,
                    tfParseDone - tfParseStart,
                    currentStartedAt,
                    tfNewItems.size
                )
                processing = true
                sendRouteInCurrentChat(tfRoute)
                return
            }
        }

        // Apenas quando o TAIL FAST nao produziu uma rota valida pagamos a
        // varredura completa. Assim imagem/fallback conservam o comportamento antigo.
        previousFastTexts = items.asSequence()
            .map { it.text }
            .filter { it.isNotBlank() }
            .toSet()
        val currentSignatures = textSignatures(items)

        if (!primed) {
            // Nao engole a primeira rota. Se o service ainda nao conseguiu criar
            // uma referencia antes de chegar ao WhatsApp, considera a tela atual
            // como potencialmente nova e continua a analise neste mesmo evento.
            previousTexts = emptySet()
            primed = true
        }

        val newItems = items.filter { item ->
            val signature = RouteParser.normalize(item.text)
            signature.isNotBlank() && signature !in previousTexts
        }

        previousTexts = currentSignatures

        // ---------------- TEXTO ----------------
        val screenHeight = resources.displayMetrics.heightPixels

        val tdParseStart = SystemClock.elapsedRealtime()
        val textRoute =
            RouteParser.parseScreenTexts(
                newItems.map {
                    ScreenText(
                        text = it.text,
                        left = it.rect.left,
                        top = it.rect.top,
                        right = it.rect.right,
                        bottom = it.rect.bottom
                    )
                },
                screenHeight
            )
                ?: RouteParser.parsePlainTexts(newItems.map { it.text })
        val tdParseDone = SystemClock.elapsedRealtime()

        if (!photoIncomingV68 && textRoute != null &&
            newItems.none { isDeletedEventTextV70(it.text) } &&
            hasExactNativeRouteProofV70(newItems, textRoute) &&
            !isDuplicate(textRoute)) {
            currentStartedAt = SystemClock.elapsedRealtime()
            tdBegin(if(tdCandidate>0L) tdCandidate else tdAnalyzeLocal, tdAnalyzeLocal, tdCollectDoneLocal, tdCollectLocal, tdParseDone-tdParseStart, currentStartedAt, newItems.size)
            processing = true
            sendRouteInCurrentChat(textRoute)
            return
        }

    }

    private fun hasImageReadPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun findNewestWhatsAppImage(): MediaImage? {
        if (!hasImageReadPermission()) return null

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.HEIGHT
        )

        // DATE_ADDED usa segundos. Abrimos uma janela curta para tolerar a ordem
        // entre o evento de acessibilidade e a gravacao real do arquivo.
        val minimumAddedSeconds =
            ((currentImageWallTimeMs - MEDIASTORE_TRIGGER_TOLERANCE_MS) / 1000L)
                .coerceAtLeast(0L)

        val selection =
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND " +
                "${MediaStore.Images.Media.DATE_ADDED} >= ?"

        val selectionArgs = arrayOf(
            "%WhatsApp%Images%",
            minimumAddedSeconds.toString()
        )

        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        return try {
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val pathCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    if (id == lastMediaImageId) continue

                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    )

                    return@use MediaImage(
                        uri = uri,
                        id = id,
                        displayName = cursor.getString(nameCol).orEmpty(),
                        relativePath = cursor.getString(pathCol).orEmpty(),
                        dateAddedMs = cursor.getLong(dateCol) * 1000L,
                        height = cursor.getInt(heightCol)
                    )
                }

                null
            }
        } catch (error: Throwable) {
            Prefs.setStatus(
                this,
                "Erro ao procurar arquivo do WhatsApp: " +
                    (error.message ?: error.javaClass.simpleName)
            )
            null
        }
    }

    private fun finishFileOnlyFailure(message: String) {
        processing = false
        Prefs.setStatus(this, message)
        idOn = false
        handler.postDelayed({ primeCurrentScreen() }, 120L)
    }

    private fun readImageFromMediaStoreOrFallback(
        targetRect: Rect,
        fingerprint: String,
        attempt: Int
    ) {
        // targetRect/fingerprint ficam na assinatura apenas para compatibilidade
        // com a v0.14. A v0.15 NAO abre mais a miniatura em nenhuma hipotese.
        if (!processing) return

        if (!hasImageReadPermission()) {
            finishFileOnlyFailure(
                "Sem permissao para Fotos. Leitura pela tela esta desativada; " +
                    "permita TODAS as fotos no app."
            )
            return
        }

        val media = findNewestWhatsAppImage()

        if (media == null) {
            if (attempt < MEDIASTORE_MAX_ATTEMPTS) {
                if (attempt == 0) {
                    Prefs.setStatus(
                        this,
                        "Imagem detectada; aguardando o arquivo aparecer nos arquivos..."
                    )
                }

                handler.postDelayed(
                    {
                        readImageFromMediaStoreOrFallback(
                            targetRect,
                            fingerprint,
                            attempt + 1
                        )
                    },
                    MEDIASTORE_RETRY_MS
                )
            } else {
                finishFileOnlyFailure(
                    "O arquivo da imagem nao apareceu no MediaStore. " +
                        "Nao abri a foto no WhatsApp."
                )
            }
            return
        }

        lastMediaImageId = media.id
        readMediaOriginal(media)
    }

    private data class ColorTableCrop(
        val bitmap: Bitmap,
        val widthRatio: Float,
        val scanMs: Long,
        val rowCount: Int,
        val agencyRatio: Float,
        val topOffset: Int
    )

    private fun isAgencyColor(pixel: Int): Boolean {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF

        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        if (maxC - minC < 38) return false

        // Verde vivo dos botoes/estado disponivel.
        val green =
            g >= 95 &&
            g >= r + 24 &&
            g >= b + 18

        // Laranja vivo usado em outro estado da coluna Agency.
        val orange =
            r >= 145 &&
            g >= 65 &&
            g <= 205 &&
            r >= g + 22 &&
            g >= b + 18

        return green || orange
    }

    private fun v74RejectDense(reason:String):ColorTableCrop? {
        v74DenseWhy=reason
        return null
    }

    @Synchronized
    private fun detectLargeTableCrop(source: Bitmap): ColorTableCrop? {
        val started = SystemClock.elapsedRealtime()
        val w = source.width
        val h = source.height

        if (w < 500 || h < 100) return v74RejectDense("DIMENSOES")

        // Procura a coluna colorida apenas na metade direita, onde Agency fica.
        // Passo 4 reduz muito o custo sem perder a faixa larga dos botoes.
        val step = 4
        val xStart = (w * 0.38f).toInt().coerceIn(0, w - 1)
        val yStart = (h * 0.015f).toInt().coerceIn(0, h - 1)
        val yEnd = (h * 0.985f).toInt().coerceIn(yStart + 1, h)

        // v9: one native bulk read instead of thousands of Bitmap.getPixel calls.
        // Geometry and sampling steps below remain byte-for-byte equivalent.
        val bulkPixels = try {
            val v81AllocAt=SystemClock.elapsedRealtime()
            val v81AllocCpuAt=SystemClock.currentThreadTimeMillis()
            val count=w*h
            val previous=v81PixelBuffer
            val pixels=if(previous!=null && previous.size==count) {
                v81BufferReused=true
                previous
            } else {
                IntArray(count).also {
                    if(count<=1500000) v81PixelBuffer=it
                }
            }
            v81PixelCount=count
            v81AllocMs=SystemClock.elapsedRealtime()-v81AllocAt
            v81AllocCpuMs=SystemClock.currentThreadTimeMillis()-v81AllocCpuAt
            val v81CopyAt=SystemClock.elapsedRealtime()
            val v81CopyCpuAt=SystemClock.currentThreadTimeMillis()
            source.getPixels(pixels, 0, w, 0, 0, w, h)
            v81CopyMs=SystemClock.elapsedRealtime()-v81CopyAt
            v81CopyCpuMs=SystemClock.currentThreadTimeMillis()-v81CopyCpuAt
            pixels
        } catch (_: Throwable) {
            return v74RejectDense("RETORNO_2")
        }

        val bins = ((w - xStart) / step + 2).coerceAtLeast(2)
        val xHits = IntArray(bins)

        var totalHits = 0

        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < w) {
                val pixel = bulkPixels[y * w + x]
                if (isAgencyColor(pixel)) {
                    val bin = ((x - xStart) / step).coerceIn(0, bins - 1)
                    xHits[bin]++
                    totalHits++
                }
                x += step
            }
            y += step
        }

        if (totalHits < 120) return v74RejectDense("COR_INSUFICIENTE")

        var bestBin = -1
        var bestHits = 0
        for (i in xHits.indices) {
            if (xHits[i] > bestHits) {
                bestHits = xHits[i]
                bestBin = i
            }
        }

        // Uma coluna real precisa aparecer em muitas alturas diferentes.
        val sampledRows = ((yEnd - yStart) / step).coerceAtLeast(1)
        val minColumnHits = maxOf(18, (sampledRows * 0.055f).toInt())
        if (bestBin < 0 || bestHits < minColumnHits) return v74RejectDense("AGENCIA_COLUNA_FRACA")

        // Expande para a esquerda/direita enquanto o histograma ainda parece
        // pertencer ao mesmo bloco colorido. O limite esquerdo e o que importa.
        val bandThreshold = maxOf(4, (bestHits * 0.22f).toInt())

        var leftBin = bestBin
        var gaps = 0
        var i = bestBin - 1
        while (i >= 0) {
            if (xHits[i] >= bandThreshold) {
                leftBin = i
                gaps = 0
            } else {
                gaps++
                if (gaps >= 3) break
            }
            i--
        }

        val agencyLeft = xStart + leftBin * step

        // Agency precisa estar realmente na metade direita. Se cair cedo demais,
        // provavelmente detectamos outra cor da imagem e nao arriscamos o crop.
        val agencyRatio = agencyLeft.toFloat() / w.toFloat()
        // Capture the rejected candidate BEFORE the range guard (V74 showed 0%).
        v75OriginalAgencyRatio=agencyRatio
        v75OriginalPeakHits=bestHits
        // V76: DO NOT simply relax 42%; independently check the strength of
        // the existing orange-column peak. Use no extra bitmap reads or OCR.
        val v76LeftNarrow =
            agencyRatio >= 0.365f && agencyRatio < 0.42f &&
            bestHits >= maxOf(36, minColumnHits * 2) &&
            totalHits >= 200 &&
            leftBin <= bestBin
        v76LeftShiftAccepted=v76LeftNarrow
        if(v76LeftNarrow) {
            v76LeftShiftReason="COLUNA_ESQUERDA_ELEGIVEL"
        } else if(agencyRatio < 0.42f) {
            v76LeftShiftReason="ESQUERDA_SEM_PROVAS"
        } else {
            v76LeftShiftReason="LAYOUT_ORIGINAL"
        }

        if ((agencyRatio < 0.42f && !v76LeftNarrow) || agencyRatio > 0.95f) {
            val other=v75InspectRivalAgencyBand(
                xHits,bestBin,bestHits,minColumnHits,xStart,step,w
            )
            v75OtherAgencyRatio=other.ratio
            v75OtherPeakHits=other.hits
            v75OtherStatus=other.status
            return v74RejectDense("AGENCIA_FORA_FAIXA")
        }

        // Mantem alguns pixels antes de Agency para nao cortar o final do Bairro.
        val rightMargin = maxOf(12, (w * 0.012f).toInt())
        val cropRight = (agencyLeft + rightMargin).coerceIn(1, w)
        val widthRatio = cropRight.toFloat() / w.toFloat()

        // Se quase nao houver reducao, nao vale criar bitmap/rodar caminho especial.
        if (widthRatio > 0.90f ||
            (widthRatio < 0.42f && !v76LeftNarrow) ||
            (v76LeftNarrow && widthRatio < 0.375f)
        ) return v74RejectDense("RECORTE_HORIZONTAL_INVALIDO")

        // Agora descobre a faixa vertical da tabela olhando APENAS perto da coluna
        // Agency detectada. Isso remove cabecalho/rodape/espacos sem fazer OCR.
        val bandX1 = (agencyLeft - maxOf(12, w / 80)).coerceIn(0, w - 1)
        val bandX2 = (agencyLeft + maxOf(60, w / 10)).coerceIn(bandX1 + 1, w)

        var minColorY = h
        var maxColorY = -1
        var bandHits = 0

        y = yStart
        while (y < yEnd) {
            var x = bandX1
            var rowHit = false
            while (x < bandX2) {
                if (isAgencyColor(bulkPixels[y * w + x])) {
                    rowHit = true
                    bandHits++
                    break
                }
                x += step
            }

            if (rowHit) {
                if (y < minColorY) minColorY = y
                if (y > maxColorY) maxColorY = y
            }
            y += step
        }

        if (bandHits < 12 || maxColorY <= minColorY) return v74RejectDense("BANDA_COR_INSUFICIENTE")

        // Conta blocos horizontais verdes/laranjas. Cada botao de Agency ocupa
        // uma linha da tabela e existe pelo menos uma pequena separacao vertical
        // entre dois botoes consecutivos.
        val rowScanX1 = agencyLeft.coerceIn(0, w - 1)
        val rowScanX2 = (agencyLeft + maxOf(70, w / 9))
            .coerceIn(rowScanX1 + 1, w)
        val rowThreshold = maxOf(5, (rowScanX2 - rowScanX1) / 16)

        var rowCount = 0
        var insideColorRow = false
        var yy = yStart
        while (yy < yEnd) {
            var colorCount = 0
            var xx = rowScanX1
            while (xx < rowScanX2) {
                if (isAgencyColor(bulkPixels[yy * w + xx])) {
                    colorCount++
                }
                xx += 2
            }

            val active = colorCount >= rowThreshold
            if (active && !insideColorRow) {
                rowCount++
                insideColorRow = true
            } else if (!active) {
                insideColorRow = false
            }
            yy++
        }

        if (rowCount < 2) return v74RejectDense("LINHAS_NAO_CONFIRMADAS")

        val yMargin = maxOf(18, (h * 0.012f).toInt())
        val cropTop = (minColorY - yMargin).coerceIn(0, h - 1)
        val cropBottom = (maxColorY + yMargin).coerceIn(cropTop + 1, h)
        val cropHeight = cropBottom - cropTop

        // Nao aceita uma faixa vertical suspeitamente pequena.
        if (cropHeight < (h * 0.28f).toInt()) return v74RejectDense("RECORTE_VERTICAL_PEQUENO")

        val crop = try {
            Bitmap.createBitmap(
                source,
                0,
                cropTop,
                cropRight,
                cropHeight
            )
        } catch (_: Throwable) {
            null
        } ?: return v74RejectDense("RETORNO_10")

        v76LeftShiftRows=rowCount
        if(v76LeftNarrow && rowCount < 12) {
            v76LeftShiftAccepted=false
            v76LeftShiftReason="COLUNA_ESQUERDA_MENOS_12_LINHAS"
            return v74RejectDense("V76_ESQUERDA_POUCAS_LINHAS")
        }
        v74DenseWhy=if(v76LeftNarrow) "V76_AGENCIA_ESQUERDA_VALIDADA" else "DETECTOR_APROVADO"
        return ColorTableCrop(
            bitmap = crop,
            widthRatio = widthRatio,
            scanMs = SystemClock.elapsedRealtime() - started,
            rowCount = rowCount,
            agencyRatio = agencyRatio,
            topOffset = cropTop
        )
    }

    private fun readMediaOriginal(media: MediaImage) {
        if (!processing) return

        // v59: imagens extremamente baixas (ex.: 1536x12) perdem detalhes de
        // caracteres no OCR original. Este caminho e EXCLUSIVO para <100px;
        // imagens normais continuam no fluxo v58 sem qualquer zoom extra.
        if (media.height in 1..99) {
            readMediaUltraThinV59(media)
        } else if (media.height >= 100) {
            readMediaLargeColorCrop(media)
        } else {
            readMediaOriginalFull(media)
        }
    }

    private fun decodeMediaV82(media: MediaImage): Bitmap? {
        if(v84NextStream.size>=64 && !v84NextStream.containsKey(media.height)) v84NextStream.clear()
        val streamFirst=v84NextStream[media.height] ?: true
        v84NextStream[media.height]=!streamFirst
        v84Requested=if(streamFirst) "STREAM" else "FD"
        fun fd():Bitmap? {
            val at=SystemClock.elapsedRealtime()
            return try {
                contentResolver.openFileDescriptor(media.uri,"r")?.use {
                    BitmapFactory.decodeFileDescriptor(it.fileDescriptor)
                }
            } catch(_:Throwable) { null }
            finally { v82FdMs+=SystemClock.elapsedRealtime()-at }
        }
        fun stream():Bitmap? {
            val at=SystemClock.elapsedRealtime()
            return try {
                contentResolver.openInputStream(media.uri)?.use { BitmapFactory.decodeStream(it) }
            } catch(_:Throwable) { null }
            finally { v82StreamMs+=SystemClock.elapsedRealtime()-at }
        }
        if(streamFirst) {
            v82DecodeMode="STREAM"
            stream()?.let { return it }
            v82DecodeMode="FD_FALLBACK"
            return fd()
        }
        v82DecodeMode="FD"
        fd()?.let { return it }
        v82DecodeMode="STREAM_FALLBACK"
        return stream()
    }

    private fun readMediaUltraThinV59(media: MediaImage) {
        if (!processing) return

        tracePathV67("ULTRAFINA_TILES")
        val v78DecodeAt=SystemClock.elapsedRealtime()
        val source = try {
            decodeMediaV82(media)?.let { original ->
                ModalFilter.filter(original, original, 0, Prefs.includeFake(this))
            }
        } catch (_: Throwable) {
            null
        }

        v78ThinDecodeMs+=SystemClock.elapsedRealtime()-v78DecodeAt
        if (source == null) {
            readMediaEnhanced(media)
            return
        }

        val v78PlanAt=SystemClock.elapsedRealtime()
        val tileWidth = minOf(
            source.width,
            maxOf(420, (source.width * 0.42f).toInt())
        ).coerceAtLeast(1)
        val overlap = maxOf(40, (tileWidth * 0.22f).toInt())
        val stride = maxOf(1, tileWidth - overlap)

        val starts = ArrayList<Int>()
        var cursor = 0
        while (true) {
            val x = if (cursor + tileWidth >= source.width) {
                maxOf(0, source.width - tileWidth)
            } else {
                cursor
            }

            if (starts.lastOrNull() != x) starts += x
            if (x + tileWidth >= source.width) break
            cursor = x + stride

            if (starts.size >= 6) break
        }

        val originalStarts=starts.toList()
        val v81ExpandedEligible=source.height in 32..55 &&
            source.width in 420..2200 &&
            source.width.toLong()*56L <= 3000L*source.height
        var v80Single=(source.height in 56..99 || v81ExpandedEligible) &&
            source.width in 420..2200 && starts.size>1
        v81ThinInput=source.width.toString()+"x"+source.height
        v81ThinExpanded=v80Single && v81ExpandedEligible
        v80ThinMode=if(v80Single) "SINGLE_TRY" else "ORIGINAL_TILES"
        if(v80Single) {
            starts.clear()
            starts.add(0)
        }
        val screenItems = ArrayList<ScreenText>()
        val rawTexts = ArrayList<String>()
        val startedAll = SystemClock.elapsedRealtime()
        v78ThinTiles=starts.size
        v78ThinPlanMs+=startedAll-v78PlanAt

        fun finishUltraThin(): Boolean {
            if (!processing) {
                try { source.recycle() } catch (_: Throwable) {}
                return true
            }

            val v78ParseAt=SystemClock.elapsedRealtime()
            val routeFromGeometry = RouteParser.parseImageScreenTexts(screenItems)

            val oneRowRoute = if (
                routeFromGeometry == null &&
                source.height <= 40 &&
                rawTexts.isNotEmpty()
            ) {
                RouteParser.parsePlainTexts(
                    listOf(rawTexts.joinToString(" "))
                )
            } else {
                null
            }

            val route = routeFromGeometry ?: oneRowRoute
            if(v80Single) {
                val accepted=route!=null && UltraThinProofV80.accept(route,screenItems)
                v78ThinParseMs+=SystemClock.elapsedRealtime()-v78ParseAt
                v80SingleOcrMs=v78ThinOcrMs
                if(!accepted) {
                    v80ThinMode=if(route==null) "FALLBACK_NO_ROUTE" else "FALLBACK_NO_PROOF"
                    return false
                }
                v80ThinMode="SINGLE_ACCEPTED"
            } else {
                v78ThinParseMs+=SystemClock.elapsedRealtime()-v78ParseAt
            }
            val elapsed = SystemClock.elapsedRealtime() - startedAll
            val textCount = rawTexts.size

            try { source.recycle() } catch (_: Throwable) {}

            if (route != null) {
                if (isDuplicate(route)) {
                    finishFileOnlyFailure(
                        "Arquivo repetido ignorado | ultrafina v60=${elapsed}ms"
                    )
                } else {
                    Prefs.setStatus(
                        this,
                        "ULTRAFINA v60: ${route.neighborhood} -> ${route.cage} | " +
                            "tiles=${starts.size} textos=$textCount OCR=${elapsed}ms | enviando"
                    )
                    sendRouteInCurrentChat(route)
                }
            } else {
                Prefs.setStatus(
                    this,
                    "ULTRAFINA v60 leu $textCount trechos em ${starts.size} faixas " +
                        "sem fechar rota. Tentando leitura reforcada segura..."
                )
                readMediaEnhanced(media)
            }
            return true
        }

        fun processTile(index: Int) {
            if (!processing) {
                try { source.recycle() } catch (_: Throwable) {}
                return
            }

            if (index >= starts.size) {
                if(!finishUltraThin()) {
                    v80Single=false
                    starts.clear()
                    starts.addAll(originalStarts)
                    v78ThinTiles+=starts.size
                    screenItems.clear()
                    rawTexts.clear()
                    processTile(0)
                }
                return
            }

            val v78PrepAt=SystemClock.elapsedRealtime()
            val x = starts[index]
            val width = if(v80Single) source.width else minOf(tileWidth, source.width - x).coerceAtLeast(1)

            val tile = try {
                Bitmap.createBitmap(source, x, 0, width, source.height)
            } catch (_: Throwable) {
                null
            }

            if (tile == null) {
                v78ThinPrepMs+=SystemClock.elapsedRealtime()-v78PrepAt
                v78ThinErrors++
                processTile(index + 1)
                return
            }

            val desiredScale = maxOf(
                1f,
                56f / tile.height.toFloat().coerceAtLeast(1f)
            )
            val maxByWidth = 3000f / tile.width.toFloat().coerceAtLeast(1f)
            val scale = minOf(desiredScale, maxByWidth.coerceAtLeast(1f))

            val targetWidth = maxOf(
                32,
                (tile.width * scale).toInt()
            ).coerceAtMost(3000)
            val targetHeight = maxOf(
                32,
                (tile.height * scale).toInt()
            ).coerceAtMost(240)

            val work = try {
                Bitmap.createScaledBitmap(
                    tile,
                    targetWidth,
                    targetHeight,
                    true
                )
            } catch (_: Throwable) {
                tile
            }

            if (work !== tile && tile !== source) {
                try { tile.recycle() } catch (_: Throwable) {}
            }

            if(v80Single) v81SingleDim=work.width.toString()+"x"+work.height
            val scaleX = work.width.toFloat() / width.toFloat().coerceAtLeast(1f)
            val scaleY = work.height.toFloat() / source.height.toFloat().coerceAtLeast(1f)

            v78ThinPrepMs+=SystemClock.elapsedRealtime()-v78PrepAt
            v78ThinCalls++
            val v78OcrAt=SystemClock.elapsedRealtime()
            recognizer.process(InputImage.fromBitmap(work, 0))
                .addOnSuccessListener { visionText ->
                    if (!processing) {
                        if(work !== source) { try { work.recycle() } catch (_: Throwable) {} }
                        try { source.recycle() } catch (_: Throwable) {}
                        return@addOnSuccessListener
                    }

                    v78ThinOcrMs+=SystemClock.elapsedRealtime()-v78OcrAt
                    val v78ExtractAt=SystemClock.elapsedRealtime()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            if (line.text.isNotBlank()) rawTexts += line.text

                            val box = line.boundingBox
                            if (box != null) {
                                screenItems += ScreenText(
                                    text = line.text,
                                    left = x + (box.left / scaleX).toInt(),
                                    top = (box.top / scaleY).toInt(),
                                    right = x + (box.right / scaleX).toInt(),
                                    bottom = (box.bottom / scaleY).toInt()
                                )
                            }

                            for (element in line.elements) {
                                if (element.text.isNotBlank()) rawTexts += element.text

                                val eb = element.boundingBox ?: continue
                                screenItems += ScreenText(
                                    text = element.text,
                                    left = x + (eb.left / scaleX).toInt(),
                                    top = (eb.top / scaleY).toInt(),
                                    right = x + (eb.right / scaleX).toInt(),
                                    bottom = (eb.bottom / scaleY).toInt()
                                )
                            }
                        }
                    }

                    if(work !== source) { try { work.recycle() } catch (_: Throwable) {} }
                    v78ThinExtractMs+=SystemClock.elapsedRealtime()-v78ExtractAt
                    processTile(index + 1)
                }
                .addOnFailureListener {
                    if (processing) {
                        v78ThinOcrMs+=SystemClock.elapsedRealtime()-v78OcrAt
                        v78ThinErrors++
                    }
                    if(work !== source) { try { work.recycle() } catch (_: Throwable) {} }
                    if (!processing) {
                        try { source.recycle() } catch (_: Throwable) {}
                        return@addOnFailureListener
                    }
                    processTile(index + 1)
                }
        }

        processTile(0)
    }

    private fun readMediaOriginalFull(media: MediaImage) {
        tracePathV67("FULL")
        val tracePrepBeginV67=SystemClock.elapsedRealtime()
        if (!processing) return

        try {
            val rawBitmap = contentResolver.openInputStream(media.uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: throw IllegalStateException("Imagem nao decodificada")
            val decodedAt = SystemClock.elapsedRealtime()
            val filteredBitmap = ModalFilter.filter(
                rawBitmap, rawBitmap, 0, Prefs.includeFake(this)
            )
            val preparedAt = SystemClock.elapsedRealtime()
            val started = SystemClock.elapsedRealtime()
            tracePrepMsV67 += preparedAt - tracePrepBeginV67

            fun runOriginalOcr(fallbackStarted: Long = 0L) {
                if (!processing) {
                    try { filteredBitmap.recycle() } catch (_: Throwable) {}
                    return
                }
                val input = InputImage.fromBitmap(filteredBitmap, 0)
                val traceOcrStartV67 = SystemClock.elapsedRealtime()
                recognizer.process(input)
                .addOnCompleteListener {
                    try { filteredBitmap.recycle() } catch (_: Throwable) {}
                }
                .addOnSuccessListener { visionText ->
                    if (!processing) return@addOnSuccessListener

                    val parseHeight = if (media.height > 0) {
                        media.height
                    } else {
                        resources.displayMetrics.heightPixels
                    }

                    val ocrFinishedAt = SystemClock.elapsedRealtime()
                    traceOcrMsV67+=(ocrFinishedAt-traceOcrStartV67).coerceAtLeast(0L)
                    if (fallbackStarted > 0L) {
                        Prefs.appendExperimentalDiagnostic(
                            this,
                            "OCRfallbackV85.1=${(ocrFinishedAt-fallbackStarted).coerceAtLeast(0L)}ms " +
                                "totalImagem=${(ocrFinishedAt-currentStartedAt).coerceAtLeast(0L)}ms"
                        )
                    }
                    val parserStarted = SystemClock.elapsedRealtime()
                    val route = parseVisionText(visionText, parseHeight)
                    val parserMs = SystemClock.elapsedRealtime() - parserStarted
                    traceParseMsV67+=parserMs
                    val elapsed = ocrFinishedAt - started
                    val totalLinhas = contarLinhasVisionText(visionText)

                    if (route != null) {
                        if (!isConfiguredGroupActive()) {
                            finishFileOnlyFailure("Grupo mudou durante OCR; imagem não enviada.")
                            return@addOnSuccessListener
                        }
                        if (isDuplicate(route)) {
                            finishFileOnlyFailure(
                                "Arquivo repetido ignorado | OCR=${elapsed}ms"
                            )
                        } else {
                            sendRouteInCurrentChat(route)
                        }
                    } else {
                        Prefs.setStatus(
                            this,
                            "OCR completo leu $totalLinhas linhas sem fechar a rota. " +
                                "Reforcando o mesmo arquivo..."
                        )
                        readMediaEnhanced(media)
                    }
                }
                .addOnFailureListener { error ->
                    if (!processing) return@addOnFailureListener
                    Prefs.setStatus(
                        this,
                        "OCR completo falhou (${error.message ?: "sem detalhes"}). " +
                            "Tentando leitura reforcada..."
                    )
                    readMediaEnhanced(media)
                }
            }

            val groupAtStart = Prefs.groupName(this)
            val groupConfirmed = groupAtStart.isNotBlank() &&
                rootInActiveWindow?.let { isTargetGroup(collectNodeItems(it), groupAtStart) } == true
            if (groupConfirmed && Prefs.isEnabled(this) && Prefs.searchArmed(this)) {
                val experimentStarted = SystemClock.elapsedRealtime()
                ExperimentalImagePipeline(recognizer).run(filteredBitmap) { result ->
                    if (!processing) {
                        try { if (!filteredBitmap.isRecycled) filteredBitmap.recycle() } catch (_: Throwable) {}
                        return@run
                    }
                    val experimentalElapsed = SystemClock.elapsedRealtime() - experimentStarted
                    val route = result.route
                    val forceOriginal = route != null &&
                        RouteParser.normalize(route.neighborhood).contains("rosar") &&
                        route.cage.equals("b03", ignoreCase = true)
                    val fallback = route == null || forceOriginal
                    Prefs.appendExperimentalDiagnostic(
                        this,
                        "Imagem=${currentImageWallTimeMs} geometria=${result.geometryMs}ms " +
                            "OCRexperimental=${result.ocrMs}ms totalExperimental=${experimentalElapsed}ms " +
                            "decodificacao=${(decodedAt-tracePrepBeginV67).coerceAtLeast(0L)}ms " +
                            "fallback=${if (fallback) "OCR_V85.1" else "nao"} " +
                            "motivo=${if (forceOriginal) "ROSARIO_B03" else result.reason} " +
                            "rota=${route?.neighborhood.orEmpty()}->${route?.cage.orEmpty()}"
                    )
                    if (!fallback && route != null) {
                        try { if (!filteredBitmap.isRecycled) filteredBitmap.recycle() } catch (_: Throwable) {}
                        if (!isConfiguredGroupActive()) {
                            finishFileOnlyFailure("Grupo mudou durante OCR; imagem não enviada.")
                            return@run
                        }
                        if (isDuplicate(route)) {
                            finishFileOnlyFailure("Arquivo repetido ignorado | OCR experimental")
                        } else {
                            sendRouteInCurrentChat(route)
                        }
                    } else {
                        runOriginalOcr(SystemClock.elapsedRealtime())
                    }
                }
            } else {
                // Never send outside the configured group; report the rejection in-app.
                val reason = when {
                    groupAtStart.isBlank() -> "BLOQUEADO: configure o grupo de testes no aplicativo."
                    !groupConfirmed -> "BLOQUEADO: grupo atual diferente do grupo de testes; OCR cancelado."
                    !Prefs.isEnabled(this) -> "BLOQUEADO: automação desativada."
                    else -> "BLOQUEADO: procura de rotas desarmada."
                }
                Prefs.appendExperimentalDiagnostic(this, reason)
                try { if (!filteredBitmap.isRecycled) filteredBitmap.recycle() } catch (_: Throwable) {}
                finishFileOnlyFailure(reason)
            }
        } catch (error: Throwable) {
            Prefs.setStatus(
                this,
                "Falha ao abrir arquivo original. Tentando leitura reforcada..."
            )
            readMediaEnhanced(media)
        }
    }

    private data class BairroFirstHit(
        val priorityIndex: Int,
        val neighborhood: String,
        val centerY: Int,
        val top: Int,
        val raw: String
    )

    private fun matchBairroFirstPriority(text: String): Pair<Int, String>? =
        RouteParser.matchPriority(text)


    private fun readDenseBairroFirst(
        media: MediaImage,
        denseBitmap: Bitmap,
        rowCount: Int,
        widthRatio: Float,
        agencyRatio: Float,
        decodeMs: Long,
        scanMs: Long
    ) {
        tracePathV67("BAIRRO_FIRST")
        val v78BairroPrepAt=SystemClock.elapsedRealtime()
        if (!processing) {
            try { denseBitmap.recycle() } catch (_: Throwable) {}
            return
        }

        // Bairro fica imediatamente antes da coluna Agency. Como denseBitmap ja
        // termina perto de Agency, convertemos os ratios aproximados do arquivo
        // original para o sistema de coordenadas do crop. As margens sao
        // deliberadamente folgadas para tolerar pequenas variacoes de layout.
        val safeWidthRatio = widthRatio.coerceIn(0.42f, 0.90f)

        // v64: nas imagens reais a coluna Agency colorida e um anchor muito mais
        // estavel que uma coordenada fixa. O detector acima ja encontrou agencyRatio.
        // Testes geometricos nas rotas reais mostraram:
        // 15% pode cortar nomes longos; 16% fica no limite; 18% preserva todos.
        val anchorValid = agencyRatio in 0.42f..0.95f ||
            (v76LeftShiftAccepted && agencyRatio in 0.365f..0.42f)
        v76BairroAnchorExtended=v76LeftShiftAccepted && anchorValid
        val leftRatio: Float
        val rightRatio: Float

        if (anchorValid) {
            val agencyInDense = (agencyRatio / safeWidthRatio)
                .coerceIn(0.20f, 0.995f)
            val bandInDense = (0.18f / safeWidthRatio)
            leftRatio = (agencyInDense - bandInDense)
                .coerceIn(0.02f, 0.94f)
            rightRatio = agencyInDense
                .coerceIn(leftRatio + 0.12f, 0.995f)
        } else {
            // Fallback byte-for-byte equivalente ao criterio v61.
            leftRatio = (0.270f / safeWidthRatio).coerceIn(0.45f, 0.72f)
            rightRatio = 0.975f
                .coerceAtLeast(leftRatio + 0.16f)
        }

        val x1 = (denseBitmap.width * leftRatio).toInt()
            .coerceIn(0, denseBitmap.width - 2)
        val x2 = (denseBitmap.width * rightRatio).toInt()
            .coerceIn(x1 + 2, denseBitmap.width)
        val bairroWidth = x2 - x1

        idAgencyAnchorV64 = anchorValid
        idAgencyRatioV64 = agencyRatio
        idBairroBandPxV64 = bairroWidth

        if (bairroWidth < 80) {
            readDenseFullFallback(
                media = media,
                crop = denseBitmap,
                rowCount = rowCount,
                widthRatio = widthRatio,
                decodeMs = decodeMs,
                scanMs = scanMs,
                reason = "faixa Bairro estreita"
            )
            return
        }

        val bairroBitmap = try {
            Bitmap.createBitmap(
                denseBitmap,
                x1,
                0,
                bairroWidth,
                denseBitmap.height
            )
        } catch (_: Throwable) {
            null
        }

        if (bairroBitmap == null) {
            readDenseFullFallback(
                media = media,
                crop = denseBitmap,
                rowCount = rowCount,
                widthRatio = widthRatio,
                decodeMs = decodeMs,
                scanMs = scanMs,
                reason = "crop Bairro falhou"
            )
            return
        }

        val started = SystemClock.elapsedRealtime()
        v78BairroWidth=bairroBitmap.width
        v78BairroHeight=bairroBitmap.height
        v78BairroPrepMs+=SystemClock.elapsedRealtime()-v78BairroPrepAt
        recognizer.process(InputImage.fromBitmap(bairroBitmap, 0))
            .addOnSuccessListener { text ->
                val bairroOcrMs = SystemClock.elapsedRealtime() - started
                val v78BairroSelectAt=SystemClock.elapsedRealtime()

                if (!processing) {
                    try { bairroBitmap.recycle() } catch (_: Throwable) {}
                    try { denseBitmap.recycle() } catch (_: Throwable) {}
                    return@addOnSuccessListener
                }

                var best: BairroFirstHit? = null
                val v79Matches=HashMap<String, Pair<Int,String>?>()
                val v79FeuRows=HashMap<String, Boolean>()

                fun consider(rawText: String, box: Rect?) {
                    if (box == null || rawText.isBlank()) return
                    v79MatchRequests++
                    val priority = if (v79Matches.containsKey(rawText)) {
                        v79CacheHits++
                        v79Matches[rawText]
                    } else {
                        matchBairroFirstPriority(rawText).also { v79Matches[rawText]=it }
                    } ?: return
                    val hit = BairroFirstHit(
                        priorityIndex = priority.first,
                        neighborhood = priority.second,
                        centerY = (box.top + box.bottom) / 2,
                        top = box.top,
                        raw = rawText
                    )

                    val current = best
                    if (
                        current == null ||
                        hit.priorityIndex < current.priorityIndex ||
                        (hit.priorityIndex == current.priorityIndex && hit.top > current.top)
                    ) {
                        best = hit
                    }
                }

                for (block in text.textBlocks) {
                    for (line in block.lines) {
                        // Prevent a misread fragment from matching Feu Rosa.
                        if (v79FeuRows.getOrPut(line.text) { RouteParser.isFeuRosaRowV684(line.text) }) continue
                        // Linha inteira primeiro: resolve bairros de varias palavras.
                        consider(line.text, line.boundingBox)

                        // Elementos tambem ajudam quando o ML Kit quebra uma linha
                        // densa em pedacos, especialmente Valparaiso/Colina/Eurico.
                        for (element in line.elements) {
                            consider(element.text, element.boundingBox)
                        }
                    }
                }

                try { bairroBitmap.recycle() } catch (_: Throwable) {}

                val chosen = best
                if (chosen == null) {
                    val rawSample = text.text
                        .replace("\n", " | ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .take(140)

                    Prefs.setStatus(
                        this,
                        "BAIRRO PRIMEIRO sem prioridade em ${bairroOcrMs}ms | " +
                            "amostra=[$rawSample] | fallback OCR denso completo..."
                    )
                    readDenseFullFallback(
                        media = media,
                        crop = denseBitmap,
                        rowCount = rowCount,
                        widthRatio = widthRatio,
                        decodeMs = decodeMs,
                        scanMs = scanMs,
                        reason = "bairro nao confirmado"
                    )
                    return@addOnSuccessListener
                }

                // Y do OCR da coluna Bairro e diretamente compativel com
                // denseBitmap, porque o crop foi SOMENTE horizontal.
                if (idOn) {
                    idDecode = decodeMs
                    idScan = scanMs
                    idBairroOcr = bairroOcrMs
                    idBairro = SystemClock.elapsedRealtime()
                    idNeighborhood = chosen.neighborhood
                }
                lastDensePriorityNeighborhood = chosen.neighborhood
                lastDensePriorityIndex = chosen.priorityIndex
                lastDensePriorityCenterY = chosen.centerY
                lastDensePriorityText = chosen.raw
                lastDenseRecoveryDebug =
                    "bairro-first=$rowCount; bairro=${chosen.neighborhood}; " +
                        "y=${chosen.centerY}; OCR=${bairroOcrMs}ms"

                // Reutiliza o recovery ja validado: ele le somente a faixa da
                // Gaiola da MESMA linha e, se falhar, usa o reforco antigo.
                v78BairroSelectMs+=SystemClock.elapsedRealtime()-v78BairroSelectAt
                readDenseCageOnly(
                    media = media,
                    denseBitmap = denseBitmap,
                    rowCount = rowCount,
                    decodeMs = decodeMs,
                    scanMs = scanMs,
                    denseOcrMs = bairroOcrMs,
                    denseParseMs = 0L
                )
            }
            .addOnFailureListener { error ->
                try { bairroBitmap.recycle() } catch (_: Throwable) {}
                if (!processing) {
                    try { denseBitmap.recycle() } catch (_: Throwable) {}
                    return@addOnFailureListener
                }

                Prefs.setStatus(
                    this,
                    "BAIRRO PRIMEIRO falhou (${error.message ?: "sem detalhes"}). " +
                        "Fallback OCR denso completo..."
                )
                readDenseFullFallback(
                    media = media,
                    crop = denseBitmap,
                    rowCount = rowCount,
                    widthRatio = widthRatio,
                    decodeMs = decodeMs,
                    scanMs = scanMs,
                    reason = "OCR bairro falhou"
                )
            }
    }

    private fun readDenseFullFallback(
        media: MediaImage,
        crop: Bitmap,
        rowCount: Int,
        widthRatio: Float,
        decodeMs: Long,
        scanMs: Long,
        reason: String
    ) {
        v74FallbackReason=reason
        tracePathV67("DENSE_FALLBACK")
        if (!processing) {
            try { crop.recycle() } catch (_: Throwable) {}
            return
        }

        val started = SystemClock.elapsedRealtime()
        recognizer.process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { visionText ->
                if (!processing) {
                    try { crop.recycle() } catch (_: Throwable) {}
                    return@addOnSuccessListener
                }

                val ocrFinishedAt = SystemClock.elapsedRealtime()
                val parserStarted = SystemClock.elapsedRealtime()
                val route = parseVisionText(
                    visionText,
                    crop.height,
                    rowCount
                )
                val parserMs = SystemClock.elapsedRealtime() - parserStarted
                val elapsed = ocrFinishedAt - started
                val totalLinhas = contarLinhasVisionText(visionText)

                if (route != null) {
                    try { crop.recycle() } catch (_: Throwable) {}

                    if (isDuplicate(route)) {
                        finishFileOnlyFailure(
                            "Arquivo repetido ignorado | OCR denso=${elapsed}ms"
                        )
                    } else {
                        sendRouteInCurrentChat(route)
                    }
                    return@addOnSuccessListener
                }

                // Preserva o recovery anterior: se o OCR completo reconheceu o
                // bairro mas nao a Gaiola, ainda tenta somente a Gaiola.
                if (
                    rowCount >= 8 &&
                    lastDensePriorityCenterY >= 0 &&
                    lastDensePriorityIndex >= 0 &&
                    lastDensePriorityNeighborhood.isNotBlank()
                ) {
                    Prefs.setStatus(
                        this,
                        "DENSA FALLBACK leu $totalLinhas linhas | $lastDenseRecoveryDebug | " +
                            "OCR somente Gaiola..."
                    )
                    readDenseCageOnly(
                        media = media,
                        denseBitmap = crop,
                        rowCount = rowCount,
                        decodeMs = decodeMs,
                        scanMs = scanMs,
                        denseOcrMs = elapsed,
                        denseParseMs = parserMs
                    )
                } else {
                    try { crop.recycle() } catch (_: Throwable) {}
                    Prefs.setStatus(
                        this,
                        "DENSA FALLBACK leu $totalLinhas linhas sem fechar rota. " +
                            "Tentando leitura reforcada..."
                    )
                    readMediaEnhanced(media)
                }
            }
            .addOnFailureListener { error ->
                try { crop.recycle() } catch (_: Throwable) {}
                if (!processing) return@addOnFailureListener

                Prefs.setStatus(
                    this,
                    "DENSA FALLBACK OCR falhou (${error.message ?: "sem detalhes"}). " +
                        "Tentando leitura reforcada..."
                )
                readMediaEnhanced(media)
            }
    }

    private fun readMediaLargeColorCrop(media: MediaImage) {
        if (!processing) return
        tracePathV67("DENSE_CHECK")

        v77ShortCandidate=media.height in 100..179
        v74DenseWhy="DECODIFICANDO"
        val decodeStarted = SystemClock.elapsedRealtime()
        val source = try {
            decodeMediaV82(media)
        } catch (_: Throwable) {
            null
        }

        if (source == null) {
            v74DenseWhy="DECODIFICACAO_FALHOU"
            readMediaOriginalFull(media)
            return
        }

        val decodeMs = SystemClock.elapsedRealtime() - decodeStarted
        val v78ScanCpuAt=SystemClock.currentThreadTimeMillis()
        val traceScanStartV67=SystemClock.elapsedRealtime()
        val detected = detectLargeTableCrop(source)
        v78DenseScanCpuMs+=SystemClock.currentThreadTimeMillis()-v78ScanCpuAt
        v74DetectedRows=detected?.rowCount ?: 0
        v74AgencyRatio=detected?.agencyRatio ?: 0f
        traceDecodeMsV67+=decodeMs
        traceScanMsV67+=SystemClock.elapsedRealtime()-traceScanStartV67

        if (detected != null) {
            lastDenseWidthRatioV65 = detected.widthRatio
        }

        if (detected == null) {
            try { source.recycle() } catch (_: Throwable) {}
            readMediaOriginalFull(media)
            return
        }

        val v77ShortTable = media.height in 100..179 && source.height in 100..179
        val v77MinRows = if (v77ShortTable) 6 else DENSE_MIN_ROWS
        v77EffectiveMinRows=v77MinRows
        if (detected.rowCount < v77MinRows) {
            v74DenseWhy="POUCAS_LINHAS_" + detected.rowCount + "_MIN_" + v77MinRows
            try { detected.bitmap.recycle() } catch (_: Throwable) {}
            try { source.recycle() } catch (_: Throwable) {}
            readMediaOriginalFull(media)
            return
        }

        var crop = ModalFilter.filter(
            source,
            detected.bitmap,
            detected.topOffset,
            Prefs.includeFake(this)
        )
        try { source.recycle() } catch (_: Throwable) {}

        // Mantem exatamente a escala adaptativa da versao anterior.
        val desiredScale = (
            (detected.rowCount * 28f) / crop.height.toFloat()
        ).coerceIn(1.15f, 1.85f)

        val biggest = maxOf(crop.width, crop.height).toFloat()
        val maxAllowed = if (biggest > 0f) 2_400f / biggest else 1f
        val scale = minOf(desiredScale, maxAllowed.coerceAtLeast(1f))

        val scaled = if (scale > 1.04f) {
            try {
                Bitmap.createScaledBitmap(
                    crop,
                    (crop.width * scale).toInt().coerceAtLeast(1),
                    (crop.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } catch (_: Throwable) {
                crop
            }
        } else {
            crop
        }

        if (scaled !== crop) {
            try { crop.recycle() } catch (_: Throwable) {}
            crop = scaled
        }

        // V85.25: the main V85.1 image path is DENSE_CHECK > BAIRRO_FIRST.
        // Try V85.24 on the already filtered bitmap; keep the original crop alive
        // until either validation succeeds or the unchanged V85.1 OCR takes over.
        val denseImage = crop
        fun runDenseV851Fallback() {
            if (!processing) {
                try { if (!denseImage.isRecycled) denseImage.recycle() } catch (_: Throwable) {}
                return
            }
            tracePathV67("BAIRRO_FIRST")
            readDenseBairroFirst(
                media = media,
                denseBitmap = denseImage,
                rowCount = detected.rowCount,
                widthRatio = detected.widthRatio,
                agencyRatio = detected.agencyRatio,
                decodeMs = decodeMs,
                scanMs = detected.scanMs
            )
        }
        if (!Prefs.isEnabled(this) || !Prefs.searchArmed(this) || !isConfiguredGroupActive()) {
            v8525OcrPath="BLOQUEADO"
            v8525OcrReason="GRUPO_OU_AUTOMACAO_NAO_CONFIRMADO"
            Prefs.appendExperimentalDiagnostic(this, "V85.25 OCR: grupo ou automação não confirmados; sem envio.")
            try { if (!denseImage.isRecycled) denseImage.recycle() } catch (_: Throwable) {}
            finishFileOnlyFailure("V85.25: grupo de testes ou automação não confirmados; imagem não enviada.")
            return
        }
        val experimentalStarted = SystemClock.elapsedRealtime()
        v8525OcrPath="EXPERIMENTAL_EM_CURSO"
        v8525OcrReason="DENSE_CHECK"
        ExperimentalImagePipeline(recognizer).run(denseImage) { result ->
            if (!processing) {
                try { if (!denseImage.isRecycled) denseImage.recycle() } catch (_: Throwable) {}
                return@run
            }
            v8525ExperimentalMs=(SystemClock.elapsedRealtime()-experimentalStarted).coerceAtLeast(0L)
            v8525GeometryMs=result.geometryMs
            v8525OcrMs=result.ocrMs
            val route = result.route
            val rosarioB03 = route != null &&
                RouteParser.normalize(route.neighborhood).contains("rosar") &&
                route.cage.equals("b03", ignoreCase=true)
            v8525OcrReason=if (rosarioB03) "ROSARIO_B03" else result.reason
            if (route == null || rosarioB03) {
                v8525OcrPath="FALLBACK_V85.1"
                Prefs.appendExperimentalDiagnostic(
                    this,
                    "V85.25 DENSE | caminho=FALLBACK_V85.1 motivo=$v8525OcrReason " +
                        "geometria=${v8525GeometryMs}ms OCRexperimental=${v8525OcrMs}ms " +
                        "tempoExperimental=${v8525ExperimentalMs}ms"
                )
                runDenseV851Fallback()
                return@run
            }
            // The same group and send guards used by the V85.1 send flow.
            if (!isConfiguredGroupActive()) {
                v8525OcrPath="BLOQUEADO"
                v8525OcrReason="GRUPO_MUDOU"
                try { if (!denseImage.isRecycled) denseImage.recycle() } catch (_: Throwable) {}
                finishFileOnlyFailure("V85.25: grupo mudou durante OCR; imagem não enviada.")
                return@run
            }
            v8525OcrPath="EXPERIMENTAL"
            v8525OcrReason="VALIDADO"
            Prefs.appendExperimentalDiagnostic(
                this,
                "V85.25 DENSE | caminho=EXPERIMENTAL bairro=${route.neighborhood} " +
                    "gaiola=${route.cage} geometria=${v8525GeometryMs}ms " +
                    "OCRexperimental=${v8525OcrMs}ms tempoExperimental=${v8525ExperimentalMs}ms"
            )
            try { if (!denseImage.isRecycled) denseImage.recycle() } catch (_: Throwable) {}
            if (isDuplicate(route)) {
                finishFileOnlyFailure("V85.25: arquivo repetido ignorado.")
            } else {
                if (idOn) {
                    idBairro=SystemClock.elapsedRealtime()
                    idBairroOcr=result.ocrMs
                    idNeighborhood=route.neighborhood
                    idCage=idBairro
                    idCageOcr=0L
                    idCageText=route.cage
                    idRoute=idBairro
                }
                sendRouteInCurrentChat(route)
            }
        }
    }


    private fun readDenseCageOnly(
        media: MediaImage,
        denseBitmap: Bitmap,
        rowCount: Int,
        decodeMs: Long,
        scanMs: Long,
        denseOcrMs: Long,
        denseParseMs: Long
    ) {
        if (!processing) {
            try { denseBitmap.recycle() } catch (_: Throwable) {}
            return
        }

        val centerY = lastDensePriorityCenterY
        if (centerY < 0 || centerY >= denseBitmap.height) {
            try { denseBitmap.recycle() } catch (_: Throwable) {}
            readMediaEnhanced(media)
            return
        }

        val rowPitch = denseBitmap.height.toFloat() / rowCount.coerceAtLeast(1).toFloat()

        // Uma faixa menor que uma linha inteira impede que a gaiola vizinha
        // entre no OCR. A largura pega Gaiola e um pedaco de AT/TO, mas nao Bairro.
        val halfHeight = maxOf(10, (rowPitch * 0.46f).toInt())
        val top = (centerY - halfHeight).coerceIn(0, denseBitmap.height - 1)
        val bottom = (centerY + halfHeight + 1).coerceIn(top + 1, denseBitmap.height)
        val sliceHeight = bottom - top
        val legacyDenseRatioV65 = 0.115f
        val sourceCapRatioV65 = 0.052f
        val agencyHybridThresholdV66 = 0.55f
        val denseWidthRatioV65 = lastDenseWidthRatioV65
            .takeIf { it in 0.42f..0.90f }
            ?: 0f
        val agencyRatioV66 = idAgencyRatioV64
            .takeIf { it in 0.42f..0.95f }
            ?: 0f

        val useSafeV64V66 =
            agencyRatioV66 <= 0f || agencyRatioV66 <= agencyHybridThresholdV66

        val cageDenseRatioV65 = if (useSafeV64V66) {
            // v66: preserva byte-for-byte a largura segura da v64 nos layouts
            // em que o cap de 5.2% cortou/fragilizou I10 (Agency 49.7%).
            legacyDenseRatioV65
        } else if (denseWidthRatioV65 > 0f) {
            // Layouts com Agency mais a direita mantem o ganho comprovado da v65.
            minOf(
                legacyDenseRatioV65,
                (sourceCapRatioV65 / denseWidthRatioV65)
                    .coerceAtLeast(0.055f)
            )
        } else {
            legacyDenseRatioV65
        }

        val sliceWidth = maxOf(52, (denseBitmap.width * cageDenseRatioV65).toInt())
            .coerceAtMost(denseBitmap.width)

        idCageBandPxV65 = sliceWidth
        idCageDenseRatioV65 = cageDenseRatioV65
        idCageModeV66 = if (useSafeV64V66) "V64_SAFE_11.5" else "V65_CAP_5.2"

        val slice = try {
            Bitmap.createBitmap(
                denseBitmap,
                0,
                top,
                sliceWidth,
                sliceHeight
            )
        } catch (_: Throwable) {
            null
        }

        try { denseBitmap.recycle() } catch (_: Throwable) {}

        if (slice == null) {
            readMediaEnhanced(media)
            return
        }

        // O recorte e minúsculo; ampliar forte custa pouco e ajuda J-16/I-10 etc.
        val wantedScale = 3.8f
        val maxByWidth = 900f / slice.width.toFloat().coerceAtLeast(1f)
        val scale = minOf(wantedScale, maxByWidth.coerceAtLeast(1f))

        var ocrSlice = if (scale > 1.05f) {
            try {
                Bitmap.createScaledBitmap(
                    slice,
                    (slice.width * scale).toInt().coerceAtLeast(1),
                    (slice.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } catch (_: Throwable) {
                slice
            }
        } else {
            slice
        }

        if (ocrSlice !== slice) {
            try { slice.recycle() } catch (_: Throwable) {}
        }

        val started = SystemClock.elapsedRealtime()
        val input = InputImage.fromBitmap(ocrSlice, 0)

        recognizer.process(input)
            .addOnSuccessListener { cageText ->
                val cageOcrMs = SystemClock.elapsedRealtime() - started

                if (!processing) {
                    try { ocrSlice.recycle() } catch (_: Throwable) {}
                    return@addOnSuccessListener
                }

                fun extractRecoveryCage(rawValue: String): String? {
                    // Primeiro preserva o comportamento existente.
                    RouteParser.extractCage(rawValue)?.let { return it }

                    // OCR frequentemente usa tracos Unicode visualmente iguais a '-'.
                    val normalized = rawValue
                        .uppercase(java.util.Locale.ROOT)
                        .replace('\u2010', '-')
                        .replace('\u2011', '-')
                        .replace('\u2012', '-')
                        .replace('\u2013', '-')
                        .replace('\u2014', '-')
                        .replace('\u2212', '-')
                        .replace('\u2043', '-')
                        .replace('_', '-')

                    val match = Regex(
                        "(?<![A-Z0-9])([A-Z1])[-.\\s]?(\\d{2})(?!\\d)"
                    ).find(normalized) ?: return null

                    var letter = match.groupValues[1]
                    if (letter == "1") letter = "I"
                    return letter.lowercase(java.util.Locale.ROOT) + match.groupValues[2]
                }

                var cage: String? = extractRecoveryCage(cageText.text)

                // Se o texto geral veio estranho, tenta cada linha/elemento.
                if (cage == null) {
                    outer@ for (block in cageText.textBlocks) {
                        for (line in block.lines) {
                            val lineCage = extractRecoveryCage(line.text)
                            if (lineCage != null) {
                                cage = lineCage
                                break@outer
                            }
                            for (element in line.elements) {
                                val elementCage = extractRecoveryCage(element.text)
                                if (elementCage != null) {
                                    cage = elementCage
                                    break@outer
                                }
                            }
                        }
                    }
                }

                val raw = cageText.text
                    .replace("\n", " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(100)

                try { ocrSlice.recycle() } catch (_: Throwable) {}

                if (cage != null) {
                    val route = RouteResult(
                        neighborhood = lastDensePriorityNeighborhood,
                        cage = cage!!,
                        priorityIndex = lastDensePriorityIndex
                    )
                    if (idOn) {
                        idCageOcr = cageOcrMs
                        idCage = SystemClock.elapsedRealtime()
                        idRoute = idCage
                        idNeighborhood = route.neighborhood
                        idCageText = route.cage
                    }

                    if (isDuplicate(route)) {
                        finishFileOnlyFailure(
                            "Arquivo repetido ignorado | recovery gaiola=${cageOcrMs}ms"
                        )
                    } else {
                        sendRouteInCurrentChat(route)
                    }
                } else {
                    Prefs.setStatus(
                        this,
                        "DENSA RECOVERY sem gaiola | bairro=$lastDensePriorityNeighborhood | " +
                            "y=$lastDensePriorityCenterY | gaiolaOCR=${cageOcrMs}ms | " +
                            "lido=[$raw] | reforcando arquivo inteiro..."
                    )
                    readMediaEnhanced(media)
                }
            }
            .addOnFailureListener { error ->
                try { ocrSlice.recycle() } catch (_: Throwable) {}
                if (!processing) return@addOnFailureListener

                Prefs.setStatus(
                    this,
                    "DENSA RECOVERY OCR gaiola falhou (${error.message ?: "sem detalhes"}). " +
                        "Reforcando arquivo inteiro..."
                )
                readMediaEnhanced(media)
            }
    }

    private fun prepareEnhancedFileBitmap(source: Bitmap): Bitmap {
        // v60: preserva o comportamento antigo para imagens normais, mas garante
        // o minimo 32x32 exigido pelo ML Kit em arquivos ultrafinos.
        val wantedScale = 1.85f
        val maxDimension = 3_600f
        val biggest = maxOf(source.width, source.height).toFloat()
        val maxAllowed = if (biggest > 0f) maxDimension / biggest else 1f
        val scale = minOf(wantedScale, maxAllowed.coerceAtLeast(1f))

        val targetWidth = maxOf(
            32,
            (source.width * scale).toInt().coerceAtLeast(1)
        ).coerceAtMost(3600)

        val targetHeight = maxOf(
            32,
            (source.height * scale).toInt().coerceAtLeast(1)
        )

        if (
            targetWidth == source.width &&
            targetHeight == source.height
        ) {
            return source
        }

        val scaled = Bitmap.createScaledBitmap(
            source,
            targetWidth,
            targetHeight,
            true
        )

        if (scaled !== source) {
            source.recycle()
        }

        return scaled
    }

    private fun readMediaEnhanced(media: MediaImage) {
        tracePathV67("ENHANCED")
        val tracePrepBeginV67=SystemClock.elapsedRealtime()
        if (!processing) return

        try {
            val decoded = contentResolver.openInputStream(media.uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }

            if (decoded == null) {
                finishFileOnlyFailure(
                    "Nao consegui decodificar o arquivo para a segunda leitura. " +
                        "Nao abri a foto no WhatsApp."
                )
                return
            }

            val filtered = ModalFilter.filter(
                decoded, decoded, 0, Prefs.includeFake(this)
            )
            val enhanced = prepareEnhancedFileBitmap(filtered)
            val input = InputImage.fromBitmap(enhanced, 0)
            val started = SystemClock.elapsedRealtime()

            tracePrepMsV67+=SystemClock.elapsedRealtime()-tracePrepBeginV67
        val traceOcrStartV67=SystemClock.elapsedRealtime()
        recognizer.process(input)
                .addOnSuccessListener { visionText ->
                    if (!processing) {
                        try { enhanced.recycle() } catch (_: Throwable) {}
                        return@addOnSuccessListener
                    }

                    val ocrFinishedAt = SystemClock.elapsedRealtime()
                    traceOcrMsV67+=(ocrFinishedAt-traceOcrStartV67).coerceAtLeast(0L)
                    val parserStarted = SystemClock.elapsedRealtime()
                    val route = parseVisionText(visionText, enhanced.height)
                    val parserMs = SystemClock.elapsedRealtime() - parserStarted
                    traceParseMsV67+=parserMs
                    val elapsed = ocrFinishedAt - started
                    val totalLinhas = contarLinhasVisionText(visionText)

                    try { enhanced.recycle() } catch (_: Throwable) {}

                    if (route != null) {
                        if (isDuplicate(route)) {
                            finishFileOnlyFailure(
                                "Arquivo repetido ignorado na leitura reforcada."
                            )
                        } else {
                            sendRouteInCurrentChat(route)
                        }
                    } else {
                        finishFileOnlyFailure(
                            "Leitura reforcada leu $totalLinhas linhas, mas nao achou rota. " +
                                "Nao abri a imagem no WhatsApp."
                        )
                    }
                }
                .addOnFailureListener { error ->
                    try { enhanced.recycle() } catch (_: Throwable) {}
                    if (!processing) return@addOnFailureListener
                    finishFileOnlyFailure(
                        "OCR reforcado falhou: ${error.message ?: "sem detalhes"}. " +
                            "Nao abri a imagem no WhatsApp."
                    )
                }
        } catch (error: Throwable) {
            finishFileOnlyFailure(
                "Erro na leitura reforcada do arquivo: " +
                    (error.message ?: error.javaClass.simpleName) +
                    ". Nao abri a imagem no WhatsApp."
            )
        }
    }

    private fun openImageFromSavedRect(
        targetRect: Rect,
        fingerprint: String
    ) {
        // v0.15: visualizador de imagem desativado de proposito.
        finishFileOnlyFailure(
            "Leitura pela tela desativada. O APK so usa o arquivo original."
        )
    }

    private fun waitForImageDownloadAndOpen(
        targetRect: Rect,
        startedAt: Long,
        stableChecks: Int,
        previousPixels: IntArray? = null
    ) {
        if (!processing) return

        val now = SystemClock.elapsedRealtime()
        val elapsed = now - startedAt

        val root = rootInActiveWindow
        if (root == null) {
            if (elapsed < IMAGE_DOWNLOAD_TIMEOUT_MS) {
                handler.postDelayed(
                    {
                        waitForImageDownloadAndOpen(
                            targetRect,
                            startedAt,
                            0,
                            previousPixels
                        )
                    },
                    IMAGE_DOWNLOAD_POLL_MS
                )
            } else {
                processing = false
                previousImageFingerprints = emptySet()
                Prefs.setStatus(this, "Nao consegui acompanhar o download da imagem.")
            }
            return
        }

        val items = collectNodeItems(root)

        if (findMessageEditor(items) == null) {
            processing = false
            Prefs.setStatus(this, "Saiu da conversa antes de concluir a leitura da imagem.")
            return
        }

        val candidates = findImageCandidates(items)
        val candidate = candidates.minByOrNull { item ->
            abs(item.rect.centerX() - targetRect.centerX()) +
                abs(item.rect.centerY() - targetRect.centerY()) +
                abs(item.rect.width() - targetRect.width()) / 2 +
                abs(item.rect.height() - targetRect.height()) / 2
        }

        if (candidate == null) {
            if (elapsed < IMAGE_DOWNLOAD_TIMEOUT_MS) {
                handler.postDelayed(
                    {
                        waitForImageDownloadAndOpen(
                            targetRect,
                            startedAt,
                            0,
                            previousPixels
                        )
                    },
                    IMAGE_DOWNLOAD_POLL_MS
                )
            } else {
                processing = false
                previousImageFingerprints = emptySet()
                Prefs.setStatus(this, "A miniatura sumiu antes de terminar o download.")
            }
            return
        }

        val pending = hasMediaDownloadIndicator(items, candidate.rect)

        if (pending || elapsed < 220L) {
            if (pending) {
                Prefs.setStatus(this, "Imagem ainda baixando...")
            }

            handler.postDelayed(
                {
                    waitForImageDownloadAndOpen(
                        Rect(candidate.rect),
                        startedAt,
                        0,
                        previousPixels
                    )
                },
                IMAGE_DOWNLOAD_POLL_MS
            )
            return
        }

        // A partir daqui verificamos o CONTEUDO VISUAL da miniatura.
        // Ela precisa ficar praticamente igual em 3 capturas consecutivas.
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        if (!processing) {
                            try { screenshot.hardwareBuffer.close() } catch (_: Throwable) {}
                            return
                        }

                        try {
                            val buffer = screenshot.hardwareBuffer
                            val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            val bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            buffer.close()

                            if (bitmap == null) {
                                scheduleImageDownloadPixelRetry(
                                    candidate.rect,
                                    startedAt,
                                    0,
                                    previousPixels
                                )
                                return
                            }

                            val currentPixels = sampleImagePixels(bitmap, candidate.rect)
                            bitmap.recycle()

                            val difference = pixelSampleDifference(previousPixels, currentPixels)
                            val nextStable =
                                if (previousPixels != null && difference <= 2.4) stableChecks + 1
                                else 0

                            val elapsedNow = SystemClock.elapsedRealtime() - startedAt
                            val ready =
                                elapsedNow >= IMAGE_MIN_DOWNLOAD_WAIT_MS &&
                                nextStable >= 3

                            if (ready) {
                                lastOpenedImageFingerprint = imageFingerprint(candidate)
                                lastOpenedImageAt = SystemClock.elapsedRealtime()

                                Prefs.setStatus(
                                    this@WhatsRouteAccessibilityService,
                                    "Imagem terminou de carregar. Abrindo..."
                                )

                                if (clickImageCandidateSafely(candidate)) {
                                    handler.postDelayed(
                                        { verifyImageViewerAndRead(attempt = 0) },
                                        IMAGE_OPEN_DELAY_MS
                                    )
                                } else {
                                    processing = false
                                    Prefs.setStatus(
                                        this@WhatsRouteAccessibilityService,
                                        "Imagem carregou, mas nao consegui abrir."
                                    )
                                }
                                return
                            }

                            if (elapsedNow >= IMAGE_DOWNLOAD_TIMEOUT_MS) {
                                processing = false
                                previousImageFingerprints = emptySet()
                                Prefs.setStatus(
                                    this@WhatsRouteAccessibilityService,
                                    "A imagem nao terminou de estabilizar; nao abri incompleta."
                                )
                                return
                            }

                            Prefs.setStatus(
                                this@WhatsRouteAccessibilityService,
                                "Aguardando imagem estabilizar..."
                            )

                            scheduleImageDownloadPixelRetry(
                                candidate.rect,
                                startedAt,
                                nextStable,
                                currentPixels
                            )
                        } catch (_: Throwable) {
                            scheduleImageDownloadPixelRetry(
                                candidate.rect,
                                startedAt,
                                0,
                                previousPixels
                            )
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        scheduleImageDownloadPixelRetry(
                            candidate.rect,
                            startedAt,
                            0,
                            previousPixels
                        )
                    }
                }
            )
        } catch (_: Throwable) {
            scheduleImageDownloadPixelRetry(
                candidate.rect,
                startedAt,
                0,
                previousPixels
            )
        }
    }

    private fun scheduleImageDownloadPixelRetry(
        rect: Rect,
        startedAt: Long,
        stableChecks: Int,
        pixels: IntArray?
    ) {
        if (!processing) return

        if (SystemClock.elapsedRealtime() - startedAt >= IMAGE_DOWNLOAD_TIMEOUT_MS) {
            processing = false
            previousImageFingerprints = emptySet()
            Prefs.setStatus(this, "Tempo esgotado esperando o download da imagem.")
            return
        }

        handler.postDelayed(
            {
                waitForImageDownloadAndOpen(
                    Rect(rect),
                    startedAt,
                    stableChecks,
                    pixels
                )
            },
            IMAGE_DOWNLOAD_POLL_MS
        )
    }

    private fun sampleImagePixels(bitmap: Bitmap, rect: Rect): IntArray {
        val left = rect.left.coerceIn(0, bitmap.width - 1)
        val top = rect.top.coerceIn(0, bitmap.height - 1)
        val right = rect.right.coerceIn(left + 1, bitmap.width)
        val bottom = rect.bottom.coerceIn(top + 1, bitmap.height)

        val cols = 9
        val rows = 9
        val result = IntArray(cols * rows)
        var index = 0

        for (row in 0 until rows) {
            val y = top + (((row + 0.5) / rows) * (bottom - top)).toInt()
                .coerceIn(0, bitmap.height - 1)

            for (col in 0 until cols) {
                val x = left + (((col + 0.5) / cols) * (right - left)).toInt()
                    .coerceIn(0, bitmap.width - 1)
                result[index++] = bitmap.getPixel(x, y)
            }
        }

        return result
    }

    private fun pixelSampleDifference(a: IntArray?, b: IntArray): Double {
        if (a == null || a.size != b.size) return Double.MAX_VALUE

        var total = 0L
        for (i in b.indices) {
            val ca = a[i]
            val cb = b[i]

            total += abs(((ca shr 16) and 0xFF) - ((cb shr 16) and 0xFF))
            total += abs(((ca shr 8) and 0xFF) - ((cb shr 8) and 0xFF))
            total += abs((ca and 0xFF) - (cb and 0xFF))
        }

        return total.toDouble() / (b.size * 3.0)
    }

    private fun hasMediaDownloadIndicator(
        items: List<NodeItem>,
        imageRect: Rect
    ): Boolean {
        val margin = 36
        val region = Rect(
            imageRect.left - margin,
            imageRect.top - margin,
            imageRect.right + margin,
            imageRect.bottom + margin
        )

        val pendingWords = listOf(
            "baixar",
            "baixando",
            "download",
            "downloading",
            "carregando",
            "loading",
            "tentar novamente",
            "retry"
        )

        return items.any { item ->
            val overlaps =
                item.rect.left < region.right &&
                item.rect.right > region.left &&
                item.rect.top < region.bottom &&
                item.rect.bottom > region.top

            if (!overlaps) {
                false
            } else {
                val n = RouteParser.normalize(item.text)
                pendingWords.any { word -> n.contains(word) }
            }
        }
    }

    private fun inspectImageHint(event: AccessibilityEvent) {
        val merged = buildString {
            event.text?.forEach {
                append(it?.toString().orEmpty())
                append(' ')
            }
            append(event.contentDescription?.toString().orEmpty())
            append(' ')
            append(event.source?.contentDescription?.toString().orEmpty())
        }

        val n = RouteParser.normalize(merged)
        val textHint =
            "foto" in n ||
            "imagem" in n ||
            "photo" in n ||
            "image" in n

        var largeImageSource = false

        event.source?.let { source ->
            val rect = Rect()
            source.getBoundsInScreen(rect)

            val w = resources.displayMetrics.widthPixels
            val h = resources.displayMetrics.heightPixels
            val className = source.className?.toString().orEmpty()

            largeImageSource =
                className.contains("Image", ignoreCase = true) &&
                rect.width() >= (w * 0.18).toInt() &&
                rect.height() >= (h * 0.06).toInt() &&
                rect.top >= (h * 0.12).toInt()
        }

        if (textHint || largeImageSource) {
            imageHintUntil = SystemClock.elapsedRealtime() + 900L
        }
    }

    private fun verifyImageViewerAndRead(
        attempt: Int,
        verifyTry: Int = 0
    ) {
        if (!processing) return

        val root = rootInActiveWindow
        if (root == null) {
            if (verifyTry < 4) {
                handler.postDelayed(
                    { verifyImageViewerAndRead(attempt, verifyTry + 1) },
                    80L
                )
            } else {
                processing = false
                Prefs.setStatus(this, "Nao consegui confirmar a tela da imagem.")
            }
            return
        }

        val items = collectNodeItems(root)

        // Compatibilidade com o fluxo antigo. O caminho normal da v0.19 le o
        // arquivo pelo MediaStore e nao precisa abrir a foto. Sem nome salvo,
        // usamos a presenca do editor como referencia de que ainda estamos no chat.
        val stillInTargetGroup = findMessageEditor(items) != null

        if (stillInTargetGroup) {
            if (verifyTry < 4) {
                handler.postDelayed(
                    { verifyImageViewerAndRead(attempt, verifyTry + 1) },
                    80L
                )
            } else {
                processing = false
                Prefs.setStatus(
                    this,
                    "O toque foi feito, mas o visualizador nao abriu."
                )
                handler.postDelayed({ primeCurrentScreen() }, 120L)
            }
            return
        }

        Prefs.setStatus(this, "Visualizador confirmado. Iniciando OCR...")
        handler.postDelayed(
            { captureAndReadImage(attempt) },
            10L
        )
    }


    private fun captureAndReadImage(attempt: Int) {
        if (!processing) return

        Prefs.setStatus(
            this,
            if (attempt == 0)
                "Imagem aberta. Capturando a tela para OCR..."
            else
                "Segunda leitura da imagem..."
        )

        var screenshotAnswered = false

        val screenshotTimeout = Runnable {
            if (processing && !screenshotAnswered) {
                imageFailed(
                    "A captura da tela não respondeu. Fechei a imagem para não travar."
                )
            }
        }

        handler.postDelayed(screenshotTimeout, 1_500L)

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        screenshotAnswered = true
                        handler.removeCallbacks(screenshotTimeout)

                        if (!processing) {
                            try {
                                screenshot.hardwareBuffer.close()
                            } catch (_: Throwable) {}
                            return
                        }

                        try {
                            val hardwareBuffer = screenshot.hardwareBuffer

                            val wrapped = Bitmap.wrapHardwareBuffer(
                                hardwareBuffer,
                                screenshot.colorSpace
                            )

                            val bitmap = wrapped?.copy(
                                Bitmap.Config.ARGB_8888,
                                false
                            )

                            hardwareBuffer.close()

                            if (bitmap == null) {
                                imageFailed(
                                    "A captura abriu, mas não consegui transformar a tela em imagem."
                                )
                                return
                            }

                            val ocrBitmap = prepararBitmapImagemParaOcr(
                                bitmap = bitmap,
                                attempt = attempt
                            )

                            val input = InputImage.fromBitmap(ocrBitmap, 0)

                            Prefs.setStatus(
                                this@WhatsRouteAccessibilityService,
                                if (attempt == 0)
                                    "Tela capturada. OCR lendo..."
                                else
                                    "Imagem reforçada. OCR lendo novamente..."
                            )

                            var ocrAnswered = false

                            val ocrTimeout = Runnable {
                                if (processing && !ocrAnswered) {
                                    try {
                                        if (ocrBitmap !== bitmap) {
                                            ocrBitmap.recycle()
                                        }
                                        bitmap.recycle()
                                    } catch (_: Throwable) {}

                                    imageFailed(
                                        "O OCR demorou demais e foi interrompido."
                                    )
                                }
                            }

                            handler.postDelayed(ocrTimeout, 4_000L)

                            recognizer.process(input)
                                .addOnSuccessListener { visionText ->
                                    if (ocrAnswered) return@addOnSuccessListener
                                    ocrAnswered = true
                                    handler.removeCallbacks(ocrTimeout)

                                    if (!processing) {
                                        try {
                                            if (ocrBitmap !== bitmap) {
                                                ocrBitmap.recycle()
                                            }
                                            bitmap.recycle()
                                        } catch (_: Throwable) {}
                                        return@addOnSuccessListener
                                    }

                                    val route = parseVisionText(
                                        visionText,
                                        ocrBitmap.height
                                    )

                                    val totalLinhas =
                                        contarLinhasVisionText(visionText)
                                    val amostra =
                                        resumirVisionText(visionText)
                                    val tabelaDensa =
                                        attempt == 0 && isDenseVisionText(visionText)

                                    try {
                                        if (ocrBitmap !== bitmap) {
                                            ocrBitmap.recycle()
                                        }
                                        bitmap.recycle()
                                    } catch (_: Throwable) {}

                                    if (tabelaDensa) {
                                        Prefs.setStatus(
                                            this@WhatsRouteAccessibilityService,
                                            "Tabela com muitas rotas. Ampliando para ler Gaiola + Bairro..."
                                        )
                                        zoomDenseTableAndRetry()
                                    } else if (route != null) {
                                        if (isDuplicate(route)) {
                                            closeImageWithoutSending(
                                                "Imagem repetida ignorada."
                                            )
                                        } else {
                                            Prefs.setStatus(
                                                this@WhatsRouteAccessibilityService,
                                                "Imagem: ${route.neighborhood} -> ${route.cage}. Voltando ao grupo..."
                                            )

                                            performGlobalAction(
                                                GLOBAL_ACTION_BACK
                                            )

                                            handler.postDelayed(
                                                {
                                                    sendRouteWhenChatReady(
                                                        route,
                                                        0
                                                    )
                                                },
                                                40L
                                            )
                                        }
                                    } else if (attempt == 0) {
                                        Prefs.setStatus(
                                            this@WhatsRouteAccessibilityService,
                                            "OCR inicial nao fechou a rota. Dando zoom real na tabela..."
                                        )
                                        zoomDenseTableAndRetry()
                                    } else {
                                        closeImageWithoutSending(
                                            if (totalLinhas == 0) {
                                                "OCR não conseguiu ler texto na imagem."
                                            } else {
                                                "OCR leu $totalLinhas linhas, mas não achou rota. Amostra: $amostra"
                                            }
                                        )
                                    }
                                }
                                .addOnFailureListener { error ->
                                    if (ocrAnswered) return@addOnFailureListener
                                    ocrAnswered = true
                                    handler.removeCallbacks(ocrTimeout)

                                    try {
                                        if (ocrBitmap !== bitmap) {
                                            ocrBitmap.recycle()
                                        }
                                        bitmap.recycle()
                                    } catch (_: Throwable) {}

                                    if (!processing) {
                                        return@addOnFailureListener
                                    }

                                    if (attempt == 0) {
                                        Prefs.setStatus(
                                            this@WhatsRouteAccessibilityService,
                                            "OCR inicial falhou. Ampliando a tabela para nova leitura..."
                                        )
                                        zoomDenseTableAndRetry()
                                    } else {
                                        imageFailed(
                                            "Erro no OCR: ${error.message ?: "sem detalhes"}"
                                        )
                                    }
                                }
                        } catch (error: Throwable) {
                            imageFailed(
                                "Erro ao preparar a imagem: " +
                                    (error.message ?: error.javaClass.simpleName)
                            )
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        screenshotAnswered = true
                        handler.removeCallbacks(screenshotTimeout)

                        if (!processing) return

                        if (attempt == 0) {
                            Prefs.setStatus(
                                this@WhatsRouteAccessibilityService,
                                "Captura falhou ($errorCode). Tentando novamente..."
                            )

                            handler.postDelayed(
                                {
                                    captureAndReadImage(
                                        attempt = 1
                                    )
                                },
                                IMAGE_RETRY_DELAY_MS
                            )
                        } else {
                            imageFailed(
                                "Falha ao capturar a tela. Código: $errorCode"
                            )
                        }
                    }
                }
            )
        } catch (error: Throwable) {
            screenshotAnswered = true
            handler.removeCallbacks(screenshotTimeout)

            imageFailed(
                "Erro ao pedir captura da tela: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        }
    }

    private fun isDenseVisionText(visionText: Text): Boolean {
        val heights = mutableListOf<Int>()

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                if (line.elements.isNotEmpty()) {
                    for (element in line.elements) {
                        val box = element.boundingBox ?: continue
                        val h = box.height()
                        if (h > 0) heights += h
                    }
                } else {
                    val box = line.boundingBox ?: continue
                    val h = box.height()
                    if (h > 0) heights += h
                }
            }
        }

        if (heights.isEmpty()) return true

        heights.sort()
        val median = heights[heights.size / 2]

        // Em tabelas curtas o texto costuma ficar bem maior. Nas tabelas com
        // 20~30 rotas, a mediana cai para perto de 10-18 px no M52.
        return median <= 20
    }

    private fun zoomDenseTableAndRetry() {
        if (!processing) return

        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels

        // Centro do zoom deslocado para a esquerda: depois de ampliar ficam
        // visiveis ao mesmo tempo as colunas Gaiola e Bairro.
        val cx = (w * 0.27f)
        val cy = (h * 0.50f)

        val startDx = (w * 0.075f)
        val startDy = (h * 0.020f)
        val endDx = (w * 0.155f)
        val endDy = (h * 0.045f)

        val p1 = Path().apply {
            moveTo(cx - startDx, cy - startDy)
            lineTo(cx - endDx, cy - endDy)
        }

        val p2 = Path().apply {
            moveTo(cx + startDx, cy + startDy)
            lineTo(cx + endDx, cy + endDy)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    p1,
                    0L,
                    220L
                )
            )
            .addStroke(
                GestureDescription.StrokeDescription(
                    p2,
                    0L,
                    220L
                )
            )
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Prefs.setStatus(
                        this@WhatsRouteAccessibilityService,
                        "Tabela ampliada. Lendo novamente..."
                    )
                    handler.postDelayed(
                        { captureAndReadImage(attempt = 1) },
                        180L
                    )
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Prefs.setStatus(
                        this@WhatsRouteAccessibilityService,
                        "Zoom foi cancelado; tentando OCR reforcado sem zoom."
                    )
                    handler.postDelayed(
                        { captureAndReadImage(attempt = 1) },
                        80L
                    )
                }
            },
            null
        )

        if (!accepted) {
            Prefs.setStatus(
                this,
                "Android nao aceitou o zoom; tentando OCR reforcado."
            )
            handler.postDelayed(
                { captureAndReadImage(attempt = 1) },
                80L
            )
        }
    }

    private fun prepararBitmapImagemParaOcr(
        bitmap: Bitmap,
        attempt: Int
    ): Bitmap {
        val w = bitmap.width
        val h = bitmap.height

        val top = (h * 0.07f).toInt().coerceAtLeast(0)
        val bottom = (h * 0.08f).toInt().coerceAtLeast(0)
        val cropHeight = (h - top - bottom).coerceAtLeast(1)

        val cropped = Bitmap.createBitmap(
            bitmap,
            0,
            top,
            w,
            cropHeight
        )

        val wantedScale = if (attempt == 0) 1.35f else 1.65f

        // Evita criar bitmaps gigantes no M52.
        val maxDimension = 2_600f
        val biggest = maxOf(cropped.width, cropped.height).toFloat()
        val maxAllowedScale =
            if (biggest > 0f) maxDimension / biggest else 1f

        val scale = minOf(
            wantedScale,
            maxAllowedScale.coerceAtLeast(1f)
        )

        if (scale <= 1.01f) {
            return cropped
        }

        val scaled = Bitmap.createScaledBitmap(
            cropped,
            (cropped.width * scale).toInt().coerceAtLeast(1),
            (cropped.height * scale).toInt().coerceAtLeast(1),
            true
        )

        if (scaled !== cropped) {
            cropped.recycle()
        }

        return scaled
    }

    private fun contarLinhasVisionText(visionText: Text): Int =
        visionText.textBlocks.sumOf { it.lines.size }

    private fun resumirVisionText(visionText: Text): String {
        val linhas = visionText.textBlocks
            .flatMap { it.lines }
            .map { it.text.trim() }
            .filter { it.isNotBlank() }

        if (linhas.isEmpty()) {
            return "nenhum texto"
        }

        val prioridade = linhas.firstOrNull { linha ->
            val n = RouteParser.normalize(linha)
            listOf(
                "valparaiso",
                "colina",
                "baleia",
                "morada",
                "eurico",
                "plaza",
                "rosario",
                "helio",
                "ferraz",
                "barcelona",
                "maringa"
            ).any { it in n }
        }

        val amostra = prioridade ?: linhas.takeLast(3).joinToString(" | ")

        return amostra
            .replace("\n", " ")
            .take(120)
    }


    private fun parseVisionText(
        visionText: Text,
        screenHeight: Int,
        expectedDenseRows: Int = 0
    ): RouteResult? {
        data class OcrPart(
            val text: String,
            val rect: Rect
        ) {
            val centerY: Int get() = (rect.top + rect.bottom) / 2
            val height: Int get() = (rect.bottom - rect.top).coerceAtLeast(1)
        }

        val parts = ArrayList<OcrPart>(256)

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                var addedElement = false

                for (element in line.elements) {
                    val box = element.boundingBox ?: continue
                    val text = element.text.trim()
                    if (text.isBlank()) continue
                    parts += OcrPart(text, Rect(box))
                    addedElement = true
                }

                if (!addedElement) {
                    val box = line.boundingBox ?: continue
                    val text = line.text.trim()
                    if (text.isNotBlank()) {
                        parts += OcrPart(text, Rect(box))
                    }
                }
            }
        }

        if (parts.isEmpty()) return null

        val heights = IntArray(parts.size)
        for (i in parts.indices) heights[i] = parts[i].height
        heights.sort()
        val medianHeight = heights[heights.size / 2].coerceAtLeast(5)
        val rowTolerance = maxOf(5, (medianHeight * 0.66f).toInt())

        data class RowBucket(
            val parts: MutableList<OcrPart> = ArrayList(),
            var centerY: Double = 0.0,
            var centerSum: Long = 0L,
            var count: Int = 0
        )

        val rows = ArrayList<RowBucket>(64)
        val orderedByY = parts.sortedBy { it.centerY }

        for (part in orderedByY) {
            var nearest: RowBucket? = null
            var nearestDiff = Double.MAX_VALUE

            // Mantem a MESMA regra da v0.16 (linha visual mais proxima dentro da
            // tolerancia), mas sem criar listas temporarias em filter/minBy.
            for (row in rows) {
                val diff = kotlin.math.abs(row.centerY - part.centerY)
                if (diff <= rowTolerance && diff < nearestDiff) {
                    nearest = row
                    nearestDiff = diff
                }
            }

            if (nearest == null) {
                rows += RowBucket(
                    parts = arrayListOf(part),
                    centerY = part.centerY.toDouble(),
                    centerSum = part.centerY.toLong(),
                    count = 1
                )
            } else {
                nearest.parts += part
                nearest.centerSum += part.centerY.toLong()
                nearest.count += 1
                nearest.centerY = nearest.centerSum.toDouble() / nearest.count.toDouble()
            }
        }

        // FAST PATH: quase todas as tabelas corretas ja possuem gaiola + bairro
        // na linha reconstruida. Testar somente ~8-35 linhas evita normalizar e
        // comparar centenas de palavras individualmente.
        val reconstructedItems = ArrayList<ScreenText>(rows.size)

        for (row in rows) {
            val ordered = row.parts.sortedBy { it.rect.left }
            if (ordered.isEmpty()) continue

            val text = buildString {
                for (i in ordered.indices) {
                    if (i > 0) append(' ')
                    append(ordered[i].text)
                }
            }.replace(Regex("\\s+"), " ").trim()

            if (text.isBlank()) continue

            reconstructedItems += ScreenText(
                text = text,
                left = ordered.minOf { it.rect.left },
                top = ordered.minOf { it.rect.top },
                right = ordered.maxOf { it.rect.right },
                bottom = ordered.maxOf { it.rect.bottom }
            )
        }

        RouteParser.parseImageScreenTexts(reconstructedItems)?.let { return it }

        // FALLBACK: exatamente a ideia da v0.16. Se a linha reconstruida nao
        // conseguiu fechar bairro+gaiola, inclui os elementos originais e tenta
        // a geometria fina. Assim a otimizacao nao sacrifica robustez/prioridade.
        val screenItems = ArrayList<ScreenText>(parts.size + reconstructedItems.size)

        for (part in parts) {
            screenItems += ScreenText(
                text = part.text,
                left = part.rect.left,
                top = part.rect.top,
                right = part.rect.right,
                bottom = part.rect.bottom
            )
        }
        screenItems.addAll(reconstructedItems)

        val strictResult = RouteParser.parseImageScreenTexts(screenItems)
        if (strictResult != null) {
            lastDenseRecoveryDebug = "estrito=ok"
            return strictResult
        }

        // So prepara recovery especial quando a tabela e realmente densa.
        if (expectedDenseRows < 8) return null

        lastDensePriorityNeighborhood = ""
        lastDensePriorityIndex = -1
        lastDensePriorityCenterY = -1
        lastDensePriorityText = ""

        data class PriorityHint(
            val priorityIndex: Int,
            val neighborhood: String,
            val centerY: Int,
            val top: Int,
            val text: String,
            val rawPart: Boolean
        )

        fun fastPriorityHint(text: String): Pair<Int, String>? =
            RouteParser.matchPriority(text)

        var bestPriority = Int.MAX_VALUE
        var bestRaw: PriorityHint? = null
        var bestAny: PriorityHint? = null

        fun considerPriorityHint(
            text: String,
            centerY: Int,
            top: Int,
            rawPart: Boolean
        ) {
            val priority = fastPriorityHint(text) ?: return
            val index = priority.first
            val hit = PriorityHint(
                priorityIndex = index,
                neighborhood = priority.second,
                centerY = centerY,
                top = top,
                text = text,
                rawPart = rawPart
            )

            if (index < bestPriority) {
                bestPriority = index
                bestRaw = if (rawPart) hit else null
                bestAny = hit
                return
            }

            if (index != bestPriority) return

            if (bestAny == null || top < bestAny!!.top) {
                bestAny = hit
            }

            if (rawPart && (bestRaw == null || top < bestRaw!!.top)) {
                bestRaw = hit
            }
        }

        // Mesmas fontes e mesma regra de escolha da versao anterior, mas sem
        // listOf(), sem gaiola A00 artificial e sem parser completo por palavra.
        for (part in parts) {
            considerPriorityHint(
                text = part.text,
                centerY = part.centerY,
                top = part.rect.top,
                rawPart = true
            )
        }

        for (item in reconstructedItems) {
            considerPriorityHint(
                text = item.text,
                centerY = item.centerY,
                top = item.top,
                rawPart = false
            )
        }

        val chosen = bestRaw ?: bestAny
        if (chosen == null) {
            lastDenseRecoveryDebug =
                "recovery=${expectedDenseRows}; prioridade OCR=nenhuma"
            return null
        }

        lastDensePriorityNeighborhood = chosen.neighborhood
        lastDensePriorityIndex = chosen.priorityIndex
        lastDensePriorityCenterY = chosen.centerY
        lastDensePriorityText = chosen.text

        val rowPitch = screenHeight.toFloat() / expectedDenseRows.toFloat()
        lastDenseRecoveryDebug =
            "recovery=${expectedDenseRows}; bairro=${chosen.neighborhood}; " +
                "y=${chosen.centerY}; pitch=${String.format(java.util.Locale.US, "%.1f", rowPitch)}; " +
                "texto=${chosen.text.take(70)}"

        return null
    }

    private fun closeImageWithoutSending(message: String) {
        backOnlyIfImageViewerOpen()
        Prefs.setStatus(this, message)

        handler.postDelayed({
            processing = false
            primeCurrentScreen()
        }, 180L)
    }

    private fun imageFailed(message: String) {
        backOnlyIfImageViewerOpen()
        Prefs.setStatus(this, message)

        handler.postDelayed({
            processing = false
            primeCurrentScreen()
        }, 180L)
    }

    private fun backOnlyIfImageViewerOpen() {
        val root = rootInActiveWindow ?: return
        val items = collectNodeItems(root)

        // Compatibilidade do fluxo antigo: se o editor normal da conversa esta
        // presente, nao volta. O fluxo MediaStore atual nao abre a imagem.
        if (findMessageEditor(items) != null) {
            return
        }

        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun sendRouteWhenChatReady(route: RouteResult, attempt: Int) {
        if (attempt >= 18) {
            processing = false
            Prefs.setStatus(this, "Voltei ao grupo, mas o campo de mensagem não apareceu.")
            primeCurrentScreen()
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            handler.postDelayed({ sendRouteWhenChatReady(route, attempt + 1) }, 25L)
            return
        }

        val items = collectNodeItems(root)

        if (findMessageEditor(items) == null) {
            handler.postDelayed({ sendRouteWhenChatReady(route, attempt + 1) }, 25L)
            return
        }

        sendRouteInCurrentChat(route)
    }

    private fun holdRouteUntilChatOpen(route: RouteResult, reason: String) {
        if(tdOn && tdHeld==0L) tdHeld=SystemClock.elapsedRealtime()
        pendingRoute = route
        processing = false
        Prefs.setStatus(
            this,
            "Rota pronta: ${route.neighborhood} -> ${route.cage}. " +
                "$reason Aguardando o admin liberar o envio; assim que o campo aparecer, envio automaticamente."
        )
    }

    private var adminUltraUsedV69: Boolean = false
    private var adminUltraCycleStartAtV69: Long = 0L
    private var adminUltraEditorLookupMsV69: Long = -1L
    private var adminUltraEditorSourceV69: String = "--"
    private var adminUltraFillMsV69: Long = -1L
    private var adminUltraSendSourceV69: String = "--"
    private var adminUltraReadyMsV69: Long = -1L
    private var adminUltraPollsV69: Int = -1
    private var adminUltraClickActionMsV69: Long = -1L
    private var adminUltraTotalMsV69: Long = -1L

    private fun findPendingEditorFastV69(root: AccessibilityNodeInfo): EditorFastHitV48? {
        val lowerLimit = (resources.displayMetrics.heightPixels * 0.50f).toInt()
        val viewIds = arrayOf("com.whatsapp:id/entry", "com.whatsapp.w4b:id/entry")
        for (viewId in viewIds) {
            val nodes: List<AccessibilityNodeInfo> = try {
                root.findAccessibilityNodeInfosByViewId(viewId) ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
            for (node in nodes) {
                val editable = try {
                    node.isEditable || node.className?.toString() == "android.widget.EditText"
                } catch (_: Throwable) {
                    false
                }
                if (!editable) continue
                val visible = try { node.isVisibleToUser } catch (_: Throwable) { true }
                if (!visible) continue
                val rect = Rect()
                try { node.getBoundsInScreen(rect) } catch (_: Throwable) {}
                if (!rect.isEmpty && rect.bottom >= lowerLimit) {
                    adminUltraEditorSourceV69 = "id"
                    return EditorFastHitV48(node, rect, 1)
                }
            }
        }
        val fast = findMessageEditorFastV48(root)
        if (fast != null) {
            adminUltraEditorSourceV69 = "bfs(${fast.visited})"
            return fast
        }
        return null
    }

    private fun trySendPendingRouteIfChatOpen(): Boolean {
        val route = pendingRoute ?: return false
        if (alertSequenceRunning || processing) return false

        val root = rootInActiveWindow ?: return false
        val lookupStartedAtV69 = SystemClock.elapsedRealtime()
        val editor = findPendingEditorFastV69(root) ?: return false

        val releasedAt = SystemClock.elapsedRealtime()
        adminUltraUsedV69 = true
        adminUltraCycleStartAtV69 = lookupStartedAtV69
        adminUltraEditorLookupMsV69 = releasedAt - lookupStartedAtV69
        adminUltraFillMsV69 = -1L
        adminUltraSendSourceV69 = "--"
        adminUltraReadyMsV69 = -1L
        adminUltraPollsV69 = -1
        adminUltraClickActionMsV69 = -1L
        adminUltraTotalMsV69 = -1L
        if(tdOn){ tdReleased=releasedAt; if(tdEditor==0L) tdEditor=releasedAt }
        processing = true
        currentStartedAt = releasedAt
        speedDiagnosticSendStartedAt = releasedAt
        speedDiagnosticSendAttempts = 0
        speedDiagnosticSendMethod = "nenhum"

        val message = buildMessage(route.cage)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                message
            )
        }

        val tdAs = if(tdOn) SystemClock.elapsedRealtime() else 0L
        val setOk = editor.node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            args
        )
        if(tdOn && tdAs>0L){ tdSet += SystemClock.elapsedRealtime()-tdAs; if(setOk) tdFilled=SystemClock.elapsedRealtime() }

        if (!setOk) {
            holdRouteUntilChatOpen(route, "ADMIN ULTRA: falha ao preencher o campo.")
            return false
        }

        adminUltraFillMsV69 = SystemClock.elapsedRealtime() - releasedAt
        waitForAdminUltraSendReady(
            route,
            SystemClock.elapsedRealtime(),
            0,
            editor.node,
            Rect(editor.rect)
        )
        return true
    }

    private fun sendRouteInCurrentChat(route: RouteResult) {
        if(tdOn && tdSend==0L) tdSend=SystemClock.elapsedRealtime()
        if (idOn) {
            val now = SystemClock.elapsedRealtime()
            if (idRoute == 0L) idRoute = now
            if (idSend == 0L) idSend = now
            if (idNeighborhood.isBlank()) idNeighborhood = route.neighborhood
            if (idCageText.isBlank()) idCageText = route.cage
        }
        if (isDuplicate(route)) {
            pendingRoute = null
            processing = false
            primeCurrentScreen()
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            holdRouteUntilChatOpen(route, "WhatsApp/grupo fechado.")
            return
        }

        val editorLookupStarted = SystemClock.elapsedRealtime()
        val fastEditorV48 = findMessageEditorFastV48(root)
        var editorFallbackV48 = false
        val editor = if (fastEditorV48 != null) {
            NodeItem(
                text = "",
                rect = Rect(fastEditorV48.rect),
                className = "android.widget.EditText",
                clickable = false,
                editable = true,
                node = fastEditorV48.node
            )
        } else {
            editorFallbackV48 = true
            findMessageEditor(collectNodeItems(root))
        }
        val editorLookupMs = SystemClock.elapsedRealtime() - editorLookupStarted

        if(tdOn) tdSendCollect += editorLookupMs
        if(idOn){
            idSendCollect += editorLookupMs
            idEditorFastV48 = fastEditorV48 != null
            idEditorFallbackV48 = editorFallbackV48
            idEditorVisitedV48 = fastEditorV48?.visited ?: 0
            idEditorLookupMsV48 = editorLookupMs
        }

        if(tdOn && editor!=null && tdEditor==0L) tdEditor=SystemClock.elapsedRealtime()
        if(idOn && editor!=null && idEditor==0L) idEditor=SystemClock.elapsedRealtime()
        if (editor == null) {
            holdRouteUntilChatOpen(route, "O campo de mensagem ainda nao apareceu.")
            return
        }

        speedDiagnosticSendStartedAt = SystemClock.elapsedRealtime()
        speedDiagnosticSendAttempts = 0
        speedDiagnosticSendMethod = "nenhum"
        pendingRoute = route
        val message = buildMessage(route.cage)

        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                message
            )
        }

        val tdSs = if(tdOn) SystemClock.elapsedRealtime() else 0L
        val idSs = if(idOn) SystemClock.elapsedRealtime() else 0L
        val setOk = editor.node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            args
        )
        if(tdOn && tdSs>0L){ tdSet += SystemClock.elapsedRealtime()-tdSs; if(setOk) tdFilled=SystemClock.elapsedRealtime() }
        if(idOn && idSs>0L){ idSet += SystemClock.elapsedRealtime()-idSs; if(setOk) idFilled=SystemClock.elapsedRealtime() }

        if (!setOk) {
            holdRouteUntilChatOpen(route, "Nao consegui preencher o campo agora.")
            return
        }

        // TEXT DIRECT SEND v5: somente rotas de texto diagnosticadas (tdOn)
        // pulam o atraso inicial e a coleta completa de SEND READY. Imagem segue
        // exatamente pelo fluxo antigo abaixo.
        if (tdOn) {
            waitForTextDirectSendReadyV5(
                route,
                SystemClock.elapsedRealtime(),
                0,
                Rect(editor.rect)
            )
        } else if (idOn) {
            waitForImageDirectSendReadyV8(
                route,
                SystemClock.elapsedRealtime(),
                0,
                Rect(editor.rect)
            )
        } else {
            handler.postDelayed(
                {
                    waitForSendButtonReady(
                        route,
                        SystemClock.elapsedRealtime(),
                        0
                    )
                },
                SEND_BUTTON_DELAY_MS
            )
        }
    }

    private fun namedSendButtonReady(
        items: List<NodeItem>,
        editorRect: Rect
    ): Boolean {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val editorY = editorRect.centerY()
        val yTolerance = maxOf(70, (h * 0.06f).toInt())

        return items.any { item ->
            val n = RouteParser.normalize(item.text)
            val namedSend =
                "enviar" in n ||
                n == "send" ||
                "send message" in n

            namedSend &&
                item.rect.right >= (w * 0.78f).toInt() &&
                kotlin.math.abs(item.rect.centerY() - editorY) <= yTolerance
        }
    }

    private fun waitForSendButtonReady(
        route: RouteResult,
        startedAt: Long,
        poll: Int
    ) {
        if (!processing) return

        if(tdOn && tdReady==0L) tdReady=SystemClock.elapsedRealtime()
        val pollDelayMs = 12L
        val maxPolls = 25

        val root = rootInActiveWindow
        if (root == null) {
            if (poll < maxPolls) {
                handler.postDelayed(
                    { waitForSendButtonReady(route, startedAt, poll + 1) },
                    pollDelayMs
                )
            } else {
                holdRouteUntilChatOpen(route, "Perdi a janela antes do botao Enviar ficar pronto.")
            }
            return
        }

        val tdRc = if(tdOn) SystemClock.elapsedRealtime() else 0L
        val items = collectNodeItems(root)
        if(tdOn && tdRc>0L){ tdReadyCollect += SystemClock.elapsedRealtime()-tdRc; tdReadyPoll=poll }

        // Se a mensagem sumiu antes de qualquer clique nosso, nao tenta clicar.
        if (!messageStillInEditor(items)) {
            markSent(route)
            return
        }

        val editor = findMessageEditor(items)
        if (editor == null) {
            if (poll < maxPolls) {
                handler.postDelayed(
                    { waitForSendButtonReady(route, startedAt, poll + 1) },
                    pollDelayMs
                )
            } else {
                holdRouteUntilChatOpen(route, "O campo sumiu antes do botao Enviar ficar pronto.")
            }
            return
        }

        if (namedSendButtonReady(items, editor.rect)) {
            val waited = SystemClock.elapsedRealtime() - startedAt
            if(tdOn){ tdReadyFound=SystemClock.elapsedRealtime(); tdReadyPoll=poll }
            val tdSr = if(tdOn) SystemClock.elapsedRealtime() else 0L
            Prefs.setStatus(
                this,
                "ENVIO READY: botao Enviar apareceu em ${waited}ms | polls=$poll | clicando 1x..."
            )
            if(tdOn && tdSr>0L){ tdStatusReady += SystemClock.elapsedRealtime()-tdSr; tdStatusReadyDone=SystemClock.elapsedRealtime() }
            tryClickSend(route, 0)
            return
        }

        if (poll < maxPolls) {
            handler.postDelayed(
                { waitForSendButtonReady(route, startedAt, poll + 1) },
                pollDelayMs
            )
            return
        }

        // Fallback controlado: se a versao do WhatsApp nao der nome ao botao,
        // ainda fazemos apenas UMA tentativa, mas somente depois da janela de espera.
        val waited = SystemClock.elapsedRealtime() - startedAt
        Prefs.setStatus(
            this,
            "ENVIO READY: botao nomeado nao apareceu em ${waited}ms | polls=$poll | fallback 1x..."
        )
        tryClickSend(route, 0)
    }

    private fun findAdminUltraSendNodeFast(
        root: AccessibilityNodeInfo,
        editorRect: Rect
    ): AccessibilityNodeInfo? {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val editorY = editorRect.centerY()
        val yTolerance = maxOf(70, (h * 0.06f).toInt())
        val sendIds = arrayOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")
        for (sendId in sendIds) {
            val idNodes: List<AccessibilityNodeInfo> = try {
                root.findAccessibilityNodeInfosByViewId(sendId) ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
            for (node in idNodes) {
                val visible = try { node.isVisibleToUser } catch (_: Throwable) { true }
                val enabled = try { node.isEnabled } catch (_: Throwable) { true }
                if (!visible || !enabled) continue
                val rect = Rect()
                try { node.getBoundsInScreen(rect) } catch (_: Throwable) {}
                if (rect.isEmpty) continue
                val merged = buildString {
                    node.text?.toString()?.let { append(it) }
                    node.contentDescription?.toString()?.let {
                        if (isNotEmpty()) append(' ')
                        append(it)
                    }
                }
                val n = RouteParser.normalize(merged)
                val namedSend =
                    n.isBlank() ||
                    "enviar" in n ||
                    n == "send" ||
                    "send message" in n
                if (
                    namedSend &&
                    rect.right >= (w * 0.78f).toInt() &&
                    kotlin.math.abs(rect.centerY() - editorY) <= yTolerance
                ) {
                    adminUltraSendSourceV69 = "id"
                    return node
                }
            }
        }

        val queries = arrayOf("Enviar", "Send")

        for (query in queries) {
            val nodes = try {
                root.findAccessibilityNodeInfosByText(query)
            } catch (_: Throwable) {
                emptyList<AccessibilityNodeInfo>()
            }

            for (node in nodes) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.isEmpty) continue

                val merged = buildString {
                    node.text?.toString()?.let { append(it) }
                    node.contentDescription?.toString()?.let {
                        if (isNotEmpty()) append(' ')
                        append(it)
                    }
                }
                val n = RouteParser.normalize(merged)
                val namedSend =
                    "enviar" in n ||
                    n == "send" ||
                    "send message" in n

                if (
                    namedSend &&
                    rect.right >= (w * 0.78f).toInt() &&
                    kotlin.math.abs(rect.centerY() - editorY) <= yTolerance
                ) {
                    adminUltraSendSourceV69 = "text"
                    return node
                }
            }
        }

        return null
    }

    private fun verifyAdminUltraFast(
        route: RouteResult,
        editorNode: AccessibilityNodeInfo,
        clickedAt: Long,
        poll: Int
    ) {
        if (!processing) return

        val pollDelayMs = 8L
        val maxFastPolls = 8

        var editableNode: AccessibilityNodeInfo? = null

        try {
            if (editorNode.refresh() && editorNode.isEditable) {
                editableNode = editorNode
            }
        } catch (_: Throwable) {
            // O WhatsApp pode recriar o editor depois do clique.
        }

        if (editableNode == null) {
            try {
                val root = rootInActiveWindow
                val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused != null && focused.isEditable) {
                    editableNode = focused
                }
            } catch (_: Throwable) {
                // Cai no fallback completo abaixo.
            }
        }

        if (editableNode != null) {
            val raw = editableNode.text?.toString().orEmpty()
            if (raw.isBlank()) {
                val confirmMs = SystemClock.elapsedRealtime() - clickedAt
                Prefs.setStatus(
                    this,
                    "ADMIN ULTRA CONFIRM FAST: campo vazio em ${confirmMs}ms | polls=$poll"
                )
                markSent(route)
                return
            }
        }

        if (poll < maxFastPolls) {
            handler.postDelayed(
                { verifyAdminUltraFast(route, editorNode, clickedAt, poll + 1) },
                pollDelayMs
            )
            return
        }

        // Fallback seguro: usa a confirmacao completa existente, SEM novo clique.
        verifySendResult(route, 0, 0)
    }

    private fun waitForAdminUltraSendReady(
        route: RouteResult,
        startedAt: Long,
        poll: Int,
        editorNode: AccessibilityNodeInfo,
        editorRect: Rect
    ) {
        if (!processing) return

        val pollDelayMs = 4L
        val maxPolls = 70
        val root = rootInActiveWindow

        if (root == null) {
            if (poll < maxPolls) {
                handler.postDelayed(
                    { waitForAdminUltraSendReady(route, startedAt, poll + 1, editorNode, editorRect) },
                    pollDelayMs
                )
            } else {
                holdRouteUntilChatOpen(route, "ADMIN ULTRA DIRECT: perdi a janela antes do envio.")
            }
            return
        }

        val sendNode = findAdminUltraSendNodeFast(root, editorRect)
        if (sendNode != null) {
            val waited = SystemClock.elapsedRealtime() - startedAt
            speedDiagnosticSendAttempts = 1
            speedDiagnosticSendMethod = "ACTION_CLICK"
            if(tdOn){ if(tdReady==0L) tdReady=startedAt; tdReadyFound=SystemClock.elapsedRealtime(); tdReadyPoll=poll }

            val clickStartV69 = SystemClock.elapsedRealtime()
            if (clickNodeOrParent(sendNode)) {
                val clickedAtV69 = SystemClock.elapsedRealtime()
                adminUltraReadyMsV69 = clickStartV69 - startedAt
                adminUltraPollsV69 = poll
                adminUltraClickActionMsV69 = clickedAtV69 - clickStartV69
                adminUltraTotalMsV69 = if (adminUltraCycleStartAtV69 > 0L) {
                    clickedAtV69 - adminUltraCycleStartAtV69
                } else {
                    clickedAtV69 - startedAt
                }
                val clickedAt = SystemClock.elapsedRealtime()
                Prefs.setStatus(
                    this,
                    "ADMIN ULTRA DIRECT: Enviar pronto em ${waited}ms | polls=$poll | clique direto 1x"
                )
                handler.postDelayed(
                    { verifyAdminUltraFast(route, editorNode, clickedAt, 0) },
                    8L
                )
                return
            }

            // O no apareceu mas recusou ACTION_CLICK. Como nenhum clique foi aceito,
            // podemos usar a rotina completa existente uma unica vez com seguranca.
            tryClickSend(route, 0)
            return
        }

        if (poll < maxPolls) {
            handler.postDelayed(
                { waitForAdminUltraSendReady(route, startedAt, poll + 1, editorNode, editorRect) },
                pollDelayMs
            )
            return
        }

        // Nao achou o botao pela busca direta. Usa SEND READY completo como fallback.
        waitForSendButtonReady(route, startedAt, 0)
    }

    private data class ReadMoreBandStatsV12(
        val chars:Int,
        val maxLen:Int,
        val hasReadMore:Boolean,
        val hasEllipsis:Boolean
    )

    private fun hasReadMoreTextV12(raw:String):Boolean {
        val n=RouteParser.normalize(raw)
        return n=="ler mais" || n=="read more" || n.contains(" ler mais") || n.contains(" read more") || n.startsWith("ler mais ") || n.startsWith("read more ")
    }

    private fun isExactReadMoreV12(raw:String):Boolean {
        val n=RouteParser.normalize(raw).trim()
        return n=="ler mais" || n=="read more"
    }

    private fun freshReadMoreBandStatsV12(target:Rect):ReadMoreBandStatsV12 {
        val root=try{rootInActiveWindow}catch(_:Throwable){null}
            ?: return ReadMoreBandStatsV12(0,0,false,false)
        val h=resources.displayMetrics.heightPixels
        val top=maxOf(0,target.top-220)
        val bottom=minOf(h,target.bottom+300)
        val seen=HashSet<String>()
        var chars=0
        var maxLen=0
        var hasReadMore=false
        var hasEllipsis=false
        val q=java.util.ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while(!q.isEmpty()){
            val n=q.removeLast()
            val r=Rect()
            try{n.getBoundsInScreen(r)}catch(_:Throwable){}
            if(!r.isEmpty && r.bottom>=top && r.top<=bottom){
                val raw=buildString{
                    n.text?.toString()?.let{append(it)}
                    n.contentDescription?.toString()?.let{if(isNotEmpty())append(' ');append(it)}
                }.trim()
                if(raw.isNotEmpty() && seen.add(raw)){
                    chars+=raw.length
                    if(raw.length>maxLen)maxLen=raw.length
                    if(hasReadMoreTextV12(raw))hasReadMore=true
                    if(raw.contains("...")||raw.contains("…"))hasEllipsis=true
                }
            }
            val cc=try{n.childCount}catch(_:Throwable){0}
            for(i in 0 until cc){
                try{n.getChild(i)?.let{q.add(it)}}catch(_:Throwable){}
            }
        }
        return ReadMoreBandStatsV12(chars,maxLen,hasReadMore,hasEllipsis)
    }

    private data class ReadMoreDescTargetV14(
        val node:AccessibilityNodeInfo,
        val rect:Rect
    )

    private fun rememberReadMoreChainV16(node:AccessibilityNodeInfo){
        val out=ArrayList<AccessibilityNodeInfo>(6)
        var cur:AccessibilityNodeInfo?=node
        var depth=0
        var bestAnchor=""
        rmV33AnchorDepth=-1
        val sw=resources.displayMetrics.widthPixels
        val sh=resources.displayMetrics.heightPixels
        while(cur!=null && depth<6){
            out.add(cur)
            val rr=Rect()
            try{cur?.getBoundsInScreen(rr)}catch(_:Throwable){}
            val raw=try{
                buildString{
                    cur?.text?.toString()?.let{append(it)}
                    cur?.contentDescription?.toString()?.let{if(isNotEmpty())append(' ');append(it)}
                }.trim()
            }catch(_:Throwable){""}
            val n=RouteParser.normalize(raw)
            val container=!rr.isEmpty && rr.width()>=(sw*0.965f).toInt() && rr.height()>=(sh*0.45f).toInt()
            if(!container && n.length>bestAnchor.length && !isExactReadMoreV12(n)){
                bestAnchor=n
                rmV33AnchorDepth=depth
            }
            cur=try{cur?.parent}catch(_:Throwable){null}
            depth++
        }
        rmNodeChainV16=out
        val r=Rect()
        try{node.getBoundsInScreen(r)}catch(_:Throwable){}
        rmTargetRectV17=Rect(r)
        rmBeforeAnchorLenV18=bestAnchor.length
        rmAnchorV17=if(bestAnchor.length>96)bestAnchor.substring(0,96) else bestAnchor
        rmGestureStageV18=0
        rmProofV18="anchorLen=${rmBeforeAnchorLenV18}"
        rmParseSourceV16=""
        rmParseItemsV16=0
        rmParseRetriesV16=0
    }

    private fun parseExpandedReadMoreBubbleV16(screenHeight:Int):RouteResult? {
        val root=try{rootInActiveWindow}catch(_:Throwable){null} ?: return null
        val screenWidth=resources.displayMetrics.widthPixels
        val target=rmTargetRectV17
        val tx=if(target.isEmpty) -1 else target.centerX()
        val ty=if(target.isEmpty) -1 else target.centerY()
        val anchor=rmAnchorV17
        val anchorShort=if(anchor.length>36)anchor.substring(0,36) else anchor

        val candidates=ArrayList<AccessibilityNodeInfo>(16)
        val q=java.util.ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var scanned=0
        while(!q.isEmpty() && scanned<900){
            val n=q.removeLast(); scanned++
            val r=Rect()
            try{n.getBoundsInScreen(r)}catch(_:Throwable){}
            if(!r.isEmpty){
                val coversTarget=tx>=0 && ty>=0 && tx>=r.left && tx<=r.right && ty>=r.top && ty<=r.bottom
                val raw=try{
                    buildString{
                        n.text?.toString()?.let{append(it)}
                        n.contentDescription?.toString()?.let{if(isNotEmpty())append(' ');append(it)}
                    }.trim()
                }catch(_:Throwable){""}
                val norm=if(raw.isNotEmpty())RouteParser.normalize(raw) else ""
                val anchorMatch=anchorShort.length>=12 && norm.length>=12 &&
                    (norm.contains(anchorShort) || anchorShort.contains(norm.take(minOf(28,norm.length))))

                // Recycler/chat containers are essentially full width and tall.
                // A long message bubble can be tall, but it is still narrower.
                val looksLikeChatContainer=r.width()>=(screenWidth*0.965f).toInt() &&
                    r.height()>=(screenHeight*0.45f).toInt()
                if((coversTarget || anchorMatch) && !looksLikeChatContainer){
                    candidates.add(n)
                }
            }
            val cc=try{n.childCount}catch(_:Throwable){0}
            for(i in 0 until cc){
                try{n.getChild(i)?.let{q.add(it)}}catch(_:Throwable){}
            }
        }

        var best:RouteResult?=null
        var bestPriority=Int.MAX_VALUE
        var bestChars=-1
        var bestCount=0
        var bestMode=""

        for((idx,cand) in candidates.withIndex()){
            val cq=java.util.ArrayDeque<AccessibilityNodeInfo>()
            cq.add(cand)
            val texts=ArrayList<ScreenText>(32)
            val seen=HashSet<String>()
            var chars=0
            var visited=0
            var stillReadMore=false
            while(!cq.isEmpty() && visited<220){
                val n=cq.removeLast(); visited++
                val r=Rect()
                try{n.getBoundsInScreen(r)}catch(_:Throwable){}
                val raw=try{n.text?.toString().orEmpty()}catch(_:Throwable){""}
                val desc=try{n.contentDescription?.toString().orEmpty()}catch(_:Throwable){""}
                if(hasReadMoreTextV12(raw) || isExactReadMoreV12(desc))stillReadMore=true
                if(raw.isNotBlank()){
                    val key=raw+"|"+r.left+","+r.top+","+r.right+","+r.bottom
                    if(seen.add(key)){
                        texts.add(ScreenText(raw,r.left,r.top,r.right,r.bottom))
                        chars+=raw.length
                    }
                }
                val cc=try{n.childCount}catch(_:Throwable){0}
                for(i in 0 until cc){
                    try{n.getChild(i)?.let{cq.add(it)}}catch(_:Throwable){}
                }
            }
            if(stillReadMore || texts.isEmpty())continue

            val route=RouteParser.parseScreenTexts(texts,screenHeight)
                ?: RouteParser.parsePlainTexts(texts.map{it.text})
                ?: continue

            val p=route.priorityIndex
            if(p<bestPriority || (p==bestPriority && chars>bestChars)){
                best=route
                bestPriority=p
                bestChars=chars
                bestCount=texts.size
                bestMode="FRESH"+idx
            }
        }

        if(best!=null){
            rmParseSourceV16=bestMode
            rmParseItemsV16=bestCount
        }
        return best
    }

    private fun findReadMoreDescFromNewItemsV15(newItems:List<NodeItem>):ReadMoreDescTargetV14? {
        var best:ReadMoreDescTargetV14?=null
        for(item in newItems){
            val n=item.node
            val desc=try{n.contentDescription?.toString().orEmpty()}catch(_:Throwable){""}
            if(!isExactReadMoreV12(desc))continue
            val r=Rect()
            try{n.getBoundsInScreen(r)}catch(_:Throwable){}
            val clickable=try{n.isClickable}catch(_:Throwable){false}
            val enabled=try{n.isEnabled}catch(_:Throwable){false}
            if(!clickable || !enabled || r.isEmpty)continue
            val cur=best
            if(cur==null || r.bottom>cur.rect.bottom){
                best=ReadMoreDescTargetV14(n,r)
            }
        }
        return best
    }

    private fun findNewestReadMoreDescTargetV14():ReadMoreDescTargetV14? {
        val root=try{rootInActiveWindow}catch(_:Throwable){null} ?: return null
        val q=java.util.ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        var best:ReadMoreDescTargetV14?=null
        while(!q.isEmpty()){
            val n=q.removeLast()
            val desc=try{n.contentDescription?.toString().orEmpty()}catch(_:Throwable){""}
            if(isExactReadMoreV12(desc)){
                val r=Rect()
                try{n.getBoundsInScreen(r)}catch(_:Throwable){}
                val clickable=try{n.isClickable}catch(_:Throwable){false}
                val enabled=try{n.isEnabled}catch(_:Throwable){false}
                if(clickable && enabled && !r.isEmpty){
                    val cur=best
                    if(cur==null || r.bottom>cur.rect.bottom){
                        best=ReadMoreDescTargetV14(n,r)
                    }
                }
            }
            val cc=try{n.childCount}catch(_:Throwable){0}
            for(i in 0 until cc){
                try{n.getChild(i)?.let{q.add(it)}}catch(_:Throwable){}
            }
        }
        return best
    }

    private fun findNewestReadMoreTargetV12(newItems:List<NodeItem>):NodeItem? {
        if(newItems.isEmpty())return null
        val sorted=newItems.filter{!it.rect.isEmpty}.sortedByDescending{it.rect.bottom}
        return sorted.firstOrNull{isExactReadMoreV12(it.text)}
            ?: sorted.firstOrNull{hasReadMoreTextV12(it.text)}
            ?: sorted.firstOrNull{it.text.contains("...")||it.text.contains("…")}
    }

    private fun tapReadMoreRectV18(r:Rect,stage:Int):Boolean {
        if(r.isEmpty)return false
        val dm=resources.displayMetrics
        val small=r.width()<(180f*dm.density).toInt() && r.height()<(90f*dm.density).toInt()
        val x:Float
        val y:Float
        if(small){
            x=r.exactCenterX(); y=r.exactCenterY()
        }else{
            val xDp=floatArrayOf(28f,58f,28f,72f,105f)
            val yDp=floatArrayOf(34f,34f,48f,48f,34f)
            val i=stage.coerceIn(0,xDp.lastIndex)
            x=(r.right-xDp[i]*dm.density).coerceIn(r.left+8f,dm.widthPixels-8f)
            y=(r.bottom-yDp[i]*dm.density).coerceIn(r.top+8f,dm.heightPixels-8f)
        }
        val p=Path().apply{moveTo(x,y)}
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p,0L,1L)).build(),
            null,
            null
        )
    }

    private fun tapReadMoreRectV12(r:Rect,alternate:Boolean=false):Boolean {
        val stage=if(alternate) 1 else 0
        rmGestureStageV18=maxOf(rmGestureStageV18,stage)
        return tapReadMoreRectV18(r,stage)
    }

    private fun clickReadMoreV12(item:NodeItem):Pair<Boolean,String> {
        val cs=item.node.text
        val sp=cs as? android.text.Spanned
        if(sp!=null){
            val spans=sp.getSpans(0,sp.length,android.text.style.ClickableSpan::class.java)
            for(span in spans.reversed()){
                val x=sp.getSpanStart(span).coerceAtLeast(0)
                val y=sp.getSpanEnd(span).coerceAtMost(sp.length)
                val label=if(y>x)sp.subSequence(x,y).toString() else ""
                if(!isExactReadMoreV12(label) && !hasReadMoreTextV12(label))continue
                try{
                    span.onClick(android.view.View(this))
                    return true to "SPAN"
                }catch(_:Throwable){}
            }
        }

        // Only trust ACTION_CLICK when the accessibility node itself IS the
        // small Read-more label. Never click a whole message/parent and call it success.
        if(isExactReadMoreV12(item.text)){
            try{
                if(item.node.isClickable && item.node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    return true to "NODE"
            }catch(_:Throwable){}
            val r=item.rect
            if(!r.isEmpty){
                val p=Path().apply{moveTo(r.exactCenterX(),r.exactCenterY())}
                val ok=dispatchGesture(
                    GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p,0L,1L)).build(),
                    null,
                    null
                )
                if(ok)return true to "GESTURE_CENTER"
            }
        }

        // WhatsApp often exposes "Ler mais" only as part of the message text.
        // In that case tap its visual position at the end of the last line.
        rmGestureStageV18=0
        return tapReadMoreRectV18(item.rect,0) to "GESTURE"
    }

    private data class ReadMoreProofV18(
        val expanded:Boolean,
        val matched:Boolean,
        val chars:Int,
        val stillTruncated:Boolean,
        val source:String,
        val text:String
    )

    private fun freshReadMoreProofV18(target:Rect):ReadMoreProofV18 {
        val sw=resources.displayMetrics.widthPixels
        val sh=resources.displayMetrics.heightPixels
        val anchor=rmAnchorV17
        val prefix=if(anchor.length>44)anchor.substring(0,44) else anchor
        if(prefix.length<12 || rmBeforeAnchorLenV18<12)
            return ReadMoreProofV18(false,false,0,true,"NO_ANCHOR","")

        // v33 fast path: refresh the exact ancestor that supplied the pre-click
        // same-message anchor. This avoids walking the whole accessibility tree
        // when WhatsApp keeps that virtual node alive across the expansion.
        val localStart=SystemClock.elapsedRealtime()
        rmV33LocalCalls++
        var localRefresh=false
        var localChars=0
        var localTruncated=true
        var localText=""
        var localMatch=false
        val localNode=if(rmV33AnchorDepth>=0 && rmV33AnchorDepth<rmNodeChainV16.size){
            rmNodeChainV16[rmV33AnchorDepth]
        }else null
        if(localNode!=null){
            localRefresh=try{localNode.refresh()}catch(_:Throwable){false}
            if(localRefresh){
                val rr=Rect()
                try{localNode.getBoundsInScreen(rr)}catch(_:Throwable){}
                val container=!rr.isEmpty && rr.width()>=(sw*0.965f).toInt() && rr.height()>=(sh*0.45f).toInt()
                if(!container){
                    val raw=try{localNode.text?.toString().orEmpty()}catch(_:Throwable){""}
                    val desc=try{localNode.contentDescription?.toString().orEmpty()}catch(_:Throwable){""}
                    val joined=(raw+" "+desc).trim()
                    if(joined.isNotEmpty()){
                        val norm=RouteParser.normalize(joined)
                        localMatch=norm.contains(prefix) || (norm.length>=24 && prefix.contains(norm.take(minOf(32,norm.length))))
                        if(localMatch){
                            localChars=norm.length
                            localText=joined
                            localTruncated=hasReadMoreTextV12(joined) || joined.contains("...") || joined.contains("…")
                        }
                    }
                }
            }
        }
        val localCost=SystemClock.elapsedRealtime()-localStart
        rmV33LocalTotalMs+=localCost
        if(localCost>rmV33LocalMaxMs)rmV33LocalMaxMs=localCost
        rmV33LocalRefreshOk=localRefresh
        rmV33LocalChars=localChars
        rmV33LocalTruncated=localTruncated
        val localGrew=localMatch && localChars>=rmBeforeAnchorLenV18+12
        if(localGrew && !localTruncated){
            rmV33LocalWins++
            rmV23CurrentScanned=1
            return ReadMoreProofV18(true,true,localChars,false,"ANCHOR_LOCAL",localText)
        }
        rmV33BfsFallbacks++

        // Original v18 strict proof fallback: fresh active root + full BFS.
        val root=try{rootInActiveWindow}catch(_:Throwable){null}
            ?: return ReadMoreProofV18(false,false,0,true,"NO_ROOT","")
        var bestLen=-1
        var bestTruncated=true
        var bestSource="MISS"
        var bestText=""
        var scanned=0
        rmV23CurrentScanned=0
        val q=java.util.ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while(!q.isEmpty() && scanned<900){
            val n=q.removeLast(); scanned++
            val r=Rect()
            try{n.getBoundsInScreen(r)}catch(_:Throwable){}
            val container=!r.isEmpty && r.width()>=(sw*0.965f).toInt() && r.height()>=(sh*0.45f).toInt()
            if(!container){
                val raw=try{n.text?.toString().orEmpty()}catch(_:Throwable){""}
                val desc=try{n.contentDescription?.toString().orEmpty()}catch(_:Throwable){""}
                val joined=(raw+" "+desc).trim()
                if(joined.isNotEmpty()){
                    val norm=RouteParser.normalize(joined)
                    val match=norm.contains(prefix) || (norm.length>=24 && prefix.contains(norm.take(minOf(32,norm.length))))
                    if(match){
                        val trunc=hasReadMoreTextV12(joined) || joined.contains("...") || joined.contains("…")
                        if(norm.length>bestLen){
                            bestLen=norm.length
                            bestTruncated=trunc
                            bestSource="ANCHOR"
                            bestText=joined
                        }
                    }
                }
            }
            val cc=try{n.childCount}catch(_:Throwable){0}
            for(i in 0 until cc){
                try{n.getChild(i)?.let{q.add(it)}}catch(_:Throwable){}
            }
        }
        if(bestLen<0){
            rmV23CurrentScanned=scanned
            return ReadMoreProofV18(false,false,0,true,"MISS","")
        }
        rmV23CurrentScanned=scanned
        val grew=bestLen>=rmBeforeAnchorLenV18+12
        val expanded=grew && !bestTruncated
        return ReadMoreProofV18(expanded,true,bestLen,bestTruncated,bestSource,bestText)
    }

    private fun absorbCurrentTextBaselineV18(){
        val root=try{rootInActiveWindow}catch(_:Throwable){null} ?: return
        val now=try{collectNodeItems(root)}catch(_:Throwable){emptyList<NodeItem>()}
        if(now.isNotEmpty()){
            previousFastTexts=now.asSequence().map{it.text}.filter{it.isNotBlank()}.toSet()
        }
    }

    private fun waitForReadMoreExpansionV12(
        target:Rect,
        before:ReadMoreBandStatsV12,
        startedAt:Long,
        poll:Int,
        retried:Boolean
    ){
        if(poll==0){
            // Keep the exact pre-click anchor captured by rememberReadMoreChainV16.
            // Skip only the immediate full-tree proof scan; first real proof runs
            // after the same 6 ms cadence already used between v23 proof polls.
            rmV23LastPostAt=SystemClock.elapsedRealtime()
            handler.postDelayed({waitForReadMoreExpansionV12(target,before,startedAt,1,retried)},6L)
            return
        }
        val rmV23Entry=SystemClock.elapsedRealtime()
        if(poll==1 && rmV23LastPostAt>0L){
            rmV23PollGap1=rmV23Entry-rmV23LastPostAt
            rmV23PollLate1=(rmV23PollGap1-6L).coerceAtLeast(0L)
        }
        val rmV23ProofStart=SystemClock.elapsedRealtime()
        val proof=freshReadMoreProofV18(target)
        val rmV23ProofCost=SystemClock.elapsedRealtime()-rmV23ProofStart
        val rmV23Scan=rmV23CurrentScanned
        rmV23ProofCalls++
        rmV23ProofTotalMs+=rmV23ProofCost
        if(rmV23ProofCost>rmV23ProofMaxMs)rmV23ProofMaxMs=rmV23ProofCost
        rmV23ScannedTotal+=rmV23Scan
        if(rmV23Scan>rmV23ScannedMax)rmV23ScannedMax=rmV23Scan
        if(poll==0){rmV23Proof0Ms=rmV23ProofCost;rmV23Scanned0=rmV23Scan}
        if(poll==1){rmV23Proof1Ms=rmV23ProofCost;rmV23Scanned1=rmV23Scan}
        rmProofV18="${proof.source}:before=${rmBeforeAnchorLenV18},after=${proof.chars},trunc=${proof.stillTruncated},stage=${rmGestureStageV18}"
        if(proof.expanded){
            rmExpanded=SystemClock.elapsedRealtime(); rmV25ProofConfirmedAt=rmExpanded; rmPolls=poll; rmPending=false; rmCarry=true

            val v26ParseStart=SystemClock.elapsedRealtime()
            val v26Route=if(proof.text.isNotBlank()){
                v85StrictProofRoute(proof.text)
            }else null
            val v26ParseDone=SystemClock.elapsedRealtime()
            rmV26DirectParseMs=v26ParseDone-v26ParseStart
            rmV26ProofTextChars=proof.text.length
            val v34pd=RouteParser.lastPlainParseDiagV34
            val v34sum=v34pd.linePrepNs+v34pd.priorityNs+v34pd.cageNs+v34pd.winnerNs
            val v34other=(v34pd.totalNs-v34sum).coerceAtLeast(0L)
            fun v34us(ns:Long)=ns/1000L
            tdV34ParserDiag="total=${v34us(v34pd.totalNs)}us | lines=${v34pd.lines} | linePrep=${v34us(v34pd.linePrepNs)}us | priority=${v34us(v34pd.priorityNs)}us | cage=${v34us(v34pd.cageNs)}us | winner=${v34us(v34pd.winnerNs)}us | other=${v34us(v34other)}us | priorityCalls=${v34pd.priorityCalls} | cageCalls=${v34pd.cageCalls} | candidates=${v34pd.candidates}"
            val v36pd=RouteParser.lastPlainParseDiagV36
            tdV36NormalizeDiag="normalize=${v34us(v36pd.normalizeNs)}us | match=${v34us(v36pd.priorityMatchNs)}us | asciiFastCalls=${v36pd.asciiFastCalls} | unicodeFallbackCalls=${v36pd.unicodeFallbackCalls} | originalFallback=preserved"

            if(v26Route!=null && !isDuplicate(v26Route) && v85AcceptRows(TextOfferGuardV85.rows(proof.text),v26Route,"READ_MORE")){
                rmV26Fallback=false
                rmParseSourceV16="PROOF_DIRECT"
                rmParseItemsV16=1

                // Same cheap TEXT v6 baseline philosophy: only absorb the new
                // expanded message. Full baseline is rebuilt when search rearms.
                if(proof.text.isNotBlank()){
                    previousFastTexts=previousFastTexts+proof.text
                }

                currentStartedAt=SystemClock.elapsedRealtime()

                // Keep v25 timing visible. There is intentionally no reanalysis
                // or second collection in this successful v26 path.
                tdV25ProofConfirmedAt=rmV25ProofConfirmedAt
                tdV25ReanalyzeAt=0L
                tdV25CollectDoneAt=0L
                tdV25ParserStartAt=v26ParseStart
                tdV25ParserDoneAt=v26ParseDone
                tdV25RouteAt=currentStartedAt

                tdV26DirectUsed=true
                tdV26DirectParseMs=rmV26DirectParseMs
                tdV26ProofTextChars=rmV26ProofTextChars
                tdV26Fallback=false

                val v26Analyze=if(rmV26AnalyzeAt>0L) rmV26AnalyzeAt else rmV25ProofConfirmedAt
                val v26CollectDone=if(rmV26CollectDoneAt>0L) rmV26CollectDoneAt else v26Analyze
                val v26Event=if(tdCandidate>0L) tdCandidate else v26Analyze
                tdBegin(
                    v26Event,
                    v26Analyze,
                    v26CollectDone,
                    rmV26CollectMs,
                    rmV26DirectParseMs,
                    currentStartedAt,
                    if(rmV26NewItems>0) rmV26NewItems else 1
                )
                processing=true
                val tdSt=SystemClock.elapsedRealtime()
                Prefs.setStatus(
                    this,
                    "Texto: ${v26Route.neighborhood} -> ${v26Route.cage}. Enviando..."
                )
                if(tdOn){
                    tdStatusTexto+=SystemClock.elapsedRealtime()-tdSt
                    tdStatusTextoDone=SystemClock.elapsedRealtime()
                }
                sendRouteInCurrentChat(v26Route)
                return
            }

            rmV26Fallback=true
            handler.post{analyzeCurrentWindow()}
            return
        }

        // Each retry is a DIFFERENT measured point near the inline Read-more label.
        // We verify the same message after every attempt, so an already-expanded
        // bubble is never tapped again.
        val nextStage=when(poll){
            2 -> 1
            5 -> 2
            8 -> 3
            11 -> 4
            else -> -1
        }
        if(nextStage>=0 && nextStage>rmGestureStageV18){
            val ok=tapReadMoreRectV18(target,nextStage)
            if(ok){
                rmGestureStageV18=nextStage
                rmMethod=rmMethod+"+G${nextStage+1}"
            }
        }

        if(poll<14){
            rmV23LastPostAt=SystemClock.elapsedRealtime()
            handler.postDelayed({waitForReadMoreExpansionV12(target,before,startedAt,poll+1,retried)},6L)
            return
        }

        // Crucial v18 safety: if expansion cannot be PROVEN, absorb this truncated
        // message into the baseline and STOP. Never release it to the route parser.
        rmPolls=poll
        absorbCurrentTextBaselineV18()
        rmPending=false; rmCarry=false
        val failProof=rmProofV18
        val failMethod=rmMethod
        rmUsed=false
        Prefs.setStatus(this,"TEXT v18: Ler mais NAO expandiu/nao foi comprovado | metodo=$failMethod | $failProof | nenhuma rota enviada.")
    }

    private fun buildReadMoreTreeDumpV51(): String {
        val root=try{rootInActiveWindow}catch(_:Throwable){null}
            ?: return "===== READ MORE TREE DIAG v51 =====\nrootInActiveWindow=null"

        fun clean(v:String,max:Int=180):String =
            v.replace("\n","\\n").replace("\r","\\r").replace("\t","\\t")
                .replace(Regex("\\s+")," ").trim().take(max)

        val out=StringBuilder()
        out.appendLine("===== READ MORE TREE DIAG v51 | V48 FULL DIAG =====")
        out.appendLine("Base: V48 EDITOR FAST PATH + V47 CLEAN FAST + 9 BAIRROS")
        out.appendLine("Motivo: timeout do no real contentDescription=Ler mais")
        out.appendLine()

        val q=java.util.ArrayDeque<Pair<AccessibilityNodeInfo,Int>>()
        q.add(root to 0)
        var visited=0
        var emitted=0
        val maxVisited=320
        val maxEmitted=180

        while(q.isNotEmpty() && visited<maxVisited && emitted<maxEmitted){
            val (n,depth)=q.removeFirst()
            visited++

            val textObj=try{n.text}catch(_:Throwable){null}
            val rawText=try{textObj?.toString().orEmpty()}catch(_:Throwable){""}
            val desc=try{n.contentDescription?.toString().orEmpty()}catch(_:Throwable){""}
            val cls=try{n.className?.toString().orEmpty()}catch(_:Throwable){""}
            val id=try{n.viewIdResourceName.orEmpty()}catch(_:Throwable){""}
            val clickable=try{n.isClickable}catch(_:Throwable){false}
            val enabled=try{n.isEnabled}catch(_:Throwable){false}
            val focusable=try{n.isFocusable}catch(_:Throwable){false}
            val editable=try{n.isEditable}catch(_:Throwable){false}
            val visible=try{n.isVisibleToUser}catch(_:Throwable){false}
            val cc=try{n.childCount}catch(_:Throwable){0}

            val rect=Rect()
            try{n.getBoundsInScreen(rect)}catch(_:Throwable){}

            val actions=try{
                n.actionList.joinToString(","){ a ->
                    val label=try{a.label?.toString().orEmpty()}catch(_:Throwable){""}
                    if(label.isBlank()) a.id.toString() else "${a.id}:${clean(label,60)}"
                }
            }catch(_:Throwable){""}

            val spans=try{
                val sp=textObj as? android.text.Spanned
                if(sp!=null && sp.length>0){
                    sp.getSpans(0,sp.length,Any::class.java)
                        .map{it.javaClass.name.substringAfterLast('.')}
                        .distinct()
                        .joinToString(",")
                }else ""
            }catch(_:Throwable){""}

            val interesting =
                rawText.isNotBlank() ||
                desc.isNotBlank() ||
                clickable ||
                editable ||
                cls.contains("TextView",true) ||
                cls.contains("Button",true) ||
                cls.contains("EditText",true)

            if(interesting){
                emitted++
                out.append("#").append(emitted)
                    .append(" d=").append(depth)
                    .append(" cls=").append(clean(cls,90))
                    .append(" id=").append(clean(id,100))
                    .append(" rect=").append(rect.left).append(",").append(rect.top)
                    .append("-").append(rect.right).append(",").append(rect.bottom)
                    .append(" click=").append(clickable)
                    .append(" enabled=").append(enabled)
                    .append(" focus=").append(focusable)
                    .append(" edit=").append(editable)
                    .append(" visible=").append(visible)
                    .append(" children=").append(cc)
                    .appendLine()
                if(rawText.isNotBlank()) out.append("  text=[").append(clean(rawText)).appendLine("]")
                if(desc.isNotBlank()) out.append("  desc=[").append(clean(desc)).appendLine("]")
                if(actions.isNotBlank()) out.append("  actions=[").append(clean(actions,260)).appendLine("]")
                if(spans.isNotBlank()) out.append("  spans=[").append(clean(spans,220)).appendLine("]")
            }

            for(i in 0 until cc){
                val child=try{n.getChild(i)}catch(_:Throwable){null}
                if(child!=null)q.addLast(child to depth+1)
            }
        }

        out.appendLine()
        out.append("visited=").append(visited)
            .append(" | emitted=").append(emitted)
            .append(" | queueLeft=").append(q.size)

        return out.toString()
    }

    private fun waitForReadMoreDescV20(startedAt:Long,poll:Int,generation:Long){
        if(generation!=rmDescWaitActiveGenerationV21 || !rmPending)return

        val v27RetrySearchStart=SystemClock.elapsedRealtime()
        val descTarget=try{findNewestReadMoreDescTargetV14()}catch(_:Throwable){null}
        val v27RetrySearchCost=SystemClock.elapsedRealtime()-v27RetrySearchStart
        rmV27RetrySearchCalls++
        rmV27RetrySearchTotalMs+=v27RetrySearchCost
        if(v27RetrySearchCost>rmV27RetrySearchMaxMs) rmV27RetrySearchMaxMs=v27RetrySearchCost
        if(descTarget!=null){
            rememberReadMoreChainV16(descTarget.node)
            val before=ReadMoreBandStatsV12(0,0,false,false)
            rmV27RetryBandMs=0L
            val t=SystemClock.elapsedRealtime()
            val ok=try{descTarget.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)}catch(_:Throwable){false}
            val done=SystemClock.elapsedRealtime()
            if(generation!=rmDescWaitActiveGenerationV21)return
            if(ok){
                // Resolve this generation BEFORE expansion polling starts. Any old
                // handler callback carrying the same/older token becomes inert.
                rmDescWaitActiveGenerationV21=0L
                rmV27ClickDoneAt=done
                rmUsed=true; rmPending=true; rmCarry=true; rmStarted=t; rmClicked=done
                rmClickMs=done-t; rmExpanded=0L; rmPolls=0; rmMethod="DESC_RETRY"
                rmDescWaitMsV20=t-startedAt; rmDescWaitPollsV20=poll
                waitForReadMoreExpansionV12(descTarget.rect,before,t,0,false)
                return
            }
        }

        if(generation!=rmDescWaitActiveGenerationV21)return
        val now=SystemClock.elapsedRealtime()
        if(now-startedAt<250L){
            handler.postDelayed({waitForReadMoreDescV20(startedAt,poll+1,generation)},5L)
            return
        }

        // This generation expired. Retire it before releasing rmPending so a later
        // DESC_NEWITEM event starts clean and cannot inherit this wait's metrics.
        rmDescWaitMsV20=now-startedAt; rmDescWaitPollsV20=poll
        rmDescWaitActiveGenerationV21=0L
        absorbCurrentTextBaselineV18()
        rmPending=false; rmCarry=false; rmUsed=false
        val readMoreDumpV51=try{buildReadMoreTreeDumpV51()}catch(e:Throwable){
            "===== READ MORE TREE DIAG v51 =====\nERRO: ${e.javaClass.simpleName}: ${e.message ?: "sem detalhes"}"
        }
        Prefs.setSpeedDiagnosticReport(this,readMoreDumpV51)
        Prefs.setStatus(this,"TEXT v21: rota truncada detectada, mas o botao Ler mais real nao apareceu em ${rmDescWaitMsV20}ms (${rmDescWaitPollsV20} polls). Diagnostico v51 salvo abaixo. Nenhuma rota parcial foi enviada.")
    }

    private fun waitForTextDirectSendReadyV5(
        route: RouteResult,
        startedAt: Long,
        poll: Int,
        editorRect: Rect
    ) {
        if (!processing) return

        if (tdOn && tdReady == 0L) tdReady = startedAt

        val pollDelayMs = 4L
        val maxPolls = 70
        val root = rootInActiveWindow

        if (root == null) {
            if (poll < maxPolls) {
                handler.postDelayed(
                    { waitForTextDirectSendReadyV5(route, startedAt, poll + 1, editorRect) },
                    pollDelayMs
                )
            } else {
                // Fallback seguro e identico ao envio antigo; nenhum clique foi aceito.
                waitForSendButtonReady(route, startedAt, 0)
            }
            return
        }

        // Busca direta pelo no nomeado Enviar/Send, reutilizando o helper que ja
        // foi validado no ADMIN ULTRA DIRECT. Nao coleta a arvore inteira aqui.
        val sendNode = findAdminUltraSendNodeFast(root, editorRect)
        if (sendNode != null) {
            val foundAt = SystemClock.elapsedRealtime()
            if (tdOn) {
                tdReadyFound = foundAt
                tdReadyPoll = poll
                if (tdClick == 0L) tdClick = foundAt
                tdCandidateSend = foundAt
                // Caminho direto nao usa collectNodeItems para READY/click.
                tdReadyCollect = 0L
                tdClickCollect = 0L
            }

            speedDiagnosticSendAttempts = 1
            speedDiagnosticSendMethod = "TEXT_DIRECT_V5"

            if (clickNodeOrParent(sendNode)) {
                // clickNodeOrParent ja grava tdAction/tdClicked no diagnostico.
                // Confirmacao fica fora da corrida e nao faz nenhum segundo clique.
                handler.postDelayed(
                    { verifySendResult(route, 0, 0) },
                    8L
                )
                return
            }

            // O no apareceu mas recusou ACTION_CLICK. Como nenhum clique foi
            // aceito, pode cair na rotina antiga de uma tentativa com seguranca.
            tryClickSend(route, 0)
            return
        }

        if (poll < maxPolls) {
            handler.postDelayed(
                { waitForTextDirectSendReadyV5(route, startedAt, poll + 1, editorRect) },
                pollDelayMs
            )
            return
        }

        // WhatsApp nao expos o botao pela busca direta. Preserva compatibilidade.
        waitForSendButtonReady(route, startedAt, 0)
    }

    private fun waitForImageDirectSendReadyV8(
        route: RouteResult,
        startedAt: Long,
        poll: Int,
        editorRect: Rect
    ) {
        if (!processing || !idOn) return
        if (idReady == 0L) idReady = startedAt

        val pollDelayMs = 4L
        val maxPolls = 70
        val v83RootAt=SystemClock.elapsedRealtime()
        val root = rootInActiveWindow
        v83RootMs+=SystemClock.elapsedRealtime()-v83RootAt
        if (root == null) {
            if (poll < maxPolls) {
                handler.postDelayed(
                    { waitForImageDirectSendReadyV8(route, startedAt, poll + 1, editorRect) },
                    pollDelayMs
                )
            } else {
                waitForSendButtonReady(route, startedAt, 0)
            }
            return
        }

        val v83LookupAt=SystemClock.elapsedRealtime()
        val sendNode = findAdminUltraSendNodeFast(root, editorRect)
        v83LookupMs+=SystemClock.elapsedRealtime()-v83LookupAt
        if(sendNode!=null) v83SendSource="LEGACY_"+adminUltraSendSourceV69
        if (sendNode != null) {
            idReadyFound = SystemClock.elapsedRealtime()
            idReadyPoll = poll
            speedDiagnosticSendAttempts = 1
            speedDiagnosticSendMethod = "IMAGE_DIRECT_V8"

            if (clickNodeOrParent(sendNode)) {
                handler.postDelayed({ verifySendResult(route, 0, 0) }, 8L)
                return
            }

            tryClickSend(route, 0)
            return
        }

        if (poll < maxPolls) {
            handler.postDelayed(
                { waitForImageDirectSendReadyV8(route, startedAt, poll + 1, editorRect) },
                pollDelayMs
            )
            return
        }

        waitForSendButtonReady(route, startedAt, 0)
    }

    private fun currentEditorText(items: List<NodeItem>): String {
        val editor = findMessageEditor(items) ?: return ""
        return editor.node.text?.toString().orEmpty()
    }

    private fun messageStillInEditor(items: List<NodeItem>): Boolean {
        val text = currentEditorText(items)
        if (text.isBlank()) return false

        val n = RouteParser.normalize(text)
        return "felipe lima de castilho" in n ||
            "1347515" in n ||
            "gaiola" in n
    }

    private fun findStrictSendCandidate(
        items: List<NodeItem>,
        editorRect: Rect
    ): NodeItem? {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val editorY = editorRect.centerY()
        val yTolerance = maxOf(70, (h * 0.06f).toInt())

        val named = items
            .filter { item ->
                val n = RouteParser.normalize(item.text)
                "enviar" in n || n == "send" || "send message" in n
            }
            .filter { item ->
                item.rect.right >= (w * 0.78f).toInt() &&
                    kotlin.math.abs(item.rect.centerY() - editorY) <= yTolerance
            }
            .maxByOrNull { it.rect.right }

        if (named != null) return named

        // Sem descricao: procura somente um alvo pequeno imediatamente a direita
        // do campo de mensagem, na MESMA altura. Evita clicar em emoji/anexo.
        return items
            .filter { it.clickable }
            .filter { item ->
                item.rect.left >= (w * 0.80f).toInt() &&
                    kotlin.math.abs(item.rect.centerY() - editorY) <= yTolerance &&
                    item.rect.width() in 28..220 &&
                    item.rect.height() in 28..220
            }
            .maxByOrNull { it.rect.right }
    }

    private fun tryClickSend(route: RouteResult, attempt: Int) {
        if (!processing) return
        if(tdOn && tdClick==0L) tdClick=SystemClock.elapsedRealtime()
        speedDiagnosticSendAttempts = maxOf(speedDiagnosticSendAttempts, attempt + 1)

        val root = rootInActiveWindow
        if (root == null) {
            if (attempt < SEND_MAX_ATTEMPTS) {
                handler.postDelayed(
                    { tryClickSend(route, attempt + 1) },
                    SEND_RETRY_DELAY_MS
                )
            } else {
                holdRouteUntilChatOpen(route, "Perdi a janela do WhatsApp antes de enviar.")
            }
            return
        }

        val tdCc = if(tdOn) SystemClock.elapsedRealtime() else 0L
        val items = collectNodeItems(root)
        if(tdOn && tdCc>0L) tdClickCollect += SystemClock.elapsedRealtime()-tdCc

        if (findMessageEditor(items) == null) {
            holdRouteUntilChatOpen(route, "A conversa foi fechada antes de concluir o envio.")
            return
        }

        // Se o campo ja esvaziou, a tentativa anterior realmente enviou.
        if (!messageStillInEditor(items)) {
            markSent(route)
            return
        }

        val editor = findMessageEditor(items)
        if (editor == null) {
            if (attempt < SEND_MAX_ATTEMPTS) {
                handler.postDelayed(
                    { tryClickSend(route, attempt + 1) },
                    SEND_RETRY_DELAY_MS
                )
            } else {
                holdRouteUntilChatOpen(route, "O campo de mensagem sumiu antes de enviar.")
            }
            return
        }

        val candidate = findStrictSendCandidate(items, editor.rect)
        if(tdOn && candidate!=null) tdCandidateSend=SystemClock.elapsedRealtime()

        // Primeiro tenta ACTION_CLICK no proprio botao/pai.
        if (candidate != null && clickNodeOrParent(candidate.node)) {
            speedDiagnosticSendMethod = "ACTION_CLICK"
            handler.postDelayed(
                { verifySendResult(route, attempt) },
                90L
            )
            return
        }

        // Se ACTION_CLICK nao funcionar, toca no centro real do no. Se o no nao
        // existir, usa coordenadas ligeiramente diferentes a cada tentativa.
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels

        val fallbackXs = floatArrayOf(0.935f, 0.955f, 0.915f, 0.945f)
        val x = if (candidate != null && !candidate.rect.isEmpty) {
            candidate.rect.centerX().toFloat()
        } else {
            w * fallbackXs[attempt % fallbackXs.size]
        }.coerceIn(8f, (w - 8).toFloat())

        val yOffset = when (attempt % 3) {
            1 -> -8f
            2 -> 8f
            else -> 0f
        }

        val y = (editor.rect.centerY().toFloat() + yOffset)
            .coerceIn(8f, (h - 8).toFloat())

        speedDiagnosticSendMethod = "GESTURE"
        tapSendAndVerify(route, attempt, x, y)
    }

    private fun tapSendAndVerify(
        route: RouteResult,
        attempt: Int,
        x: Float,
        y: Float
    ) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0L,
                    35L
                )
            )
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    handler.postDelayed(
                        { verifySendResult(route, attempt) },
                        75L
                    )
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    scheduleNextSendAttempt(route, attempt)
                }
            },
            null
        )

        if (!accepted) {
            scheduleNextSendAttempt(route, attempt)
        }
    }

    private fun verifySendResult(
        route: RouteResult,
        attempt: Int,
        poll: Int = 0
    ) {
        if (!processing) return

        // 90 ms antes da primeira checagem + ate 8 polls de 30 ms.
        // Janela total aproximada: 90..330 ms apos o ACTION_CLICK.
        // Em nenhum momento fazemos um segundo clique.
        val maxPolls = 8
        val pollDelayMs = 30L

        val root = rootInActiveWindow
        if (root == null) {
            if (poll < maxPolls) {
                handler.postDelayed(
                    { verifySendResult(route, attempt, poll + 1) },
                    pollDelayMs
                )
            } else {
                holdRouteUntilChatOpen(route, "Nao consegui confirmar o envio agora.")
            }
            return
        }

        val tdFc = if(tdOn) SystemClock.elapsedRealtime() else 0L
        val idFc = if(idOn) SystemClock.elapsedRealtime() else 0L
        val items = collectNodeItems(root)
        if(tdOn && tdFc>0L){ tdConfirmCollect += SystemClock.elapsedRealtime()-tdFc; tdConfirmPoll=poll }
        if(idOn && idFc>0L){ idConfirmCollect += SystemClock.elapsedRealtime()-idFc; idConfirmPoll=poll }
        val editor = findMessageEditor(items)

        // Se o editor existe e a mensagem sumiu, o primeiro ACTION_CLICK enviou.
        if (editor != null && !messageStillInEditor(items)) {
            if(idOn && idConfirmed==0L) idConfirmed=SystemClock.elapsedRealtime()
            markSent(route)
            return
        }

        // O WhatsApp costuma demorar para atualizar a arvore de acessibilidade.
        // Enquanto a mensagem ainda aparece (ou o editor oscila/some), apenas
        // consulta novamente. Nao clica, nao repoe texto e nao reinicia cronometro.
        if (poll < maxPolls) {
            handler.postDelayed(
                { verifySendResult(route, attempt, poll + 1) },
                pollDelayMs
            )
            return
        }

        holdRouteUntilChatOpen(route, "Nao consegui confirmar o envio agora.")
    }

    private fun scheduleNextSendAttempt(route: RouteResult, attempt: Int) {
        if (!processing) return

        if (attempt < SEND_MAX_ATTEMPTS) {
            handler.postDelayed(
                { tryClickSend(route, attempt + 1) },
                SEND_RETRY_DELAY_MS
            )
        } else {
            holdRouteUntilChatOpen(
                route,
                "Nao consegui confirmar o envio agora."
            )
        }
    }

    private fun createRouteAlertChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                ROUTE_ALERT_CHANNEL_ID,
                "Rota enviada",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "20 avisos depois que uma rota e enviada"
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 280L, 180L, 280L)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun postRouteAlert(
        route: RouteResult,
        index: Int,
        notificationId: Int
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val notification = NotificationCompat.Builder(this, ROUTE_ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Rota enviada (${index + 1}/$ROUTE_ALERT_COUNT)")
            .setContentText("${route.neighborhood} - Gaiola ${route.cage}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(this).notify(notificationId, notification)
    }

    private fun tdBegin(e:Long,a:Long,cd:Long,c:Long,pa:Long,ro:Long,ni:Int){
        tdReadMoreUsed=rmUsed; tdReadMoreClicked=rmClicked; tdReadMoreExpanded=rmExpanded; tdReadMoreClickMs=rmClickMs; tdReadMorePolls=rmPolls; tdReadMoreMethod=rmMethod; tdReadMoreParseSourceV16=rmParseSourceV16; tdReadMoreParseItemsV16=rmParseItemsV16; tdReadMoreProofV18=rmProofV18; tdV23ProofCalls=rmV23ProofCalls; tdV23ProofTotalMs=rmV23ProofTotalMs; tdV23ProofMaxMs=rmV23ProofMaxMs; tdV23Proof0Ms=rmV23Proof0Ms; tdV23Proof1Ms=rmV23Proof1Ms; tdV23ScannedTotal=rmV23ScannedTotal; tdV23ScannedMax=rmV23ScannedMax; tdV23Scanned0=rmV23Scanned0; tdV23Scanned1=rmV23Scanned1; tdV23PollGap1=rmV23PollGap1; tdV23PollLate1=rmV23PollLate1; tdV27CollectDoneAt=rmV26CollectDoneAt; tdV27TailReadyAt=rmV27TailReadyAt; tdV27DescStartAt=rmV27DescStartAt; tdV27DescNewMs=rmV27DescNewMs; tdV27DescRootMs=rmV27DescRootMs; tdV27TargetScanMs=rmV27TargetScanMs; tdV27BandMs=rmV27BandMs; tdV27ClickDoneAt=rmV27ClickDoneAt; tdV27RetrySearchCalls=rmV27RetrySearchCalls; tdV27RetrySearchTotalMs=rmV27RetrySearchTotalMs; tdV27RetrySearchMaxMs=rmV27RetrySearchMaxMs; tdV27RetryBandMs=rmV27RetryBandMs; tdV33AnchorDepth=rmV33AnchorDepth; tdV33LocalCalls=rmV33LocalCalls; tdV33LocalTotalMs=rmV33LocalTotalMs; tdV33LocalMaxMs=rmV33LocalMaxMs; tdV33LocalWins=rmV33LocalWins; tdV33BfsFallbacks=rmV33BfsFallbacks; tdV33LocalRefreshOk=rmV33LocalRefreshOk; tdV33LocalChars=rmV33LocalChars; tdV33LocalTruncated=rmV33LocalTruncated; tdV29EditorStartAt=rmV29EditorStartAt; tdV29EditorDoneAt=rmV29EditorDoneAt; tdV29EditorMs=rmV29EditorMs; tdV29AdminMs=rmV29AdminMs; tdV29AdminSkipped=rmV29AdminSkipped; tdV29TailLoopStartAt=rmV29TailLoopStartAt; tdV29TailLoopDoneAt=rmV29TailLoopDoneAt; tdV29TailLoopMs=rmV29TailLoopMs; tdV37AdminLockSource=rmV37AdminLockSource; tdReadMoreDescWaitMsV20=rmDescWaitMsV20; tdReadMoreDescWaitPollsV20=rmDescWaitPollsV20
        rmPending=false; rmCarry=false; rmUsed=false; rmStarted=0L; rmClicked=0L; rmExpanded=0L; rmClickMs=0L; rmPolls=0; rmMethod=""; rmNodeChainV16=emptyList(); rmParseSourceV16=""; rmParseItemsV16=0; rmParseRetriesV16=0; rmTargetRectV17=Rect(); rmAnchorV17=""; rmBeforeAnchorLenV18=0; rmGestureStageV18=0; rmProofV18=""; rmV23CurrentScanned=0; rmV23ProofCalls=0; rmV23ProofTotalMs=0L; rmV23ProofMaxMs=0L; rmV23Proof0Ms=-1L; rmV23Proof1Ms=-1L; rmV23ScannedTotal=0; rmV23ScannedMax=0; rmV23Scanned0=-1; rmV23Scanned1=-1; rmV23LastPostAt=0L; rmV23PollGap1=-1L; rmV23PollLate1=-1L; rmV25ProofConfirmedAt=0L; rmV25ReanalyzeAt=0L; rmV25CollectDoneAt=0L; rmV25ParserStartAt=0L; rmV25ParserDoneAt=0L; rmV26AnalyzeAt=0L; rmV26CollectDoneAt=0L; rmV26CollectMs=0L; rmV26NewItems=0; rmV26DirectParseMs=0L; rmV26ProofTextChars=0; rmV26Fallback=false; rmV27TailReadyAt=0L; rmV27DescStartAt=0L; rmV27DescNewMs=0L; rmV27DescRootMs=0L; rmV27TargetScanMs=0L; rmV27BandMs=0L; rmV27ClickDoneAt=0L; rmV27RetrySearchCalls=0; rmV27RetrySearchTotalMs=0L; rmV27RetrySearchMaxMs=0L; rmV27RetryBandMs=0L; rmV33AnchorDepth=-1; rmV33LocalCalls=0; rmV33LocalTotalMs=0L; rmV33LocalMaxMs=0L; rmV33LocalWins=0; rmV33BfsFallbacks=0; rmV33LocalRefreshOk=false; rmV33LocalChars=0; rmV33LocalTruncated=true; rmV29EditorStartAt=0L; rmV29EditorDoneAt=0L; rmV29EditorMs=0L; rmV29AdminMs=0L; rmV29AdminSkipped=false; rmV29TailLoopStartAt=0L; rmV29TailLoopDoneAt=0L; rmV29TailLoopMs=0L; rmDescWaitMsV20=0L; rmDescWaitPollsV20=0; rmDescWaitGenerationV21++; rmDescWaitActiveGenerationV21=0L
        tdOn=true; tdEvent=e; tdAnalyze=a; tdCollectDone=cd; tdCollect=c; tdParse=pa; tdRoute=ro; tdNewItems=ni
        tdStatusTexto=0;tdStatusTextoDone=0;tdSend=0;tdSendCollect=0;tdEditor=0;tdSet=0;tdFilled=0;tdStatusEnvio=0;tdStatusEnvioDone=0
        tdReady=0;tdReadyCollect=0;tdReadyFound=0;tdReadyPoll=0;tdStatusReady=0;tdStatusReadyDone=0;tdClick=0;tdClickCollect=0
        tdCandidateSend=0;tdAction=0;tdClicked=0;tdConfirmCollect=0;tdConfirmPoll=0;tdConfirmed=0;tdHeld=0;tdReleased=0
    }
    private fun tdD(a:Long,b:Long)=if(a>0&&b>=a) "${b-a}ms" else "--"
    private fun tdA(a:Long)=if(tdEvent>0&&a>=tdEvent) "+${a-tdEvent}ms" else "+--"
    private fun tdReport(route:RouteResult){
        val x=buildString{
            appendLine("===== DIAGNOSTICO TEXTO v37 | TEXT v6 + ADMIN CLOSED READ FIX + ASCII NORMALIZE FAST + LOCAL ANCHOR PROOF + READ MORE v21 + DIRECT SEND =====")
            appendLine("V85.1 TEXT GUARD | $v85GuardDecision")
            appendLine("[+0ms] Evento WhatsApp")
            appendLine("[${tdA(tdAnalyze)}] Analise iniciou | evento->analise=${tdD(tdEvent,tdAnalyze)}")
            appendLine("[${tdA(tdCollectDone)}] Arvore inicial coletada | collect=${tdCollect}ms")
            if(tdReadMoreUsed){
                appendLine("[${tdA(tdReadMoreClicked)}] Ler mais acionado | action=${tdReadMoreClickMs}ms | metodo=$tdReadMoreMethod")
                appendLine("[${tdA(tdReadMoreExpanded)}] Conteudo expandido | click->expand=${tdD(tdReadMoreClicked,tdReadMoreExpanded)} | polls=$tdReadMorePolls")
            }
            appendLine("[${tdA(tdRoute)}] Rota: ${route.neighborhood} -> ${route.cage} | parser=${tdParse}ms | newItems=$tdNewItems")
            appendLine("[${tdA(tdStatusTextoDone)}] Status Texto | write=${tdStatusTexto}ms")
            appendLine("[${tdA(tdEditor)}] Editor encontrado | collectEnvio=${tdSendCollect}ms")
            if(tdHeld>0) appendLine("[${tdA(tdHeld)}] Rota pendente: sem editor")
            if(tdReleased>0) appendLine("[${tdA(tdReleased)}] Editor/admin liberado | wait=${tdD(tdHeld,tdReleased)}")
            appendLine("[${tdA(tdFilled)}] Campo preenchido | setText=${tdSet}ms")
            appendLine("[${tdA(tdStatusEnvioDone)}] Status ENVIO | write=${tdStatusEnvio}ms")
            appendLine("[${tdA(tdReady)}] SEND READY iniciou")
            appendLine("[${tdA(tdReadyFound)}] Enviar encontrado | collectReady=${tdReadyCollect}ms | polls=$tdReadyPoll")
            appendLine("[${tdA(tdStatusReadyDone)}] Status READY | write=${tdStatusReady}ms")
            appendLine("[${tdA(tdCandidateSend)}] Candidato Enviar | collectClick=${tdClickCollect}ms")
            appendLine("[${tdA(tdClicked)}] Clique aceito | action=${tdAction}ms | metodo=$speedDiagnosticSendMethod")
            appendLine("[${tdA(tdConfirmed)}] Confirmado | collectConfirm=${tdConfirmCollect}ms | polls=$tdConfirmPoll")
            appendLine()
            appendLine("RESUMO")
            appendLine("evento->rota=${tdD(tdEvent,tdRoute)}")
            appendLine("rota->campo=${tdD(tdRoute,tdFilled)}")
            appendLine("campo->click=${tdD(tdFilled,tdClicked)}")
            appendLine("click->confirm=${tdD(tdClicked,tdConfirmed)}")
            appendLine("rota->click=${tdD(tdRoute,tdClicked)}")
            appendLine("rota->confirm=${tdD(tdRoute,tdConfirmed)}")
            appendLine("evento->confirm=${tdD(tdEvent,tdConfirmed)}")
            if(tdReadMoreUsed){
                appendLine("readMore=${tdD(tdReadMoreClicked,tdReadMoreExpanded)} | readMoreAction=${tdReadMoreClickMs}ms | readMorePolls=$tdReadMorePolls")
                appendLine("readMoreParse=$tdReadMoreParseSourceV16 | readMoreItems=$tdReadMoreParseItemsV16")
                appendLine("readMoreProof=$tdReadMoreProofV18")
                appendLine("proofV23=calls=$tdV23ProofCalls | proof0=${tdV23Proof0Ms}ms/${tdV23Scanned0}nodes | proof1=${tdV23Proof1Ms}ms/${tdV23Scanned1}nodes | proofTotal=${tdV23ProofTotalMs}ms | proofMax=${tdV23ProofMaxMs}ms | scannedTotal=$tdV23ScannedTotal | scannedMax=$tdV23ScannedMax | poll1Gap=${tdV23PollGap1}ms | poll1Late=${tdV23PollLate1}ms")
                appendLine("proofV24=skipImmediate=true | firstProofDelay=6ms | strictProof=preserved")
                if(tdV25ProofConfirmedAt>0L){
                    appendLine("postProofV25=proof->reanalyze=${tdD(tdV25ProofConfirmedAt,tdV25ReanalyzeAt)} | reanalyze->collect=${tdD(tdV25ReanalyzeAt,tdV25CollectDoneAt)} | collect->parser=${tdD(tdV25CollectDoneAt,tdV25ParserStartAt)} | parser=${tdD(tdV25ParserStartAt,tdV25ParserDoneAt)} | parserDone->route=${tdD(tdV25ParserDoneAt,tdV25RouteAt)} | proof->route=${tdD(tdV25ProofConfirmedAt,tdV25RouteAt)}")
                    appendLine("directProofV26=used=$tdV26DirectUsed | proofTextChars=$tdV26ProofTextChars | directParse=${tdV26DirectParseMs}ms | fallbackReanalyze=$tdV26Fallback")
                    appendLine("parserV34=$tdV34ParserDiag")
                    appendLine("normalizeV36=$tdV36NormalizeDiag")
                    appendLine("preClickV27=collect->tail=${tdD(tdV27CollectDoneAt,tdV27TailReadyAt)} | tail->desc=${tdD(tdV27TailReadyAt,tdV27DescStartAt)} | descNew=${tdV27DescNewMs}ms | descRoot=${tdV27DescRootMs}ms | targetScan=${tdV27TargetScanMs}ms | band=${tdV27BandMs}ms | collect->click=${tdD(tdV27CollectDoneAt,tdV27ClickDoneAt)}")
                    appendLine("lazyAdminV29=collect->editor=${tdD(tdV27CollectDoneAt,tdV29EditorStartAt)} | editor=${tdV29EditorMs}ms | adminCheck=${tdV29AdminMs}ms | adminSkipped=$tdV29AdminSkipped | editorDone->tailStart=${tdD(tdV29EditorDoneAt,tdV29TailLoopStartAt)} | tailLoop=${tdV29TailLoopMs}ms | tailDone->desc=${tdD(tdV29TailLoopDoneAt,tdV27DescStartAt)}")
                    appendLine("adminLockV37=source=$tdV37AdminLockSource | directBannerRestored=true | pendingWatch=10ms")
                    appendLine("truncBeforeRootV30=enabled | currentDescRoot=${tdV27DescRootMs}ms | currentTargetScan=${tdV27TargetScanMs}ms | strictProof=preserved")
                    appendLine("obsoleteBandV31=skipped=true | immediateBand=${tdV27BandMs}ms | retryBand=${tdV27RetryBandMs}ms | strictSameMessageProof=preserved")
                    appendLine("localProofV33=calls=$tdV33LocalCalls | total=${tdV33LocalTotalMs}ms | max=${tdV33LocalMaxMs}ms | anchorDepth=$tdV33AnchorDepth | refresh=$tdV33LocalRefreshOk | chars=$tdV33LocalChars | trunc=$tdV33LocalTruncated | wins=$tdV33LocalWins | bfsFallbacks=$tdV33BfsFallbacks | strictCriteria=same")
                    if(tdV27RetrySearchCalls>0){
                        appendLine("descRetryV27=wait=${tdReadMoreDescWaitMsV20}ms | polls=$tdReadMoreDescWaitPollsV20 | rootSearchCalls=$tdV27RetrySearchCalls | rootSearchTotal=${tdV27RetrySearchTotalMs}ms | rootSearchMax=${tdV27RetrySearchMaxMs}ms | finalBand=${tdV27RetryBandMs}ms")
                    }
                }
                if(tdReadMoreDescWaitMsV20>0L) appendLine("readMoreDescWait=${tdReadMoreDescWaitMsV20}ms | descWaitPolls=$tdReadMoreDescWaitPollsV20")
                val tdV22EventToSchedule=if(tdV22BatchEvent>0L && tdV22FirstScheduleAt>=tdV22BatchEvent) tdV22FirstScheduleAt-tdV22BatchEvent else -1L
                val tdV22EventToHandler=if(tdV22BatchEvent>0L && tdV22FirstHandlerAt>=tdV22BatchEvent) tdV22FirstHandlerAt-tdV22BatchEvent else -1L
                appendLine("scheduleV22=${tdV22RequestedDelay}ms | event->schedule=${tdV22EventToSchedule}ms | event->firstHandler=${tdV22EventToHandler}ms | handlerLate=${tdV22FirstLate}ms | lastLate=${tdV22LastLate}ms | maxLate=${tdV22MaxLate}ms | schedules=$tdV22ScheduleCount | callbacks=$tdV22HandlerCount | eventsWhilePending=$tdV22EventsWhilePending")
            }
            append("collectTotal=${tdCollect+tdSendCollect+tdReadyCollect+tdClickCollect+tdConfirmCollect}ms | statusWrites=${tdStatusTexto+tdStatusEnvio+tdStatusReady}ms")
        }
        Prefs.setSpeedDiagnosticReport(this,x); tdOn=false; tdCandidate=0
        tdV22BatchActive=false; tdV22BatchEvent=0L; tdV22FirstScheduleAt=0L; tdV22FirstHandlerAt=0L
        tdV22RequestedDelay=0L; tdV22ScheduleCount=0; tdV22HandlerCount=0; tdV22EventsWhilePending=0
        tdV22FirstLate=-1L; tdV22LastLate=-1L; tdV22MaxLate=0L
    }

    // Separate trace so the final v19 report cannot overwrite the experimental result.
    private var v8525OcrPath = "NAO_EXECUTADO"
    private var v8525OcrReason = "NAO_INICIADO"
    private var v8525GeometryMs = 0L
    private var v8525ExperimentalMs = 0L
    private var v8525OcrMs = 0L

    private fun idBegin(start:Long, found:Long, mediaMs:Long, height:Int){
        idOn=true; idStart=start; idMediaFound=found; idMediaStore=mediaMs; idHeight=height
        v8525OcrPath="NAO_EXECUTADO"; v8525OcrReason="NAO_INICIADO"
        v8525GeometryMs=0L; v8525ExperimentalMs=0L; v8525OcrMs=0L
        idDecode=0; idScan=0; idBairro=0; idBairroOcr=0; idCage=0; idCageOcr=0; idRoute=0
        idSend=0; idSendCollect=0; idEditor=0; idSet=0; idFilled=0; idReady=0; idReadyFound=0; idReadyPoll=0
        idClicked=0; idAction=0; idConfirmCollect=0; idConfirmPoll=0; idConfirmed=0
        idNeighborhood=""; idCageText=""
        tracePathV67=""
        v81PixelCount=0
        v81BufferReused=false
        v81AllocMs=0L
        v81AllocCpuMs=0L
        v81CopyMs=0L
        v81CopyCpuMs=0L
        v81ThinInput="0x0"
        v81SingleDim="0x0"
        v81ThinExpanded=false
        v84Requested="NOT_USED"
        v84WarmOverlapAtRoute=ocrWarmBusyV66
        v82DecodeMode="NOT_USED"
        v82FdMs=0L
        v82StreamMs=0L
        v83RootMs=0L
        v83LookupMs=0L
        v83SendSource="NOT_USED"
        v80ThinMode="NOT_USED"
        v80SingleOcrMs=0L
        v79MatchRequests=0
        v79CacheHits=0
        v78ThinDecodeMs=0L
        v78ThinPlanMs=0L
        v78ThinPrepMs=0L
        v78ThinOcrMs=0L
        v78ThinExtractMs=0L
        v78ThinParseMs=0L
        v78DenseScanCpuMs=0L
        v78BairroPrepMs=0L
        v78BairroSelectMs=0L
        v78ThinTiles=0
        v78ThinCalls=0
        v78ThinErrors=0
        v78BairroHeight=0
        v78BairroWidth=0
        v74DenseWhy="NAO_TENTADO"
        v77ShortCandidate=false
        v77EffectiveMinRows=8
        v76LeftShiftAccepted=false
        v76LeftShiftReason="NAO_AVALIADO"
        v76LeftShiftRows=0
        v76BairroAnchorExtended=false
        v75OriginalAgencyRatio=-1f
        v75OriginalPeakHits=0
        v75OtherAgencyRatio=-1f
        v75OtherPeakHits=0
        v75OtherStatus="NAO_NECESSARIA"
        v74DetectedRows=0
        v74AgencyRatio=0f
        v74FallbackReason=""
        traceDecodeMsV67=0L
        traceScanMsV67=0L
        tracePrepMsV67=0L
        traceOcrMsV67=0L
        traceParseMsV67=0L
        idEditorFastV48=false; idEditorFallbackV48=false; idEditorVisitedV48=0; idEditorLookupMsV48=0L
        adminUltraUsedV69=false; adminUltraCycleStartAtV69=0L; adminUltraEditorLookupMsV69=-1L; adminUltraEditorSourceV69="--"; adminUltraFillMsV69=-1L; adminUltraSendSourceV69="--"; adminUltraReadyMsV69=-1L; adminUltraPollsV69=-1; adminUltraClickActionMsV69=-1L; adminUltraTotalMsV69=-1L
        idAgencyAnchorV64=false; idAgencyRatioV64=0f; idBairroBandPxV64=0
        idCageBandPxV65=0; idCageDenseRatioV65=0f; idCageModeV66=""
    }
    private fun idA(t:Long):String = if(t>0L && idStart>0L) "+${(t-idStart).coerceAtLeast(0L)}ms" else "--"
    private fun idD(a:Long,b:Long):String = if(a>0L && b>=a) "${b-a}ms" else "--"
    // V71: sampled after sending, so these observations are not a direct
    // measurement of CPU frequency or of ML Kit's worker threads.
    // Read-only data only; never blocks or modifies OCR/send decisions.
    private fun perfSystemSnapshotV71(): String {
        var powerSave="?"
        var thermal="?"
        var batteryPct="?"
        var batteryC="?"
        var charging="?"
        var freeMemMb="?"
        var lowMem="?"
        var javaHeapMb="?"
        try {
            val pm=getSystemService(android.content.Context.POWER_SERVICE)
                as? android.os.PowerManager
            if(pm != null) {
                powerSave=pm.isPowerSaveMode.toString()
                thermal=pm.currentThermalStatus.toString()
            }
        } catch (_:Throwable) {}
        try {
            val b=registerReceiver(
                null,android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
            )
            if(b!=null) {
                val lvl=b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,-1)
                val scale=b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE,-1)
                if(lvl>=0 && scale>0) batteryPct=((lvl*100)/scale).toString()
                val temp=b.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,-1)
                if(temp>=0) batteryC=(temp/10).toString()+"."+(temp%10).toString()
                val state=b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS,-1)
                charging=(state==android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                    state==android.os.BatteryManager.BATTERY_STATUS_FULL).toString()
            }
        } catch (_:Throwable) {}
        try {
            val am=getSystemService(android.content.Context.ACTIVITY_SERVICE)
                as? android.app.ActivityManager
            if(am!=null){
                val mi=android.app.ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                freeMemMb=(mi.availMem/(1024L*1024L)).toString()
                lowMem=mi.lowMemory.toString()
            }
            val rt=Runtime.getRuntime()
            javaHeapMb=((rt.totalMemory()-rt.freeMemory())/(1024L*1024L)).toString()
        } catch (_:Throwable) {}
        return "V71 SISTEMA APOS ENVIO | bateria=$batteryPct% | bateriaTemp=$batteryC C"+
            " | carregando=$charging | economizador=$powerSave | thermalStatus=$thermal"+
            " | RAMlivre=$freeMemMb MB | poucaRAM=$lowMem | heapJava=$javaHeapMb MB"+
            " | nota=amostra apos envio, nao durante inferencia"
    }

    private fun idReport(route:RouteResult){
        if(!idOn) return
        if(idConfirmed==0L) idConfirmed=SystemClock.elapsedRealtime()
        val x=buildString{
            appendLine("===== DIAGNOSTICO IMAGEM v19 | V66.4 ROSARIO ONLY + V66 HYBRID CAGE + OCR WARM + V64 AGENCY ANCHOR + V48 EDITOR FAST PATH + V47 CLEAN FAST =====")
            appendLine("[+0ms] MediaStore watcher")
            appendLine("[${idA(idMediaFound)}] Imagem localizada | MediaStore=${idMediaStore}ms | h=${idHeight}px")
            if(idBairro>0L) appendLine("[${idA(idBairro)}] Bairro: $idNeighborhood | OCR=${idBairroOcr}ms | decode=${idDecode}ms | scan=${idScan}ms")
            if(idAgencyAnchorV64) appendLine("agencyAnchorV64=true | agency=${String.format(java.util.Locale.US, "%.1f", idAgencyRatioV64*100f)}% | bairroBand=${idBairroBandPxV64}px | sourceBand=18%")
            if(idCage>0L) appendLine("[${idA(idCage)}] Gaiola: $idCageText | OCR=${idCageOcr}ms")
            if(idCageBandPxV65>0) appendLine("cageCropV66=true | mode=${idCageModeV66} | band=${idCageBandPxV65}px | dense=${String.format(java.util.Locale.US, "%.1f", idCageDenseRatioV65*100f)}% | threshold=55%")
            if(lastOcrWarmCompletedAtV66>0L) {
                val warmAgeV66=(SystemClock.elapsedRealtime()-lastOcrWarmCompletedAtV66).coerceAtLeast(0L)
                appendLine("ocrWarmV66=true | age=${warmAgeV66}ms | last=${lastOcrWarmDurationV66}ms | interval=15s")
            }
            appendLine("[${idA(idRoute)}] Rota pronta: ${route.neighborhood} -> ${route.cage}")
            appendLine("[${idA(idEditor)}] Editor encontrado | collectEnvio=${idSendCollect}ms")
            appendLine("editorFastV48=hit=${idEditorFastV48} | fallback=${idEditorFallbackV48} | visited=${idEditorVisitedV48} | lookup=${idEditorLookupMsV48}ms")
            appendLine("[${idA(idFilled)}] Campo preenchido | setText=${idSet}ms")
            appendLine("[${idA(idReady)}] DIRECT SEND iniciou")
            appendLine("[${idA(idReadyFound)}] Enviar encontrado | polls=$idReadyPoll")
            appendLine("[${idA(idClicked)}] Clique aceito | action=${idAction}ms | metodo=$speedDiagnosticSendMethod")
            appendLine("[${idA(idConfirmed)}] Confirmado | collectConfirm=${idConfirmCollect}ms | polls=$idConfirmPoll")
            appendLine()
            appendLine("ETAPAS OCR V67 | Poco x M52")
            appendLine("caminho=" + tracePathV67)
            appendLine(
                "decodeTabela=" + traceDecodeMsV67 + "ms | scanTabela=" +
                traceScanMsV67 + "ms | preparoOCR=" + tracePrepMsV67 + "ms"
            )
            appendLine(
                "OCRcompleto=" + traceOcrMsV67 + "ms | parser=" +
                traceParseMsV67 + "ms | OCRbairro=" + idBairroOcr +
                "ms | OCRgaiola=" + idCageOcr + "ms"
            )
            appendLine()
            appendLine("V68 FOTO PRIORITARIA | textoIgnorado=$photoSuppressedTextV68 | $photoEvidenceV68")
            if (adminUltraUsedV69) {
                appendLine("V69 GRUPO FECHADO | total=${adminUltraTotalMsV69}ms | lookup=${adminUltraEditorLookupMsV69}ms(${adminUltraEditorSourceV69}) | setText=${adminUltraFillMsV69}ms | ready=${adminUltraReadyMsV69}ms(${adminUltraSendSourceV69},polls=${adminUltraPollsV69}) | click=${adminUltraClickActionMsV69}ms")
            } else {
                appendLine("V69 GRUPO FECHADO | usado=false")
            appendLine(perfSystemSnapshotV71())
            }
            appendLine()
            appendLine("V74 DETECTOR | motivo="+v74DenseWhy+" | linhas="+v74DetectedRows+" | minimo="+DENSE_MIN_ROWS+" | agencia="+(v74AgencyRatio*100f)+"% | fallback="+(if(v74FallbackReason.isBlank()) "nao" else v74FallbackReason))
            appendLine("V75 AGENCIA CANDIDATA | original="+(if(v75OriginalAgencyRatio<0f) "indisponivel" else String.format(java.util.Locale.US,"%.2f",v75OriginalAgencyRatio*100f)+"%")+" | pico="+v75OriginalPeakHits+" | rival="+(if(v75OtherAgencyRatio<0f) "indisponivel" else String.format(java.util.Locale.US,"%.2f",v75OtherAgencyRatio*100f)+"%")+" | picoRival="+v75OtherPeakHits+" | validacao="+v75OtherStatus+" | decisaoOCR=V74_SEM_ALTERACAO")
            appendLine("V76 COLUNA ESQUERDA | elegivel="+v76LeftShiftAccepted+" | motivo="+v76LeftShiftReason+" | linhasValidacao="+v76LeftShiftRows+" | bairroAnchor="+v76BairroAnchorExtended+" | caminho="+tracePathV67)
            appendLine("V77 TABELA CURTA | candidata="+v77ShortCandidate+" | minimoEfetivo="+v77EffectiveMinRows+" | linhas="+v74DetectedRows+" | caminho="+tracePathV67)
            appendLine("V78 PERFIL | diagnostico=true | scanCPU="+v78DenseScanCpuMs+"ms | scanWall="+traceScanMsV67+"ms | bairroDim="+v78BairroWidth+"x"+v78BairroHeight+" | bairroPrep="+v78BairroPrepMs+"ms | bairroSelecao="+v78BairroSelectMs+"ms")
            if (v78ThinTiles>0 || tracePathV67.contains("ULTRAFINA_TILES")) {
                appendLine("V78 ULTRAFINA | tiles="+v78ThinTiles+" | chamadas="+v78ThinCalls+" | falhas="+v78ThinErrors+" | decode="+v78ThinDecodeMs+"ms | plano="+v78ThinPlanMs+"ms | preparo="+v78ThinPrepMs+"ms | OCR="+v78ThinOcrMs+"ms | extracao="+v78ThinExtractMs+"ms | parser="+v78ThinParseMs+"ms")
            }
            appendLine("V79 PARSER FAST | normalizacao=ASCII_EQUIVALENTE_UNICODE_REGEX_CACHE | consultas="+v79MatchRequests+" | cacheHits="+v79CacheHits+" | selecao="+v78BairroSelectMs+"ms | ultrafina="+v80ThinMode)
            appendLine("V80 ULTRAFINA | modo="+v80ThinMode+" | OCRsingle="+v80SingleOcrMs+"ms | chamadasTotal="+v78ThinCalls+" | tilesPlanejados="+v78ThinTiles)
            appendLine("V81 SCAN | pixels="+v81PixelCount+" | bufferReuso="+v81BufferReused+" | alloc="+v81AllocMs+"ms | allocCPU="+v81AllocCpuMs+"ms | copia="+v81CopyMs+"ms | copiaCPU="+v81CopyCpuMs+"ms | restante="+(traceScanMsV67-v81AllocMs-v81CopyMs).coerceAtLeast(0L)+"ms | restanteCPU="+(v78DenseScanCpuMs-v81AllocCpuMs-v81CopyCpuMs).coerceAtLeast(0L)+"ms")
            appendLine("V81 ULTRAFINA | original="+v81ThinInput+" | entradaSingle="+v81SingleDim+" | ampliada="+v81ThinExpanded+" | modo="+v80ThinMode)
            appendLine("V82 DECODE | modo="+v82DecodeMode+" | fd="+v82FdMs+"ms | stream="+v82StreamMs+"ms")
            appendLine("V83 ENVIO | fonte="+v83SendSource+" | root="+v83RootMs+"ms | lookup="+v83LookupMs+"ms | BFS=REMOVIDA")
            appendLine("V83 BAIRRO | recorte=V81_ORIGINAL | trim=REMOVIDO")
            appendLine("V84 WARM | tipo="+v84WarmKind+" | completos="+v84WarmFullCount+" | total="+v84WarmCount+" | detector="+v84WarmScanMs+"ms | detectorAceito="+v84WarmScanOk+" | OCRconcorrenteInicio="+v84WarmOverlapAtRoute+" | intervalo=15s | completo=60s | standbyCarregando=true")
            appendLine("V84 AB | solicitado="+v84Requested+" | usado="+v82DecodeMode+" | fd="+v82FdMs+"ms | stream="+v82StreamMs+"ms")
            appendLine("V85.25 OCR | caminho=$v8525OcrPath | motivo=$v8525OcrReason | geometria=${v8525GeometryMs}ms | OCRexperimental=${v8525OcrMs}ms | tempoExperimental=${v8525ExperimentalMs}ms")
            appendLine("RESUMO")
            appendLine("media->rota=${idD(idMediaFound,idRoute)}")
            appendLine("bairro->gaiola=${idD(idBairro,idCage)}")
            appendLine("rota->campo=${idD(idRoute,idFilled)}")
            appendLine("campo->click=${idD(idFilled,idClicked)}")
            appendLine("click->confirm=${idD(idClicked,idConfirmed)}")
            appendLine("rota->click=${idD(idRoute,idClicked)}")
            appendLine("rota->confirm=${idD(idRoute,idConfirmed)}")
            appendLine("media->confirm=${idD(idMediaFound,idConfirmed)}")
            append("collectTotal=${idSendCollect+idConfirmCollect}ms | OCRbairro=${idBairroOcr}ms | OCRgaiola=${idCageOcr}ms")
        }
        Prefs.setSpeedDiagnosticReport(this,x)
        idOn=false
    }

    private fun formatElapsedMs(ms: Long): String {
        if (ms < 0L) return "--"
        return if (ms >= 1000L) {
            String.format(java.util.Locale.US, "%.2fs", ms / 1000.0)
        } else {
            "${ms}ms"
        }
    }

    private fun startTwentyAlerts(route: RouteResult, elapsedMs: Long) {
        val elapsedText = formatElapsedMs(elapsedMs)
        val signature = "${route.priorityIndex}:${route.cage}"

        // IDs exclusivos desta sequencia. Assim, se uma nova rota for enviada
        // antes de estes 20 avisos terminarem, uma sequencia nao apaga a outra.
        val sequenceBase = ROUTE_ALERT_BASE_ID +
            ((SystemClock.elapsedRealtime() % 1_000_000L).toInt() * 100)

        fun fire(index: Int) {
            if (index >= ROUTE_ALERT_COUNT) {
                // Se a pessoa ainda nao rearmou, mostramos que o bot segue parado.
                // Se ja tocou PROCURAR NOVAMENTE, nao sobrescrevemos o status da
                // nova busca e, principalmente, nao alteramos processing.
                if (!Prefs.searchArmed(this) && lastSentSignature == signature) {
                    Prefs.setStatus(
                        this,
                        "ENVIADO: ${route.neighborhood} -> ${route.cage} | app=$elapsedText | " +
                            "20 avisos concluidos. BOT PARADO. Toque em PROCURAR NOVAMENTE para buscar outra rota."
                    )
                }
                return
            }

            postRouteAlert(
                route = route,
                index = index,
                notificationId = sequenceBase + index
            )

            // A contagem aparece no APK apenas enquanto o bot continua parado.
            // Ao rearmar, os avisos seguem no Android sem atrapalhar a leitura.
            if (!Prefs.searchArmed(this) && lastSentSignature == signature) {
                Prefs.setStatus(
                    this,
                    "ENVIADO: ${route.neighborhood} -> ${route.cage} | app=$elapsedText | " +
                        "aviso ${index + 1}/$ROUTE_ALERT_COUNT"
                )
            }

            handler.postDelayed(
                { fire(index + 1) },
                ROUTE_ALERT_INTERVAL_MS
            )
        }

        fire(0)
    }

    private fun markSent(route: RouteResult) {
        pendingRoute = null

        // O envio terminou de verdade. Libera o motor interno imediatamente.
        // A trava para procurar outra rota passa a ser SOMENTE searchArmed=false.
        processing = false
        analyzeScheduled = false

        Prefs.setSearchArmed(this, false)
        Prefs.setNeedsPrime(this, false)
        lastSentSignature = "${route.priorityIndex}:${route.cage}"
        lastSentAt = SystemClock.elapsedRealtime()

        val elapsed = if (currentStartedAt > 0L) {
            SystemClock.elapsedRealtime() - currentStartedAt
        } else {
            -1L
        }

        val message = buildMessage(route.cage)
        Prefs.setLastMessage(
            this,
            "Mensagem enviada:\n$message"
        )

        val sendStageMs = if (speedDiagnosticSendStartedAt > 0L) {
            SystemClock.elapsedRealtime() - speedDiagnosticSendStartedAt
        } else {
            -1L
        }
        Prefs.setStatus(
            this,
            "CONFIRMADO: ${route.neighborhood} -> ${route.cage} | " +
                "envio=${formatElapsedMs(sendStageMs)} | tentativas=${speedDiagnosticSendAttempts} | " +
                "metodo=${speedDiagnosticSendMethod} | app=${formatElapsedMs(elapsed)}"
        )
        if(tdOn){ tdConfirmed=SystemClock.elapsedRealtime(); tdReport(route) }
        if(idOn){
            if(idConfirmed==0L) idConfirmed=SystemClock.elapsedRealtime()
            idReport(route)
        }
        speedDiagnosticSendStartedAt = 0L

        startTwentyAlerts(route, elapsed)
    }

    private fun isDuplicate(route: RouteResult): Boolean {
        val signature = "${route.priorityIndex}:${route.cage}"
        return signature == lastSentSignature &&
            SystemClock.elapsedRealtime() - lastSentAt < DEDUP_MS
    }

    private fun buildMessage(cage: String): String =
        "Nome: $messageNameV56\n" +
            "ID: $messageIdV56\n" +
            "Modal: $messageModalV56\n" +
            "Gaiola: $cage"

    private fun isTargetGroup(items: List<NodeItem>, wanted: String): Boolean {
        val target = RouteParser.normalize(wanted)
        if (target.isBlank()) return false

        val screenHeight = resources.displayMetrics.heightPixels
        val topLimit = (screenHeight * 0.25).toInt()

        return items.any { item ->
            item.rect.top <= topLimit &&
                RouteParser.normalize(item.text).contains(target)
        }
    }

    private fun isConfiguredGroupActive(): Boolean {
        val wanted = Prefs.groupName(this)
        if (wanted.isBlank()) return false
        val root = rootInActiveWindow ?: return false
        val packageName = root.packageName?.toString().orEmpty()
        if (packageName != "com.whatsapp" && packageName != "com.whatsapp.w4b") return false
        return isTargetGroup(collectNodeItems(root), wanted)
    }

    private data class EditorFastHitV48(
        val node: AccessibilityNodeInfo,
        val rect: Rect,
        val visited: Int
    )

    private fun findMessageEditorFastV48(root: AccessibilityNodeInfo): EditorFastHitV48? {
        val screenHeight = resources.displayMetrics.heightPixels
        val lowerLimit = (screenHeight * 0.58f).toInt()
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var bestNode: AccessibilityNodeInfo? = null
        var bestRect: Rect? = null

        while (queue.isNotEmpty() && visited < 512) {
            val node = queue.removeFirst()
            visited++

            val editable = try { node.isEditable } catch (_: Throwable) { false }
            val isEditText = if (editable) {
                true
            } else {
                try { node.className?.toString() == "android.widget.EditText" } catch (_: Throwable) { false }
            }

            if (isEditText) {
                val rect = Rect()
                try { node.getBoundsInScreen(rect) } catch (_: Throwable) {}
                if (!rect.isEmpty && rect.bottom >= lowerLimit) {
                    // WhatsApp normalmente expoe um unico editor na parte inferior.
                    // Retorna imediatamente: evita percorrer o restante da arvore.
                    return EditorFastHitV48(node, rect, visited)
                }
                if (!rect.isEmpty && (bestRect == null || rect.bottom > bestRect!!.bottom)) {
                    bestNode = node
                    bestRect = rect
                }
            }

            val count = try { node.childCount } catch (_: Throwable) { 0 }
            for (i in 0 until count) {
                val child = try { node.getChild(i) } catch (_: Throwable) { null }
                if (child != null) queue.addLast(child)
            }
        }

        val n = bestNode
        val r = bestRect
        return if (n != null && r != null) EditorFastHitV48(n, r, visited) else null
    }

    private fun findMessageEditor(items: List<NodeItem>): NodeItem? =
        items
            .filter { item ->
                item.editable ||
                    item.className == "android.widget.EditText"
            }
            .maxByOrNull { it.rect.bottom }

    private fun findSendButton(items: List<NodeItem>): NodeItem? {
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels

        val named = items
            .filter { it.clickable }
            .filter { item ->
                val n = RouteParser.normalize(item.text)
                "enviar" in n || n == "send" || "send message" in n
            }
            .maxByOrNull { it.rect.bottom }

        if (named != null) return named

        // Fallback: depois de preencher o texto, o botão de enviar fica
        // no canto inferior direito do WhatsApp.
        return items
            .filter { it.clickable }
            .filter { item ->
                item.rect.left >= (screenWidth * 0.72).toInt() &&
                    item.rect.top >= (screenHeight * 0.72).toInt() &&
                    item.rect.width() in 24..240 &&
                    item.rect.height() in 24..240
            }
            .maxWithOrNull(
                compareBy<NodeItem>({ it.rect.bottom }, { it.rect.right })
            )
    }

    private fun subtreeNormalizedText(
        node: AccessibilityNodeInfo,
        maxDepth: Int = 4,
        depth: Int = 0
    ): String {
        if (depth > maxDepth) return ""

        val parts = ArrayList<String>(8)

        val own = buildString {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { append(it) }
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append(' ')
                append(it)
            }
        }

        val normalizedOwn = RouteParser.normalize(own)
        if (normalizedOwn.isNotBlank()) parts += normalizedOwn

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val childText = subtreeNormalizedText(child, maxDepth, depth + 1)
            if (childText.isNotBlank()) parts += childText
        }

        return parts.joinToString(" ")
    }

    private fun isGroupSettingsSystemText(text: String): Boolean {
        if (text.isBlank()) return false

        val changedSettings =
            text.contains("mudou as configuracoes") ||
            text.contains("alterou as configuracoes") ||
            text.contains("changed the group settings")

        val messagePermission =
            text.contains("enviem mensagens") ||
            text.contains("enviar mensagens") ||
            text.contains("send messages")

        val membershipRule =
            text.contains("somente admin") ||
            text.contains("apenas admin") ||
            text.contains("todos os membros") ||
            text.contains("all participants") ||
            text.contains("only admin")

        return changedSettings && messagePermission && membershipRule
    }

    private fun isGroupSettingsSystemCandidate(item: NodeItem): Boolean {
        val own = RouteParser.normalize(item.text)
        if (isGroupSettingsSystemText(own)) return true

        // So desce na subarvore para os candidatos genericos/containers.
        val cls = item.className
        val genericContainer =
            cls.contains("View", ignoreCase = true) ||
            cls.contains("Frame", ignoreCase = true) ||
            cls.contains("Layout", ignoreCase = true)

        if (!genericContainer) return false

        return isGroupSettingsSystemText(
            subtreeNormalizedText(item.node, maxDepth = 5)
        )
    }

    private fun findImageCandidates(items: List<NodeItem>): List<NodeItem> {
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels

        val badWords = listOf(
            "perfil",
            "avatar",
            "emoji",
            "camera",
            "anexar",
            "sticker",
            "microfone",
            "enviar",
            "menu",
            "voltar",
            "chamada",
            "videochamada"
        )

        return items
            .filter { item ->
                if (item.rect.isEmpty) return@filter false
                if (item.editable) return@filter false

                val n = RouteParser.normalize(item.text)

                // Avisos de sistema de mudanca de configuracao do grupo podem ser
                // containers grandes e sem texto proprio. Eles NAO sao imagens.
                if (isGroupSettingsSystemCandidate(item)) {
                    return@filter false
                }

                val notToolbar =
                    item.rect.top >= (screenHeight * 0.13).toInt() &&
                    item.rect.bottom <= (screenHeight * 0.89).toInt()

                val widthOk =
                    item.rect.width() >= (screenWidth * 0.20).toInt() &&
                    item.rect.width() <= (screenWidth * 0.96).toInt()

                val heightOk =
                    item.rect.height() >= (screenHeight * 0.055).toInt() &&
                    item.rect.height() <= (screenHeight * 0.48).toInt()

                if (!notToolbar || !widthOk || !heightOk) {
                    return@filter false
                }

                if (badWords.any { it in n }) {
                    return@filter false
                }

                val classLooksLikeImage =
                    item.className.contains("Image", ignoreCase = true) ||
                    item.className.contains("Photo", ignoreCase = true)

                val descriptionLooksLikeImage =
                    "foto" in n ||
                    "imagem" in n ||
                    "photo" in n ||
                    "image" in n

                // Fallback importante para o WhatsApp no M52:
                // a miniatura pode aparecer apenas como View/FrameLayout,
                // sem descrição "imagem". Nesse caso exigimos:
                // - bloco visual grande;
                // - sem texto próprio;
                // - sem texto útil nos descendentes;
                // - ele próprio ou algum pai próximo precisa ser clicável.
                val blankVisualCandidate =
                    n.isBlank() &&
                    item.rect.width() >= (screenWidth * 0.24).toInt() &&
                    item.rect.height() >= (screenHeight * 0.060).toInt()

                // Alguns WhatsApps/Samsung expõem a miniatura como View/FrameLayout
                // sem texto e sem ACTION_CLICK. O toque por coordenada da v0.4
                // permite usar esses nós também.
                val genericVisualCandidate =
                    n.length <= 12 &&
                    (
                        item.className.contains("View", ignoreCase = true) ||
                        item.className.contains("Frame", ignoreCase = true) ||
                        item.className.contains("Layout", ignoreCase = true)
                    ) &&
                    item.rect.width() >= (screenWidth * 0.26).toInt() &&
                    item.rect.height() >= (screenHeight * 0.070).toInt()

                classLooksLikeImage ||
                    descriptionLooksLikeImage ||
                    blankVisualCandidate ||
                    genericVisualCandidate
            }
            // Remove duplicações de filho/pai ocupando praticamente o mesmo retângulo.
            .distinctBy { item ->
                listOf(
                    item.rect.left / 8,
                    item.rect.top / 8,
                    item.rect.right / 8,
                    item.rect.bottom / 8
                ).joinToString(":")
            }
    }

    private fun hasClickableNodeOrParent(
        start: AccessibilityNodeInfo,
        maxDepth: Int
    ): Boolean {
        var current: AccessibilityNodeInfo? = start
        var depth = 0

        while (current != null && depth <= maxDepth) {
            if (current.isClickable) return true
            current = current.parent
            depth++
        }

        return false
    }

    private fun hasMeaningfulDescendantText(
        node: AccessibilityNodeInfo,
        maxDepth: Int,
        depth: Int = 0
    ): Boolean {
        if (depth > maxDepth) return false

        val own = buildString {
            node.text?.toString()?.let { append(it) }
            node.contentDescription?.toString()?.let {
                if (isNotEmpty()) append(' ')
                append(it)
            }
        }

        val normalized = RouteParser.normalize(own)

        if (
            normalized.length >= 3 &&
            "foto" !in normalized &&
            "imagem" !in normalized &&
            "photo" !in normalized &&
            "image" !in normalized
        ) {
            return true
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasMeaningfulDescendantText(child, maxDepth, depth + 1)) {
                return true
            }
        }

        return false
    }

    private fun imageCandidateScore(item: NodeItem): Long {
        val area = item.rect.width().toLong() * item.rect.height().toLong()
        val classBonus =
            if (item.className.contains("Image", ignoreCase = true)) 1_000_000_000L
            else 0L
        val textBonus = if (
            RouteParser.normalize(item.text).let {
                "foto" in it || "imagem" in it || "photo" in it || "image" in it
            }
        ) 500_000_000L else 0L

        // Dá preferência ao candidato mais baixo quando a pontuação é próxima.
        return classBonus + textBonus + area + item.rect.bottom.toLong()
    }

    private fun imageFingerprint(item: NodeItem): String =
        buildString {
            // IMPORTANTE: não usar hashCode() do AccessibilityNodeInfo aqui.
            // O WhatsApp recria os nós quando a tela muda e a mesma foto
            // acabava parecendo uma "nova" imagem depois de voltar ao grupo.
            append(item.className)
            append('|')
            append(RouteParser.normalize(item.text))
            append('|')
            append(item.rect.left)
            append(',')
            append(item.rect.top)
            append(',')
            append(item.rect.right)
            append(',')
            append(item.rect.bottom)
        }

    private fun textSignatures(items: List<NodeItem>): Set<String> =
        items
            .map { RouteParser.normalize(it.text) }
            .filter { it.isNotBlank() }
            .toSet()

    private fun collectNodeItems(root: AccessibilityNodeInfo): List<NodeItem> {
        val result = ArrayList<NodeItem>(96)
        collectNodeItemsRecursive(root, result, depth = 0)
        return result
    }

    private fun collectNodeItemsRecursive(
        node: AccessibilityNodeInfo,
        out: MutableList<NodeItem>,
        depth: Int
    ) {
        if (depth > 80) return

        val rect = Rect()
        node.getBoundsInScreen(rect)

        val mergedText = buildString {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let {
                append(it)
            }

            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append(" | ")
                append(it)
            }
        }

        out += NodeItem(
            text = mergedText,
            rect = rect,
            className = node.className?.toString().orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            node = node
        )

        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collectNodeItemsRecursive(child, out, depth + 1)
        }
    }

    private fun clickImageCandidateSafely(candidate: NodeItem): Boolean {
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val r = candidate.rect

        if (r.isEmpty) return false

        // Toca dentro da miniatura por COORDENADA, sem depender de o WhatsApp
        // marcar aquele nó como "clickable". Isso é mais confiável no M52.
        val tapX = r.centerX()
            .coerceIn(8, screenWidth - 8)

        // 42% da altura tende a cair no conteúdo da foto, evitando timestamp/caption.
        val tapY = (r.top + (r.height() * 0.42f)).toInt()
            .coerceIn(
                (screenHeight * 0.14).toInt(),
                (screenHeight * 0.88).toInt()
            )

        val path = Path().apply {
            moveTo(tapX.toFloat(), tapY.toFloat())
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0L,
                    45L
                )
            )
            .build()

        val gestureAccepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Prefs.setStatus(
                        this@WhatsRouteAccessibilityService,
                        "Toque na imagem executado em ($tapX,$tapY). Confirmando abertura..."
                    )
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Prefs.setStatus(
                        this@WhatsRouteAccessibilityService,
                        "Toque por coordenada foi cancelado."
                    )
                }
            },
            null
        )

        if (gestureAccepted) {
            return true
        }

        // Fallback: tenta ACTION_CLICK somente se o Android não aceitou o gesto.
        var current: AccessibilityNodeInfo? = candidate.node
        var depth = 0

        while (current != null && depth <= 5) {
            val rect = Rect()
            current.getBoundsInScreen(rect)

            val notWholeChat =
                rect.width() <= (screenWidth * 0.98).toInt() &&
                rect.height() <= (screenHeight * 0.70).toInt()

            if (
                current.isClickable &&
                notWholeChat &&
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ) {
                return true
            }

            current = current.parent
            depth++
        }

        return false
    }


    private fun clickNodeOrParent(start: AccessibilityNodeInfo): Boolean {
        val t=if(tdOn) SystemClock.elapsedRealtime() else 0L
        val idClickStart=if(idOn) SystemClock.elapsedRealtime() else 0L
        var current: AccessibilityNodeInfo? = start
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                if(tdOn && t>0L){ tdAction += SystemClock.elapsedRealtime()-t; if(tdClicked==0L) tdClicked=SystemClock.elapsedRealtime() }
                if(idOn && idClickStart>0L){ idAction += SystemClock.elapsedRealtime()-idClickStart; if(idClicked==0L) idClicked=SystemClock.elapsedRealtime() }
                return true
            }
            current = current.parent; depth++
        }
        val ok=start.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if(tdOn && t>0L){ tdAction += SystemClock.elapsedRealtime()-t; if(ok && tdClicked==0L) tdClicked=SystemClock.elapsedRealtime() }
        if(idOn && idClickStart>0L){ idAction += SystemClock.elapsedRealtime()-idClickStart; if(ok && idClicked==0L) idClicked=SystemClock.elapsedRealtime() }
        return ok
    }
}
