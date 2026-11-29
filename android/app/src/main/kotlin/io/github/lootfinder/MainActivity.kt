package io.github.lootfinder

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.nio.ByteBuffer

class MainActivity : Activity() {
    private var sameProfile = false
    private val searchSettings by lazy { SearchSettings(this) }
    private var renderedRunning = false
    private var pendingLimits: IntArray? = null
    private var pendingTroops = arrayListOf<String>()
    private var pendingHeroes = arrayListOf<String>()
    private var editedLimits: List<String>? = null
    private var pendingBattleLimit = 1
    private var editedBattleLimit: String? = null
    private var runUntilStopped: Boolean? = null
    private var portraitTarget: String? = null
    private var portraitTargetIsHero = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingLimits = savedInstanceState?.getIntArray(ProjectionService.LIMITS)
        pendingTroops = savedInstanceState?.getStringArrayList("pendingTroops") ?: arrayListOf()
        pendingHeroes = savedInstanceState?.getStringArrayList("pendingHeroes") ?: arrayListOf()
        pendingBattleLimit = savedInstanceState?.getInt("pendingBattleLimit", 1) ?: 1
        editedBattleLimit = savedInstanceState?.getString("editedBattleLimit")
        runUntilStopped = savedInstanceState?.takeIf { it.containsKey("runUntilStopped") }?.getBoolean("runUntilStopped")
        portraitTarget = savedInstanceState?.getString("portraitTarget")
        portraitTargetIsHero = savedInstanceState?.getBoolean("portraitTargetIsHero") ?: false
        editedLimits = savedInstanceState?.getStringArrayList("editedLimits")
        sameProfile = savedInstanceState?.getBoolean("sameProfile") ?: false
        showHome()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putIntArray(ProjectionService.LIMITS, pendingLimits)
        outState.putStringArrayList("pendingTroops", pendingTroops)
        outState.putStringArrayList("pendingHeroes", pendingHeroes)
        outState.putInt("pendingBattleLimit", pendingBattleLimit)
        outState.putString("editedBattleLimit", editedBattleLimit)
        runUntilStopped?.let { outState.putBoolean("runUntilStopped", it) }
        outState.putString("portraitTarget", portraitTarget)
        outState.putBoolean("portraitTargetIsHero", portraitTargetIsHero)
        editedLimits?.let { outState.putStringArrayList("editedLimits", ArrayList(it)) }
        outState.putBoolean("sameProfile", sameProfile)
    }

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(STATUS_ID)?.let {
            if (renderedRunning != ProjectionService.running) showHome()
            else it.text = ProjectionService.status
        }
    }

    private fun showHome() {
        renderedRunning = ProjectionService.running
        val profile = Profile.read(this)
        val calibrated = profile != null && profile.missingDigits.isEmpty()
        val root = column()
        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            id = STATUS_ID
            text = ProjectionService.status
            textSize = 16f
        })
        root.addView(TextView(this).apply {
            text = when {
                profile == null -> "Mở ảnh chụp toàn màn hình nhà đối thủ để hiệu chỉnh."
                calibrated -> "Đã hiệu chỉnh cho màn hình ${profile.width} × ${profile.height}."
                else -> "Cần thêm ảnh có các chữ số ${profile.missingDigits.joinToString(", ")}."
            }
        })
        val buttons = LinearLayout(this)
        buttons.addView(button(if (profile == null) "Hiệu chỉnh" else "Hiệu chỉnh lại") {
            chooseScreenshot(false)
        }.apply { isEnabled = !ProjectionService.running })
        if (profile != null) buttons.addView(button("Thêm ảnh mẫu") {
            chooseScreenshot(true)
        }.apply { isEnabled = !ProjectionService.running })
        buttons.addView(button("Cài đặt trợ năng") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(buttons)
        val savedLimits = searchSettings.limits
        val fields = LinearLayout(this)
        val limits = SearchSettings.resourceNames.mapIndexed { index, label ->
            val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val input = EditText(this).apply {
                id = LIMIT_FIELD_ID + index
                inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                setSelectAllOnFocus(true)
                setText(editedLimits?.getOrNull(index) ?: savedLimits[index].toString())
                isEnabled = !renderedRunning
            }
            group.addView(TextView(this).apply { text = label; labelFor = input.id })
            group.addView(input)
            fields.addView(group, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            input
        }
        root.addView(fields)
        val mainTroop = searchSettings.troop
        val troops = if (mainTroop.isEmpty()) emptyList() else listOf(mainTroop) +
            searchSettings.extras.filter { it != mainTroop }
        val heroes = if (troops.isNotEmpty() && searchSettings.heroes) searchSettings.selectedHeroes else emptyList()
        val mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Đủ số trận đã đặt", "Đến khi bấm Dừng"))
            setSelection(if (runUntilStopped ?: (searchSettings.battleLimit == 0)) 1 else 0)
            isEnabled = !renderedRunning && troops.isNotEmpty()
        }
        val battleCount = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Số trận"
            setSingleLine(true)
            setText(editedBattleLimit ?: searchSettings.battleLimit.coerceAtLeast(1).toString())
            isEnabled = !renderedRunning && troops.isNotEmpty()
        }
        fun keepEdits() {
            editedLimits = limits.map { it.text.toString() }
            editedBattleLimit = battleCount.text.toString()
            runUntilStopped = mode.selectedItemPosition == 1
        }
        val rosterBar = LinearLayout(this).apply {
            addView(button("Đội hình") { keepEdits(); showRoster() }.apply { isEnabled = !renderedRunning })
            addView(TextView(this@MainActivity).apply {
                text = if (troops.isEmpty()) "Thả quân thủ công" else
                    (troops + heroes).joinToString("  →  ")
                setPadding(16, 0, 0, 0)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(rosterBar)
        if (troops.isNotEmpty()) {
            root.addView(LinearLayout(this).apply {
                addView(mode, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
                addView(battleCount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?,
                                            position: Int, id: Long) {
                    battleCount.visibility = if (position == 1) android.view.View.GONE else android.view.View.VISIBLE
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
        }
        root.addView(button(if (ProjectionService.running) "Dừng tìm" else "Bắt đầu tìm") {
            if (ProjectionService.running) {
                startService(Intent(this, ProjectionService::class.java).setAction(ProjectionService.STOP))
                window.decorView.postDelayed({ showHome() }, 300)
            } else {
                val values = IntArray(limits.size)
                for ((index, input) in limits.withIndex()) {
                    val value = input.text.toString().toIntOrNull()
                    if (value == null || value < 0) {
                        input.error = "Nhập số nguyên từ 0 đến 2.147.483.647"
                        input.requestFocus()
                        return@button
                    }
                    val step = if (index == 2) 1_000 else 100_000
                    if (value % step != 0) {
                        val stepLabel = if (step == 1_000) "1.000" else "100.000"
                        input.error = "Nhập số chia hết cho $stepLabel"
                        input.requestFocus()
                        return@button
                    }
                    values[index] = value
                }
                keepEdits()
                val count = if (troops.isEmpty()) 1 else if (mode.selectedItemPosition == 1) 0 else {
                    val requested = battleCount.text.toString().toIntOrNull()
                    if (requested == null || requested < 1) {
                        battleCount.error = "Nhập số trận lớn hơn 0."
                        return@button
                    }
                    requested
                }
                if (troops.isEmpty()) startSearch(values, troops, heroes, count)
                else confirmRoster(values, troops, heroes, count)
            }
        }.apply { isEnabled = calibrated || ProjectionService.running })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun showRoster() {
        setContentView(RosterEditor(this, searchSettings, ::showHome, { hero ->
            chooseImage(if (hero) HERO_SCREENSHOT_REQUEST else TROOP_SCREENSHOT_REQUEST)
        }, { name, hero ->
            portraitTarget = name
            portraitTargetIsHero = hero
            chooseImage(PORTRAIT_REQUEST)
        }))
    }

    private fun confirmRoster(limits: IntArray, troops: List<String>, heroes: List<String>, battleLimit: Int) {
        val group = column()
        group.addView(TextView(this).apply {
            text = if (battleLimit == 0) "Đến khi bấm Dừng" else "Đánh đủ $battleLimit trận"
        })
        val cards = (troops + heroes).mapIndexed { index, name ->
            RosterEditor.card(this, searchSettings, name, index >= troops.size, when {
                index == 0 -> "Quân chính"
                index < troops.size -> "${index + 1} · Bổ sung"
                else -> "Tướng ${index - troops.size + 1}"
            })
        }
        group.addView(RosterEditor.strip(this, cards))
        AlertDialog.Builder(this).setTitle("Xác nhận đội hình")
            .setView(ScrollView(this).apply { addView(group) })
            .setNegativeButton("Quay lại", null)
            .setPositiveButton("Xác nhận và tìm") { _, _ -> startSearch(limits, troops, heroes, battleLimit) }
            .show()
    }

    private fun startSearch(limits: IntArray, troops: List<String>, heroes: List<String>, battleLimit: Int) {
        if (!GestureService.connected) {
            toast("Hãy bật dịch vụ Loot Finder trong Cài đặt trợ năng.")
            return
        }
        pendingLimits = limits
        pendingBattleLimit = battleLimit
        pendingTroops = ArrayList(troops)
        pendingHeroes = ArrayList(heroes)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFY_REQUEST)
            return
        }
        requestCapture()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == NOTIFY_REQUEST) requestCapture()
    }

    @Suppress("DEPRECATION")
    private fun requestCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val permission = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        startActivityForResult(permission, CAPTURE_REQUEST)
    }

    private fun chooseScreenshot(reuse: Boolean) {
        sameProfile = reuse
        chooseImage(SCREENSHOT_REQUEST)
    }

    @Suppress("DEPRECATION")
    private fun chooseImage(request: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE), request)
    }

    @Deprecated("Activity result callbacks are used with the platform Activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            CAPTURE_REQUEST -> {
                val limits = pendingLimits ?: return
                val troops = pendingTroops
                pendingLimits = null
                for (name in troops) {
                    if (searchSettings.model(name) == null) return toast("Hãy thêm lại mẫu $name.")
                }
                for (name in pendingHeroes) {
                    if (searchSettings.model(name, hero = true) == null) return toast("Hãy thêm lại mẫu $name.")
                }
                val game = packageManager.getLaunchIntentForPackage(GestureService.GAME)
                if (game == null) {
                    toast("Không tìm thấy Clash of Clans trên điện thoại.")
                    return
                }
                searchSettings.remember(limits, pendingBattleLimit)
                editedLimits = null
                editedBattleLimit = null
                runUntilStopped = null
                startForegroundService(Intent(this, ProjectionService::class.java)
                    .setAction(ProjectionService.START)
                    .putExtra(ProjectionService.GRANT, data)
                    .putExtra(ProjectionService.LIMITS, limits)
                    .putExtra(ProjectionService.BATTLE_LIMIT, pendingBattleLimit)
                    .putStringArrayListExtra(ProjectionService.TROOPS, troops)
                    .putStringArrayListExtra(ProjectionService.HEROES, pendingHeroes))
                try {
                    startActivity(game)
                } catch (_: ActivityNotFoundException) {
                    stopService(Intent(this, ProjectionService::class.java))
                    toast("Không mở được Clash of Clans.")
                } catch (_: SecurityException) {
                    stopService(Intent(this, ProjectionService::class.java))
                    toast("Android không cho mở Clash of Clans.")
                }
            }
            SCREENSHOT_REQUEST -> data.data?.let(::showCalibration)
            TROOP_SCREENSHOT_REQUEST -> data.data?.let { showUnitCalibration(it, hero = false) }
            HERO_SCREENSHOT_REQUEST -> data.data?.let { showUnitCalibration(it, hero = true) }
            PORTRAIT_REQUEST -> data.data?.let(::replacePortrait)
        }
    }

    private fun replacePortrait(uri: Uri) {
        val name = portraitTarget ?: return
        val hero = portraitTargetIsHero
        portraitTarget = null
        try {
            val portrait = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                val maxSide = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize(((maxSide.toLong() + 319) / 320).coerceAtLeast(1).toInt())
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            searchSettings.savePortrait(name, hero, portrait)
            showRoster()
        } catch (_: Exception) {
            toast("Không thể lưu ảnh hiển thị.")
        }
    }

    private fun showUnitCalibration(uri: Uri, hero: Boolean) {
        val image = try {
            loadScreenshot(uri)
        } catch (_: Exception) {
            return toast("Chọn ảnh chụp toàn màn hình ngang có thanh quân.")
        }
        if (image.width != 2400 || image.height != 1080) {
            return toast("Dùng ảnh chụp toàn màn hình game 2400 × 1080.")
        }
        val editor = CalibrationImage(this, image, null)
        val panel = column()
        val unit = if (hero) "tướng" else "quân"
        val hint = TextView(this).apply {
            text = if (hero) "Chạm vào ô tướng chưa thả trên ảnh." else "Chạm vào ô quân còn lính trên ảnh."
        }
        val preview = ImageView(this).apply { contentDescription = "Mẫu $unit đã chọn" }
        val name = EditText(this).apply { setSingleLine(true); this.hint = "Tên $unit" }
        val pixels = rgba(image)
        var model: ByteArray? = null
        var portrait: Bitmap? = null
        val save = button("Lưu mẫu $unit") {
            val label = name.text.toString().trim()
            if (label.isEmpty() || label.length > 50) {
                name.error = "Nhập tên từ 1 đến 50 ký tự"
                return@button
            }
            if (hero && label in SearchSettings.defaultHeroes) {
                name.error = "Hãy đặt tên khác với các mẫu có sẵn."
                return@button
            }
            try {
                searchSettings.savePortrait(label, hero, portrait ?: return@button, onlyIfMissing = true)
                searchSettings.saveModel(label, model ?: return@button, hero)
                val primary = searchSettings.troop
                if (!hero && primary.isEmpty()) {
                    searchSettings.saveRoster(label, searchSettings.extras - label,
                        searchSettings.selectedHeroes, searchSettings.heroes)
                }
                showRoster()
            } catch (_: Exception) {
                toast("Không thể lưu mẫu $unit.")
            }
        }.apply { isEnabled = false }
        editor.onPoint = { point ->
            val bounds = Native.troopBounds(pixels, image.width, image.height, image.width * 4, point.x, point.y)
            val rect = bounds?.let { Rect(it[0], it[1], it[0] + it[2], it[1] + it[3]) }
            editor.areas[0] = rect
            model = bounds?.let { Native.buttonModel(pixels, image.width, image.height, image.width * 4, it) }
            portrait = rect?.let { Bitmap.createBitmap(image, it.left, it.top, it.width(), it.height()) }
            preview.setImageBitmap(portrait)
            hint.text = if (model != null) "Kiểm tra chân dung và nhập tên $unit." else "Chạm vào một ô $unit chưa thả."
            save.isEnabled = model != null
        }
        panel.addView(hint)
        panel.addView(preview, LinearLayout.LayoutParams(132, 132))
        panel.addView(name)
        panel.addView(save)
        panel.addView(button("Quay lại") { showRoster() })
        setContentView(LinearLayout(this).apply {
            addView(editor, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3f))
            addView(ScrollView(this@MainActivity).apply { addView(panel) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2f))
        })
    }

    private fun showCalibration(uri: Uri) {
        val image = try {
            loadScreenshot(uri)
        } catch (_: Exception) {
            toast("Chọn ảnh chụp toàn màn hình ngang, chưa cắt và chưa đổi kích thước.")
            return
        }
        val previous = if (sameProfile) Profile.read(this) else null
        if (previous != null && (image.width != previous.width || image.height != previous.height)) {
            toast("Ảnh này có kích thước khác ảnh đã hiệu chỉnh.")
            return
        }
        val row = LinearLayout(this)
        val editor = CalibrationImage(this, image, previous?.areas)
        row.addView(editor, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3f))
        val panel = column()
        row.addView(ScrollView(this).apply { addView(panel) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2f))
        val labels = listOf("Gold", "Elixir", "Dark Elixir", "Nút Next", "Bố cục nhà")
        val hint = TextView(this)
        panel.addView(hint)
        fun explain() {
            hint.text = if (previous != null) {
                "Nhập số hiển thị trên ảnh mới. Có thể để trống dòng không cần bổ sung."
            } else {
                val label = labels[editor.selected]
                "Đánh dấu $label bằng hai góc. Khoanh sát dòng số hoặc nút Next. Với bố cục nhà, chỉ chọn sân và công trình."
            }
        }
        editor.afterSelection = { explain() }
        explain()
        if (previous == null) {
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            labels.forEachIndexed { index, label ->
                val choice = button((index + 1).toString()) { editor.select(index); explain() }
                choice.contentDescription = label
                choice.minWidth = 0
                choice.minimumWidth = 0
                controls.addView(choice, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            panel.addView(controls)
        }
        val answers = labels.take(3).map { label ->
            android.widget.EditText(this).apply {
                this.hint = label
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                panel.addView(this)
            }
        }
        panel.addView(button("Lưu mẫu chữ số") {
            try {
                val profile = assembleProfile(image, editor, previous, answers.map { it.text.toString() })
                profile.write(this)
                val message = if (profile.missingDigits.isEmpty()) "Bộ mẫu đã có đủ chữ số 0–9."
                else "Cần thêm ảnh có các số ${profile.missingDigits.joinToString(", ")}."
                toast(message)
                showHome()
            } catch (error: Exception) {
                toast(error.message ?: "Không lưu được bộ mẫu.")
            } catch (_: LinkageError) {
                toast("Thư viện nhận diện không phù hợp với thiết bị.")
            }
        })
        panel.addView(button("Quay lại") { showHome() })
        setContentView(row)
    }

    private fun loadScreenshot(uri: Uri): Bitmap = ImageDecoder.decodeBitmap(
        ImageDecoder.createSource(contentResolver, uri)
    ) { decoder, info, _ ->
        val size = info.size
        require(size.width in 320..8192 && size.height in 240..8192 && size.width > size.height)
        require(size.width.toLong() * size.height <= 10_000_000)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
    }

    private fun assembleProfile(
        bitmap: Bitmap, editor: CalibrationImage, previous: Profile?, answers: List<String>
    ): Profile {
        val areas = editor.areas.map { requireNotNull(it) { "Hãy đánh dấu đủ năm vùng trên ảnh." } }
        val width = bitmap.width
        val height = bitmap.height
        val stride = width * 4
        val rgba = rgba(bitmap)
        val buttonBounds = areas[3].let { intArrayOf(it.left, it.top, it.width(), it.height()) }
        val button = previous?.button ?: requireNotNull(Native.buttonModel(rgba, width, height, stride, buttonBounds)) {
            "Vùng nút Next quá nhỏ hoặc nằm ngoài ảnh."
        }
        require(areas[4].width() >= 60 && areas[4].height() >= 40) { "Khoanh vùng bố cục nhà rộng hơn." }
        val added = answers.mapIndexedNotNull { index, answer ->
            if (answer.isBlank()) return@mapIndexedNotNull null
            require(answer.length <= 9 && answer.all { it in '0'..'9' }) { "Chỉ nhập các chữ số." }
            val rect = areas[index]
            requireNotNull(Native.train(
                rgba, width, height, stride, intArrayOf(rect.left, rect.top, rect.width(), rect.height()),
                answer.toByteArray(Charsets.US_ASCII)
            )) { "Dòng ${index + 1} không tách được đúng số chữ số. Kiểm tra vùng khoanh và số đã nhập." }
        }
        require(added.isNotEmpty()) { "Nhập ít nhất một số để thêm mẫu." }
        val records = (previous?.digits ?: ByteArray(0)) + added.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        val strideRecord = Native.DIGIT_RECORD
        val latest = (records.indices step strideRecord)
            .map { records.copyOfRange(it, it + strideRecord) }
            .groupBy { it[0] }.values.flatMap { it.takeLast(8) }
            .fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        return Profile(width, height, areas, button, latest)
    }

    private fun rgba(bitmap: Bitmap): ByteBuffer {
        val bytes = ByteBuffer.allocateDirect(bitmap.width * bitmap.height * 4)
        val colors = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(colors, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (color in colors) bytes.putInt((color shl 8) or (color ushr 24))
        }
        bytes.rewind()
        return bytes
    }

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val padding = (14 * resources.displayMetrics.density).toInt()
        setPadding(padding, padding, padding, padding)
    }

    private fun button(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val STATUS_ID = 10001
        private const val CAPTURE_REQUEST = 1
        private const val SCREENSHOT_REQUEST = 2
        private const val NOTIFY_REQUEST = 3
        private const val TROOP_SCREENSHOT_REQUEST = 4
        private const val HERO_SCREENSHOT_REQUEST = 5
        private const val LIMIT_FIELD_ID = 10010
        private const val PORTRAIT_REQUEST = 6
    }
}
