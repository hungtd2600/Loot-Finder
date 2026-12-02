package io.github.lootfinder

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import java.io.File
import org.json.JSONObject

/** Debug integration harness, requested only through a private app file by ADB tests. */
internal object PopupReplay {
    fun showPending(service: AccessibilityService) {
        if(ScriptRunner.current?.waitingForResult!=true) return
        val request=File(service.filesDir,"popup-replay.request")
        if(!request.isFile) return
        runCatching {
            val data=JSONObject(request.readText());request.delete()
            val bitmap=SampleImages(service).open(data.getString("image")) ?: return
            val manager=service.getSystemService(WindowManager::class.java)
            val image=ImageView(service).apply {setImageBitmap(bitmap);scaleType=ImageView.ScaleType.FIT_XY;isClickable=true}
            var removed=false
            fun remove(dismissed: Boolean,x: Float=0f,y: Float=0f) {
                if(removed) return
                removed=true;manager.removeViewImmediate(image);bitmap.recycle()
                File(service.filesDir,"popup-replay.result").writeText(JSONObject().put("dismissed",dismissed)
                    .put("x",x).put("y",y).put("time",System.currentTimeMillis()).toString())
            }
            image.setOnTouchListener {_,event ->
                if(event.action==MotionEvent.ACTION_UP) {
                    if(kotlin.math.abs(event.x-data.getInt("x"))<90 && kotlin.math.abs(event.y-data.getInt("y"))<70) remove(true,event.x,event.y)
                    else if(event.y<90) {remove(false);ScriptRunner.current?.stop()}
                }
                true
            }
            val params=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.OPAQUE)
            if(android.os.Build.VERSION.SDK_INT>=30) params.setFitInsetsTypes(0)
            manager.addView(image,params)
            Handler(Looper.getMainLooper()).postDelayed({remove(false)},15000)
        }.onFailure {android.util.Log.e("LootScript","Popup replay failed",it)}
    }
}
