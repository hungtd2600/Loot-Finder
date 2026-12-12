package io.github.lootfinder

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.*
import java.nio.ByteBuffer

/** Image-first editor; all stored coordinates refer to original game pixels. */
class ScriptActivity : Activity() {
    private lateinit var config: ScriptConfig
    private val main = Handler(Looper.getMainLooper())
    private var route="home"
    private var imageRoute:String?=null
    private var imageIdRoute:String?=null
    private var formInputs=emptyList<EditText>()
    private var formBaseline=emptyList<String>()
    private var draftSave:(()->Unit)?=null
    private var imageView:CalibrationImage?=null
    private var imageBaseline=""
    private var restored:Bundle?=null
    private fun enter(value:String) {route=value;draftSave=null;imageView=null}
    private var editKey: String? = null
    private var bitmap: Bitmap? = null
    private val ink = 0xffe8eef5.toInt()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        GestureService.toolVisible=true
        if(android.os.Build.VERSION.SDK_INT>=33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {handleBack()}
        if (android.os.Build.VERSION.SDK_INT >= 30) window.decorView.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        window.decorView.requestApplyInsets()
        RegionChecks.run(this)
        DataChecks.run(this)
        RemoteChecks.run(this)
        config = ScriptConfig(this)
        RemoteHub.init(this)
        RemoteKeepAlive.start(this)
        restored=state
        if(state!=null) {
            editKey=state.getString("edit");imageRoute=state.getString("imageRoute");imageIdRoute=state.getString("imageId")
            render(state.getString("route","home"))
        } else handle(intent)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onResume() {
        super.onResume()
        GestureService.toolVisible=true
        if(::config.isInitialized && BattleProfiles(this).selected!=config.profileId) {
            config=ScriptConfig(this);home()
        }
    }
    override fun onPause() {super.onPause()}
    private fun render(value:String) {if(value=="minimize") {home();minimize();return};when {
        value=="home" -> home();value=="units" -> units();value=="anchors" -> anchors();value=="camera" -> camera()
        value=="profiles" -> profiles();value=="library" -> library();value=="transfers" -> transfers();value=="calibration" -> calibration()
        value=="remote" -> remote()
        value.startsWith("detail:") -> editUnit(value.substringAfter(':').toInt())
        value=="image" && imageRoute!=null && imageIdRoute!=null -> openImage(imageRoute!!,imageIdRoute!!)
        else -> home()
    } }
    private fun parentRoute():String=when {
        route.startsWith("detail:") -> "units"
        route=="image" -> imageRoute?.substringAfter(':')?.toIntOrNull()?.let {"detail:$it"} ?: when {imageRoute?.contains("anchor")==true -> "anchors";imageRoute=="newunit" -> "units";else -> "calibration"}
        else -> "home"
    }
    private fun dirty()=formInputs.map {it.text.toString()}!=formBaseline || (imageView?.areas?.toString()?.let {it!=imageBaseline} ?: false)
    private fun leave(target:String) {
        if(!dirty()) {render(target);return}
        AlertDialog.Builder(this).setTitle("Thay đổi chưa lưu").setMessage("Lưu trước khi quay lại?")
            .setPositiveButton("Lưu") {_,_->draftSave?.invoke();if(!dirty()) render(target)}
            .setNegativeButton("Bỏ thay đổi") {_,_->config=ScriptConfig(this,config.profileId);render(target)}
            .setNeutralButton("Ở lại",null).show()
    }
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("API 28–32 fallback; API 33+ uses the platform OnBackInvokedDispatcher")
    override fun onBackPressed() = handleBack()
    private fun handleBack() {
        if(route!="home") leave(parentRoute())
        else if(dirty()) leave("minimize") else minimize()
    }
    private fun minimize() {
        if(ScriptRunner.current!=null) packageManager.getLaunchIntentForPackage(GestureService.GAME)?.let {startActivity(it)}
        moveTaskToBack(true)
    }
    override fun onSaveInstanceState(state:Bundle) {
        state.putString("route",route);state.putString("edit",editKey);state.putString("imageRoute",imageRoute);state.putString("imageId",imageIdRoute)
        state.putStringArrayList("fields",ArrayList(formInputs.map {it.text.toString()}))
        state.putStringArrayList("baseline",ArrayList(formBaseline))
        imageView?.let {state.putString("areas",org.json.JSONArray(it.areas.map {r->r?.let {org.json.JSONArray(listOf(r.left,r.top,r.right,r.bottom))}}).toString());state.putString("areaBaseline",imageBaseline)}
        super.onSaveInstanceState(state)
    }
    private fun handle(intent: Intent) {
        intent.getStringExtra("edit")?.let { editKey = it }
        val image = intent.getStringExtra("image")
        if (image != null && editKey != null) openImage(requireNotNull(editKey), image) else home()
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(12),dp(16),dp(16)); setBackgroundColor(0xff0f1926.toInt()) }
    private fun label(text: String, size: Float = 16f) = TextView(this).apply { this.text = text; textSize = size; setTextColor(ink); setPadding(0,dp(6),0,dp(6)) }
    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text=text; isAllCaps=false; setTextColor(ink); minHeight=dp(48)
        background=android.graphics.drawable.GradientDrawable().apply {
            cornerRadius=dp(12).toFloat()
            setColor(when {text=="Bắt đầu tìm" -> 0xff176d60.toInt();text=="Dừng" -> 0xff662b37.toInt();else -> 0xff223249.toInt()})
            setStroke(dp(1),0xff354961.toInt())
        }
        setPadding(dp(12),dp(8),dp(12),dp(8))
        layoutParams=LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=dp(8)}
        setOnClickListener { action() }
        if(text.startsWith("Lưu")) draftSave={performClick()}
    }
    private fun field(label: String, value: Int, parent: LinearLayout) = EditText(this).apply {
        hint=label; setText(value.toString()); inputType=InputType.TYPE_CLASS_NUMBER; setTextColor(ink); setHintTextColor(0xff9baabd.toInt())
        parent.addView(this)
    }
    private fun show(view: View) {
        fun inputs(v:View):List<EditText> = if(v is EditText) listOf(v) else if(v is android.view.ViewGroup) (0 until v.childCount).flatMap {inputs(v.getChildAt(it))} else emptyList()
        formInputs=inputs(view);formBaseline=formInputs.map {it.text.toString()};imageBaseline=imageView?.areas.toString()
        restored?.let {state->
            state.getStringArrayList("fields")?.forEachIndexed {i,t->formInputs.getOrNull(i)?.setText(t)}
            formBaseline=state.getStringArrayList("baseline") ?: formBaseline
            state.getString("areas")?.let {text->imageView?.let {v->val a=org.json.JSONArray(text);v.areas.clear();repeat(a.length()) {i->v.areas.add(a.optJSONArray(i)?.let {r->Rect(r.getInt(0),r.getInt(1),r.getInt(2),r.getInt(3))})};v.invalidate()}}
            imageBaseline=state.getString("areaBaseline",imageBaseline);restored=null
        }
        setContentView(view)
    }
    private fun scroll(content: LinearLayout) = ScrollView(this).apply { isFillViewport=true; addView(content) }
    private fun message(text: String) { AlertDialog.Builder(this).setMessage(text).setPositiveButton("Đóng", null).show() }
    private fun home() {
        enter("home")
        val root=column()
        root.addView(label("Loot Finder", 28f))
        val profiles=BattleProfiles(this)
        root.addView(button(profiles.entries.first { it.first == profiles.selected }.second) {
            AlertDialog.Builder(this).setItems(profiles.entries.map { it.second }.toTypedArray()) { _, i ->
                profiles.select(profiles.entries[i].first); config=ScriptConfig(this); home()
            }.show()
        })
        root.addView(label("Tự đánh và lặp trận · ${config.size.x} × ${config.size.y}"))
        val search=RunSettings(this, config.profileId)
        val resourcesRow=LinearLayout(this).apply { orientation=if(resources.configuration.screenWidthDp>=600) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val limits=search.limits.mapIndexed { i,v ->
            val group=column();group.addView(label(RunSettings.resourceNames[i]))
            val input=field("Ngưỡng",v,group)
            resourcesRow.addView(group,if(resourcesRow.orientation==0) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2))
            input
        }
        root.addView(resourcesRow)
        root.addView(label("Số trận · nhập 0 để chạy đến khi Dừng"))
        val battles=field("Số trận",search.battleLimit,root)
        root.addView(button("Lưu ngưỡng và số trận") {
            val values=limits.map {it.text.toString().toIntOrNull() ?: -1}.toIntArray();val n=battles.text.toString().toIntOrNull() ?: -1
            if(n<0 || values.withIndex().any {(i,v)->v<0 || v%(if(i==2) 1000 else 100000)!=0}) message("Ngưỡng theo bước 100.000 / 100.000 / 1.000; số trận từ 0")
            else {search.remember(values,n);home()}
        })
        root.addView(label(ScriptRunner.status))
        val missing=config.missing()
        root.addView(button(if(missing.isEmpty()) "Bắt đầu tìm" else "Còn ${missing.size} mục cần thiết lập") {
            if(AppUpdater.blocksRun(this)){message("Mở Cập nhật ứng dụng để hoàn tất hoặc hủy yêu cầu cập nhật trước.");return@button}
            if (ScriptRunner.current != null) { message("Đang có phiên chạy. Hãy Dừng trước."); return@button }
            if (!GestureService.connected) { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)); return@button }
            if (missing.isNotEmpty()) {
                AlertDialog.Builder(this).setTitle("Chọn mục cần bổ sung").setItems(missing.toTypedArray()) {_,i ->
                    val item=missing[i]
                    when {
                        item.startsWith("Điểm và mẫu") -> anchors()
                        item.contains("Camera") -> camera()
                        item.contains("chạm") || item.contains("Đường thả") || item.contains("Điểm phép") || item.contains("Ô ") || item.contains("Quân chính") -> units()
                        else -> calibration()
                    }
                }.show()
                return@button
            }
            val values=limits.map { it.text.toString().toIntOrNull() ?: -1 }.toIntArray()
            val count=battles.text.toString().toIntOrNull() ?: -1
            if(count<0 || values.withIndex().any { (i,v) -> v<0 || v % (if(i==2) 1000 else 100000)!=0 }) {
                message("Vàng/tiên dược theo bước 100.000; dầu đen theo bước 1.000; số trận từ 0."); return@button
            }
            val summary=column()
            summary.addView(label("${values.joinToString(" / ")} · ${if(count==0) "Đến khi Dừng" else "$count trận"}"))
            config.units.forEachIndexed {i,u ->
                val row=LinearLayout(this)
                val sample=u.sample ?: u.image?.let {SampleRegion(it,Rect(u.source.x-46,u.source.y-32,u.source.x+47,u.source.y+33))}
                SampleImages(this).thumbnail(sample)?.let {portrait ->row.addView(ImageView(this).apply {setImageBitmap(portrait);contentDescription=u.name},LinearLayout.LayoutParams(dp(48),dp(48)))}
                row.addView(label("${i+1}. ${u.name} · ${if(u.isLine) "1 lượt kéo" else if(u.kind==1 || u.kind==3) "1 lần" else "${u.amount} lần chạm"}"),LinearLayout.LayoutParams(0,-2,1f))
                summary.addView(row)
            }
            AlertDialog.Builder(this).setTitle("Xác nhận hồ sơ và đội hình").setView(scroll(summary))
                .setPositiveButton("Xác nhận và tìm") {_,_->
                    search.remember(values,count); config.save()
                    ScriptRunner.start(this,ScriptConfig(this),count,values)
                }.setNegativeButton("Quay lại",null).show()
        })
        root.addView(button("Dừng") { RemoteHub.localStop();ScriptRunner.current?.stop(); getSharedPreferences("script_session",0).edit().putBoolean("running",false).commit(); home() })
        root.addView(button("Điểm nút và trạng thái") { anchors() })
        root.addView(button("Quân, tướng và phép · thứ tự thả") { units() })
        root.addView(button("Camera và thời gian") { camera() })
        root.addView(button("Hồ sơ đánh · tạo, nhân bản, đổi tên") { profiles() })
        root.addView(button("Hiệu chỉnh tài nguyên và ô thanh quân") { calibration() })
        root.addView(button("Thư viện thao tác dùng chung") { library() })
        root.addView(button("Xuất / nhập toàn bộ dữ liệu") { transfers() })
        root.addView(button("Cập nhật ứng dụng · ${AppUpdater.version(this)}") {startActivity(Intent(this,UpdateActivity::class.java))})
        root.addView(button("Kết nối quản trị · ${RemoteHub.status}") { remote() })
        val session=getSharedPreferences("script_session",MODE_PRIVATE)
        if(session.getBoolean("running",false) && ScriptRunner.current==null) root.addView(button("Tiếp tục phiên bị gián đoạn") {
            val id=session.getString("profile",null) ?: return@button
            val cfg=ScriptConfig(this,id)
            if(cfg.missing().isNotEmpty()) { message(cfg.missing().joinToString("\n")); return@button }
            ScriptRunner.start(this,cfg,session.getInt("limit",1),session.getString("limits","")!!.split(',').map(String::toInt).toIntArray(),true)
        })
        show(scroll(root))
    }
    private fun remote() {
        enter("remote")
        val root=column();root.addView(button("‹ Trang chính") {leave("home")});root.addView(label("Kết nối quản trị",24f))
        root.addView(label(RemoteHub.status))
        root.addView(Switch(this).apply {
            text="Duy trì kết nối khi đóng ứng dụng";setTextColor(ink);isChecked=RemoteKeepAlive.enabled(this@ScriptActivity)
            setOnCheckedChangeListener {_,checked ->
                if(checked&&android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),82)
                RemoteKeepAlive.set(this@ScriptActivity,checked)
            }
        })
        root.addView(label("Chế độ nền dùng thông báo hệ thống. Máy không có mật khẩu có thể tự bật màn hình; máy có khóa bảo mật cần mở thủ công. Buộc dừng ứng dụng trong Cài đặt sẽ ngắt kết nối."))
        root.addView(label("Máy vẫn tự chạy khi mất mạng quản trị. Cần bật Trợ năng, mở khóa máy và hoàn tất cấu hình trước khi nhận lệnh Bắt đầu từ web."))
        fun textField(title:String,value:String,type:Int)=EditText(this).apply {root.addView(label(title));setText(value);inputType=type;setTextColor(ink);root.addView(this)}
        val url=textField("Địa chỉ API · HTTPS",RemoteHub.endpoint.ifBlank {"https://loot-finder-api.onrender.com"},InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val name=textField("Tên thiết bị",RemoteHub.deviceName,InputType.TYPE_CLASS_TEXT)
        val code=textField("Mã ghép 8 số từ website","",InputType.TYPE_CLASS_NUMBER)
        root.addView(button("Lưu và ghép thiết bị") {
            if(RemoteHub.endpoint.isNotEmpty()){message("Hãy ngắt kết nối hiện tại trước khi ghép lại.");return@button}
            val dialog=AlertDialog.Builder(this).setMessage("Đang kết nối, lần đầu có thể mất khoảng một phút…").setCancelable(false).show()
            RemoteHub.pair(url.text.toString().trim(),name.text.toString().trim(),code.text.toString().trim()) {error->dialog.dismiss();if(isDestroyed)return@pair;if(error==null){remote();message("Đã ghép với website")}else message(error)}
        })
        if(RemoteHub.endpoint.isNotEmpty())root.addView(button("Ngắt kết nối quản trị") {
            AlertDialog.Builder(this).setMessage("Ngắt liên kết website? Phiên tự động tại máy vẫn giữ nguyên.").setPositiveButton("Ngắt") {_,_->RemoteHub.disconnect {if(!isDestroyed)remote()}}.setNegativeButton("Hủy",null).show()
        })
        show(scroll(root))
    }
    private fun anchors() {
        enter("anchors")
        val root=column(); root.addView(button("‹ Trang chính") { leave("home") })
        root.addView(label("Điểm nút · chạm trên ảnh để đặt",24f))
        for(a in config.anchors) root.addView(button("${if(a.confirmed) "✓" else "○"} ${a.label} · ${a.point.x}, ${a.point.y}") {
            AlertDialog.Builder(this).setTitle(a.label).setItems(arrayOf("Đặt điểm chạm","Sửa vùng nhận diện","Kiểm tra ảnh thứ hai")) {_,i->when(i) {
                0->if(SampleImages(this).contains(a.region.imageId)) editImage("anchor:${a.key}",a.region.imageId) else chooseImage("anchor:${a.key}")
                1->if(SampleImages(this).contains(a.region.imageId)) editImage("replaceanchor:${a.key}",a.region.imageId) else chooseImage("replaceanchor:${a.key}")
                2->chooseImage("verifyanchor:${a.key}")
            }}.show()
        })
        for((key,name) in listOf("BATTLE" to "Chiến đấu", "FIND" to "Tìm trận đấu", "ATTACK" to "Tấn công", "PREVIEW" to "Mốc màn xem nhà", "NEXT" to "Tiếp theo", "ACTIVE" to "Kết thúc trận chiến", "SURRENDER" to "Đầu hàng", "RETURN" to "Về làng", "SPEED" to "1x", "COOLDOWN" to "Có thể tấn công sau", "SEARCH_ERROR" to "Không thể tấn công làng này", "ERROR_RETURN" to "Về làng ở màn báo lỗi")) {
            if(config.anchor(key)==null) root.addView(button("+ $name") { chooseImage("newanchor:$key:$name") })
        }
        root.addView(button("+ Thêm popup lúc mở game") {
            val input=EditText(this).apply {hint="Tên popup"}
            AlertDialog.Builder(this).setTitle("Đặt tên popup").setView(input).setPositiveButton("Chọn ảnh") {_,_->
                val name=input.text.toString().trim()
                if(name.isNotEmpty()) chooseImage("newanchor:POPUP_${java.util.UUID.randomUUID()}:$name")
            }.setNegativeButton("Hủy",null).show()
        })
        show(scroll(root))
    }
    private fun units() {
        enter("units")
        val root=column(); root.addView(button("‹ Trang chính") { leave("home") }); root.addView(label("Thứ tự triển khai",24f))
        root.addView(label("Quân, máy và tướng theo thứ tự danh sách → kỹ năng → camera phép → các loại phép"))
        config.units.forEachIndexed { i,u ->
            val row=LinearLayout(this)
            u.image?.let { id ->
                val r=Rect((u.source.x-46).coerceAtLeast(0),(u.source.y-32).coerceAtLeast(0),
                    (u.source.x+47).coerceAtMost(config.size.x),(u.source.y+33).coerceAtMost(config.size.y))
                SampleImages(this).thumbnail(u.sample ?: SampleRegion(id,r))?.let { portrait ->
                    row.addView(ImageView(this).apply {setImageBitmap(portrait);contentDescription=u.name},LinearLayout.LayoutParams(dp(52),dp(52)))
                }
            }
            row.addView(button("${i+1}. ${u.name}") { editUnit(i) },LinearLayout.LayoutParams(0,-2,1f))
            row.addView(button("↑") { if(i>0) { config.units.add(i-1,config.units.removeAt(i)); config.save(); units() } },LinearLayout.LayoutParams(dp(52),dp(52)))
            row.addView(button("×") { AlertDialog.Builder(this).setMessage("Bỏ ${u.name} khỏi hồ sơ?").setPositiveButton("Bỏ") { _,_->config.units.removeAt(i);config.save();units() }.setNegativeButton("Hủy",null).show() },LinearLayout.LayoutParams(dp(52),dp(52)))
            root.addView(row)

        }
        root.addView(button("+ Thêm quân, tướng hoặc loại phép") { addCoordinateUnit() })
        root.addView(button("+ Chọn từ thư viện dùng chung") {
            val library=ScriptLibrary(this,config.size).entries()
            AlertDialog.Builder(this).setItems(library.map {"${it.name} · loại ${it.kind}"}.toTypedArray()) { _,i ->
                val saved=library[i]
                config.units.add(saved.copy(amount=1,a=null,b=null,targets=mutableListOf()))
                config.save();units()
            }.show()
        })
        show(scroll(root))
    }
    private fun addCoordinateUnit() {
        val root=column();val name=EditText(this).apply {hint="Tên quân/tướng/phép"};root.addView(name)
        val type=Spinner(this).apply {adapter=ArrayAdapter(this@ScriptActivity,android.R.layout.simple_spinner_dropdown_item,listOf("Quân","Tướng","Phép","Máy công thành"))};root.addView(type)
        AlertDialog.Builder(this).setTitle("Thêm thao tác đội hình").setView(root).setPositiveButton("Chấm điểm") {_,_->
            val text=name.text.toString().trim();if(text.isBlank()) {message("Nhập tên");return@setPositiveButton}
            config.units.add(ScriptUnit(text,type.selectedItemPosition,byteArrayOf(),ScriptPoint(-1,-1),mode="POINT",sampleId=java.util.UUID.randomUUID().toString()))
            config.save();chooseImage("unit:${config.units.lastIndex}")
        }.setNegativeButton("Hủy",null).show()
    }
    private fun editUnit(index: Int) {
        enter("detail:$index")
        val u=config.units[index]; val root=column()
        root.addView(button("‹ Đội hình") { leave("units") }); root.addView(label(u.name,24f))
        val rename=EditText(this).apply {setText(u.name);setTextColor(ink)};root.addView(label("Tên mục đội hình"));root.addView(rename)
        if(u.kind==0) root.addView(button(if(u.isLine) "Cách thả: Giữ kéo A–B" else "Cách thả: Một điểm") {
            leaveMode(index)
        })
        root.addView(label(if(u.isLine) "Một lượt kéo theo thời gian · không đọc số quân" else "Số lần chạm đã đặt · không xác minh số đã thả"))
        val amount=if(u.isLine || u.kind==1 || u.kind==3) null else field("Số lần chạm",u.amount,root)
        if(u.kind==1) root.addView(label("Kỹ năng: 1000 ms = 1 giây; 0 = bấm ngay sau thả"))
        val skill=if(u.kind==1) field("Kỹ năng sau thả (ms); 0 = ngay",u.skillMs,root) else null
        val delay=field("Chờ giữa thao tác (ms)",u.delay,root)
        val drag=if(u.isLine) {
            root.addView(label("Thời gian kéo A–B (ms) · 1000 ms = 1 giây"))
            root.addView(label("Giữ 650 ms tại A rồi kéo đúng một lượt. Tự tăng thời gian nếu còn quân.",14f))
            field("Kéo ms",u.dragMs,root)
        } else null
        root.addView(button("Lưu thông số") {
            val n=amount?.text?.toString()?.toIntOrNull() ?: if(amount==null) u.amount else -1; val ms=delay.text.toString().toIntOrNull()
            val dragMs=drag?.text?.toString()?.toIntOrNull()
            if(n !in 1..999||ms==null||ms !in 350..10000 || (drag!=null && (dragMs==null || dragMs !in 350..10000))) message("Số lượng 1–999, thời gian 350–10000 ms")
            else { if(rename.text.toString().trim().isEmpty()) {message("Nhập tên mục");return@button}
                val skillValue=skill?.text?.toString()?.toIntOrNull() ?: 0
                if(skillValue !in 0..60000) {message("Kỹ năng từ 0 đến 60000 ms");return@button}
                u.skillMs=skillValue;u.manualQuantity=true
                u.name=rename.text.toString().trim();u.amount=n;u.delay=ms;if(dragMs!=null) u.dragMs=dragMs
                ScriptLibrary(this,config.size).save(u);config.save();editUnit(index) }
        })
        root.addView(button("Đặt điểm chọn ô, ${if(u.kind==2) "điểm phép" else if(u.isLine) "A–B" else "điểm thả"}") { u.image?.takeIf {SampleImages(this).contains(it)}?.let { editImage("unit:$index",it) } ?: chooseImage("unit:$index") })
        if(u.kind==2) u.targets.forEachIndexed { i,t ->
            root.addView(button("P${i+1}: ${t.point.x},${t.point.y} · 1 lần chạm") {
                val box=column();box.addView(label("Mỗi điểm một lần chạm"))
                box.addView(label("Chờ ms · 0 dùng thời gian của loại phép"));val wait=field("Chờ",t.delay,box)
                AlertDialog.Builder(this).setTitle("Điểm ${i+1}").setView(box).setPositiveButton("Lưu") { _,_->
                    val ms=wait.text.toString().toIntOrNull()
                    if(ms!=null && (ms==0 || ms in 350..10000)) {u.targets[i]=t.copy(amount=1,delay=ms);config.save();editUnit(index)}
                }.setNeutralButton("Xóa") { _,_->u.targets.removeAt(i);config.save();editUnit(index) }.setNegativeButton("Hủy",null).show()
            })
        }
        show(scroll(root))
    }
    private fun camera() {
        enter("camera")
        val root=column();root.addView(button("‹ Trang chính") { leave("home") });root.addView(label("Camera · pixel ảnh gốc",24f))
        val deviceSpeed=DeviceActionSpeed(this,config.size)
        root.addView(label("Tốc độ triển khai (%) · riêng thiết bị này",18f))
        root.addView(label("100% bình thường · 150% nhanh hơn · 50% chậm hơn. Dùng cho mọi hồ sơ, chỉ giảm chờ thao tác và nhịp đọc khi thả; giữ nguyên thời gian kéo và chờ camera.",14f))
        val speed=field("Tốc độ 50–200%",deviceSpeed.percent,root)
        val speedButton=Switch(this).apply {text="Bấm nút 1x sau khi thả phép";setTextColor(ink);isChecked=RunSettings(this@ScriptActivity,config.profileId).useSpeed};root.addView(speedButton)
        speedButton.setOnCheckedChangeListener {_,checked->RunSettings(this,config.profileId).saveSpeed(checked)}
        val events=getSharedPreferences("device_events",MODE_PRIVATE)
        root.addView(Switch(this).apply {
            text="Tự chọn phần thưởng sự kiện 👍 · mọi hồ sơ trên máy"
            setTextColor(ink)
            isChecked=events.getBoolean("rewards",false)
            setOnCheckedChangeListener { _,enabled -> events.edit().putBoolean("rewards",enabled).apply() }
        })
        root.addView(label("Vuốt lên / sang trái cho quân / xuống cho phép"))
        root.addView(label("Vuốt lên"));val up=field("Lên",config.up,root)
        root.addView(label("Vuốt trái"));val left=field("Trái",config.left,root)
        root.addView(label("Vuốt xuống"));val down=field("Xuống",config.down,root)
        root.addView(label("Quay lại thả lính thưởng · 0 = tự đảo cú vuốt xuống (px)"))
        val returnPan=field("Vuốt ngược",events.getInt("returnPan",-1).coerceAtLeast(0),root)
        root.addView(label("Chờ sau vuốt và thời hạn đọc tài nguyên (ms)"))
        root.addView(label("Chờ ổn định"));val settle=field("Ổn định",config.settle,root)
        root.addView(label("Thời hạn đọc"));val read=field("Đọc",config.readTimeout,root)
        root.addView(button("Lưu") {
            val percent=speed.text.toString().toIntOrNull()
            val pan=returnPan.text.toString().toIntOrNull()
            if(pan==null || pan !in 0..(config.size.y*3/4-config.size.y/3)){message("Khoảng vuốt ngược vượt khung ảnh");return@button}
            if(percent==null || percent !in 50..200) {message("Tốc độ thiết bị từ 50 đến 200%");return@button}
            val values=listOf(up,left,down,settle,read).map { it.text.toString().toIntOrNull() }
            if(values.any { it==null }) {message("Nhập số nguyên hợp lệ");return@button}
            if(values[0]!! !in 0 until config.size.y || values[1]!! !in 0 until config.size.x || values[2]!! !in 0 until config.size.y || values[3]!! !in 500..30000 || values[4]!! !in 3000..60000) {message("Camera trong khung ảnh, chờ 500–30000 ms, đọc 3000–60000 ms");return@button}
            events.edit().putInt("returnPan",if(pan==0)-1 else pan).apply()
            config.up=values[0]!!;config.left=values[1]!!;config.down=values[2]!!;config.settle=values[3]!!;config.readTimeout=values[4]!!;config.save();deviceSpeed.save(percent);home()
        });show(scroll(root))
    }
    private fun chooseImage(key: String) {
        editKey=key
        AlertDialog.Builder(this).setItems(arrayOf("Chụp trong game","Nhập từ Thư viện")) { _,i ->
            if(i==1) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),81)
            else {
                if(!GestureService.connected) {message("Bật trợ năng Loot Finder trước");return@setItems}
                packageManager.getLaunchIntentForPackage(GestureService.GAME)?.let { startActivity(it) }
                main.postDelayed({ GestureService.sampleButton({
                    main.postDelayed({ GestureService.snapshot { image,error ->
                        if(image==null) {message(error.orEmpty())} else {
                            val id=SampleImages(this).save(image);image.recycle()
                            startActivity(Intent(this,ScriptActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("edit",key).putExtra("image",id))
                        }
                    } },400)
                }, {message("Không mở được nút Lấy mẫu")}) },1200)
            }
        }.show()
    }
    @Deprecated("Android activity result bridge")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request,result,data)
        if(result==RESULT_OK && request in 82..84) {
            val uri=data?.data ?: return
            val busy=AlertDialog.Builder(this).setMessage("Đang xử lý dữ liệu…").setCancelable(false).show()
            val width=config.size.x;val height=config.size.y;val backupFile=backupToExport
            Thread {
                val answer=runCatching {
                    when(request) {
                        82 -> contentResolver.openOutputStream(uri,"w")!!.use {AppData.get(this).export(it,width,height)}.let {"Đã xuất toàn bộ dữ liệu"}
                        83 -> contentResolver.openInputStream(uri)!!.use {AppData.get(this).restore(it,width,height)}.let {"Đã nhập dữ liệu. Bản sao lưu trước nhập: ${it.name}"}
                        else -> {requireNotNull(backupFile).inputStream().use {input->contentResolver.openOutputStream(uri,"w")!!.use {input.copyTo(it)}};"Đã xuất bản sao lưu"}
                    }
                }
                main.post {busy.dismiss();if(request==83 && answer.isSuccess) config=ScriptConfig(this);transfers();message(answer.getOrElse {"Không thay đổi dữ liệu: ${it.message}"})}
            }.start();return
        }
        if(request==81 && result==RESULT_OK) data?.data?.let { uri ->
            contentResolver.openInputStream(uri)?.use { stream -> BitmapFactory.decodeStream(stream) }?.let { image ->
                if(image.width!=config.size.x||image.height!=config.size.y) message("Cần ảnh gốc ${config.size.x}×${config.size.y}")
                else { val id=SampleImages(this).save(image);openImage(requireNotNull(editKey),id) };image.recycle()
            }
        }
    }
    private fun openImage(key:String,id:String) {
        when {key.startsWith("verify") -> verifyImage(key,id);key=="resources" -> resourceImage(id);else -> editImage(key,id)}
    }
    private fun editImage(key: String, imageId: String) {
        enter("image");imageRoute=key;imageIdRoute=imageId
        editKey=key
        val image=SampleImages(this).open(imageId) ?: return message("Không mở được ảnh gốc")
        bitmap?.recycle();bitmap=image
        val anchor=if(key.startsWith("anchor:")) config.anchor(key.substringAfter(':')) else null
        val unit=if(key.startsWith("unit:")) config.units[key.substringAfter(':').toInt()] else null
        val replacement=if(key.startsWith("replaceunit:")) config.units[key.substringAfter(':').toInt()] else null
        val replacementAnchor=if(key.startsWith("replaceanchor:")) config.anchor(key.substringAfter(':')) else null
        val creating=key=="newunit" || key.startsWith("newanchor:") || replacement!=null || replacementAnchor!=null
        val points=mutableListOf<ScriptPoint?>()
        if(anchor!=null) points.add(anchor.point)
        if(unit!=null) { points.add(unit.source);if(unit.kind==2) points.addAll(unit.targets.map { it.point }) else {points.add(unit.a);if(unit.isLine) points.add(unit.b)} }
        val names=(if(unit!=null) if(unit.kind==2) listOf("Ô chọn")+unit.targets.indices.map {"P${it+1}"} else if(unit.isLine) listOf("Ô chọn","A","B") else listOf("Ô chọn","Điểm thả") else listOf("Điểm chạm")).toMutableList()
        val count=if(creating) 1 else if(unit?.kind==2) maxOf(2,points.size+1) else maxOf(1,points.size)
        while(names.size<count) names.add("P${names.size}")
        val existing=if(replacement!=null && replacement.sample?.imageId==imageId) listOf(replacement.sample.bounds)
            else if(replacementAnchor?.region?.imageId==imageId) listOf(replacementAnchor.region.bounds) else if(creating) null else List(count) { i -> points.getOrNull(i)?.let {Rect(it.x-5,it.y-5,it.x+6,it.y+6)} }
        val view=CalibrationImage(this,image,count,existing,overlayLabels=if(creating) null else names)
        imageView=view
        val root=column();val controls=column()
        controls.addView(label(if(creating) "Kéo khoanh vùng chân dung hoặc phần chữ ổn định" else "Chạm đặt điểm · hai ngón zoom/kéo ảnh",18f))
        val name=EditText(this).apply { hint="Tên mẫu";setTextColor(ink) }
        val kind=Spinner(this).apply {adapter=ArrayAdapter(this@ScriptActivity,android.R.layout.simple_spinner_dropdown_item,listOf("Quân","Tướng","Phép","Máy công thành"))}
        if(key=="newunit") {controls.addView(name);controls.addView(kind)}
        if(!creating) {
            List(count) { i -> names.getOrNull(i) ?: "P$i mới" }.forEachIndexed { i,label -> controls.addView(button(label) {view.select(i)}) }
            view.onPoint={ p -> view.areas[view.selected]=Rect(p.x-5,p.y-5,p.x+6,p.y+6);view.invalidate() }
            if(unit?.kind==2) controls.addView(button("+ Thêm điểm phép") {
                val i=view.areas.size
                view.areas.add(null);names.add("P$i");view.select(i)
                controls.addView(button("P$i") {view.select(i)},controls.childCount-1)
            })
        }
        controls.addView(button("Zoom +") {view.zoomBy(1.5f)});controls.addView(button("Toàn ảnh") {view.resetZoom()})
        controls.addView(button("Đổi ảnh / chụp mới") {chooseImage(key)})
        controls.addView(button("Lưu và xác nhận") {
            if(creating) {
                var rect=view.areas[0] ?: return@button message("Kéo một ngón để khoanh mẫu trước")
                if(rect.isEmpty || !Rect(0,0,image.width,image.height).contains(rect)) return@button message("Khung ngoài ảnh")
                val pixels=ByteBuffer.allocateDirect(image.byteCount);image.copyPixelsToBuffer(pixels);pixels.rewind()
                val model=Native.buttonModel(pixels,image.width,image.height,image.rowBytes,rect.toNativeBounds()) ?: return@button message("Khung mẫu chưa hợp lệ")
                if(replacement!=null) {
                    val i=key.substringAfter(':').toInt()
                    config.units[i]=replacement.copy(model=model,sample=SampleRegion(imageId,rect),confirmed=false,verifiedImage=null)
                    ScriptLibrary(this,config.size).save(config.units[i])
                } else if(key=="newunit") {
                    val text=name.text.toString().trim();if(text.isEmpty()) return@button message("Nhập tên mục")
                    config.units.add(ScriptUnit(text,kind.selectedItemPosition,model,ScriptPoint(rect.centerX(),rect.centerY()),image=imageId,sample=SampleRegion(imageId,rect),sampleId=java.util.UUID.randomUUID().toString(),confirmed=false))
                    ScriptLibrary(this,config.size).save(config.units.last())
                } else if(replacementAnchor!=null) {
                    config.anchors[config.anchors.indexOf(replacementAnchor)]=replacementAnchor.copy(region=SampleRegion(imageId,rect),model=model,confirmed=false,verifiedImage=null)
                } else {
                    val parts=key.split(':',limit=3)
                    config.anchors.add(ScriptAnchor(parts[1],parts[2],SampleRegion(imageId,rect),model,ScriptPoint(rect.centerX(),rect.centerY()),false))
                }
            } else if(key.startsWith("extrasource:")) {
                val u=config.units[key.substringAfter(':').toInt()]
                val point=view.areas[0] ?: return@button message("Chạm ô phép nguồn bổ sung")
                u.sources.add(ScriptPoint(point.centerX(),point.centerY()))
            } else if(anchor!=null) {
                val p=view.areas[0] ?: return@button message("Chạm vị trí nút")
                anchor.point=ScriptPoint(p.centerX(),p.centerY())
            } else if(unit!=null) {
                val selected=view.areas[0] ?: return@button message("Đặt điểm chọn ô")
                unit.source=ScriptPoint(selected.centerX(),selected.centerY());unit.image=imageId
                if(unit.kind==2) {
                    val old=unit.targets.toList();unit.targets.clear()
                    view.areas.drop(1).filterNotNull().forEachIndexed { i,r -> unit.targets.add(ScriptTarget(ScriptPoint(r.centerX(),r.centerY()),old.getOrNull(i)?.amount?:1,old.getOrNull(i)?.delay?:0)) }
                } else {unit.a=view.areas.getOrNull(1)?.let {ScriptPoint(it.centerX(),it.centerY())};unit.b=if(unit.isLine) view.areas.getOrNull(2)?.let {ScriptPoint(it.centerX(),it.centerY())} else null}
            }
            config.save()
            if(key.startsWith("newanchor:POPUP_")) {
                val popup=config.anchors.last();editImage("anchor:${popup.key}",imageId)
                message("Đã lấy vùng nhận diện. Chạm nút đóng/OK trên ảnh rồi Lưu và xác nhận.")
            } else if(unit!=null) editUnit(config.units.indexOf(unit)) else if(key=="newunit") units() else anchors()
        })
        if(anchor!=null) controls.addView(button("Kiểm tra trên ảnh thứ hai") {chooseImage("verifyanchor:${anchor.key}")})
        controls.addView(button("Hủy") {leave(parentRoute())})
        if(resources.configuration.screenWidthDp>=600 && resources.configuration.screenWidthDp>resources.configuration.screenHeightDp) {
            root.orientation=LinearLayout.HORIZONTAL;root.addView(view,LinearLayout.LayoutParams(0,-1,1f));root.addView(scroll(controls),LinearLayout.LayoutParams(dp(300),-1))
        } else {root.addView(view,LinearLayout.LayoutParams(-1,0,1f));root.addView(scroll(controls),LinearLayout.LayoutParams(-1,dp(240)))}
        show(root)
    }
    private fun promptName(title:String,initial:String="",save:(String)->Unit) {
        val input=EditText(this).apply {setText(initial)}
        AlertDialog.Builder(this).setTitle(title).setView(input).setPositiveButton("Lưu") {_,_->
            runCatching {save(input.text.toString().trim())}.onFailure {message(it.message ?: "Không lưu được")}
        }.setNegativeButton("Hủy",null).show()
    }
    private fun profiles() {
        enter("profiles");val root=column();root.addView(button("‹ Trang chính") {leave("home")});root.addView(label("Hồ sơ đánh",24f))
        val profiles=BattleProfiles(this)
        profiles.entries.forEach {(id,name)->root.addView(button((if(id==profiles.selected) "✓ " else "")+name) {profiles.select(id);config=ScriptConfig(this);profiles()})}
        root.addView(button("+ Tạo hồ sơ") {promptName("Tên hồ sơ") {profiles.create(it);config=ScriptConfig(this);profiles()}})
        root.addView(button("Nhân bản hồ sơ đang chọn") {promptName("Tên bản sao") {config.save();profiles.duplicate(it);config=ScriptConfig(this);profiles()}})
        root.addView(button("Đổi tên hồ sơ đang chọn") {promptName("Đổi tên",profiles.entries.first {it.first==profiles.selected}.second) {profiles.rename(it);profiles()}})
        root.addView(button("Xóa hồ sơ đang chọn") {AlertDialog.Builder(this).setMessage("Xóa hồ sơ này? Thư viện thao tác vẫn được giữ.").setPositiveButton("Xóa") {_,_->runCatching {profiles.delete();config=ScriptConfig(this);profiles()}.onFailure {message(it.message.orEmpty())}}.setNegativeButton("Hủy",null).show()})
        show(scroll(root))
    }
    private fun leaveMode(index:Int) {
        if(dirty()) {leave("detail:$index");return}
        val u=config.units[index]
        AlertDialog.Builder(this).setTitle("Cách thả ${u.name}").setItems(arrayOf("Một điểm","Giữ kéo A–B")) {_,i->
            u.mode=if(i==0) "POINT" else "LINE";if(i==0) u.b=null
            config.save();editUnit(index)
        }.show()
    }
    private fun library() {
        enter("library");val root=column();root.addView(button("‹ Trang chính") {leave("home")});root.addView(label("Thư viện thao tác · dùng chung trên máy",24f))
        ScriptLibrary(this,config.size).entries().forEach {u->
            val row=LinearLayout(this);SampleImages(this).thumbnail(u.sample)?.let {row.addView(ImageView(this).apply {setImageBitmap(it);contentDescription=u.name},LinearLayout.LayoutParams(dp(64),dp(64)))}
            row.addView(button(u.name) {
                AlertDialog.Builder(this).setItems(arrayOf("Đổi tên dùng chung","Thêm vào hồ sơ hiện tại","Chỉnh điểm thả")) {_,i->when(i) {
                    0->promptName("Tên mẫu",u.name) {require(it.isNotBlank());u.name=it;ScriptLibrary(this,config.size).save(u);config=ScriptConfig(this);config.save();library()}
                    1->{if(config.units.none {it.sampleId==u.sampleId}) {config.units.add(u.copy(amount=1,a=null,b=null,targets=mutableListOf(),sources=u.sources.toMutableList()));config.save()};units()}
                    2->{var index=config.units.indexOfFirst {it.sampleId==u.sampleId};if(index<0) {config.units.add(u.copy(a=null,b=null,targets=mutableListOf(),sources=u.sources.toMutableList()));index=config.units.lastIndex;config.save()};chooseImage("unit:$index")}
                }}.show()
            },LinearLayout.LayoutParams(0,-2,1f));root.addView(row)
            if(u.sample==null || !SampleImages(this).contains(u.sample.imageId)) root.addView(label("Thiếu ảnh nguồn · giữ nguyên mẫu nhận diện",12f))
        };show(scroll(root))
    }
    private fun transfers() {
        enter("transfers");val root=column();root.addView(button("‹ Trang chính") {leave("home")});root.addView(label("Xuất / nhập dữ liệu",24f))
        root.addView(label("Gồm tất cả hồ sơ, mẫu, ảnh gốc, điểm chạm và hiệu chỉnh. Máy nhận cần cùng độ phân giải ${config.size.x} × ${config.size.y}."))
        root.addView(button("Xuất toàn bộ dữ liệu") {
            config.save();startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"LootFinder-${config.size.x}x${config.size.y}.zip"),82)
        })
        root.addView(button("Nhập và thay thế toàn bộ") {
            if(ScriptRunner.current!=null || getSharedPreferences("script_session",0).getBoolean("running",false)) {message("Bấm Dừng phiên trước khi nhập");return@button}
            AlertDialog.Builder(this).setMessage("Dữ liệu hiện tại sẽ được sao lưu trước khi thay thế toàn bộ. Gói cùng độ phân giải giữ trạng thái xác nhận và có thể chạy ngay.").setPositiveButton("Chọn gói ZIP") {_,_->startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE),83)}.setNegativeButton("Hủy",null).show()
        })
        val backups=java.io.File(filesDir,"backups").listFiles()?.filter {it.extension=="zip"}?.sortedByDescending {it.lastModified()}.orEmpty()
        backups.forEach {file->root.addView(button("Xuất bản sao lưu ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))}") {backupToExport=file;startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").putExtra(Intent.EXTRA_TITLE,file.name),84)})}
        show(scroll(root))
    }
    private var backupToExport:java.io.File?=null
    private fun calibration() {
        enter("calibration");val root=column();root.addView(button("‹ Trang chính") {leave("home")});root.addView(label("Hiệu chỉnh nhận diện",24f))
        root.addView(label("Kéo một ngón để khoanh vùng; kéo góc để sửa. Dùng hai ngón để phóng to và dịch ảnh. Các tọa độ luôn theo ảnh gốc."))
        root.addView(button("Lấy / sửa vùng tài nguyên") {ResourceProfile.read(this)?.mainSample?.imageId?.takeIf {SampleImages(this).contains(it)}?.let {resourceImage(it)} ?: chooseImage("resources")})
        root.addView(button("Kiểm tra tài nguyên trên ảnh thứ hai") {chooseImage("verifyresources")})
        root.addView(label("Quân/tướng/phép chỉ cần chấm tọa độ trong phần Đội hình."))


        root.addView(button("Các màn và nút bấm") {anchors()})
        show(scroll(root))
    }
    private fun pixels(image:Bitmap)=ByteBuffer.allocateDirect(image.byteCount).also {image.copyPixelsToBuffer(it);it.rewind()}
    private fun editorLayout(image:Bitmap,view:CalibrationImage,controls:LinearLayout) {
        bitmap?.takeIf {it!==image}?.recycle();bitmap=image;imageView=view
        val root=column()
        if(resources.configuration.screenWidthDp>=600 && resources.configuration.screenWidthDp>resources.configuration.screenHeightDp) {root.orientation=LinearLayout.HORIZONTAL;root.addView(view,LinearLayout.LayoutParams(0,-1,1f));root.addView(scroll(controls),LinearLayout.LayoutParams(dp(300),-1))}
        else {root.addView(view,LinearLayout.LayoutParams(-1,0,1f));root.addView(scroll(controls),LinearLayout.LayoutParams(-1,dp(280)))}
        show(root)
    }
    private fun resourceImage(id:String) {
        enter("image");imageRoute="resources";imageIdRoute=id
        val image=SampleImages(this).open(id) ?: return message("Không mở được ảnh")
        val old=ResourceProfile.read(this);val labels=listOf("Vàng","Tiên dược","Dầu đen","Tiếp theo","Vùng cảnh nhà")
        val view=CalibrationImage(this,image,5,old?.areas,overlayLabels=labels)
        val controls=column();controls.addView(label("Khoanh sát ba dãy số; nút Tiếp theo; vùng bản đồ để xác nhận nhà mới",18f))
        labels.forEachIndexed {i,t->controls.addView(button("${i+1}. $t") {view.select(i)})}
        controls.addView(label("Nhập đúng ba số trong ảnh để bổ sung mẫu chữ số. Có thể để trống nếu chỉ sửa khung."))
        val answers=List(3) {i->field(labels[i],0,controls).apply {setText("")}}
        controls.addView(button("Zoom +") {view.zoomBy(1.5f)});controls.addView(button("Toàn ảnh") {view.resetZoom()})
        controls.addView(button("Đổi ảnh / chụp mới") {chooseImage("resources")})
        controls.addView(button("Lưu hiệu chỉnh") {
            val areas=view.areas.filterNotNull();if(areas.size!=5 || areas.any {it.isEmpty || !Rect(0,0,image.width,image.height).contains(it)}) return@button message("Khoanh đủ 5 vùng trong ảnh")
            val buffer=pixels(image);var learned=byteArrayOf()
            val text=answers.map {it.text.toString().replace(" ","").replace(".","").replace(",","")}
            for(i in 0..2) if(text[i].isNotEmpty()) {
                if(!text[i].matches(Regex("[0-9]{1,9}"))) return@button message("Nhập số nguyên đúng với ảnh")
                val records=Native.train(buffer,image.width,image.height,image.rowBytes,areas[i].toNativeBounds(),text[i].toByteArray()) ?: return@button message("Chưa tách được số ${labels[i]}; khoanh sát hơn")
                learned+=records
            }
            val button=Native.buttonModel(buffer,image.width,image.height,image.rowBytes,areas[3].toNativeBounds()) ?: return@button message("Vùng Tiếp theo không hợp lệ")
            val combined=(old?.digits ?: byteArrayOf())+learned
            val records=(combined.indices step Native.DIGIT_RECORD).map {combined.copyOfRange(it,it+Native.DIGIT_RECORD)}.groupBy {it[0]}.values.flatMap {it.takeLast(8)}.fold(byteArrayOf()) {a,b->a+b}
            ResourceProfile(image.width,image.height,areas,button,records,ResourceSample(id,areas,text,learned),old?.extraSamples.orEmpty(),old?.legacyDigits ?: byteArrayOf()).write(this)
            AppData.get(this).section("readiness").edit().putBoolean("resources:${config.size.x}x${config.size.y}",false).commit()
            calibration()
        })
        controls.addView(button("Hủy") {leave("calibration")});editorLayout(image,view,controls)
    }
    private fun verifyImage(key:String,id:String) {
        if(key.startsWith("verifyunit") || key=="verifycard") {message("Đội hình chỉ dùng tọa độ; không cần xác nhận ảnh");return}
        enter("image");imageRoute=key;imageIdRoute=id
        val image=SampleImages(this).open(id) ?: return message("Không mở được ảnh")
        val controls=column();val buffer=pixels(image)
        val anchor=if(key.startsWith("verifyanchor:")) config.anchor(key.substringAfter(':')) else null
        val u=if(key.startsWith("verifyunit:")) config.units[key.substringAfter(':').toInt()] else null
        val profile=ResourceProfile.read(this)
        val cardRegion=if(key=="verifycard") DeviceCalibration(this,config.size).region(Marker.CARD) else null
        val first=cardRegion?.imageId ?: anchor?.region?.imageId ?: u?.sample?.imageId ?: if(key=="verifyresources") profile?.mainSample?.imageId else null
        if(first==id) {image.recycle();message("Chọn ảnh thứ hai khác ảnh mẫu gốc");calibration();return}
        val bounds=cardRegion?.bounds ?: anchor?.region?.bounds ?: u?.sample?.bounds ?: u?.source?.let {Rect(it.x-40,it.y-30,it.x+40,it.y+30)}
        val card=DeviceCalibration(this,config.size).region(Marker.CARD)?.bounds.toNativeBounds()
        val kind=if(key=="verifycard") 3 else if(u!=null) when(u.kind) {1->5;2->6;else->4} else if(anchor?.key=="NEXT") 1 else if(anchor?.key=="RETURN") 2 else 0
        val found=if(bounds!=null) Native.findSample(buffer,image.width,image.height,image.rowBytes,bounds.toNativeBounds(),card,anchor?.model ?: u?.model ?: DeviceCalibration(this,config.size).model(Marker.CARD) ?: byteArrayOf(),kind)?.let {Rect(it[0],it[1],it[0]+it[2],it[1]+it[3])} else null
        val values=if(key=="verifyresources" && profile!=null) Native.readLoot(buffer,image.width,image.height,image.rowBytes,profile.areas.take(3).flatMap {it.toNativeBounds().toList()}.toIntArray(),profile.digits) else null
        val good=found!=null || values?.all {it>=0}==true
        controls.addView(label(if(values!=null) "Đọc được: ${values.joinToString(" / ")}" else if(found!=null) "Đã tìm lại ${anchor?.label ?: u?.name}" else "Chưa tìm lại được mẫu; lấy ảnh khác hoặc sửa khung",18f))
        val regions=if(key=="verifyresources") profile?.areas?.take(3).orEmpty() else listOfNotNull(found)
        val view=CalibrationImage(this,image,regions.size.coerceAtLeast(1),regions)
        if(good) controls.addView(button("Các vị trí và số đã đúng · xác nhận") {
            anchor?.let {it.confirmed=true;it.verifiedImage=id}
            if(key=="verifycard") AppData.get(this).section("readiness").edit().putBoolean("card:${config.size.x}x${config.size.y}",true).putString("cardproof:${config.size.x}x${config.size.y}",id).commit()
            if(u!=null) {u.confirmed=true;u.verifiedImage=id;ScriptLibrary(this,config.size).save(u)}
            if(key=="verifyresources") AppData.get(this).section("readiness").edit().putBoolean("resources:${config.size.x}x${config.size.y}",true).putString("proof:${config.size.x}x${config.size.y}",id).commit()
            config.save();if(u!=null) editUnit(config.units.indexOf(u)) else if(anchor!=null) anchors() else calibration()
        })
        controls.addView(button("Chọn ảnh thứ hai khác") {chooseImage(key)});controls.addView(button("Zoom +") {view.zoomBy(1.5f)});controls.addView(button("Quay lại") {leave(if(u!=null) "detail:${config.units.indexOf(u)}" else if(anchor!=null) "anchors" else "calibration")})
        editorLayout(image,view,controls)
    }
    override fun onDestroy() {main.removeCallbacksAndMessages(null);bitmap?.recycle();super.onDestroy()}
}
