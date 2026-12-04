package com.soundwave.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class TriggerCfg(
    val id: Int,
    var xFrac: Float,
    var yFrac: Float,
    var sizeDp: Int = 72,
    var alphaPct: Int = 70,
    var cps: Int = 20,
    var ms: Int = 50,
    var useMs: Boolean = false,
    var toggleMode: Boolean = false
) {
    fun intervalMs(): Float = if (useMs) ms.toFloat() else 1000f / cps.coerceAtLeast(1)
}

object Prefs {
    const val MAX_BUTTONS = 6
    const val MIN_SIZE = 36
    const val MAX_SIZE = 200
    const val MIN_ALPHA = 15
    const val MAX_ALPHA = 80
    const val MAX_CPS = 50
    const val MIN_MS = 20
    const val MAX_MS = 1000

    private fun sp(c: Context) =
        c.applicationContext.getSharedPreferences("sw_prefs", Context.MODE_PRIVATE)

    fun secretCode(c: Context): String = sp(c).getString("code", "1337") ?: "1337"
    fun setSecretCode(c: Context, v: String) = sp(c).edit().putString("code", v).apply()

    fun sound(c: Context): Boolean = sp(c).getBoolean("sound", true)
    fun setSound(c: Context, v: Boolean) = sp(c).edit().putBoolean("sound", v).apply()

    fun vibro(c: Context): Boolean = sp(c).getBoolean("vibro", true)
    fun setVibro(c: Context, v: Boolean) = sp(c).edit().putBoolean("vibro", v).apply()

    fun targetPkg(c: Context): String? = sp(c).getString("target", null)
    fun setTargetPkg(c: Context, v: String?) = sp(c).edit().putString("target", v).apply()

    fun bubbleX(c: Context): Float = sp(c).getFloat("bx", 0.02f)
    fun bubbleY(c: Context): Float = sp(c).getFloat("by", 0.30f)
    fun setBubble(c: Context, x: Float, y: Float) =
        sp(c).edit().putFloat("bx", x).putFloat("by", y).apply()

    fun loadTriggers(c: Context): MutableList<TriggerCfg> {
        val list = mutableListOf<TriggerCfg>()
        val raw = sp(c).getString("triggers", null)
        if (raw != null) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(
                        TriggerCfg(
                            id = o.getInt("id"),
                            xFrac = o.getDouble("x").toFloat(),
                            yFrac = o.getDouble("y").toFloat(),
                            sizeDp = o.optInt("size", 72),
                            alphaPct = o.optInt("alpha", 70),
                            cps = o.optInt("cps", 20),
                            ms = o.optInt("ms", 50),
                            useMs = o.optBoolean("useMs", false),
                            toggleMode = o.optBoolean("toggle", false)
                        )
                    )
                }
            } catch (_: Exception) {
            }
        }
        if (list.isEmpty()) list.add(TriggerCfg(1, 0.80f, 0.60f))
        return list
    }

    fun saveTriggers(c: Context, list: List<TriggerCfg>) {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("x", t.xFrac.toDouble())
                put("y", t.yFrac.toDouble())
                put("size", t.sizeDp)
                put("alpha", t.alphaPct)
                put("cps", t.cps)
                put("ms", t.ms)
                put("useMs", t.useMs)
                put("toggle", t.toggleMode)
            })
        }
        sp(c).edit().putString("triggers", arr.toString()).apply()
    }
}
