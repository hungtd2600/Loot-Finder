package io.github.lootfinder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

class GestureService : AccessibilityService() {
    private var sampleButton: android.view.View? = null
    override fun onServiceConnected() {
        active = this
        RemoteHub.init(this)
        RemoteKeepAlive.start(this)
        main.postDelayed({
            val session=getSharedPreferences("script_session",MODE_PRIVATE)
            if(session.getBoolean("running",false) && ScriptRunner.current==null && RemoteHub.canRestore()) {
                runCatching {
                    val config=ScriptConfig(this,requireNotNull(session.getString("profile",null)))
                    if(config.missing().isEmpty()) WakeActivity.ensure(this,{
                        ScriptRunner.current==null&&RemoteHub.canRestore()&&session.getBoolean("running",false)
                    }) {error ->
                        if(error!=null)android.util.Log.w("LootScript","Không bật màn hình để khôi phục: $error")
                        else runCatching {
                            if(ScriptRunner.current==null&&RemoteHub.canRestore())ScriptRunner.start(this,config,session.getInt("limit",1),
                                session.getString("limits","")!!.split(',').map(String::toInt).toIntArray(),true,restore=true)
                        }.onFailure {android.util.Log.e("LootScript","Không khôi phục được phiên",it)}
                    }
                }.onFailure {android.util.Log.e("LootScript","Không khôi phục được phiên",it)}
            }
        },1500)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        ScriptRunner.current?.stop("Trợ năng ngắt; đã lưu phiên chờ tiếp tục.",resumable=true)
        removeSampleButton()
        if (active === this) {
            active = null
        }
        super.onDestroy()
    }

    private fun removeSampleButton() {
        val button = sampleButton ?: return
        sampleButton = null
        getSystemService(android.view.WindowManager::class.java).removeViewImmediate(button)
    }

    private fun foregroundPackage(): String? {
        // The previous window-state event can arrive before the focused window has changed.
        val focused = windows.firstOrNull { it.isFocused }
        val root = if (focused != null) focused.root else rootInActiveWindow
        return root?.packageName?.toString()
    }
    private fun isGameWindow() = foregroundPackage()==GAME

