package io.github.lootfinder

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.TextView

/** Only dismisses a nonsecure keyguard. No credential fields or simulated PIN input. */
class WakeActivity:Activity() {
    private val main=Handler(Looper.getMainLooper())
    private var requested=false
    private var requestGeneration=0L
    private fun result(error:String?) {if(requestGeneration==generation)complete(error)}
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        requestGeneration=generation
        setShowWhenLocked(true);setTurnScreenOn(true)
        setContentView(TextView(this).apply {text="Loot Finder · Đang bật màn hình…";setPadding(32,64,32,32)})
    }
    override fun onWindowFocusChanged(focus:Boolean) {
        super.onWindowFocusChanged(focus)
        if(!focus||requested)return
        requested=true
        fun poll() {
            if(requestGeneration!=generation||!valid()){finish();return}
            when(screenState(this)) {
                "AWAKE"->{result(null);finish()}
                "MANUAL_UNLOCK_REQUIRED"->{result("Thiết bị có khóa bảo mật; cần mở khóa thủ công");finish()}
                else->main.postDelayed({poll()},200)
            }
        }
        if(screenState(this)=="MANUAL_UNLOCK_REQUIRED") {result("Cần mở khóa thủ công");finish();return}
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this,object:KeyguardManager.KeyguardDismissCallback(){
            override fun onDismissError(){result("Android không cho bỏ màn khóa");finish()}
            override fun onDismissCancelled(){result("Đã hủy bật màn hình");finish()}
        })
        poll()
    }
    override fun onDestroy(){main.removeCallbacksAndMessages(null);super.onDestroy()}
    companion object {
        private val main=Handler(Looper.getMainLooper())
        private var pending:((String?)->Unit)?=null
        private var permitted:(()->Boolean)?=null
        private var generation=0L
        fun screenState(context:Context):String {
            val key=context.getSystemService(KeyguardManager::class.java)
            return ScreenPolicy.state(context.getSystemService(PowerManager::class.java).isInteractive,key.isKeyguardLocked,key.isDeviceSecure||key.isKeyguardSecure)
        }
        private fun valid()=pending!=null&&permitted?.invoke()==true
        private fun complete(error:String?) {val done=pending;pending=null;permitted=null;done?.invoke(error)}
        fun ensure(context:Context,allowed:()->Boolean,done:(String?)->Unit) {main.post {
            if(!allowed()){done("Đã có yêu cầu mới hơn");return@post}
            if(pending!=null&&!valid())complete("Đã có yêu cầu mới hơn")
            if(pending!=null){done("Đang xử lý một yêu cầu bật màn hình khác");return@post}
            when(screenState(context)) {
                "AWAKE"->{done(null);return@post}
                "MANUAL_UNLOCK_REQUIRED"->{done("Cần mở khóa thủ công");return@post}
            }
            pending=done;permitted=allowed;val token=++generation
            runCatching {GestureService.openWakeActivity()}.onFailure {complete("Không mở được màn đánh thức: ${it.message}")}
            main.postDelayed({if(generation==token&&pending!=null)complete("Hết 12 giây chờ bật màn hình")},12000)
        }}
    }
}
