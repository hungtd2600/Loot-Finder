package io.github.lootfinder

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.util.Base64
import android.view.Display

internal enum class Marker(val label: String, val hint: String) {
    BATTLE("Chiến đấu", "Ở làng chính, khoanh nút Chiến đấu."),
    FIND("Tìm trận đấu", "Khoanh nút Tìm trận đấu."),
    ATTACK("Tấn công", "Khoanh nút Tấn công."),
    PREVIEW("Màn xem nhà", "Ở màn đối thủ, khoanh nút Kết thúc trận chiến để làm mốc phụ cho nút Tiếp theo."),
    ACTIVE("Kết thúc trận chiến · Đang đánh", "Khi có ít nhất một sao, khoanh nút Kết thúc trận chiến."),
    RETURN("Về làng", "Ở màn kết quả, khoanh nút Về làng."),
    SPEED("1x", "Khi nút 1x xuất hiện, khoanh nút 1x."),
    CARD("Thanh quân", "Khoanh sát toàn bộ một ô chưa chọn, từ mép trên đến mép dưới và hai cạnh bên. Chọn ô quân còn lính."),
    SURRENDER("Đầu hàng", "Sau khi thả quân và chưa có sao, khoanh nút Đầu hàng."),
}

internal class DeviceCalibration(context: Context, val size: Point) {
    private val preferences = AppData.get(context).section("calibration:${size.x}x${size.y}")

    fun region(marker: Marker) = SampleRegion.decode(preferences.getString("region_${marker.name}", null))
    fun model(marker: Marker): ByteArray? =
        runCatching { Base64.decode(preferences.getString("model_${marker.name}", null), Base64.NO_WRAP) }
            .getOrNull()?.takeIf { it.size == Native.BUTTON_BYTES }

    fun save(marker: Marker, region: SampleRegion, model: ByteArray) {
        check(preferences.edit().putString("region_${marker.name}", region.encode())
            .putString("model_${marker.name}", Base64.encodeToString(model, Base64.NO_WRAP)).commit())
    }

    fun bounds(): IntArray = Marker.entries.flatMap {
        region(it)?.bounds.toNativeBounds().toList()
    }.toIntArray()

    fun models(): ByteArray = Marker.entries.fold(ByteArray(0)) { bytes, marker ->
        bytes + (model(marker) ?: ByteArray(Native.BUTTON_BYTES))
    }

    companion object {
        fun landscape(context: Context): Point? = context.gameDisplaySize()?.let {
            Point(maxOf(it.x, it.y), minOf(it.x, it.y))
        }
    }
}

internal fun Rect?.toNativeBounds(): IntArray =
    if (this == null) IntArray(4) else intArrayOf(left, top, width(), height())

@Suppress("DEPRECATION")
internal fun Context.gameDisplaySize(): Point? =
    getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        ?.let { Point().also(it::getRealSize) }