    companion object {
        const val GAME = "com.supercell.clashofclans"
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var active: GestureService? = null
        val inGame: Boolean get() = active?.isGameWindow() == true
        val inTool: Boolean get() = active?.foregroundPackage()=="io.github.lootfinder"

        @Volatile var toolVisible=false
        val connected: Boolean get() = active != null
        fun disabled(c:android.content.Context):Boolean = !connected && runCatching {
            val own=android.content.ComponentName(c,GestureService::class.java)
            val settings=android.provider.Settings.Secure.getString(c.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            settings?.split(':')?.none {android.content.ComponentName.unflattenFromString(it)==own} == true
        }.getOrDefault(false)
        fun unavailable(c:android.content.Context?)=if(c!=null && disabled(c)) "Cần bật Trợ năng Loot Finder" else "Đang chờ Android kết nối dịch vụ trợ năng"
        fun openSystemActivity(intent:android.content.Intent) {checkNotNull(active){"Accessibility required"}.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))}
        fun openWakeActivity() {
            val service=checkNotNull(active){"Cần bật Trợ năng"}
            service.startActivity(android.content.Intent(service,WakeActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        val reloadMessage: String? get() {
            val root=active?.rootInActiveWindow ?: return null
            if(root.packageName?.toString()!=GAME) return null
            val reload=listOf("Tải lại trò chơi","Reload","Reload game").any {label ->
                root.findAccessibilityNodeInfosByText(label).any {
                    it.text?.toString()?.equals(label,ignoreCase=true)==true && it.className?.toString()?.contains("Button")==true
                }
            }
            if(!reload) return null
            return listOf("không hoạt động","ngắt kết nối","mất kết nối","Disconnected","Connection lost")
                .firstNotNullOfOrNull {text -> root.findAccessibilityNodeInfosByText(text).firstOrNull()?.text?.toString()}
                ?: "Game yêu cầu tải lại"
        }

        fun home(valid: () -> Boolean = {true}) { main.post { if(valid()) active?.performGlobalAction(GLOBAL_ACTION_HOME) } }

        /** Public Android settings UI; no root, ADB or hidden process-kill API. */
        fun closeGame(valid: () -> Boolean, done: (Boolean) -> Unit) {
            main.post {
                if(!valid()) return@post done(false)
                val service=active ?: return@post done(false)
                if(runCatching {service.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:$GAME")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))}.isFailure) {
                    done(false);return@post
                }
                val flow=ForceStopFlow()
                val deadline=SystemClock.uptimeMillis()+8000
                fun finish(closed:Boolean) {
                    if(valid())service.performGlobalAction(GLOBAL_ACTION_HOME)
                    // Do not enqueue Home after the caller has already launched the game.
                    main.postDelayed({done(closed&&valid())},400)
                }
                fun target(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo {
                    var current: android.view.accessibility.AccessibilityNodeInfo?=node
                    repeat(5) {
                        val candidate=current ?: return node
                        if(!candidate.isEnabled||candidate.isClickable)return candidate
                        current=candidate.parent
                    }
                    return node
                }
                fun poll() {
                    if(!valid()) {done(false);return}
                    val root=service.rootInActiveWindow
                    val settings=root?.packageName?.toString()?.contains("settings")==true
                    if(settings) {
                        val gameDetails=root.findAccessibilityNodeInfosByText("Clash of Clans").any {it.text?.toString()?.equals("Clash of Clans",ignoreCase=true)==true}
                        val stopLabels=listOf("Buộc dừng","Force stop")
                        val stop=stopLabels.flatMap {root.findAccessibilityNodeInfosByText(it)}
                            .firstOrNull {node->stopLabels.any {it.equals(node.text?.toString(),ignoreCase=true)}}?.let(::target)
                        val confirm=root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull {it.isEnabled&&it.isClickable}
                        when(flow.observe(gameDetails,stop?.isEnabled,confirm!=null)) {
                            ForceStopFlow.Action.STOP->if(stop?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)!=true){finish(false);return}
                            ForceStopFlow.Action.CONFIRM->if(confirm?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)!=true){finish(false);return}
                            ForceStopFlow.Action.DONE->{finish(true);return}
                            ForceStopFlow.Action.WAIT->Unit
                        }
                    }
                    if(SystemClock.uptimeMillis()>=deadline) finish(false) else main.postDelayed({poll()},400)
                }
                main.postDelayed({poll()},700)
            }
        }

        private val screenshotWaiters=mutableListOf<(android.graphics.Bitmap?,String?)->Unit>()
        private var screenshotBusy=false
        private var screenshotNext=0L
        fun snapshot(done:(android.graphics.Bitmap?,String?)->Unit) {main.post {
            screenshotWaiters.add(done);drainScreenshots()
        }}
        private fun drainScreenshots() {
            if(screenshotBusy||screenshotWaiters.isEmpty())return
            val wait=screenshotNext-SystemClock.uptimeMillis()
            if(wait>0){main.postDelayed({drainScreenshots()},wait);return}
            val callbacks=screenshotWaiters.toList();screenshotWaiters.clear();screenshotBusy=true
            screenshotNext=SystemClock.uptimeMillis()+400
            var completed=false
            var timeout:Runnable?=null
            fun finish(bitmap:android.graphics.Bitmap?,error:String?) {
                if(completed){bitmap?.recycle();return}
                completed=true;timeout?.let {main.removeCallbacks(it)}
                screenshotBusy=false
                callbacks.forEachIndexed {index,callback ->
                    val owned=if(index==callbacks.lastIndex)bitmap else bitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                    runCatching {callback(owned,error)}.onFailure {owned?.recycle();android.util.Log.e("LootRemote","Screenshot consumer failed",it)}
                }
                drainScreenshots()
            }
            timeout=Runnable {android.util.Log.w("LootRemote","Screenshot callback timeout");finish(null,"Android không trả ảnh trong 6 giây")}
            main.postDelayed(timeout,6000)
            rawSnapshot {bitmap,error -> finish(bitmap,error)}
        }
        private fun rawSnapshot(done: (android.graphics.Bitmap?, String?) -> Unit) {
            main.post {
                val service = active
                if (service == null || android.os.Build.VERSION.SDK_INT < 30) {
                    done(null, "Cần Android 11+ và dịch vụ trợ năng"); return@post
                }
                PopupReplay.showPending(service)
                service.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, service.mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            val buffer = result.hardwareBuffer
                            try {
                                val hardware = android.graphics.Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                val bitmap = hardware?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                hardware?.recycle()
                                done(bitmap, if (bitmap == null) "Ảnh trống" else null)
                            } finally { buffer.close() }
                        }
                        override fun onFailure(errorCode: Int) { done(null, "Android screenshot error $errorCode") }
                    })
            }
        }

