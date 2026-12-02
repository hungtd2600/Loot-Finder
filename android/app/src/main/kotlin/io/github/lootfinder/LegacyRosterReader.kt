package io.github.lootfinder
import android.content.Context
import android.util.Base64
import org.json.JSONArray
/** Read-only migration adapter, never used by a running session. */
internal class LegacyRosterReader(context:Context,profileId:String) {
    private val preferences=AppData.get(context).section("legacy_search")
    private val profile=BattleProfiles.prefix(profileId)
    val troop: String get() = preferences.getString(profile + "troop", "").orEmpty()
    val extras: List<String> get() {
        val old = preferences.getStringSet(profile + "extras", emptySet()).orEmpty().sorted()
        val saved = preferences.getString(profile + "extra_order", null) ?: return old
        return runCatching {
            val order = JSONArray(saved)
            List(order.length()) { order.getString(it) }.distinct()
        }.getOrDefault(old)
    }
    val battleLimit: Int get() = preferences.getInt(profile + "battle_limit", 1).coerceAtLeast(0)
    val heroes: Boolean get() = preferences.getBoolean(profile + "heroes", preferences.contains(profile+"troop"))
    val names: List<String> get() = preferences.all.keys.filter { it.startsWith(MODEL_PREFIX) }
        .map { it.removePrefix(MODEL_PREFIX) }.sorted()
    val heroNames: List<String> get() = (defaultHeroes + preferences.all.keys
        .filter { it.startsWith(HERO_PREFIX) }.map { it.removePrefix(HERO_PREFIX) }.sorted()).distinct()
    val selectedHeroes: List<String> get() = List(4) { index ->
        preferences.getString(profile + "hero_$index", null) ?: defaultHeroes[index]
    }

    fun model(name: String, hero: Boolean = false): ByteArray? {
        val index = if (hero) defaultHeroes.indexOf(name) else -1
        val prefix = if (hero) HERO_PREFIX else MODEL_PREFIX
        val custom = preferences.getString(prefix + name, null)?.let {
            runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull()
                ?.takeIf { bytes -> bytes.size == Native.BUTTON_BYTES }
        }
        return custom ?: if (index >= 0) Native.defaultHero(index) else null
    }

    fun sampleRegion(name: String, hero: Boolean): SampleRegion? =
        SampleRegion.decode(preferences.getString(sourceKey(name, hero), null))

    fun hasConfirmedModel(name: String, hero: Boolean = false): Boolean =
        preferences.contains((if (hero) HERO_PREFIX else MODEL_PREFIX) + name) && model(name, hero) != null

    fun isSiege(name: String): Boolean = preferences.getBoolean("siege:$name", false)


    private fun sourceKey(name:String,hero:Boolean)="source:"+(if(hero) HERO_PREFIX else MODEL_PREFIX)+name
    companion object {
        private val portraitLock = Any()
        private const val MODEL_PREFIX = "model:"
        private const val HERO_PREFIX = "hero:"
        val defaultHeroes = (1..4).map { "Tướng mẫu $it" }
        val resourceNames = listOf("Vàng", "Tiên dược", "Hắc tiên dược")
        val defaults get() = intArrayOf(1_000_000, 1_000_000, 10_000)
    }
}
