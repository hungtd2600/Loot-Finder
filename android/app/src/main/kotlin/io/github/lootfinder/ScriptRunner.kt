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
internal class ScriptRunner(private val context: Context, private val config: ScriptConfig,
    private val limit: Int, private val limits: IntArray, resume: Boolean = false) {
    private val thread = HandlerThread("ScriptRunner").apply { start() }
    private val worker = Handler(thread.looper)
    private val store = context.getSharedPreferences("script_session", Context.MODE_PRIVATE)
    private val sessionId = if(resume) store.getString("session_id",null) ?: java.util.UUID.randomUUID().toString() else java.util.UUID.randomUUID().toString()
    private var house = if(resume) store.getInt("house",0) else 0
    private val profile = requireNotNull(ResourceProfile.read(context, config.size))
    private val card = requireNotNull(DeviceCalibration(context, config.size).region(Marker.CARD)).bounds.toNativeBounds()
    @Volatile private var alive = true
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
    private var previousLoot: List<Int>? = null
    private var stableLoot = 0
    private var unit = 0
    private var before = -1
    private var initial = -1
    private var used = 0
    private var retry = 0
    private var dragPass = 0
    private var group: DeploymentBatch? = null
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
    private val army = config.units.filter { it.kind != 2 }
    private val spells = config.units.filter { it.kind == 2 }
    private val useSpeed=RunSettings(context,config.profileId).useSpeed
    private val actionSpeed = DeviceActionSpeed(context,config.size).percent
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
        if (resume) { phase = "RECOVER"; until = maxOf(now() + 120000, store.getLong("until", 0)) }
        store.edit().putBoolean("running", true).putString("profile", config.profileId)
            .putInt("limit", limit).putString("limits", limits.joinToString(",")).commit()
        report("Bắt đầu ${config.profileId}; ngưỡng=${limits.joinToString()}; số trận=$limit; tiếp tục=$resume")
        report("Tốc độ triển khai thiết bị=$actionSpeed%; không đổi thời gian giữ/kéo hoặc chờ camera")
        persist()
        GestureService.sampleButton({ stop() }, { report("Không hiện được nút Dừng nổi") }, "Dừng Loot Finder")
        if(phase=="RECOVER") GestureService.home {alive && phase=="RECOVER"} else openGame()
        worker.postDelayed(::capture, 1200)
    }
    private fun now() = System.currentTimeMillis()
    private fun report(message: String) {
        status = message
        Log.i("LootScript", message)
        if (logFile.length() > 2_000_000) logFile.writeText("")
        logFile.appendText("${now()} session=$sessionId house=$house phase=$phase battle=$complete unit=$unit $message\n")
    }
    private fun persist() {
        store.edit().putBoolean("running", alive).putString("phase", phase).putLong("until", until)
            .putString("session_id",sessionId).putInt("house",house)
            .putInt("complete", complete).putInt("failures", failures).putInt("unit", unit)
            .putInt("used", used).putBoolean("engaged", engaged).commit()
    }
    fun stop(message: String = "Đã dừng phiên.", resumable: Boolean = false) {
        alive = false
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
        }
    }
    private fun diagnostic(reason: String, slotUnit: ScriptUnit? = null) {
        report(reason)
        lastBitmap?.let { image ->
            val file = File(directory, "${now()}-${phase.lowercase()}.png")
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if(deploying) (slotUnit ?: activeUnits.getOrNull(unit))?.let {u ->
                val source=(listOf(u.source)+u.sources).getOrElse(sourceIndex) {u.source}
                val x=(source.x-80).coerceIn(0,image.width-1);val y=(source.y-100).coerceIn(0,image.height-1)
                val crop=Bitmap.createBitmap(image,x,y,min(160,image.width-x),min(190,image.height-y))
                File(directory,"${file.nameWithoutExtension}-slot.png").outputStream().use {crop.compress(Bitmap.CompressFormat.PNG,100,it)}
                crop.recycle()
            }
            directory.listFiles { f -> f.extension == "png" }?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() }
        }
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
        if(phase=="GROUP_SEND") {group?.sent(now());phase="GROUP_VERIFY"}
        report("Tạm giữ thao tác khi mở Loot Finder; giữ phiên và chờ quay lại game")
    }
    private fun capture() {
        if (!alive) return
        if((GestureService.toolVisible || GestureService.inTool) && !GestureService.inGame) {
            pauseForTool()
            worker.postDelayed(::capture,650);return
        }
        if(toolPausedAt!=0L) {
            if(!GestureService.inGame) {worker.postDelayed(::capture,650);return}
            val elapsed=now()-toolPausedAt;until+=elapsed;group?.defer(elapsed);nextAt=now()+650
            if(abilityObserveUntil>0) abilityObserveUntil+=elapsed
            toolPausedAt=0;outsideSince=0;GestureService.toolVisible=false
            report("Quay lại game: đọc lại trạng thái và số thực tế trước thao tác tiếp")
        } else if(GestureService.inGame) GestureService.toolVisible=false
        if(phase=="RECOVER") {
            if(now()>=until) {phase="NAV";until=now()+90000;zoomed=false;openGame();persist()}
            worker.postDelayed(::capture,1000);return
        }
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
                diagnostic("Hết thời hạn 15 giây chờ ảnh chụp");recover(false)
            }
            worker.postDelayed(::capture,captureInterval);return
        }
        capturePending=true;captureDeadline=now()+15000
        val token=++captureToken
        GestureService.snapshot { bitmap, error -> worker.post {
            if(token!=captureToken) {bitmap?.recycle();return@post}
            capturePending=false
            if (!alive) { bitmap?.recycle(); return@post }
            try {
                if (bitmap == null) {
                    diagnostic("Không chụp được ảnh: $error")
                    stop("Cần kiểm tra quyền chụp qua trợ năng: $error")
                } else {
                    lastBitmap?.recycle(); lastBitmap = bitmap
                    if (now() >= nextAt) observe(bitmap)
                }
            } catch (e: Exception) {
                Log.e("LootScript", "Observation failed", e)
                diagnostic("Lỗi xử lý ${e.message}"); recover(false)
            }
        } }
        if(alive) worker.postDelayed(::capture,captureInterval)
    }
    private fun beginGesture(timeoutMs: Long = 10000): Long {busy=true;gestureDeadline=now()+timeoutMs;return ++gestureToken}
    private fun tap(point: ScriptPoint, label: String, delay: Int = 650) {
        if (!alive || busy) return
        report("Chạm $label (${point.x},${point.y})")
        val token=beginGesture()
        GestureService.tap(point.x.toFloat(), point.y.toFloat(), { alive && token==gestureToken }) { success -> worker.post {
            if(token!=gestureToken || !alive) {if(alive) report("Bỏ callback cử chỉ cũ sau phục hồi");return@post}
            busy = false; nextAt = now() + actionDelay(delay)
            if(deploying) until=maxOf(until,nextAt+4000)
            if (!success && alive) recover(false)
        } }
        persist()
    }
    private fun move(from: ScriptPoint, to: ScriptPoint, label: String, next: String) {
        phase = next; until = now() + 30000;val token=beginGesture()
        report("$label $from → $to")
        GestureService.move(from.x.toFloat(), from.y.toFloat(), to.x.toFloat(), to.y.toFloat(), false, { alive && token==gestureToken }) { ok -> worker.post {
            if(token!=gestureToken || !alive) {if(alive) report("Bỏ callback cử chỉ cũ sau phục hồi");return@post}
            busy = false; nextAt = now() + config.settle
            if (!ok && alive) recover(false)
        } }
        persist()
    }
    private fun dragTroops(u: ScriptUnit, count: Int, goal: Int) {
        val a=requireNotNull(u.a);val b=requireNotNull(u.b)
        val reverse=dragPass % 2 == 1
        val from=if(reverse) b else a;val to=if(reverse) a else b
        before=count;phase="VERIFY";slotFrames=0;stableSlot=null
        dragPass++
        report("Giữ kéo ${u.name} lượt $dragPass ${if(reverse) "B→A" else "A→B"}: $from → $to; giữ=650 ms; kéo=${u.dragMs} ms; trước=$count; đã dùng=$used/$goal")
        val token=beginGesture(u.dragMs.toLong()+10650)
        GestureService.holdAndDrag(from.x.toFloat(),from.y.toFloat(),to.x.toFloat(),to.y.toFloat(),u.dragMs,
            {alive && token==gestureToken}) {ok -> worker.post {
                if(token!=gestureToken || !alive) {if(alive) report("Bỏ callback kéo cũ sau phục hồi");return@post}
                busy=false;nextAt=now()+actionDelay(u.delay);until=nextAt+4000
                if(!ok) recover(false)
            } }
        persist()
    }
    private fun sendBatch(actions: List<BatchAction>, finished: () -> Unit) {
        require(actions.isNotEmpty())
        val timeout=10000+actions.sumOf { (if(it.to==null) 45L else 650L+it.dragMs)+actionDelay(it.delay) }
        val token=beginGesture(timeout)
        fun send(index: Int) {
            if(!alive || token!=gestureToken) return
            val action=actions[index]
            report("Nhóm ${index+1}/${actions.size}: ${action.label} (${action.point.x},${action.point.y})")
            val callback: (Boolean)->Unit = {ok -> worker.post {
                if(!alive || token!=gestureToken) {if(alive) report("Bỏ callback nhóm cũ sau phục hồi");return@post}
                if(!ok || index==actions.lastIndex) {
                    if(!ok) report("Cử chỉ nhóm bị ngắt; đọc số thực tế trước khi bổ sung")
                    busy=false;nextAt=now();until=now()+4000;finished();persist()
                } else worker.postDelayed({send(index+1)},actionDelay(action.delay))
            } }
            val valid={alive && token==gestureToken}
            if(action.to==null) GestureService.tap(action.point.x.toFloat(),action.point.y.toFloat(),valid,callback)
            else GestureService.holdAndDrag(action.point.x.toFloat(),action.point.y.toFloat(),action.to.x.toFloat(),action.to.y.toFloat(),action.dragMs,valid,callback)
        }
        send(0);persist()
    }
    private fun observeGroup(pixels: ByteBuffer, batch: DeploymentBatch) {
        val states=batch.units.map {slot(pixels,it)}
        val actions=batch.observe(states,now())
        batch.notes.forEach {note ->if(note.error) diagnostic(note.text,note.unit) else report(note.text)}
        batch.notes.clear()
        if(batch.done) {
            report("Đã xử lý nhóm ${batch.units.joinToString {it.name}}; kết quả từng ô đã ghi riêng")
            unit+=batch.units.size;group=null;phase="SELECT";resetUnit();persist();return
        }
        if(actions!=null) {
            batch.units.forEachIndexed {i,u ->if(states[i]?.get(4)==1) {
                ScriptLibrary(context,config.size).seen(u,now())

            } }
            phase="GROUP_SEND"
            sendBatch(actions) {batch.sent(now());phase="GROUP_VERIFY"}
        }
    }
    private fun recover(known: Boolean) {
        if (!alive || phase=="RECOVER") return
        if(!known && failures>=3) {
            diagnostic("Không phục hồi được sau 3 lần thử")
            stop("Đã thử phục hồi 3 lần; cần kiểm tra ảnh và log.");return
        }
        if (!known) failures++
        diagnostic("Phục hồi: known=$known, lần=$failures, chờ 120 giây; bỏ tiến độ triển khai trận cũ")
        phase = "RECOVER"; pending = null; until = now() + 120000
        gestureToken++;busy=false;captureToken++;capturePending=false
        engaged = false; ownsBattle=false; resultSeen = false; previousLoot = null; stableLoot = 0
        abilityPending=null;abilityObserveUntil=0;blockedCandidate=""
        group=null;pendingSpellCount=1
        popupKey=null;popupFrames=0;popupTapped=false
        val recoveryToken=gestureToken
        val validRecovery={alive && phase=="RECOVER" && gestureToken==recoveryToken}
        if(known) GestureService.home(validRecovery) else GestureService.closeGame(validRecovery) {closed ->
            worker.post {if(alive) report("Khởi động lại qua Cài đặt Android: đã buộc dừng=$closed")}
        }
        persist()
    }
    private fun matches(pixels: ByteBuffer, key: String): Boolean {
        val a = config.anchor(key) ?: return false
        return Native.findSample(pixels, config.size.x, config.size.y, stride,
            a.region.bounds.toNativeBounds(), card, a.model, if (key == "NEXT") 1 else 0) != null
    }
    private fun scene(pixels: ByteBuffer): ByteArray? = Native.sceneSignature(pixels, config.size.x,
        config.size.y, stride, profile.areas[4].toNativeBounds())
    private fun relation(before: ByteArray?, after: ByteArray?) = if(before!=null && after!=null) Native.compareScenes(before,after) else 0

    private fun observe(bitmap: Bitmap) {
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
        fun isScreen(key: String) = matches(pixels, key)
        val popup=config.anchors.firstOrNull {it.key.startsWith("POPUP_") && it.confirmed && isScreen(it.key)}
        if(popupKey!=null && popup?.key!=popupKey) {
            popupAbsentFrames++
            if(popupAbsentFrames<2) return
            val covered=now()-popupAt
            until+=covered;group?.defer(covered)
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
        if (phase != "RETURN" && !preview && isScreen("RETURN")) {
            resultSeen = true; phase = "RETURN"; until = now() + 45000
            tap(requireNotNull(config.anchor("RETURN")).point, "Về làng"); return
        }
        if (phase == "RETURN") {
            if (village) {
                if (resultSeen && engaged && ownsBattle) complete++
                else report("Trận trước/gián đoạn được ghi riêng, không tăng bộ đếm")
                report("Đã về làng; hoàn tất $complete/$limit")
                persist()
                if (limit > 0 && complete >= limit) { stop("Đã hoàn tất $complete trận và về làng."); return }
                phase = "NAV"; engaged = false; ownsBattle=false; resultSeen = false; failures = 0; zoomed = false
                pending = null; until = now() + 90000; persist()
            } else if (now() >= until) recover(false)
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
                    ownsBattle=true
                    group=null;unit = 0; spellPhase = false; speedUsed = false; ability = 0;abilityPending=null;abilityObserveUntil=0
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
        if (phase == "SPELL_CAMERA") {
            val x = config.size.x / 2; val y = config.size.y / 3
            move(ScriptPoint(x,y), ScriptPoint(x,(y+config.down).coerceAtMost(config.size.y*3/4)), "Camera phép xuống", "SELECT")
            spellPhase = true; unit = 0; resetUnit(); return
        }
        if (phase == "ABILITIES") {
            val heroes = army.filter { it.kind == 1 }
            abilityPending?.let { hero ->
                val state=slot(pixels,hero)
                if(state?.get(3)==1) {report("Đã xác nhận kỹ năng ${hero.name}");abilityPending=null;ability++;abilityObserveUntil=0}
                else if(now()>=until) {diagnostic("Chưa xác nhận kỹ năng ${hero.name}: ${state?.toList()}",hero);abilityPending=null;ability++;abilityObserveUntil=0}
                return
            }
            if (ability < heroes.size) {
                val hero = heroes[ability]
                val state = slot(pixels, hero)
                if(abilityObserveUntil==0L) abilityObserveUntil=now()+6000
                if (state != null && state[2] == 1 && state[3] == 0) {
                    abilityPending=hero;until=now()+6000;tap(hero.source, "Kỹ năng ${hero.name}")
                } else if(state?.get(3)==1) {report("Kỹ năng ${hero.name} đã dùng");ability++;abilityObserveUntil=0}
                else if(now()>=abilityObserveUntil) {diagnostic("Bỏ kỹ năng ${hero.name}: ${state?.toList()}",hero);ability++;abilityObserveUntil=0}
            } else { phase = "SPELL_CAMERA"; nextAt = now() + 650 }
            return
        }
        if (phase == "RESULT") {
            if(village) {
                if(engaged || ownsBattle) recover(true)
                else {phase="NAV";pending=null;zoomed=false;until=now()+90000;report("Đã ở làng sau trận cũ; tiếp tục tìm trận mới, không tăng bộ đếm");persist()}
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
    private fun navigate(key: String, expected: String) {
        pending = expected; until = now() + if (key == "ATTACK") 90000 else 25000
        tap(requireNotNull(config.anchor(key)).point, key)
    }
    private fun next(pixels: ByteBuffer) {
        oldScene = scene(pixels);nextScene=null;nextFrames=0;sawNextGone = false; phase = "NEXT"; until = now()+30000
        tap(requireNotNull(config.anchor("NEXT")).point, "Tiếp theo")
    }
    private fun resetUnit() { before = -1; initial = -1; used = 0; retry = 0; dragPass=0;pendingSpellCount=1; selectedAt = 0; sourceIndex=0; stableSlot = null; slotFrames = 0; until = now()+8000 }
    private fun slot(pixels: ByteBuffer, u: ScriptUnit, source: ScriptPoint=u.source) = Native.readSlot(pixels, config.size.x, config.size.y,
        stride, card, source.x, u.model, u.kind, profile.digits)
    private fun advance(reason: String) {
        report(reason); unit++; phase = "SELECT"; resetUnit(); persist()
    }
    private fun deploy(pixels: ByteBuffer, preview: Boolean, active: Boolean) {
        if (!preview && !active) { if (now() >= until) recover(false); return }
        group?.let {observeGroup(pixels,it);return}
        if (unit >= activeUnits.size) {
            if (!spellPhase) { phase = "ABILITIES"; nextAt = now()+3000; report("Đã xử lý đội hình; đợi 3 giây trước kỹ năng") }
            else {
                if (!engaged && preview) { diagnostic("Không ô nào triển khai thành công"); next(pixels); return }
                phase = "RESULT"; until = now()+180000; report("Đã xử lý phép; chờ kết quả tối đa 3 phút")
            }
            persist(); return
        }
        val u = activeUnits[unit]
        if(!spellPhase && phase=="SELECT" && selectedAt==0L && DeploymentBatch.eligible(u)) {
            val members=activeUnits.drop(unit).takeWhile(DeploymentBatch::eligible).take(4)
            group=DeploymentBatch(members,now());phase="GROUP_READ"
            report("Chuẩn bị xác nhận nhóm: ${members.joinToString {it.name}}")
            observeGroup(pixels,requireNotNull(group));return
        }
        val sources=if(u.kind==2) listOf(u.source)+u.sources else listOf(u.source)
        val source=sources[sourceIndex]
        val state = slot(pixels, u,source)
        if (phase == "SELECT" && selectedAt == 0L) {
            if (state == null || state[4] != 1) {
                if (now() >= until) { diagnostic("Không khớp ô ${u.name}: ${state?.toList()}"); advance("Bỏ ô ${u.name}") }
                return
            }

            ScriptLibrary(context,config.size).seen(u,now())
            selectedAt = now(); tap(source, "Chọn ${u.name} · ô ${sourceIndex+1}", u.delay); return
        }
        if (state == null) {
            if (now() >= until) { diagnostic("Không đọc được ô ${u.name}"); advance("Bỏ phần còn lại ${u.name}") }
            return
        }
        if (u.kind == 1 || u.kind == 3) {
            if (phase == "VERIFY") {
                if (state[1] == 1 || state[2] == 1) advance("Đã xác nhận ${u.name} xuống sân")
                else if (now() >= until) { diagnostic("Chưa xác nhận ${u.name} xuống sân"); advance("Bỏ ô ${u.name}") }
            } else {
                if (state[1] == 1 || state[2] == 1) { advance("${u.name} đã xuống sân"); return }
                phase = "VERIFY"; until = now()+6000; tap(requireNotNull(u.a), "Thả ${u.name}", u.delay)
            }
            return
        }
        val count = state[0]
        if (count < 0) {
            if (now() >= until) { diagnostic("Không đọc rõ số ${u.name}: ${state.toList()}"); advance("Bỏ phần còn lại ${u.name}") }
            return
        }
        val evidence=listOf(count,state[4])
        slotFrames = if (stableSlot == evidence) slotFrames+1 else 1
        stableSlot = evidence
        if (slotFrames < 2) {
            if(now()>=until) {diagnostic("Số ${u.name} không ổn định giữa các ảnh: ${state.toList()}");advance("Bỏ phần còn lại ${u.name}")}
            return
        }
        if (initial < 0) {
            val counts=sources.map {slot(pixels,u,it)?.get(0) ?: -1}
            if(counts.any {it<0}) {
                if(now()>=until) {diagnostic("Không đọc rõ các ô nguồn ${u.name}: $counts");advance("Bỏ loại ${u.name}")}
                return
            }
            initial=counts.sum()
        }
        val goal = min(initial, if (u.kind == 2) min(u.amount,u.targets.sumOf { it.amount }) else u.amount)
        if (phase == "VERIFY") {
            val dropped=ScriptRules.deployedCount(before,count)
            if(dropped==null) {
                if(now()>=until) {diagnostic("Số ${u.name} tăng bất thường: trước=$before còn=$count; không kéo tiếp");advance("Bỏ phần còn lại ${u.name}")}
                return
            }
            if (dropped > 0) {
                if(u.kind==2 && dropped>pendingSpellCount) {
                    diagnostic("${u.name}: giảm $dropped vượt lô $pendingSpellCount; bỏ phần còn lại để tránh thả nhầm")
                    advance("Bỏ phần còn lại ${u.name}");return
                }
                if(u.kind==2 && dropped<pendingSpellCount && now()<until) return
                used += dropped; report("${u.name}: trước=$before còn=$count lượt này=$dropped đã dùng=$used/$goal")
                if(u.kind==2 && dropped<pendingSpellCount) report("Lô ${u.name} thiếu ${pendingSpellCount-dropped}; bổ sung tại cùng điểm trước khi đi tiếp")
                if(u.kind==0 && used>goal) diagnostic("${u.name}: lượt kéo đã thả vượt mục tiêu ${used-goal} quân; dừng ô này")
                retry = 0; phase = "DEPLOY"; persist()
            } else if (now() < until) return
            else if (retry++ >= 1) {
                diagnostic("Số ${u.name} không giảm sau ${if(u.kind==0) "hai lượt kéo ngược chiều" else "hai lần chạm"}: trước=$before còn=$count"); advance("Bỏ phần còn lại ${u.name}"); return
            } else phase = "DEPLOY"
        }
        if(count==0 && used<goal && sourceIndex+1<sources.size) {
            sourceIndex++;selectedAt=0;before=-1;retry=0;slotFrames=0;stableSlot=null
            phase="SELECT";until=now()+8000;report("${u.name}: chuyển ô nguồn ${sourceIndex+1}, đã dùng $used/$goal");persist();return
        }
        if (used >= goal || count == 0) { advance("Hoàn tất ${u.name}: $used/$goal"); return }
        if(u.isLine) {dragTroops(u,count,goal);return}
        val batch=requireNotNull(ScriptRules.spellBatch(u.targets,used,count,goal-used))
        val target=batch.target.point
        pendingSpellCount=batch.count
        before = count; phase = "VERIFY"; until = now()+4000; slotFrames = 0; stableSlot = null
        val delay=batch.target.delay.takeIf {it>0} ?: u.delay
        report("Lô phép ${u.name}: $pendingSpellCount tại $target; trước=$count; đã dùng=$used/$goal")
        sendBatch(List(pendingSpellCount) {i ->BatchAction(target,"Thả ${u.name} ${used+i+1}/$goal",delay)}) {}
    }
    companion object {
        @Volatile var current: ScriptRunner? = null
        @Volatile var status = "Chưa chạy kịch bản điểm chạm"
        fun start(context: Context, config: ScriptConfig, limit: Int, limits: IntArray, resume: Boolean = false) {
            check(current == null)
            current = ScriptRunner(context.applicationContext, ScriptConfig(context.applicationContext,config.profileId), limit, limits.copyOf(), resume)
        }
    }
}