        fun sampleButton(capture: () -> Unit, failed: () -> Unit, label: String = "Lấy mẫu") {
            main.post {
                val service = active ?: return@post failed()
                try {
                    service.removeSampleButton()
                    val button = android.widget.Button(service).apply {
                        text = label
                        setOnClickListener {
                            isEnabled = false
                            service.removeSampleButton()
                            capture()
                        }
                    }
                    val params = android.view.WindowManager.LayoutParams(
                        -2, -2, android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                        android.graphics.PixelFormat.TRANSLUCENT,
                    ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL }
                    service.getSystemService(android.view.WindowManager::class.java).addView(button, params)
                    service.sampleButton = button
                } catch (_: RuntimeException) {
                    failed()
                }
            }
        }

        fun hideSampleButton() { main.post { active?.removeSampleButton() } }

        fun openSample(imageId: String) {
            main.post {
                val service = active ?: return@post
                runCatching {
                    service.startActivity(android.content.Intent(service, ScriptActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("image", imageId))
                }
            }
        }

        fun tap(x: Float, y: Float, valid: () -> Boolean, done: (Boolean) -> Unit) {
            val path = Path().apply { moveTo(x, y) }
            dispatch(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 45))
                .build(), valid, done)
        }

        fun swipe(x:Float,y:Float,toX:Float,toY:Float,duration:Int,valid:()->Boolean,done:(Boolean)->Unit) {
            require(duration in 100..5000)
            val path=Path().apply {moveTo(x,y);lineTo(toX,toY)}
            dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,duration.toLong())).build(),valid,done)
        }
        fun back(valid:()->Boolean,done:(Boolean)->Unit) {main.post {done(valid()&&inGame&&active?.performGlobalAction(GLOBAL_ACTION_BACK)==true)}}
        fun manualBack(valid:()->Boolean,done:(Boolean)->Unit) {main.post {done(valid()&&active?.performGlobalAction(GLOBAL_ACTION_BACK)==true)}}
        fun volume(direction:Int,valid:()->Boolean,done:(Boolean)->Unit) {main.post {val service=active;if(!valid()||service==null){done(false)}else {service.getSystemService(android.media.AudioManager::class.java).adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,direction,android.media.AudioManager.FLAG_SHOW_UI);done(true)}}}
        fun manualHome(valid:()->Boolean,done:(Boolean)->Unit) {main.post {done(valid()&&active?.performGlobalAction(GLOBAL_ACTION_HOME)==true)}}
        fun manualGesture(kind:String,x:Float,y:Float,tx:Float,ty:Float,duration:Int,valid:()->Boolean,done:(Boolean)->Unit) {
            val builder=GestureDescription.Builder()
            when(kind) {
                "double" -> { val path=Path().apply {moveTo(x,y)};builder.addStroke(GestureDescription.StrokeDescription(path,0,45));builder.addStroke(GestureDescription.StrokeDescription(path,150,45)) }
                "hold" -> builder.addStroke(GestureDescription.StrokeDescription(Path().apply {moveTo(x,y)},0,duration.toLong()))
                "drag" -> {holdAndDrag(x,y,tx,ty,duration.coerceAtLeast(350),valid,done);return}
                "pinch","spread" -> {
                    val dx=tx-x;val dy=ty-y;val start=if(kind=="spread").25f else 1f;val end=if(kind=="spread")1f else .25f
                    builder.addStroke(GestureDescription.StrokeDescription(Path().apply {moveTo(x-dx*start,y-dy*start);lineTo(x-dx*end,y-dy*end)},0,duration.toLong()))
                    builder.addStroke(GestureDescription.StrokeDescription(Path().apply {moveTo(x+dx*start,y+dy*start);lineTo(x+dx*end,y+dy*end)},0,duration.toLong()))
                }
            }
            dispatch(builder.build(),valid,done)
        }
        fun systemAction(action:Int,valid:()->Boolean,done:(Boolean)->Unit) {main.post {done(valid()&&active?.performGlobalAction(action)==true)}}
        fun displayMatches(width:Int,height:Int):Boolean {val service=active?:return false;val size=android.graphics.Point();service.getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealSize(size);return size.x==width&&size.y==height}
        val focusToken:String? get()=active?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)?.let {"${it.windowId}:${it.hashCode()}:${it.viewIdResourceName}:${it.textSelectionStart}:${it.textSelectionEnd}"}
        fun text(value:String,insert:Boolean,enter:Boolean,expected:String?,valid:()->Boolean,done:(Boolean)->Unit) {main.post {
            val node=active?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
            if(!valid()||expected==null||expected!=focusToken||node?.isEditable!=true){android.util.Log.i("LootRemote","Text rejected editable=${node?.isEditable} focused=${focusToken!=null} same=${expected==focusToken}");done(false);return@post}
            if(enter){done(android.os.Build.VERSION.SDK_INT>=30&&node.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id));return@post}
            val old=node.text?.toString()?:"";val start=node.textSelectionStart;val end=node.textSelectionEnd
            if(insert&&(start !in 0..old.length||end !in start..old.length)){done(false);return@post}
            if(insert&&android.os.Build.VERSION.SDK_INT>=33){val connection=active?.inputMethod?.currentInputConnection;if(connection!=null){connection.commitText(value,1,null);done(true);return@post}}
            val text=if(insert)old.substring(0,start)+value+old.substring(end)else value
            done(node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply {putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)}))
        }}
        fun pinch(width: Int, height: Int, valid: () -> Boolean, done: (Boolean) -> Unit) {
            val y = height * 0.48f
            val left = Path().apply {
                moveTo(width * 0.24f, y)
                lineTo(width * 0.46f, y)
            }
            val right = Path().apply {
                moveTo(width * 0.76f, y)
                lineTo(width * 0.54f, y)
            }
            dispatch(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(left, 0, 500))
                .addStroke(GestureDescription.StrokeDescription(right, 0, 500))
                .build(), valid, done)
        }

        fun move(
            x: Float, y: Float, toX: Float, toY: Float, hold: Boolean,
            valid: () -> Boolean, done: (Boolean) -> Unit,
        ) {
            val path = Path().apply { moveTo(x, y); lineTo(toX, toY) }
            if (!hold) {
                dispatch(GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 450)).build(), valid, done)
                return
            }
            holdAndDrag(x,y,toX,toY,1650,valid,done)
        }

        fun holdAndDrag(
            x: Float, y: Float, toX: Float, toY: Float, durationMs: Int,
            valid: () -> Boolean, done: (Boolean) -> Unit,
        ) {
            require(durationMs in 350..10000)
            val path = Path().apply { moveTo(x, y); lineTo(toX, toY) }
            val startedAt = SystemClock.uptimeMillis()
            val press = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 650, true)
            dispatch(GestureDescription.Builder().addStroke(press).build(), valid) { completed ->
                if (!completed) {
                    done(false)
                } else {
                    // A stationary stroke may report completion as soon as its down event is sent.
                    main.postAtTime({
                        if (!valid()) {
                            done(false)
                        } else {
                            val drag = press.continueStroke(path, 0, durationMs.toLong(), false)
                            dispatch(GestureDescription.Builder().addStroke(drag).build(), valid, done)
                        }
                    }, startedAt + 650)
                }
            }
        }

        private fun dispatch(gesture: GestureDescription, valid: () -> Boolean, done: (Boolean) -> Unit) {
            main.post {
                val service = active
                if (service == null || !valid() || (!service.isGameWindow() && !RemoteManual.active())) {
                    done(false)
                    return@post
                }
                val dispatched = service.dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) = GestureCallbacks.deliver(service,done,true)
                    override fun onCancelled(gestureDescription: GestureDescription?) = GestureCallbacks.deliver(service,done,false)
                }, main)
                if (!dispatched) done(false)
            }
        }
    }
}
