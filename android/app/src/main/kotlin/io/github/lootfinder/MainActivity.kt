package io.github.lootfinder

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import java.util.Locale

class MainActivity : Activity() {
    private var sameProfile = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    override fun onResume() {
        super.onResume()
        if (findViewById<TextView>(STATUS_ID) != null) showHome()
    }

    private fun showHome() {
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
            val format = NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN"))
            text = listOf("Gold", "Elixir", "Dark Elixir").zip(Native.limits.asList())
                .joinToString("   ·   ") { (resource, limit) -> "$resource ≥ ${format.format(limit)}" }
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
        root.addView(TextView(this).apply {
            text = "Sau khi bạn đồng ý chia sẻ màn hình, Loot Finder sẽ mở Clash of Clans và tiếp tục từ màn nhận ra."
        })
        root.addView(button(if (ProjectionService.running) "Dừng tìm" else "Bắt đầu tìm") {
            if (ProjectionService.running) {
                startService(Intent(this, ProjectionService::class.java).setAction(ProjectionService.STOP))
                window.decorView.postDelayed({ showHome() }, 300)
            } else {
                startSearch()
            }
        }.apply { isEnabled = calibrated || ProjectionService.running })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun startSearch() {
        if (!GestureService.connected) {
            toast("Hãy bật dịch vụ Loot Finder trong Cài đặt trợ năng.")
            return
        }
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

    @Suppress("DEPRECATION")
    private fun chooseScreenshot(reuse: Boolean) {
        sameProfile = reuse
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE), SCREENSHOT_REQUEST)
    }

    @Deprecated("Activity result callbacks are used with the platform Activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            CAPTURE_REQUEST -> {
                val game = packageManager.getLaunchIntentForPackage(GestureService.GAME)
                if (game == null) {
                    toast("Không tìm thấy Clash of Clans trên điện thoại.")
                    return
                }
                startForegroundService(Intent(this, ProjectionService::class.java)
                    .setAction(ProjectionService.START).putExtra(ProjectionService.GRANT, data))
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
        }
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
        val rgba = java.nio.ByteBuffer.allocateDirect(stride * height)
        val colors = IntArray(width)
        for (y in 0 until height) {
            bitmap.getPixels(colors, 0, width, 0, y, width, 1)
            for (color in colors) rgba.putInt((color shl 8) or (color ushr 24))
        }
        rgba.rewind()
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
    }
}
