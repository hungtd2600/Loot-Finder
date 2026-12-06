package io.github.lootfinder

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import android.graphics.Color

/** Android owns installation confirmation; the updater never uninstalls or clears data. */
class UpdateActivity:Activity() {
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    private val main=Handler(Looper.getMainLooper())
    private lateinit var status:TextView
    private lateinit var download:Button
    private lateinit var install:Button
    private lateinit var check:Button
    private lateinit var cancel:Button
    private val refresh=object:Runnable {override fun run(){render();main.postDelayed(this,1000)}}
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState);RemoteHub.init(this)
        val content=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(24),dp(20),dp(24));setBackgroundColor(0xff101c2e.toInt())}
        fun label(value:String,size:Float=16f)=TextView(this).apply {text=value;textSize=size;setTextColor(Color.WHITE);setPadding(0,12,0,12)}
        fun button(value:String,action:()->Unit)=Button(this).apply {text=value;isAllCaps=false;minHeight=dp(48);setOnClickListener {action();render()};content.addView(this,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(8)})}
        content.addView(label("Cập nhật Loot Finder",24f))
        content.addView(label("Giữ nguyên hồ sơ, ảnh mẫu và kết nối web. Nếu đang farm, app chờ hết trận và về làng trước khi cài. Android có thể yêu cầu bạn xác nhận cập nhật."))
        status=label("");content.addView(status)
        check=button("Kiểm tra cập nhật"){AppUpdater.check(this)}
        download=button("Tải và kiểm tra APK"){AppUpdater.download(this)}
        install=button("Cài cập nhật / chờ về làng"){AppUpdater.requestInstall(this)}
        cancel=button("Hủy cập nhật, giữ phiên dừng"){AppUpdater.cancel(this)}
        button("Quay lại"){finish()}
        setContentView(ScrollView(this).apply {
            addView(content)
            if(android.os.Build.VERSION.SDK_INT>=30)setOnApplyWindowInsetsListener {view,insets->
                val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
            }else fitsSystemWindows=true
        })
    }
    override fun onResume(){super.onResume();GestureService.toolVisible=true;AppUpdater.continuePermission(this);main.post(refresh)}
    override fun onPause(){main.removeCallbacks(refresh);GestureService.toolVisible=false;super.onPause()}
    private fun render() {
        val s=AppUpdater.state(this)
        status.text="Đang cài: ${AppUpdater.version(this)}\nBản phát hành: ${AppUpdater.latest(this)}\n\n${AppUpdater.status(this)}"
        check.isEnabled=!AppUpdater.blocksRun(this)&&s !in setOf("CHECKING","DOWNLOADING")
        download.isEnabled=s in setOf("AVAILABLE","FAILED")&&AppUpdater.latest(this)!="Chưa kiểm tra"
        install.isEnabled=s=="VERIFIED"
        cancel.isEnabled=s in setOf("CHECKING","DOWNLOADING","WAIT_VILLAGE","AWAIT_PERMISSION","VERIFIED")
    }
}
