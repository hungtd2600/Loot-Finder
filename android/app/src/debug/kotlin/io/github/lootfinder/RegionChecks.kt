package io.github.lootfinder
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import java.io.File
/** Opt-in Android touch regression check; operates only on a synthetic image. */
internal object RegionChecks {
 fun run(activity:Activity) {
  val request=File(activity.filesDir,"region-check.request");if(!request.exists()) return;request.delete()
  val result=runCatching {
   val bitmap=Bitmap.createBitmap(2400,1080,Bitmap.Config.ARGB_8888)
   try {
    val host=FrameLayout(activity)
    val view=CalibrationImage(activity,bitmap,5,overlayLabels=listOf("Vàng","Tiên dược","Dầu đen","Tiếp theo","Cảnh"))
    host.addView(view,FrameLayout.LayoutParams(1200,540))
    host.measure(View.MeasureSpec.makeMeasureSpec(1200,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(540,View.MeasureSpec.EXACTLY));host.layout(0,0,1200,540)
    fun event(action:Int,x:Float,y:Float) {val e=MotionEvent.obtain(0,100,action,x,y,0);view.onTouchEvent(e);e.recycle()}
    fun drag(x:Float,y:Float,toX:Float,toY:Float) {event(0,x,y);event(2,toX,toY);event(1,toX,toY)}
    drag(100f,100f,250f,160f);check(view.areas[0]==Rect(200,200,500,320)) {"Labeled region not created: ${view.areas[0]}"}
    drag(250f,160f,300f,180f);check(view.areas[0]==Rect(200,200,600,360)) {"Corner resize failed: ${view.areas[0]}"}
    drag(200f,140f,220f,160f);check(view.areas[0]==Rect(240,240,640,400)) {"Move failed: ${view.areas[0]}"}
    view.select(1);drag(400f,200f,500f,250f);check(view.areas[1]==Rect(800,400,1000,500))
    check(view.areas[0]==Rect(240,240,640,400))
    view.zoomBy(2f);view.select(2);drag(600f,270f,700f,320f)
    check(view.areas[2]==Rect(1200,540,1300,590)) {"Zoom mapping failed: ${view.areas[2]}"}
    var point=false;view.onPoint={point=true};event(0,600f,270f);event(1,600f,270f);check(point)
    "PASS labeled rectangle drawing, corner resize, move, independent regions, zoom mapping, point mode"
   } finally {bitmap.recycle()}
  }
  File(activity.filesDir,"region-check.result").writeText(result.getOrElse {"FAIL ${it.stackTraceToString()}"})
 }
}
