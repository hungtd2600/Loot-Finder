package io.github.lootfinder

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

internal class RosterEditor(
    private val context: Context,
    private val settings: SearchSettings,
    private val close: () -> Unit,
    private val addModel: (Boolean) -> Unit,
    private val replacePortrait: (String, Boolean) -> Unit,
) : ScrollView(context) {
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(20))
    }

    init {
        addView(content)
        render()
    }

    private fun render() {
        val position = scrollY
        content.removeAllViews()
        val primary = settings.troop
        val extras = settings.extras.filter { it != primary && it in settings.names }
        val heroes = settings.selectedHeroes
        val heroEnabled = settings.heroes
        val buttons = LinearLayout(context).apply {
            addView(button("Quay lại", close))
            addView(button("Thêm mẫu quân") { addModel(false) })
            addView(button("Thêm mẫu tướng") { addModel(true) })
        }
        content.addView(buttons)
        val troopPanel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val heroPanel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (resources.configuration.screenWidthDp >= 700) {
            content.addView(LinearLayout(context).apply {
                addView(troopPanel, LinearLayout.LayoutParams(0, -2, 1f))
                addView(heroPanel, LinearLayout.LayoutParams(0, -2, 3.3f))
            })
        } else {
            content.addView(troopPanel)
            content.addView(heroPanel)
        }
        section("Quân triển khai", troopPanel)
        val troopCards = listOf(card(context, settings, primary, false, "Quân chính") {
            choose("Quân chính", listOf("") + settings.names, primary) { name ->
                settings.saveRoster(name, extras.filter { it != name }, heroes, settings.heroes)
                render()
            }
        }) + extras.mapIndexed { index, name ->
            card(context, settings, name, false, "${index + 2} · Bổ sung") {
                unitActions(name, false, extras, index) { selected ->
                    settings.saveRoster(primary, selected, heroes, settings.heroes)
                    render()
                }
            }
        }
        troopPanel.addView(strip(context, troopCards))
        section("Tướng triển khai", heroPanel)
        heroPanel.addView(android.widget.CheckBox(context).apply {
            text = "Thả 4 tướng tại điểm A"
            isChecked = heroEnabled
            setOnCheckedChangeListener { _, checked ->
                settings.saveRoster(primary, extras, heroes, checked)
            }
        })
        heroPanel.addView(strip(context, heroes.mapIndexed { index, name ->
            card(context, settings, name, true, "Tướng ${index + 1}") {
                unitActions(name, true, heroes, index) { selected ->
                    settings.saveRoster(primary, extras, selected, settings.heroes)
                    render()
                }
            }
        }))
        section("Mẫu quân đã lưu")
        if (settings.names.isEmpty()) content.addView(TextView(context).apply { text = "Chưa có mẫu quân." })
        content.addView(strip(context, settings.names.map { name ->
            val badge = when (name) {
                primary -> "Quân chính"
                in extras -> "Đã chọn"
                else -> "Chưa chọn"
            }
            card(context, settings, name, false, badge) {
                val actions = linkedMapOf<String, () -> Unit>()
                if (name != primary) {
                    actions["Dùng làm quân chính"] = {
                        settings.saveRoster(name, extras - name, heroes, settings.heroes)
                        render()
                    }
                    actions[if (name in extras) "Bỏ khỏi quân bổ sung" else "Thêm vào quân bổ sung"] = {
                        val updated = if (name in extras) extras - name else extras + name
                        settings.saveRoster(primary, updated, heroes, settings.heroes)
                        render()
                    }
                }
                actions["Thay ảnh hiển thị"] = { replacePortrait(name, false) }
                menu(name, actions)
            }
        }))
        section("Mẫu tướng đã lưu")
        content.addView(strip(context, settings.heroNames.map { name ->
            val index = heroes.indexOf(name)
            card(context, settings, name, true, if (index >= 0) "Đang ở ô ${index + 1}" else "Chưa chọn") {
                val actions = linkedMapOf<String, () -> Unit>()
                if (index < 0) actions["Thêm vào đội hình"] = {
                    val slots = heroes.mapIndexed { i, hero -> "${i + 1}. $hero" }
                    choose("Thay tướng ở vị trí", slots, "") { slot ->
                        val updated = heroes.toMutableList().apply { set(slots.indexOf(slot), name) }
                        settings.saveRoster(primary, extras, updated, settings.heroes)
                        render()
                    }
                }
                actions["Thay ảnh hiển thị"] = { replacePortrait(name, true) }
                menu(name, actions)
            }
        }))
        post { scrollTo(0, position) }
    }

    private fun unitActions(name: String, hero: Boolean, list: List<String>, index: Int, update: (List<String>) -> Unit) {
        val actions = linkedMapOf<String, () -> Unit>()
        fun move(to: Int) = update(list.toMutableList().apply { add(to, removeAt(index)) })
        if (index > 0) actions["Chuyển sang trái"] = { move(index - 1) }
        if (index < list.lastIndex) actions["Chuyển sang phải"] = { move(index + 1) }
        if (hero) {
            actions["Đổi tướng"] = {
                choose("Tướng ${index + 1}", settings.heroNames.filter { it == name || it !in list }, name) { next ->
                    update(list.toMutableList().apply { set(index, next) })
                }
            }
        } else {
            actions["Bỏ khỏi quân bổ sung"] = { update(list - name) }
        }
        actions["Thay ảnh hiển thị"] = { replacePortrait(name, hero) }
        menu(name, actions)
    }

    private fun menu(title: String, actions: Map<String, () -> Unit>) {
        AlertDialog.Builder(context).setTitle(title)
            .setItems(actions.keys.toTypedArray()) { _, index -> actions.values.elementAt(index).invoke() }
            .setNegativeButton("Quay lại", null).show()
    }

    private fun choose(title: String, choices: List<String>, selected: String, change: (String) -> Unit) {
        AlertDialog.Builder(context).setTitle(title)
            .setSingleChoiceItems(choices.map { it.ifEmpty { "Thả quân thủ công" } }.toTypedArray(),
                choices.indexOf(selected)) { dialog, index ->
                dialog.dismiss()
                change(choices[index])
            }
            .setNegativeButton("Quay lại", null).show()
    }

    private fun section(title: String, container: LinearLayout = content) {
        container.addView(TextView(context).apply {
            text = title
            textSize = 19f
            setPadding(0, dp(12), 0, dp(6))
        })
    }

    private fun button(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        fun strip(context: Context, cards: List<View>): View = HorizontalScrollView(context).apply {
            addView(LinearLayout(context).apply {
                cards.forEach { addView(it) }
            })
        }

        fun card(context: Context, settings: SearchSettings, name: String, hero: Boolean, position: String,
                 action: (() -> Unit)? = null): View {
            fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
            val portrait = if (name.isNotEmpty()) settings.portrait(name, hero) else null
            val title = name.ifEmpty { "Thả thủ công" }
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(126), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setPadding(dp(8), dp(6), dp(8), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(18, 47, 55))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.rgb(64, 100, 105))
                }
                fun label(value: String, size: Float, tint: Int, lines: Int = 1) {
                    addView(TextView(context).apply {
                        text = value
                        textSize = size
                        gravity = Gravity.CENTER
                        setTextColor(tint)
                        maxLines = lines
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                label(position, 12f, 0xffffd484.toInt())
                if (portrait == null) {
                    addView(TextView(context).apply {
                        text = if (name.isEmpty()) "–" else "Chưa có ảnh"
                        setTextColor(0xffb7cacf.toInt())
                        gravity = Gravity.CENTER
                    }, LinearLayout.LayoutParams(-1, dp(64)))
                } else {
                    addView(ImageView(context).apply {
                        setImageBitmap(portrait)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }, LinearLayout.LayoutParams(dp(93), dp(64)))
                }
                label(title, 15f, Color.WHITE, 2)
                if (hero) {
                    val at = settings.lastSeen(name)
                    val status = if (at == 0L) "Chưa ghi nhận" else
                        "Nhận ra lần cuối\n" + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))
                    label(status, 11f, 0xffb7cacf.toInt(), 2)
                }
                if (action != null) {
                    isFocusable = true
                    contentDescription = "$position, $title"
                    setOnClickListener { action() }
                }
            }
        }
    }
}
