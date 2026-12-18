package com.shadowloc

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 一个收藏点：名字 + GCJ-02 坐标 */
data class Fav(val name: String, val lat: Double, val lng: Double)

/** 轻量本地存储：上次位置、地图 Key、速度模式、收藏点。 */
object Prefs {

    private const val FILE = "shadowloc_prefs"

    private const val K_LAT = "lat"
    private const val K_LNG = "lng"
    private const val K_AMAP_KEY = "amap_key"
    private const val K_AMAP_WEB = "amap_web_key"
    private const val K_AMAP_SEC = "amap_security"
    private const val K_BAIDU_AK = "baidu_ak"
    private const val K_SOURCE = "map_source"
    private const val K_SPEED = "speed_mode"
    private const val K_FAV = "favorites"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // 用字符串存，避免 Float 只有 7 位有效数字带来的 ~1 米误差
    fun lastLat(c: Context): Double =
        sp(c).getString(K_LAT, null)?.toDoubleOrNull() ?: 39.90923

    fun lastLng(c: Context): Double =
        sp(c).getString(K_LNG, null)?.toDoubleOrNull() ?: 116.397428

    fun setLast(c: Context, lat: Double, lng: Double) {
        sp(c).edit().putString(K_LAT, lat.toString()).putString(K_LNG, lng.toString()).apply()
    }

    fun amapKey(c: Context): String = sp(c).getString(K_AMAP_KEY, "") ?: ""

    /** 高德「Web 服务」Key，只用于 restapi.amap.com 的地点搜索，和 Web 端 JS Key 不通用 */
    fun amapWebKey(c: Context): String = sp(c).getString(K_AMAP_WEB, "") ?: ""

    fun amapSecurity(c: Context): String = sp(c).getString(K_AMAP_SEC, "") ?: ""
    fun baiduAk(c: Context): String = sp(c).getString(K_BAIDU_AK, "") ?: ""

    fun setKeys(c: Context, amapKey: String, amapWebKey: String, amapSec: String, baiduAk: String) {
        sp(c).edit()
            .putString(K_AMAP_KEY, amapKey)
            .putString(K_AMAP_WEB, amapWebKey)
            .putString(K_AMAP_SEC, amapSec)
            .putString(K_BAIDU_AK, baiduAk)
            .apply()
    }

    /** amap / baidu / tile */
    fun mapSource(c: Context): String = sp(c).getString(K_SOURCE, "tile") ?: "tile"
    fun setMapSource(c: Context, src: String) {
        sp(c).edit().putString(K_SOURCE, src).apply()
    }

    /** walk / run / bike / drive */
    fun speedMode(c: Context): String = sp(c).getString(K_SPEED, "walk") ?: "walk"
    fun setSpeedMode(c: Context, mode: String) {
        sp(c).edit().putString(K_SPEED, mode).apply()
    }

    /**
     * 收藏点。新格式是 JSON 数组（名字可能含逗号/分号，所以不能用分隔符拼接）；
     * 老的 `lat,lng;lat,lng` 也能读，自动补成「收藏点 N」，下次保存时升级成新格式。
     */
    fun favorites(c: Context): MutableList<Fav> {
        val raw = sp(c).getString(K_FAV, "") ?: ""
        if (raw.isBlank()) return mutableListOf()

        if (raw.trimStart().startsWith("[")) {
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val lat = o.optDouble("lat", Double.NaN)
                    val lng = o.optDouble("lng", Double.NaN)
                    if (lat.isNaN() || lng.isNaN()) return@mapNotNull null
                    val name = o.optString("name").ifBlank { "收藏点 ${i + 1}" }
                    Fav(name, lat, lng)
                }.toMutableList()
            }.getOrElse { mutableListOf() }
        }

        // 旧格式迁移
        return raw.split(";").mapNotNull { item ->
            val p = item.split(",")
            val lat = p.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
            val lng = p.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
            Fav("", lat, lng)
        }.mapIndexed { i, f -> f.copy(name = "收藏点 ${i + 1}") }.toMutableList()
    }

    fun setFavorites(c: Context, list: List<Fav>) {
        sp(c).edit().putString(K_FAV, favoritesToJson(list)).apply()
    }

    /** 导出为空数组表示「无收藏」，导入时也能安全还原 */
    fun favoritesToJson(list: List<Fav>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("name", it.name)
                    .put("lat", it.lat)
                    .put("lng", it.lng)
            )
        }
        return arr.toString()
    }

    /**
     * 解析导出的 JSON 数组；只接受 name/lat/lng 都合法的条目，最多取前 20 个。
     * 返回 null 表示格式不合法（不是数组或 JSON 解析失败）。
     */
    fun parseFavoritesJson(raw: String): List<Fav>? = runCatching {
        val arr = JSONArray(raw.trim())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val lat = o.optDouble("lat", Double.NaN)
            val lng = o.optDouble("lng", Double.NaN)
            if (lat.isNaN() || lng.isNaN()) return@mapNotNull null
            Fav(o.optString("name").ifBlank { "收藏点 ${i + 1}" }, lat, lng)
        }.take(20)
    }.getOrNull()
}
