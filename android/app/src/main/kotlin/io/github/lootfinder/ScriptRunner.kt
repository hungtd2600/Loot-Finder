package io.github.lootfinder

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONObject
import kotlin.math.min

/** One worker owns observations, commands and durable progress. All automation decisions live here. */
internal class ScriptRunner(private val context: Context, private var config: ScriptConfig,
    private var limit: Int, private var limits: IntArray, resume: Boolean = false, deferOpen:Boolean=false) {
    private val thread = HandlerThread("ScriptRunner").apply { start() }
    private val worker = Handler(thread.looper)
    private val store = context.getSharedPreferences("script_session", Context.MODE_PRIVATE)
    private val restartPending = resume && store.getString("phase",null)=="RESTART"
    private val sessionId = if(resume) store.getString("session_id",null) ?: java.util.UUID.randomUUID().toString() else java.util.UUID.randomUUID().toString()
    private var house = if(resume) store.getInt("house",0) else 0
    private var profile = requireNotNull(ResourceProfile.read(context, config.size))
    private val card = IntArray(4)
    @Volatile private var alive = true
    @Volatile private var remotePaused=false
    internal val isRemotePaused get()=remotePaused
    private var remotePausedAt=0L
    private var remoteReobserve=false
    private var reobserveUntil=0L
    private var drainDone:(()->Unit)?=null
    private var busy = false
    private var gestureDeadline = 0L
    @Volatile private var gestureToken = 0L
    private var capturePending = false
    private var captureDeadline = 0L
    private var captureToken = 0L
    @Volatile private var phase = "NAV"
    internal val waitingForResult get() = phase=="RESULT"
    private var until = now() + 90000
    private var pending: String? = null
    private var sawNextGone = false
    private var oldScene: ByteArray? = null
    private var nextScene: ByteArray? = null
    private var nextFrames = 0
    private var blockedCandidate = ""
    private var blockedSince = 0L
    private var popupKey: String? = null
    private var popupAt = 0L
    private var popupDeadline = 0L
    private var popupFrames = 0
    private var popupTapped = false
    private var popupAbsentFrames = 0
    private val eventPrefs=context.getSharedPreferences("device_events",Context.MODE_PRIVATE)
    private var rewards=RewardController()
    private var chest=ChestController()
    private var villageSince=0L
    private var rewardEvidence:IntArray?=null
    private var rewardUntil=0L
    private var finalReward=false
    private var spellBar:SpellBar?=null
    private data class Cast(val drop:CoordinateDrop,val badge:SpellBadge,val sent:Long)
    private var recentCast:Cast?=null
    private var interruptedCast:Cast?=null
    private fun spellBadge(pixels:ByteBuffer,drop:CoordinateDrop)=SpellBadge.read(
        pixels,stride,config.size.x,config.size.y,drop.unit.source.x+(spellBar?.offset ?: 0))
    private var bonus:BonusTroops?=null
    private var bonusSelected=false
    private var returnedCamera=false
    private var bonusScans=0
    private var spellPan=0
    private val dragonLine get()=army.firstOrNull { it.isLine && (it.name.contains("Rồng",true)||it.name.contains("Dragon",true)) }
        ?: army.singleOrNull { it.isLine }
    private var alignAfterReward=false
    private var skipShiftedSpells=false
    private var alignAttempts=0
    private var returnRetryAt=0L
    private var returnFrames=0
    private var previousLoot: List<Int>? = null
    private var stableLoot = 0
    private var unit = 0
    private var before = -1
    private var initial = -1
    private var used = 0
    private var retry = 0
    private var dragPass = 0
    private var pendingSpellCount = 1
    private var selectedAt = 0L
    private var sourceIndex = 0
    private var nextAt = 0L
    private var stableSlot: List<Int>? = null
    private var slotFrames = 0
    private var complete = if (resume) store.getInt("complete", 0) else 0
    private var failures = if (resume) store.getInt("failures", 0) else 0
    private var engaged = false
    private var resultSeen = false
    private var ownsBattle = false
    private var speedUsed = false
    private var zoomed = false
    private var ability = 0
    private var abilityPending: ScriptUnit? = null
    private var abilityObserveUntil = 0L
    private val lootReader = FullLootReader()
    private var lastLootScene: ByteArray? = null
    private val army get() = config.units.filter { it.kind != 2 }
    private val spells get() = config.units.filter { it.kind == 2 }
    private val useSpeed get()=RunSettings(context,config.profileId).useSpeed
    private var actionSpeed = DeviceActionSpeed(context,config.size).percent
    private val deploying get() = phase in listOf("SELECT","DEPLOY","VERIFY","ABILITIES","GROUP_READ","GROUP_SEND","GROUP_VERIFY")
    private val captureInterval get() = if(deploying) ScriptRules.actionDelay(650,actionSpeed).coerceAtLeast(350) else 650L
    private fun actionDelay(milliseconds: Int) = if(deploying) ScriptRules.actionDelay(milliseconds,actionSpeed) else milliseconds.toLong()
    private var spellPhase = false
    private val activeUnits get() = if (spellPhase) spells else army
    private val directory = File(context.filesDir, "diagnostics/script").apply { mkdirs() }
    private val logFile = File(directory, "session.log")
    private var lastBitmap: Bitmap? = null
    private var pixelBuffer: ByteBuffer? = null
    private var stride = config.size.x*4

    init {
        require(config.missing().isEmpty())
        require(limits.size == 3 && limits.all { it >= 0 })
        if (resume) {
            if(restartPending){phase="RESTART";until=store.getLong("until",0)}
            else {val restored=RecoveryFlow.restore(now(),store.getString("phase",null),store.getLong("until",0),store.getBoolean("engaged",false));phase=restored.phase;until=restored.until}
        }
        store.edit().putBoolean("running", true).putString("profile", config.profileId)
            .putInt("limit", limit).putString("limits", limits.joinToString(",")).commit()
        report("Bắt đầu ${config.profileId}; ngưỡng=${limits.joinToString()}; số trận=$limit; tiếp tục=$resume")
        report("Tốc độ triển khai thiết bị=$actionSpeed%; không đổi thời gian giữ/kéo hoặc chờ camera")
        if(phase=="RECOVER")report("Chờ phục hồi game còn ${(until-now()).coerceAtLeast(0)/1000} giây; hết hạn sẽ tự mở game, không cần mở bằng tay")
        persist()
        GestureService.sampleButton({ stop() }, { report("Không hiện được nút Dừng nổi") }, "Dừng Loot Finder")
        GestureService.toolVisible=false
        if(!deferOpen&&!restartPending) {
            if(phase=="RECOVER") GestureService.home {alive && phase=="RECOVER"} else openGame()
        }
        worker.postDelayed(::capture, 1200)
    }
    private var lastGesture=JSONObject()
    private fun now() = System.currentTimeMillis()
    private fun report(message: String) {
        Diagnostics.event(sessionId,house,phase,message,JSONObject().put("stepKey","$phase:${manualQueue?.cursor?:unit}").put("expectedState",pending).put("unitIndex",manualQueue?.current?.unit?.let {config.units.indexOf(it)}?:unit).put("ordinal",manualQueue?.current?.ordinal).put("gesture",lastGesture).put("actionSpeed",actionSpeed))
        status = message
        Log.i("LootScript", message)
        if (logFile.length() > 2_000_000) logFile.writeText("")
        logFile.appendText("${now()} session=$sessionId house=$house phase=$phase battle=$complete unit=$unit $message\n")
        RemoteHub.event(phase,sessionId,message)
    }
    private fun persist() {
        store.edit().putBoolean("running", alive).putString("phase", phase).putLong("until", until)
            .putString("session_id",sessionId).putInt("house",house)
            .putInt("complete", complete).putInt("failures", failures).putInt("unit", unit)
            .putInt("used", used).putBoolean("engaged", engaged).commit()
        store.edit().putString("profile",config.profileId).putInt("limit",limit).putString("limits",limits.joinToString(",")).commit()
        RemoteHub.lastSnapshot(JSONObject().put("sessionId",sessionId).put("phase",phase).put("completed",complete).put("house",house)
            .put("config",JSONObject().put("profileId",config.profileId).put("gold",limits[0]).put("elixir",limits[1]).put("dark",limits[2]).put("battleLimit",limit)))
    }
    fun stop(message: String = "Đã dừng phiên.", resumable: Boolean = false, done:()->Unit={}) {
        alive = false
        if(!resumable)RemoteHub.localStop()
        worker.post {
            report(message); persist()
            if(resumable) store.edit().putBoolean("running",true).commit()
            worker.removeCallbacksAndMessages(null)
            lastBitmap?.recycle(); lastBitmap = null
            pixelBuffer = null
            lootReader.close()
            GestureService.hideSampleButton()
            if (current === this) current = null
            thread.quitSafely()
            done()
        }
    }
    fun noteManualBattle() {worker.post {engaged=true;persist()}}
    fun remotePause(done:()->Unit) {
        remotePaused=true
        worker.post {
            if(remotePausedAt==0L)remotePausedAt=now()
            captureToken++;capturePending=false
            fun settle() {
                if(!alive){done();return}
                if(!remotePaused){done();return}
                if(busy&&now()<gestureDeadline){worker.postDelayed(::settle,100);return}
                if(busy) {
                    gestureToken++;busy=false
                    if(manualInFlight||selecting)manualQueue?.completed(mono(),false)
                    manualInFlight=false;selecting=false;selected=false
                }
                report("Đã tạm dừng từ web; giữ nhật ký bước, không gửi thao tác mới");persist();done()
            }
            settle()
        }
    }
    fun remoteResume(done:()->Unit={}) {worker.post {
        if(!remotePaused){
            GestureService.toolVisible=false
            if(phase=="RECOVER") {
                report("Controller đang chờ phục hồi còn ${(until-now()).coerceAtLeast(0)/1000} giây; giữ nguyên hạn chờ")
                if(GestureService.inTool)GestureService.home {alive&&!remotePaused&&phase=="RECOVER"}
            }else if(!GestureService.inGame){remoteReobserve=true;reobserveUntil=now()+45000;nextAt=now()+650;toolPausedAt=0;outsideSince=0;openGame();report("Tiếp tục từ web: mở lại game để nhận màn hiện tại")}
            persist();done();return@post
        }
        val delta=if(remotePausedAt==0L)0L else (now()-if(toolPausedAt>0)minOf(toolPausedAt,remotePausedAt)else remotePausedAt).coerceAtLeast(0)
        if(phase!="RECOVER")until+=delta;manualQueue?.shiftSkills(delta);if(abilityObserveUntil>0)abilityObserveUntil+=delta
        remotePaused=false;remotePausedAt=0;toolPausedAt=0;outsideSince=0;remoteReobserve=true;reobserveUntil=now()+45000;nextAt=now()+650;drainDone=null
        if(delta>180000&&deploying){manualQueue=null;selected=false;phase="NAV";engaged=false;ownsBattle=false;report("Phiên đã tạm dừng quá 3 phút; bỏ tiến độ trận cũ và nhận lại màn")}
        GestureService.toolVisible=false
        if(phase=="RECOVER")GestureService.home {alive&&!remotePaused&&phase=="RECOVER"}else openGame()
        report(if(phase=="RECOVER")"Tiếp tục từ web: giữ hạn phục hồi, còn ${(until-now()).coerceAtLeast(0)/1000} giây" else "Tiếp tục từ web: nhận lại màn trước khi triển khai");persist()
        done()
    }}
    /** Web RESUME starts a fresh game process; internal drain-resume keeps its current battle. */
    fun remoteRestart(allowed:()->Boolean,done:(String?)->Unit) {worker.post {
        if(!alive||!allowed()){done("Đã có yêu cầu mới hơn");return@post}
        val reopenAt=RecoveryFlow.restartUntil(now(),phase,until,engaged||ownsBattle)
        clearRewards()
        gestureToken++;busy=false;captureToken++;capturePending=false
        val restartToken=gestureToken
        remotePaused=false;remotePausedAt=0;toolPausedAt=0;outsideSince=0
        remoteReobserve=false;reobserveUntil=0;drainDone=null
        manualQueue=null;selected=false;manualInFlight=false;selecting=false
        engaged=false;ownsBattle=false;resultSeen=false;zoomed=false;speedUsed=false
        spellPhase=false;unit=0;used=0;ability=0;abilityPending=null;abilityObserveUntil=0
        pending=null;previousLoot=null;stableLoot=0;lastLootScene=null
        oldScene=null;nextScene=null;nextFrames=0;sawNextGone=false
        blockedCandidate="";blockedSince=0;popupKey=null;popupFrames=0;popupTapped=false;popupAbsentFrames=0
        phase="RESTART";until=reopenAt;nextAt=0;failures=0
        GestureService.toolVisible=false
        report("Tiếp tục từ web: buộc dừng Clash of Clans, bỏ tiến độ triển khai cũ; giữ $complete/$limit trận và ngưỡng ${limits.toList()}")
        persist()
        val valid={alive&&!remotePaused&&phase=="RESTART"&&gestureToken==restartToken&&allowed()}
        GestureService.closeGame(valid) {closed -> worker.post restartClosed@{
            if(!valid()){done("Đã dừng hoặc có yêu cầu mới hơn");return@restartClosed}
            if(!closed) {
                diagnostic("Không xác nhận được Buộc dừng Clash of Clans; không mở lại hoặc gửi thao tác farm")
                remotePaused=true;remotePausedAt=now();persist()
                done("Không buộc dừng được Clash of Clans; kiểm tra Cài đặt Android và Trợ năng");return@restartClosed
            }
            if(now()<until) {
                phase="RECOVER"
                report("Đã buộc dừng game; chờ phục hồi còn ${(until-now()+999)/1000} giây rồi tự mở lại và tìm nhà")
            }else {
                phase="NAV";until=now()+90000;nextAt=now()+1200
                report("Đã buộc dừng game; mở lại từ đầu để tìm nhà và farm")
                openGame()
            }
            persist();done(null)
        }}
    }}
    fun remoteDrain(done:()->Unit) {worker.post {
        val sentArmy=manualInFlight||(manualQueue?.cursor?:0)>0
        if(!engaged&&!sentArmy&&phase !in listOf("RETURN","RESULT"))remotePause(done)
        else {if(remotePaused)remoteResume();drainDone=done;report("Đã nhận Dừng sau trận; tiếp tục tới khi xác nhận về làng");persist()}
    }}
    fun prepareForUpdate() {worker.post {
        if(!alive)return@post
        GestureService.toolVisible=false
        if(engaged||ownsBattle||deploying||phase in listOf("RESULT","RETURN"))remoteResume()
        else remoteRestart({alive&&AppUpdater.state(context)=="WAIT_VILLAGE"&&RemoteHub.desired()==RemoteDesired.RUNNING}) {error->if(error!=null)report("Update pending: $error")}
    }}
    private fun atVillage():Boolean {
        if(AppUpdater.atVillage())return false
        runCatching {RemoteWorkspace.applyPending(context)}.onSuccess {id->if(id!=null){config=ScriptConfig(context,config.profileId);profile=requireNotNull(ResourceProfile.read(context,config.size));limits=RunSettings(context,config.profileId).limits;limit=RunSettings(context,config.profileId).battleLimit;actionSpeed=DeviceActionSpeed(context,config.size).percent}}.onFailure {report("Workspace: ${it.message}");remotePause {};return false}
        val update=RemoteHub.applyPending()
        if(update?.error!=null){remotePause {};report("Cấu hình từ web chưa dùng được: ${update.error}");return false}
        if(update?.script!=null&&update.settings!=null) {
            config=update.script;limits=intArrayOf(update.settings.gold,update.settings.elixir,update.settings.dark);limit=update.settings.battleLimit
            manualQueue=null;selected=false;report("Đã áp dụng cấu hình từ web tại làng: ${config.profileId}");persist()
        }
        if(RemoteHub.desired()!=RemoteDesired.RUNNING) {
            remotePause {drainDone?.invoke();drainDone=null;RemoteHub.finishDrain()};return false
        }
        if(limit>0&&complete>=limit){stop("Đã hoàn tất $complete trận và về làng.");return false}
        return true
    }
    private fun diagnostic(reason: String, slotUnit: ScriptUnit? = null) {
        report(reason)
        checkpoint(reason)
    }
    private var frameAt=0L
    private var frameHouse=0
    private var framePhase=""
    private fun checkpoint(reason:String?=null) {
        val snapshot=runCatching {RemoteWorkspace.editable(context,config.profileId)}.getOrElse {JSONObject().put("profileId",config.profileId)}
        snapshot.put("config",JSONObject().put("version",2).put("anchors",org.json.JSONArray(config.anchors.map {it.json()})).put("units",org.json.JSONArray(config.units.map {it.json()})).put("up",config.up).put("left",config.left).put("down",config.down).put("settle",config.settle).put("readTimeout",config.readTimeout)).put("resource",ResourceWorkspace.json(profile)).put("actionSpeed",actionSpeed).put("apk",AppUpdater.version(context)).put("android",android.os.Build.VERSION.SDK_INT).put("device",android.os.Build.MODEL).put("unitIndex",manualQueue?.current?.unit?.let {config.units.indexOf(it)}?:unit).put("queueCursor",manualQueue?.cursor).put("frameHouse",frameHouse).put("framePhase",framePhase).put("pending",pending).put("failures",failures)
        rewardEvidence?.let { snapshot.put("reward",org.json.JSONArray(it.toList())).put("rewardSlot",rewards.slot).put("rewardCount",rewards.count) }
        Diagnostics.checkpoint(context,lastBitmap,sessionId,house,phase,snapshot,reason,frameAt)
    }
    private fun openGame() {
        val intent = context.packageManager.getLaunchIntentForPackage(GestureService.GAME)
        if (intent == null) { stop("Không tìm thấy Clash of Clans."); return }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    private var toolPausedAt=0L
    private var outsideSince=0L
    private fun pauseForTool() {
        if(toolPausedAt!=0L) return
        toolPausedAt=now();gestureToken++;busy=false;captureToken++;capturePending=false
        if(manualInFlight || selecting) {manualQueue?.completed(mono(),false);report("Bỏ lượt đang dở khi mở tool")}
        manualInFlight=false;selecting=false;selected=false
        report("Tạm giữ thao tác khi mở Loot Finder; giữ phiên và chờ quay lại game")
    }
    private var missedFrames=0
    private var battleLogAt=0L
    private var lastBattleMatch:Boolean?=null
    private fun captureFailed(reason:String?) {
        if(GestureService.disabled(context)){
            stop("Cần bật Trợ năng Loot Finder",resumable=true)
            return
        }
        if(++missedFrames<=3){
            report("Ảnh lỗi ($phase): $reason, chụp lại $missedFrames/3")
            return
        }
        missedFrames=0
        diagnostic("Không nhận được ảnh sau 3 lần thử lại: $reason")
        recover(false)
    }
    private fun capture() {
        if (!alive) return
        if(remotePaused){worker.postDelayed(::capture,650);return}
        // Settings and its confirmation dialog belong only to closeGame(), never the game observer.
        if(phase=="RESTART"){worker.postDelayed(::capture,650);return}
        when(RecoveryFlow.capture(phase,GestureService.inTool,toolPausedAt!=0L,GestureService.inGame,now(),until)) {
            RecoveryFlow.Capture.TOOL->{pauseForTool();worker.postDelayed(::capture,650);return}
            RecoveryFlow.Capture.WAIT_RECOVERY,RecoveryFlow.Capture.OPEN_GAME->{
                toolPausedAt=0;GestureService.toolVisible=false
                if(now()>=until){phase="NAV";until=now()+90000;zoomed=false;report("Đã hết thời gian phục hồi; tự mở lại game");openGame();persist()}
                worker.postDelayed(::capture,1000);return
            }
            RecoveryFlow.Capture.WAIT_GAME->{worker.postDelayed(::capture,650);return}
            RecoveryFlow.Capture.OBSERVE->Unit
        }
        if(toolPausedAt!=0L) {
            if(!GestureService.inGame) {worker.postDelayed(::capture,650);return}
            val elapsed=now()-toolPausedAt;until+=elapsed;nextAt=now()+650;manualQueue?.shiftSkills(elapsed)
            if(abilityObserveUntil>0) abilityObserveUntil+=elapsed
            toolPausedAt=0;outsideSince=0;GestureService.toolVisible=false
            report("Quay lại game: tiếp tục thao tác kế; không đọc số quân/phép")
        } else if(GestureService.inGame) GestureService.toolVisible=false
        runCatching {GestureService.reloadMessage}.getOrNull()?.let {message ->
            diagnostic("Thông báo tải lại: $message");recover(false)
            worker.postDelayed(::capture,1000);return
        }
        if (busy) {
            if(now()>=gestureDeadline) {
                busy=false;gestureToken++
                diagnostic("Hết thời hạn chờ callback cử chỉ");recover(false)
            }
            worker.postDelayed(::capture,captureInterval);return
        }
        if(capturePending) {
            if(now()>=captureDeadline) {
                capturePending=false;captureToken++
                captureFailed("Hết thời hạn 15 giây chờ ảnh chụp")
            }
            worker.postDelayed(::capture,captureInterval);return
        }
        capturePending=true;captureDeadline=now()+15000
        val token=++captureToken
        GestureService.snapshot { bitmap, error -> worker.post {
            if(token!=captureToken) {bitmap?.recycle();return@post}
            capturePending=false
            if (!alive||remotePaused) { bitmap?.recycle(); return@post }
            try {
                if (bitmap == null) {
                    captureFailed(error)
                } else {
                    if(missedFrames>0)report("Đã nhận lại ảnh sau $missedFrames lần thử lại")
                    missedFrames=0
                    lastBitmap?.recycle(); frameAt=now();frameHouse=house;framePhase=phase;lastBitmap = bitmap
                    val watch=eventPrefs.getBoolean("rewards",false) &&
                        (deploying || phase=="SPELL_CAMERA" || phase=="RESULT" || phase=="NAV" || rewards.blocking)
                    if (now() >= nextAt || watch || rewards.blocking) observe(bitmap,watch)
                }
            } catch (e: Exception) {
                Log.e("LootScript", "Observation failed", e)
                diagnostic("Lỗi xử lý ${e.message}"); recover(false)
            }
        } }
        if(alive) worker.postDelayed(::capture,captureInterval)
    }
    private fun beginGesture(timeoutMs: Long = 10000): Long {busy=true;gestureDeadline=now()+timeoutMs;return ++gestureToken}
    private fun tap(point: ScriptPoint, label: String, delay: Int = 650, reward:Boolean=false) {
        if (!alive || busy || remotePaused) return
        report("Chạm $label (${point.x},${point.y})")
        val token=beginGesture()
        GestureService.tap(point.x.toFloat(), point.y.toFloat(), { alive && token==gestureToken }) { success -> worker.post {
            if(token!=gestureToken || !alive) {if(alive) report("Bỏ callback cử chỉ cũ sau phục hồi");return@post}
            busy = false; nextAt = now() + actionDelay(delay)
            if(deploying) until=maxOf(until,nextAt+4000)
            if (!success && alive && !reward) recover(false)
        } }
        persist()
    }
    private fun move(from: ScriptPoint, to: ScriptPoint, label: String, next: String) {
        if(!alive||remotePaused)return
        phase = next; until = now() + 30000;val token=beginGesture()
        report("$label $from → $to")
        GestureService.move(from.x.toFloat(), from.y.toFloat(), to.x.toFloat(), to.y.toFloat(), false, { alive && token==gestureToken }) { ok -> worker.post {
            if(token!=gestureToken || !alive) {if(alive) report("Bỏ callback cử chỉ cũ sau phục hồi");return@post}
            busy = false; nextAt = now() + config.settle
            if (!ok && alive) recover(false)
        } }
        persist()
    }
    private fun recover(known: Boolean) {
        if (!alive || remotePaused || phase=="RECOVER") return
        if(!known && failures>=3) {
            diagnostic("Không phục hồi được sau 3 lần thử")
            stop("Đã thử phục hồi 3 lần; cần kiểm tra ảnh và log.");return
        }
        if (!known) failures++
        diagnostic("Phục hồi: known=$known, lần=$failures, chờ 120 giây; bỏ tiến độ triển khai trận cũ")
        phase = "RECOVER"; pending = null; until = now() + 120000
        clearRewards()
        gestureToken++;busy=false;captureToken++;capturePending=false
        engaged = false; ownsBattle=false; resultSeen = false; previousLoot = null; stableLoot = 0
        abilityPending=null;abilityObserveUntil=0;blockedCandidate=""
        manualQueue=null;selected=false;manualInFlight=false;selecting=false;pendingSpellCount=1
        popupKey=null;popupFrames=0;popupTapped=false
        val recoveryToken=gestureToken
        val validRecovery={alive && !remotePaused && phase=="RECOVER" && gestureToken==recoveryToken}
        if(known) GestureService.home(validRecovery) else GestureService.closeGame(validRecovery) {closed ->
            worker.post {if(alive) report("Khởi động lại qua Cài đặt Android: đã buộc dừng=$closed")}
        }
        persist()
    }
    private fun matches(pixels: ByteBuffer, key: String): Boolean {
        val a = config.anchor(key) ?: return false
        val result=Native.findSample(pixels, config.size.x, config.size.y, stride,
            a.region.bounds.toNativeBounds(), card, a.model, when(key) {
                "NEXT" -> 1
                "BATTLE" -> 3
                else -> 0
            })
        if(key!="BATTLE")return result!=null
        val match=result?.getOrNull(0)==1
        if(phase in listOf("NAV","RETURN") && (lastBattleMatch!=match || mono()>=battleLogAt)){
            report("BATTLE $phase khớp=$match sai lệch=${result?.getOrNull(1)?.div(100.0)} nhãn=${result?.getOrNull(2)} đã chụm=$zoomed")
            battleLogAt=mono()+5000
            lastBattleMatch=match
        }
        return match
    }
    private fun scene(pixels: ByteBuffer): ByteArray? = Native.sceneSignature(pixels, config.size.x,
        config.size.y, stride, profile.areas[4].toNativeBounds())
    private fun relation(before: ByteArray?, after: ByteArray?) = if(before!=null && after!=null) Native.compareScenes(before,after) else 0

    private fun clearRewards() {
        recentCast=null;interruptedCast=null
        chest=ChestController();villageSince=0L
        rewards=RewardController();rewardEvidence=null;finalReward=false
        spellBar=null;alignAfterReward=false;alignAttempts=0
        skipShiftedSpells=false
        bonus=null;bonusSelected=false;returnedCamera=false;bonusScans=0;spellPan=0
    }
    private fun handleRewards(pixels:ByteBuffer):Boolean {
        val r=Native.detectReward(pixels,config.size.x,config.size.y,stride)
        if(r!=null) {
            if(!rewards.blocking){
                rewardUntil=until;selected=false;bonusSelected=false
                interruptedCast=recentCast?.takeIf { spellPhase && deploying && mono()-it.sent in 0..1200L }
                recentCast=null
            }
            rewardEvidence=r
        }
        val covered=rewardElapsed
        when(rewards.observe(r,mono())) {
            RewardController.Action.CLEAR -> return false
            RewardController.Action.WAIT -> {
                if(r?.get(0)==1 && rewards.confirmed)finalReward=true
                return true
            }
            RewardController.Action.RECOVER -> {
                diagnostic("REWARD bảng thưởng bị kẹt 20 giây, lượt ${rewards.count}, ô ${rewards.slot+1}")
                recover(true)
            }
            RewardController.Action.TAP -> {
                val a=requireNotNull(r)
                val i=rewards.slot
                val point=ScriptPoint(a[2+4*i],a[3+4*i])
                val info="REWARD ${rewards.count}/3 ô ${i+1} điểm 👍=${a[4+4*i]} mask=${a[1]} lần=${rewards.attempts}"
                lastGesture=JSONObject().put("reward",point.json()).put("slot",i)
                tap(point,if(a[1]==0)"$info · cả ba đầy, chọn giữa" else info,350,true)
            }
            RewardController.Action.CLOSED -> {
                until=maxOf(until,rewardUntil+covered)
                report("REWARD ${rewards.count} đã đóng, nhận lại màn hình trước khi tiếp tục")
                rewardEvidence=null
                if(finalReward){
                    bonus=null
                    manualQueue=null;selected=false;phase="RESULT";until=now()+45000
                    finalReward=false;persist()
                    nextAt=now()+850
                    return true
                }
                alignAfterReward=spellBar!=null && (deploying || phase=="SPELL_CAMERA")
                if(ownsBattle && rewards.count in 1..3){
                    bonus?.reward()
                    bonusScans=0
                }
                alignAttempts=0
                if(deploying || phase=="SPELL_CAMERA")remoteReobserve=true
                if(remoteReobserve)reobserveUntil=now()+45000
                return false
            }
        }
        if(r!=null && r[0]==1 && rewards.count>0)finalReward=true
        return true
    }
    private val rewardElapsed get()=if(rewards.blocking) mono()-rewards.started else 0L
    private fun observe(bitmap: Bitmap,watch:Boolean) {
        if (!GestureService.inGame) {
            if(GestureService.toolVisible || GestureService.inTool) {pauseForTool();return}
            if(outsideSince==0L) outsideSince=now()
            // Android can briefly report the launcher/transition window before the tool's onCreate.
            if(now()-outsideSince<2000) return
            if(engaged) {report("Game rời màn hình trong trận; chuyển về quy tắc chờ 2 phút");recover(true)}
            else if(now()>=until) recover(false)
            return
        }
        outsideSince=0
        if (bitmap.width != config.size.x || bitmap.height != config.size.y) {
            stop("Khung ảnh đã đổi kích thước; cần mở game toàn màn hình."); return
        }
        if (phase == "RECOVER") {
            if (now() >= until) { phase = "NAV"; until = now() + 90000; zoomed = false; openGame(); persist() }
            return
        }
        val pixels = pixelBuffer?.takeIf {it.capacity()>=bitmap.byteCount}
            ?: ByteBuffer.allocateDirect(bitmap.byteCount).also {pixelBuffer=it}
        pixels.clear()
        stride=bitmap.rowBytes
        bitmap.copyPixelsToBuffer(pixels); pixels.rewind()
        if(phase=="RETURN" || phase=="NAV" || phase=="RESULT"){
            val screen=StarChest.detect(pixels,bitmap.width,bitmap.height,stride)
            val wasActive=chest.active
            when(chest.observe(screen,mono())){
                ChestController.Action.WAIT -> {
                    villageSince=0L
                    return
                }
                ChestController.Action.TAP -> {
                    val stage=requireNotNull(screen)
                    pending=null;zoomed=false;returnRetryAt=0L
                    // The chest can interrupt the transition before the village is visible.
                    if(phase=="RESULT"){phase="RETURN";resultSeen=true}
                    until=now()+45000
                    lastGesture=JSONObject().put("chestRemaining",stage.remaining).put("point",stage.target.json())
                    val label=when {
                        stage.swordCard && stage.remaining==0 -> "CHEST Thẻ sự kiện · Tiếp tục"
                        stage.swordCard -> "CHEST Mở thẻ sự kiện ${4-stage.remaining}/3"
                        stage.claim -> "CHEST Nhận Thưởng Sao"
                        stage.remaining==0 -> "CHEST Tiếp tục"
                        else -> "CHEST mở rương ${5-stage.remaining}/4"
                    }
                    tap(stage.target,if(stage.treasure)"$label · Săn lùng kho báu" else label,750,true)
                    return
                }
                ChestController.Action.TIMEOUT -> {
                    diagnostic("CHEST không chuyển bước sau 20 giây")
                    recover(false)
                    return
                }
                ChestController.Action.CLEAR -> if(wasActive){
                    report("CHEST đã rời màn rương, kiểm tra lại màn hiện tại")
                    if(remoteReobserve)reobserveUntil=now()+45000
                }
            }
        }
        if(watch && handleRewards(pixels))return
        if(!watch && rewards.blocking)clearRewards()
        if(now()<nextAt)return
        fun isScreen(key: String) = matches(pixels, key)
        val popup=config.anchors.firstOrNull {it.key.startsWith("POPUP_") && isScreen(it.key)}
        if(popupKey!=null && popup?.key!=popupKey) {
            popupAbsentFrames++
            if(popupAbsentFrames<2) return
            val covered=now()-popupAt
            until+=covered;
            report("Đã xác nhận popup $popupKey đóng; tiếp tục bước $phase")
            popupKey=null;popupFrames=0;popupTapped=false;popupAbsentFrames=0;persist()
        }
        if(popup!=null) {
            popupAbsentFrames=0
            if(popupKey==null) {popupKey=popup.key;popupAt=now();popupFrames=0;popupTapped=false;report("Nhận popup ${popup.label}")}
            popupFrames++
            if(!popupTapped && popupFrames>=2) {
                popupTapped=true;popupDeadline=now()+10000;tap(popup.point,"Đóng popup ${popup.label}")
            } else if(popupTapped && now()>=popupDeadline) {diagnostic("Popup ${popup.label} chưa đóng sau khi chạm");recover(false)}
            return
        }
        val blocked=if(isScreen("SEARCH_ERROR")) "SEARCH_ERROR" else if(isScreen("COOLDOWN")) "COOLDOWN" else ""
        if(blocked.isNotEmpty()) {
            if(blockedCandidate!=blocked) {blockedCandidate=blocked;blockedSince=now();return}
            if(now()-blockedSince<1500) return
        } else blockedCandidate=""
        if (blocked=="SEARCH_ERROR") {
            phase = "BLOCKED"; nextAt = now()+2000
            config.anchor("ERROR_RETURN")?.let { tap(it.point, "Về làng ở màn báo lỗi") }
            worker.postDelayed({ if(alive) recover(true) }, 1200)
            return
        }
        if (blocked=="COOLDOWN") { recover(true); return }
        val preview = isScreen("NEXT") && isScreen("PREVIEW")
        val village = !preview && isScreen("BATTLE")
        if(remoteReobserve) {
            if(!preview&&!village&&!isScreen("ACTIVE")&&!isScreen("SURRENDER")&&!isScreen("RETURN")&&!isScreen("FIND")&&!isScreen("ATTACK")){if(now()>=reobserveUntil){remoteReobserve=false;diagnostic("Không nhận lại được màn sau khi tiếp tục");recover(false)};return}
            remoteReobserve=false
            if(preview&&(engaged||ownsBattle)){manualQueue=null;selected=false;phase="NAV";engaged=false;ownsBattle=false;report("Đã trở về màn xem nhà trong lúc tạm dừng; đọc lại tài nguyên")}
            if(village&&phase!="RETURN"){manualQueue=null;selected=false;phase="NAV";engaged=false;ownsBattle=false;resultSeen=false;zoomed=false;pending=null;until=now()+90000;report("Đã nhận lại làng; bỏ tiến độ trận cũ trước khi tìm tiếp");persist()}
            if(!preview&&!village&&!ownsBattle&&(isScreen("ACTIVE")||isScreen("SURRENDER"))){phase="RESULT";until=now()+180000;report("Đang trong trận ngoài tiến độ đã lưu; chỉ chờ kết quả");persist()}
        }
        if(village&&phase!="RETURN"&&!atVillage())return
        val retryReturn=phase=="RETURN" && returnRetryAt>0 && now()>=returnRetryAt && !village
        val claimPoint=if(!preview && (phase=="RESULT" || retryReturn))
            StarChest.resultClaim(pixels,bitmap.width,bitmap.height,stride) else null
        val returnPoint=claimPoint ?: if((phase!="RETURN" || retryReturn) && !preview)config.anchor("RETURN")?.let { a ->
            if(isScreen("RETURN")) a.point else if((watch && phase=="RESULT") || retryReturn) {
                val bounds=a.region.bounds.toNativeBounds()
                Native.findSample(pixels,config.size.x,config.size.y,stride,bounds,card,a.model,2)?.let {
                    ScriptPoint(a.point.x,(a.point.y+it[1]-bounds[1]).coerceIn(0,config.size.y-1))
                }
            } else null
        } else null
        if (retryReturn) {
            returnFrames=if(returnPoint!=null)returnFrames+1 else 0
            if(returnPoint!=null && returnFrames>=2) {
                returnRetryAt=0
                tap(returnPoint,"Về làng lần 2 sau khi xác nhận nút còn hiện")
                return
            }
        } else if (returnPoint!=null) {
            returnFrames=0
            returnRetryAt=if(watch || claimPoint!=null)now()+3000 else 0
            checkpoint();resultSeen = true; phase = "RETURN"; until = now() + 45000
            tap(returnPoint, if(claimPoint!=null)"Nhận phần thưởng sau trận" else "Về làng"); return
        }
        if (phase == "RETURN") {
            if (village) {
                // The village can briefly show behind the incoming star bonus.
                if(villageSince==0L)villageSince=mono()
                if(mono()-villageSince<5500)return
                villageSince=0L
                if (resultSeen && engaged && ownsBattle) complete++
                else report("Trận trước/gián đoạn được ghi riêng, không tăng bộ đếm")
                checkpoint();report("Đã về làng; hoàn tất $complete/$limit")
                phase = "NAV"; engaged = false; ownsBattle=false; resultSeen = false; failures = 0; zoomed = false
                pending = null; until = now() + 90000; persist()
                if(!atVillage())return
            } else {
                villageSince=0L
                if(now()>=until)recover(false)
            }
            return
        }
        if (phase == "NAV") {
            if (!preview && !village && (isScreen("ACTIVE") || isScreen("SURRENDER"))) {
                phase = "RESULT"; until = now()+180000
                report("Đang ở trận cũ; chỉ chờ kết quả, không tiếp tục triển khai")
                persist()
                return
            }
            if (preview) { phase = "LOOT";house++; until = now() + config.readTimeout; pending = null
                previousLoot = null; stableLoot = 0; failures = 0; report("Đã nhận màn xem nhà");persist(); return }
            val waiting = pending
            if (waiting != null) {
                if (isScreen(waiting)) { pending = null; until = now() + 90000 }
                else { if (now() >= until) recover(false); return }
            }
            when {
                village && !zoomed -> {
                    zoomed = true;val token=beginGesture()
                    GestureService.pinch(config.size.x, config.size.y, { alive && token==gestureToken }) { ok -> worker.post {
                        if(token!=gestureToken || !alive) {if(alive) report("Bỏ callback cử chỉ cũ sau phục hồi");return@post}
                        report("Chụm bản đồ hoàn tất=$ok, chờ ${config.settle} ms")
                        busy = false; nextAt = now() + config.settle; if (!ok && alive) recover(false)
                    } }
                }
                village -> navigate("BATTLE", "FIND")
                isScreen("ATTACK") -> navigate("ATTACK", "NEXT")
                isScreen("FIND") -> navigate("FIND", "ATTACK")
                now() >= until -> recover(false)
            }
            return
        }
        if (phase == "NEXT") {
            if (!preview) sawNextGone = true
            val current=if(preview) scene(pixels) else null
            nextFrames=if(preview && relation(oldScene,current)==2) {
                if(relation(nextScene,current)==1) nextFrames+1 else 1
            } else 0
            nextScene=current
            if (nextFrames>=3) {
                phase = "LOOT";house++; until = now() + config.readTimeout; previousLoot = null; stableLoot = 0
                report("Đã xác nhận nhà mới: cảnh khác, ổn định 3 ảnh; nút từng biến mất=$sawNextGone");persist(); return
            }
            if (now() >= until) recover(false)
            return
        }
        if (phase == "LOOT") {
            if (!preview) { if (now() >= until) recover(false); return }
            val native = Native.readLoot(pixels, bitmap.width, bitmap.height, stride,
                profile.areas.take(3).flatMap { it.toNativeBounds().toList() }.toIntArray(), profile.digits)?.toList()
            val values = native?.let { lootReader.supplement(bitmap,profile,it) }
            if(values!=native) report("OCR bổ sung: Rust=$native, kết quả=$values")
            val currentScene=scene(pixels)
            stableLoot = if (values == previousLoot && values != null && values.all { it >= 0 } && relation(lastLootScene,currentScene)==1) stableLoot + 1 else 1
            lastLootScene=currentScene
            previousLoot = values
            if (stableLoot >= 2 && values != null && values.all { it >= 0 }) {
                report("Tài nguyên đầy đủ=$values; ngưỡng=${limits.toList()}")
                if (ScriptRules.qualifies(values,limits)) {
                    report("Nhà đạt ngưỡng; dùng A–B cố định")
                    clearRewards()
                    if(eventPrefs.getBoolean("rewards",false) && spells.isNotEmpty()){
                        spellBar=SpellBar(config.size.x,config.size.y,spells.map {it.source}).also {it.remember(pixels,stride)}
                    }
                    if(eventPrefs.getBoolean("rewards",false) && dragonLine!=null && army.any {it.kind==0}){
                        bonus=BonusTroops(config.size.x,config.size.y,army.filter {it.kind==0}.map {it.source})
                        bonus?.remember(pixels,stride)
                    }
                    ownsBattle=true
                    manualQueue=null;selected=false;unit = 0; spellPhase = false; speedUsed = false; ability = 0;abilityPending=null;abilityObserveUntil=0
                    val x = config.size.x / 2; val y = config.size.y / 2
                    move(ScriptPoint(x,y), ScriptPoint(x,(y-config.up).coerceAtLeast(40)), "Camera lên", "CAMERA_LEFT")
                } else next(pixels)
            } else if (now() >= until) { diagnostic("Không đọc chắc đầy đủ tài nguyên: $values"); next(pixels) }
            return
        }
        if (phase == "CAMERA_LEFT") {
            val x = config.size.x * 3 / 4; val y = config.size.y / 2
            move(ScriptPoint(x,y), ScriptPoint((x-config.left).coerceAtLeast(40),y), "Camera trái", "SELECT")
            resetUnit(); return
        }
        val active = !preview && (isScreen("ACTIVE") || isScreen("SURRENDER"))
        if (active) engaged = true
        if(alignAfterReward && active){
            val dx=spellBar?.align(pixels,stride)
            if(dx==null && ++alignAttempts<4)return
            alignAfterReward=false
            if(dx==null){
                diagnostic("REWARD không xác nhận được vị trí phép sau khi thanh quân thay đổi")
                if(spellPhase){manualQueue=null;phase="RESULT";until=now()+180000;persist();return}
                spellBar=null
                skipShiftedSpells=true
            } else report("REWARD vị trí ô phép sau khi nhận thưởng: dx=$dx px")
        }
        if(active && deploying && spellPhase && interruptedCast!=null) {
            val cast=requireNotNull(interruptedCast)
            interruptedCast=null
            val badge=spellBadge(pixels,cast.drop)
            val name="${cast.drop.unit.name} lượt ${cast.drop.ordinal}"
            if(badge!=null && cast.badge.sameAs(badge) && manualQueue?.retryInterruptedSpell(cast.drop)==true) {
                selected=false
                report("REWARD ô $name không đổi sau bảng thưởng, thử lại đúng điểm một lần")
            } else report("REWARD ô $name đã đổi hoặc chưa đủ bằng chứng, không thả lại")
        }
        val tracker=bonus
        if(active && tracker!=null && tracker.needsScan){
            if(!tracker.scan(pixels,stride,if(phase!="RESULT")spellBar?.offset else null)){
                if(++bonusScans<4)return
                diagnostic("BONUS không xác nhận được ô lính thưởng, bỏ qua")
                tracker.skipScan()
            } else report("BONUS sau thưởng: ô mới=${tracker.current}")
        }
        if (phase == "SPELL_CAMERA") {
            if(skipShiftedSpells){phase="RESULT";until=now()+180000;persist();return}
            val x = config.size.x / 2; val y = config.size.y / 3
            if(rewards.count==0)bonus?.remember(pixels,stride)
            spellPan=(y+config.down).coerceAtMost(config.size.y*3/4)-y
            move(ScriptPoint(x,y), ScriptPoint(x,(y+config.down).coerceAtMost(config.size.y*3/4)), "Camera phép xuống", "SELECT")
            spellPhase = true; unit = 0; resetUnit(); return
        }
        if (phase == "RESULT") {
            if(village) {
                if(engaged || ownsBattle) recover(true)
                else {phase="NAV";pending=null;zoomed=false;until=now()+90000;report("Đã ở làng sau trận cũ; tiếp tục tìm trận mới, không tăng bộ đếm");persist()}
                return
            }
            if(ownsBattle && active && tracker!=null && tracker.current!=null && !skipShiftedSpells && now()<until){
                deployBonus(tracker,pixels)
                return
            }
            if (!speedUsed && useSpeed && isScreen("SPEED")) {
                speedUsed = true; config.anchor("SPEED")?.let { tap(it.point, "1x") }
            }
            if (now() >= until) recover(false)
            return
        }
        if (village && engaged) { recover(true); return }
        if (phase in listOf("SELECT", "DEPLOY", "VERIFY","GROUP_READ","GROUP_SEND","GROUP_VERIFY")) deploy(pixels, preview, active)
    }
    private fun deployBonus(t:BonusTroops,pixels:ByteBuffer) {
        val line=dragonLine ?: return
        val slot=t.current ?: return
        if(!returnedCamera){
            returnedCamera=true
            val x=config.size.x/2
            val y=config.size.y/3
            val distance=eventPrefs.getInt("returnPan",-1).let { if(it<0)spellPan else it.coerceAtMost(config.size.y*3/4-y) }
            if(distance>0 && spellPan>0){
                val deadline=until
                move(ScriptPoint(x,y+distance),ScriptPoint(x,y),"BONUS về góc Rồng","RESULT")
                until=deadline
                persist()
                return
            }
        }
        when(t.check(pixels,stride)){
            BonusTroops.Check.WAIT -> return
            BonusTroops.Check.DONE,BonusTroops.Check.SKIP -> {
                if(t.state(pixels,stride,slot)==BonusTroops.State.EMPTY)report("BONUS ô $slot đã hết sau ${t.passes} lượt")
                else diagnostic("BONUS không chắc trạng thái ô $slot sau ${t.passes} lượt")
                t.next();bonusSelected=false;return
            }
            BonusTroops.Check.DEPLOY -> Unit
        }
        if(!bonusSelected){
            bonusSelected=true
            tap(slot,"BONUS chọn lính thưởng",line.delay)
            return
        }
        val a=requireNotNull(line.a)
        val b=requireNotNull(line.b)
        val reverse=t.reversed
        coordinateGesture(if(reverse)b else a,if(reverse)a else b,line.dragMs,
            "BONUS kéo ${if(reverse) "B→A" else "A→B"} lượt ${t.passes+1}") {ok->
            t.dragged()
            if(!ok)bonusSelected=false
            nextAt=now()+500
        }
    }
    private fun navigate(key: String, expected: String) {
        pending = expected; until = now() + if (key == "ATTACK") 90000 else 25000
        tap(requireNotNull(config.anchor(key)).point, key)
    }
    private fun next(pixels: ByteBuffer) {
        oldScene = scene(pixels);nextScene=null;nextFrames=0;sawNextGone = false; phase = "NEXT"; until = now()+30000
        tap(requireNotNull(config.anchor("NEXT")).point, "Tiếp theo")
    }
    private fun resetUnit() { before = -1; initial = -1; used = 0; retry = 0; dragPass=0;pendingSpellCount=1; selectedAt = 0; sourceIndex=0; stableSlot = null; slotFrames = 0; until = now()+8000 }
    private var manualQueue:CoordinateQueue?=null
    private var selected=false
    private var selecting=false
    private var manualInFlight=false
    private fun mono()=android.os.SystemClock.elapsedRealtime()
    private fun deploy(pixels:ByteBuffer,preview:Boolean,active:Boolean) {
        if(!preview && !active) {if(now()>=until) recover(false);return}
        if(manualQueue==null) {checkpoint();manualQueue=CoordinateQueue(activeUnits)}
        pumpCoordinates()
    }
    private fun pumpCoordinates() {
        if(missedFrames>0)return
        if(!alive || remotePaused || remoteReobserve || busy || alignAfterReward || bonus?.needsScan==true || rewards.blocking || popupKey!=null || !GestureService.inGame || toolPausedAt!=0L || phase !in listOf("SELECT","DEPLOY")) return
        val q=manualQueue ?: return
        // A frame already requested may contain a modal. Inspect it before dispatch.
        if(capturePending && eventPrefs.getBoolean("rewards",false)){
            worker.removeCallbacks(recheckQueue)
            worker.postDelayed(recheckQueue,45)
            return
        }
        val skill=q.firstSkill()
        if(skill!=null && skill.due<=mono()) {
            q.consumeSkill(skill);selected=false
            coordinateGesture(skill.unit.source,null,0,"Kỹ năng ${skill.unit.name}; trễ=${mono()-skill.due} ms") {_->}
            return
        }
        if(now()<nextAt) {worker.postDelayed(::pumpCoordinates,minOf(nextAt-now(),skill?.let {(it.due-mono()).coerceAtLeast(1)} ?: Long.MAX_VALUE).coerceAtLeast(1));return}
        if(q.done) {
            // A reward may swallow even the final cast before its banner is visible.
            if(spellPhase && recentCast?.let {mono()-it.sent<1200}==true)return
            manualQueue=null;selected=false
            checkpoint();if(!spellPhase) {phase="SPELL_CAMERA";nextAt=now();report("Đã gửi hết thao tác đội hình và kỹ năng; chuyển camera phép")}
            else {phase="RESULT";until=now()+180000;report("Đã gửi hết thao tác phép; chờ kết quả")}
            persist();return
        }
        val drop=q.current ?: run {q.firstSkill()?.let {worker.postDelayed(::pumpCoordinates,(it.due-mono()).coerceAtLeast(1))};return}
        val cost=(if(selected) 0L else 45L+actionDelay(drop.unit.delay))+(if(drop.to==null) 45L else 650L+drop.unit.dragMs)+100
        if(q.shouldWait(mono(),cost)) {worker.postDelayed(::pumpCoordinates,(q.firstSkill()!!.due-mono()).coerceAtLeast(1));return}
        if(!selected) {
            selecting=true
            val source=drop.unit.source
            val actual=if(spellPhase)source.copy(x=source.x+(spellBar?.offset ?: 0)) else source
            coordinateGesture(actual,null,0,"Chọn ${drop.unit.name} cho lượt ${drop.ordinal} tại $actual") {ok->
                selecting=false
                if(ok) {selected=true;nextAt=now()+actionDelay(drop.unit.delay)}
                else {q.completed(mono(),false);selected=false}
            };return
        }
        // A popup can animate in during the selection delay. Allow the next
        // normal observation to resume this same drop instead of replaying it.
        if(spellPhase && eventPrefs.getBoolean("rewards",false) && now()-frameAt>150)return
        val badge=if(spellPhase && spellBar!=null)pixelBuffer?.let {spellBadge(it,drop)} else null
        val sent=mono()
        manualInFlight=true
        coordinateGesture(drop.point,drop.to,drop.unit.dragMs,"Gửi ${drop.unit.name} ${drop.ordinal}; giữ=${if(drop.to!=null) 650 else 0} kéo=${if(drop.to!=null) drop.unit.dragMs else 0} ms; điểm=${drop.point}") {ok->
            manualInFlight=false;q.completed(mono(),ok);selected=false
            recentCast=if(ok && badge!=null)Cast(drop,badge,sent) else null
            val wait=if(drop.unit.kind==2) drop.unit.targets.getOrNull(drop.ordinal-1)?.delay?.takeIf {it>0} ?: drop.unit.delay else drop.unit.delay
            nextAt=now()+actionDelay(wait)
        }
    }
    private val recheckQueue=Runnable { pumpCoordinates() }
    private fun coordinateGesture(from:ScriptPoint,to:ScriptPoint?,duration:Int,label:String,finished:(Boolean)->Unit) {
        lastGesture=JSONObject().put("from",from.json()).put("to",to?.json()).put("durationMs",duration).put("holdMs",if(to!=null)650 else 0);report(label);val token=beginGesture(10000L+duration+650)
        val callback:(Boolean)->Unit={ok->worker.post {
            if(!alive || token!=gestureToken) return@post
            busy=false;report("${if(ok) "Android hoàn tất" else "Bỏ thao tác bị ngắt"}: $label")
            if(!ok)diagnostic("Cử chỉ bị ngắt: $label")
            finished(ok);persist()
            if(!ok && !GestureService.inGame && !GestureService.inTool && !GestureService.toolVisible) recover(true)
            else worker.post(::pumpCoordinates)
        }}
        val valid={alive && token==gestureToken}
        if(to==null) GestureService.tap(from.x.toFloat(),from.y.toFloat(),valid,callback)
        else GestureService.holdAndDrag(from.x.toFloat(),from.y.toFloat(),to.x.toFloat(),to.y.toFloat(),duration,valid,callback)
    }
    companion object {
        @Volatile var current: ScriptRunner? = null
        @Volatile var status = "Chưa chạy kịch bản điểm chạm"
        fun start(context: Context, config: ScriptConfig, limit: Int, limits: IntArray, resume: Boolean = false, restore:Boolean=false,
            restartGame:Boolean=false,restartAllowed:()->Boolean={RemoteHub.desired()==RemoteDesired.RUNNING},restarted:(String?)->Unit={}) {
            check(current == null)
            RemoteHub.init(context);check(!AppUpdater.blocksRun(context)){"Application update pending"};if(!restore)RemoteHub.localStart()
            val runner=ScriptRunner(context.applicationContext, ScriptConfig(context.applicationContext,config.profileId), limit, limits.copyOf(), resume,deferOpen=restartGame)
            current=runner
            if(restartGame||runner.restartPending)runner.remoteRestart(restartAllowed,restarted)
        }
    }
}
