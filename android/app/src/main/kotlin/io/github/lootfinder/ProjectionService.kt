package io.github.lootfinder

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.Display

class ProjectionService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var nativeHandle = 0L
    private var startAt = 0L
    private var lastImageAt = 0L
    private var nextSampleAt = 0L
    private var pendingGesture: String? = null
    private var gestureDeadline = 0L
    private var gameSeen = false
    private var validSince = 0L
    private var invalidSince = 0L
    private var finishing = false
    private var troops = emptyList<String>()
    private var heroes = emptyList<String>()
    private var unitNames = emptyList<String>()
    private val searchSettings by lazy { SearchSettings(this) }
    private var battleLimit = 1
    private var completed = 0L
    @Volatile private var accepting = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() = finish("Android đã dừng chia sẻ màn hình.")

        override fun onCapturedContentResize(width: Int, height: Int) {
            val source = reader ?: return
            if (gameSeen && (width != source.width || height != source.height)) {
                finish("Kích thước vùng chụp đã thay đổi. Hãy kiểm tra chế độ toàn màn hình.")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("LootCapture").apply { start() }
        worker = Handler(thread.looper)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> {
                accepting = false
                worker.post { finish("Bạn đã dừng tìm.") }
            }
            START -> {
                if (running) return START_NOT_STICKY
                val grant = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(GRANT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(GRANT)
                }
                if (grant == null) {
                    status = "Chưa có quyền chụp màn hình."
                    stopSelf()
                    return START_NOT_STICKY
                }
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, "Phiên tìm nhà", NotificationManager.IMPORTANCE_LOW)
                )
                status = "Đang mở Clash of Clans."
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                } else {
                    startForeground(NOTIFICATION, notification())
                }
                running = true
                accepting = true
                val limits = intent.getIntArrayExtra(LIMITS) ?: SearchSettings.defaults
                val names = intent.getStringArrayListExtra(TROOPS).orEmpty()
                val heroes = intent.getStringArrayListExtra(HEROES).orEmpty()
                battleLimit = intent.getIntExtra(BATTLE_LIMIT, 1).coerceAtLeast(0)
                worker.post { begin(grant, limits, names, heroes) }
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(grant: Intent, limits: IntArray, names: List<String>, selectedHeroes: List<String>) {
        if (!accepting) return
        try {
            val profile = Profile.read(this) ?: return finish("Bạn cần hiệu chỉnh trước khi tìm.")
            troops = names
            heroes = selectedHeroes
            unitNames = names + heroes
            val settings = searchSettings
            fun packModels(labels: List<String>, hero: Boolean): ByteArray? {
                val packed = ByteArray(labels.size * Native.BUTTON_BYTES)
                labels.forEachIndexed { index, name ->
                    val model = settings.model(name, hero)
                    if (model == null) {
                        finish("Hãy thêm lại mẫu $name.")
                        return null
                    }
                    model.copyInto(packed, index * Native.BUTTON_BYTES)
                }
                return packed
            }
            val models = packModels(troops, false) ?: return
            val heroModels = packModels(heroes, true) ?: return
            nativeHandle = Native.create(profile.nativeBounds(), profile.button, profile.digits, limits, models, heroModels)
            if (nativeHandle == 0L) return finish("Bộ mẫu chữ số chưa đủ. Hãy kiểm tra phần hiệu chỉnh.")
            Log.i(TAG, "Session limits: ${limits.joinToString(" / ")}. Đội hình: ${unitNames.joinToString().ifEmpty { "Thủ công" }}")
            val capture = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, grant)
                ?: return finish("Android không cấp phiên chụp màn hình.")
            projection = capture
            capture.registerCallback(projectionCallback, worker)
            startAt = SystemClock.elapsedRealtime()
            Log.i(TAG, "Waiting for the game display to settle in landscape")
            openDisplayWhenReady(profile, capture)
        } catch (error: Exception) {
            Log.w(TAG, "Capture setup failed", error)
            finish("Không mở được phiên chụp màn hình. Hãy cấp quyền lại.")
        } catch (error: LinkageError) {
            Log.e(TAG, "Rust library unavailable", error)
            finish("Thư viện nhận diện không phù hợp với thiết bị.")
        }
    }

    private fun openDisplayWhenReady(profile: Profile, capture: MediaProjection) {
        if (!accepting) return
        if (!GestureService.connected) return finish("Dịch vụ chạm đã ngắt. Phiên tìm đã dừng.")
        val now = SystemClock.elapsedRealtime()
        if (now - startAt >= GAME_DISPLAY_TIMEOUT_MS) {
            return finish("Chưa thấy Clash of Clans ở màn hình ngang. Hãy kiểm tra game rồi thử lại.")
        }
        if (!GestureService.inGame || !matchesDisplay(profile)) {
            validSince = 0
        } else if (validSince == 0L) {
            validSince = now
        } else if (now - validSince >= 500) {
            try {
                val source = ImageReader.newInstance(profile.width, profile.height, PixelFormat.RGBA_8888, 2)
                reader = source
                source.setOnImageAvailableListener({ readImage(it, profile) }, worker)
                display = capture.createVirtualDisplay(
                    "LootFinder", profile.width, profile.height, resources.displayMetrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, source.surface, null, worker
                ) ?: return finish("Không mở được luồng ảnh màn hình.")
                lastImageAt = now
                Log.i(TAG, "Capture ready for profile ${profile.width}x${profile.height}")
                worker.postDelayed(watchdog, 500)
            } catch (error: Exception) {
                Log.w(TAG, "Capture display setup failed", error)
                finish("Không mở được luồng ảnh. Hãy cấp quyền chia sẻ lại.")
            }
            return
        }
        worker.postDelayed({ openDisplayWhenReady(profile, capture) }, 100)
    }

    @Suppress("DEPRECATION")
    private fun displaySize(): Point? {
        // The frame and Accessibility gestures use the entire display, including the cutout area.
        // Samsung's app window metrics can exclude that area in landscape.
        val screen = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        return screen?.let { Point().also(it::getRealSize) }
    }

    private fun matchesDisplay(profile: Profile): Boolean {
        val size = displaySize() ?: return false
        return size.x == profile.width && size.y == profile.height
    }

    private fun readImage(source: ImageReader, profile: Profile) {
        if (!accepting) return
        try {
            val result = source.acquireLatestImage()?.use { image ->
                val now = SystemClock.elapsedRealtime()
                lastImageAt = now
                if (pendingGesture != null || now < nextSampleAt) return
                nextSampleAt = now + 180
                if (!GestureService.inGame) return
                if (!matchesDisplay(profile) || image.width != profile.width || image.height != profile.height) {
                    if (invalidSince == 0L) invalidSince = now
                    if (now - invalidSince >= 1_000) {
                        Log.i(TAG, "Size mismatch. Display ${displaySize()}, image ${image.width}x${image.height}")
                        return finish("Màn hình khác kích thước ảnh hiệu chỉnh. Phiên tìm đã dừng.")
                    }
                    return
                }
                invalidSince = 0
                if (!gameSeen) {
                    gameSeen = true
                    Log.i(TAG, "Game capture matches the calibrated full display")
                }
                val plane = image.planes.single()
                if (plane.pixelStride != 4) return finish("Không hỗ trợ định dạng ảnh của điện thoại này.")
                val pixels = plane.buffer.slice()
                val command = Native.step(nativeHandle, pixels, image.width, image.height, plane.rowStride, now)
                    ?: return finish("Không phân tích được ảnh. Hãy kiểm tra lại hiệu chỉnh.")
                if (command.size > 7 && accepting) {
                    recordPortraits(command, pixels, plane.rowStride)
                }
                command
            } ?: return
            if (!accepting) return
            val unit = result.getOrNull(6)?.let(unitNames::getOrNull).orEmpty()
            val loot = "Gold %,d · Elixir %,d · Dark %,d".format(result[1], result[2], result[3])
            when (result[0]) {
                1 -> tap(profile, "Tiếp theo", profile.next.exactCenterX(), profile.next.exactCenterY(), loot)
                2 -> {
                    if (!GestureService.inGame) return finish("Game đã rời màn hình trong lúc nhận diện.")
                    vibrate()
                    if (troops.isEmpty()) finish("Đã tìm được nhà đạt ngưỡng. $loot")
                    else publish("Đã tìm được nhà đạt ngưỡng. Đang chuẩn bị thả ${troops.first()}.")
                }
                3 -> finish("Tạm dừng vì chưa xác nhận đã sang nhà mới. Hãy kiểm tra trong game.")
                4 -> finish("Tạm dừng vì chưa đọc chắc cả ba số. Hãy kiểm tra ảnh hiệu chỉnh.")
                5 -> finish("Chưa thấy nút Tiếp theo. Hãy mở màn hình xem nhà đối thủ rồi thử lại.")
                6 -> publish("Đã xác nhận sang nhà mới. Đang đọc tài nguyên.")
                7 -> gesture(profile, "Thu nhỏ", "Đang thu nhỏ bản đồ.") { valid, done ->
                    GestureService.pinch(profile.width, profile.height, valid, done)
                }
                8 -> tap(profile, "Chiến đấu", 176f, 958f)
                9 -> tap(profile, "Tìm trận đấu", 345f, 789f)
                10 -> tap(profile, "Tấn công", 1958f, 975f)
                11 -> finish("Tạm dừng vì chưa nhận ra màn hình Clash of Clans. Hãy kiểm tra trong game.")
                13 -> transitionTimeout("Chiến đấu")
                14 -> transitionTimeout("Tìm trận đấu")
                15 -> transitionTimeout("Tấn công")
                16 -> publish("Đã nhận ra màn xem nhà. Đang đọc tài nguyên.")
                20 -> move(profile, result, "Vuốt lên", false)
                21 -> move(profile, result, "Vuốt trái", false)
                22 -> move(profile, result, "Chỉnh camera để tìm vạch đỏ", false)
                23 -> tap(profile, unit, result[1].toFloat(), result[2].toFloat())
                24 -> tap(profile, "Thả $unit tại A", result[1].toFloat(), result[2].toFloat())
                25 -> move(profile, result, "Thả $unit. Còn ${result[5]} quân.", true)
                26 -> publish("Ô $unit đã hết. Đang chuyển ô.")
                27 -> finish("Tạm dừng vì chưa xác định được đoạn thả dọc vạch đỏ.")
                28 -> finish("Tạm dừng vì chưa nhận ra ô $unit.")
                29 -> finish("Tạm dừng vì chưa đọc chắc trạng thái ô $unit.")
                30 -> finish("Tạm dừng vì số quân chưa giảm sau hai lượt kéo.")
                31 -> finish("Tạm dừng vì màn hình hoặc vị trí thả đã thay đổi.")
                34 -> publish("Đã thả $unit tại A.")
                35 -> publish("Đã xử lý xong đội hình. Đang chờ nút Về làng (tối đa 3 phút).")
                36 -> tap(profile, "Về làng", result[1].toFloat(), result[2].toFloat())
                37 -> onVillage(result[5] != 0)
                38 -> finish("Tạm dừng vì đã chờ 3 phút mà chưa thấy nút Về làng.")
                39 -> transitionTimeout("Về làng")
                40 -> finish("Tạm dừng vì chưa xác nhận được $unit đã xuống sân.")
                41 -> publish("Thanh quân không có $unit. Đang chuyển ô.")
                42 -> {
                    val name = heroes.getOrNull(result[1])
                    finish(if (name == null) "Tạm dừng vì đội hình tướng chưa ổn định."
                        else "Tạm dừng vì chưa xác nhận được $name trên thanh quân.")
                }
                43 -> publish("Đã xác nhận cả bốn tướng trên thanh quân.")
                44 -> publish("Đã thả đủ bốn tướng. Đợi 3 giây trước khi kích hoạt kỹ năng.")
                45 -> tap(profile, "Kỹ năng $unit", result[1].toFloat(), result[2].toFloat())
                46 -> publish("Ô kỹ năng $unit đã chuyển xám. Đang chuyển tướng.")
                47 -> finish("Tạm dừng vì chưa xác nhận được kỹ năng $unit.")
            }
        } catch (error: Exception) {
            Log.w(TAG, "Capture frame failed", error)
            finish("Không đọc được khung hình. Phiên tìm đã dừng.")
        }
    }

    private fun onVillage(played: Boolean) {
        if (played) completed++
        val progress = if (battleLimit == 0) "$completed trận" else "$completed/$battleLimit trận"
        if (!accepting) return
        if (completed == battleLimit.toLong() && battleLimit > 0) {
            finish("Đã hoàn tất $progress và về làng chính.")
        } else {
            Native.nextBattle(nativeHandle)
            publish("Đã về làng chính. Đã đánh $progress. Đang tìm nhà tiếp theo.")
        }
    }

    private fun recordPortraits(command: IntArray, pixels: java.nio.ByteBuffer, stride: Int) {
        val seen = mutableListOf<String>()
        for (offset in 7..command.size - 5 step 5) {
            val unit = command[offset]
            val name = unitNames.getOrNull(unit) ?: continue
            val hero = unit >= troops.size
            if (hero) seen.add(name)
            try {
                if (!searchSettings.needsPortrait(name, hero)) continue
                val x = command[offset + 1]
                val y = command[offset + 2]
                val width = command[offset + 3]
                val height = command[offset + 4]
                val colors = IntArray(width * height)
                for (row in 0 until height) {
                    for (col in 0 until width) {
                        val i = (y + row) * stride + (x + col) * 4
                        val r = pixels.get(i).toInt() and 255
                        val g = pixels.get(i + 1).toInt() and 255
                        val b = pixels.get(i + 2).toInt() and 255
                        colors[row * width + col] = android.graphics.Color.rgb(r, g, b)
                    }
                }
                val image = android.graphics.Bitmap.createBitmap(colors, width, height, android.graphics.Bitmap.Config.ARGB_8888)
                searchSettings.savePortrait(name, hero, image, onlyIfMissing = true)
            } catch (error: Exception) {
                Log.w(TAG, "Unable to save portrait for $name", error)
            }
        }
        if (seen.isNotEmpty()) searchSettings.recordSeen(seen, System.currentTimeMillis())
    }

    private fun transitionTimeout(button: String) {
        finish("Tạm dừng. Đã bấm $button nhưng chưa xác nhận được màn kế tiếp.")
    }

    private fun tap(profile: Profile, button: String, x: Float, y: Float, loot: String? = null) {
        val message = if (loot == null) "Đang bấm $button." else "Đang kiểm tra chuyển nhà. $loot"
        gesture(profile, button, message) { valid, done -> GestureService.tap(x, y, valid, done) }
    }

    private fun move(profile: Profile, command: IntArray, label: String, hold: Boolean) {
        gesture(profile, label, label, timeoutMs = if (hold) 4_000 else 2_000) { valid, done ->
            GestureService.move(command[1].toFloat(), command[2].toFloat(),
                command[3].toFloat(), command[4].toFloat(), hold, valid, done)
        }
    }

    private fun gesture(
        profile: Profile,
        label: String,
        message: String,
        timeoutMs: Long = 2_000,
        send: (valid: () -> Boolean, done: (Boolean) -> Unit) -> Unit,
    ) {
        pendingGesture = label
        gestureDeadline = SystemClock.elapsedRealtime() + timeoutMs
        val deadline = gestureDeadline
        publish(message)
        send({
            accepting && matchesDisplay(profile) && SystemClock.elapsedRealtime() < deadline
        }) { completed ->
            worker.post {
                if (!accepting) return@post
                if (!completed) return@post finish("Tạm dừng vì thao tác $label chưa hoàn tất.")
                Log.i(TAG, "Gesture completed once: $label")
                // Discard any image queued before the gesture completed.
                reader?.acquireLatestImage()?.close()
                pendingGesture = null
                nextSampleAt = SystemClock.elapsedRealtime()
            }
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (!accepting) return
            val now = SystemClock.elapsedRealtime()
            when {
                !GestureService.connected -> finish("Dịch vụ chạm đã ngắt. Phiên tìm đã dừng.")
                pendingGesture != null && now >= gestureDeadline ->
                    finish("Tạm dừng vì chưa nhận được kết quả thao tác $pendingGesture.")
                gameSeen && !GestureService.inGame -> finish("Game không còn ở trước màn hình. Phiên tìm đã dừng.")
                !gameSeen && now - startAt >= GAME_DISPLAY_TIMEOUT_MS -> finish("Hết thời gian chờ mở Clash of Clans.")
                now - lastImageAt >= 12_000 -> finish("Đã mất luồng ảnh màn hình. Phiên tìm đã dừng.")
                else -> worker.postDelayed(this, 500)
            }
        }
    }

    private fun publish(message: String) {
        status = message
        Log.i(TAG, message)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification())
    }

    private fun finish(message: String) {
        if (finishing) return
        finishing = true
        accepting = false
        publish(message)
        release()
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    private fun release() {
        worker.removeCallbacks(watchdog)
        reader?.setOnImageAvailableListener(null, null)
        display?.release()
        display = null
        reader?.close()
        reader = null
        projection?.unregisterCallback(projectionCallback)
        projection?.stop()
        projection = null
        if (nativeHandle != 0L) {
            Native.dispose(nativeHandle)
            nativeHandle = 0L
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText(status))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(!finishing)
        if (!finishing) {
            val stop = PendingIntent.getService(
                this, 0, Intent(this, ProjectionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, "Dừng", stop).build())
        }
        return builder.build()
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        if (vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createOneShot(160, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    override fun onDestroy() {
        accepting = false
        running = false
        worker.post {
            release()
            thread.quitSafely()
        }
        super.onDestroy()
    }

    companion object {
        const val START = "io.github.lootfinder.START"
        const val STOP = "io.github.lootfinder.STOP"
        const val BATTLE_LIMIT = "battle_limit"
        const val GRANT = "capture_grant"
        const val LIMITS = "search_limits"
        const val TROOPS = "selected_troops"
        const val HEROES = "deploy_heroes"
        private const val TAG = "LootFinder"
        private const val CHANNEL = "loot_session"
        private const val NOTIFICATION = 2701
        private const val GAME_DISPLAY_TIMEOUT_MS = 45_000L
        @Volatile var running: Boolean = false
            private set
        @Volatile var status: String = "Sẵn sàng hiệu chỉnh."
            private set
    }
}
