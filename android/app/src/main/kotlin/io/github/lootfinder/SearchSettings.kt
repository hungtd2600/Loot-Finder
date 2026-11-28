package io.github.lootfinder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest

internal class SearchSettings(private val context: Context) {
    private val preferences = context.getSharedPreferences("search_settings", Context.MODE_PRIVATE)

    val limits: IntArray get() = IntArray(resourceNames.size) { index ->
        preferences.getInt("limit_$index", defaults[index])
    }
    val troop: String get() = preferences.getString("troop", "").orEmpty()
    val extras: List<String> get() {
        val old = preferences.getStringSet("extras", emptySet()).orEmpty().sorted()
        val saved = preferences.getString("extra_order", null) ?: return old
        return runCatching {
            val order = JSONArray(saved)
            List(order.length()) { order.getString(it) }.distinct()
        }.getOrDefault(old)
    }
    val battleLimit: Int get() = preferences.getInt("battle_limit", 1).coerceAtLeast(0)
    val heroes: Boolean get() = preferences.getBoolean("heroes", true)
    val names: List<String> get() = preferences.all.keys.filter { it.startsWith(MODEL_PREFIX) }
        .map { it.removePrefix(MODEL_PREFIX) }.sorted()
    val heroNames: List<String> get() = defaultHeroes + preferences.all.keys
        .filter { it.startsWith(HERO_PREFIX) }.map { it.removePrefix(HERO_PREFIX) }.sorted()
    val selectedHeroes: List<String> get() = List(4) { index ->
        preferences.getString("hero_$index", null) ?: defaultHeroes[index]
    }

    fun model(name: String, hero: Boolean = false): ByteArray? {
        val index = if (hero) defaultHeroes.indexOf(name) else -1
        if (index >= 0) return Native.defaultHero(index)
        val prefix = if (hero) HERO_PREFIX else MODEL_PREFIX
        return preferences.getString(prefix + name, null)?.let {
            runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull()
                ?.takeIf { bytes -> bytes.size == Native.BUTTON_BYTES }
        }
    }

    fun saveModel(name: String, model: ByteArray, hero: Boolean = false) {
        val prefix = if (hero) HERO_PREFIX else MODEL_PREFIX
        preferences.edit().putString(prefix + name, Base64.encodeToString(model, Base64.NO_WRAP)).apply()
    }

    fun saveRoster(troop: String, extras: List<String>, heroes: List<String>, useHeroes: Boolean) {
        preferences.edit().apply {
            putString("troop", troop)
            putString("extra_order", JSONArray(extras).toString())
            putBoolean("heroes", useHeroes)
            heroes.forEachIndexed { index, name -> putString("hero_$index", name) }
        }.apply()
    }

    fun remember(limits: IntArray, battleLimit: Int) {
        val edit = preferences.edit().putInt("battle_limit", battleLimit)
        limits.forEachIndexed { index, value -> edit.putInt("limit_$index", value) }
        edit.apply()
    }

    private fun portraitFile(name: String, hero: Boolean): AtomicFile {
        val key = (if (hero) HERO_PREFIX else MODEL_PREFIX) + name
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        val file = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return AtomicFile(File(context.filesDir, "portraits/$file.png"))
    }

    private fun bundledPortrait(name: String, hero: Boolean): String? {
        val defaultIndex = if (hero) defaultHeroes.indexOf(name) else -1
        if (defaultIndex >= 0) return "hero-$defaultIndex"
        val template = model(name, hero) ?: return null
        if (hero) {
            val found = defaultHeroes.indices.singleOrNull { index ->
                Native.defaultHero(index)?.let { Native.samePortrait(template, it, true) } == true
            }
            return found?.let { "hero-$it" }
        }
        val sample = context.assets.open("portraits/dragon.bin").use { it.readBytes() }
        return "dragon".takeIf { Native.samePortrait(template, sample, false) }
    }

    fun portrait(name: String, hero: Boolean): Bitmap? = synchronized(portraitLock) {
        val file = portraitFile(name, hero)
        val stored = runCatching { file.openRead().use { BitmapFactory.decodeStream(it) } }.getOrNull()
        stored ?: bundledPortrait(name, hero)?.let { sample ->
            context.assets.open("portraits/$sample.png").use { BitmapFactory.decodeStream(it) }
        }
    }

    fun needsPortrait(name: String, hero: Boolean): Boolean = synchronized(portraitLock) {
        !portraitFile(name, hero).baseFile.exists() && bundledPortrait(name, hero) == null
    }

    fun savePortrait(name: String, hero: Boolean, bitmap: Bitmap, onlyIfMissing: Boolean = false) {
        synchronized(portraitLock) {
            if (onlyIfMissing && !needsPortrait(name, hero)) return
            val file = portraitFile(name, hero)
            val stream = file.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
        }
    }

    fun lastSeen(name: String): Long = preferences.getLong("last_seen:$name", 0)

    fun recordSeen(names: List<String>, at: Long) {
        val edit = preferences.edit()
        names.forEach { edit.putLong("last_seen:$it", at) }
        edit.apply()
    }

    companion object {
        private val portraitLock = Any()
        private const val MODEL_PREFIX = "model:"
        private const val HERO_PREFIX = "hero:"
        val defaultHeroes = (1..4).map { "Tướng mẫu $it" }
        val resourceNames = listOf("Vàng", "Tiên dược", "Hắc tiên dược")
        val defaults get() = intArrayOf(1_000_000, 1_000_000, 10_000)
    }
}
