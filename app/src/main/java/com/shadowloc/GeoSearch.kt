package com.shadowloc

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 一条搜索结果。
 *
 * [gcj] 为 true 表示经纬度已经是 GCJ-02（高德返回的就是）；
 * 为 false 表示是 WGS-84（OSM 系的），用之前必须转换。
 */
data class GeoHit(
    val title: String,
    val address: String,
    val lat: Double,
    val lng: Double,
    val gcj: Boolean
)

/** 一次搜索的完整结果。[note] 用于说明降级原因，null 表示没有特殊情况。 */
class GeoOutcome(val source: String, val hits: List<GeoHit>, val note: String?)

/**
 * 地点搜索，按可靠度依次尝试，第一个出结果就返回。
 *
 * 1. **高德 Web 服务** `restapi.amap.com/v5/place/text` —— 需 Key（控制台选「Web 服务」类型）。
 *    国内直连、POI 最全、直接返回 GCJ-02，是最优解。
 *    v3 → v5：v5 是高德"搜索 2.0"，POI 库更新（别名/简称收录更全）、相关性排序明显更好，
 *    且支持 location 距离加权——官方 App 搜得到而 v3 搜不到的点位，v5 基本能补上。
 * 2. **Photon**（komoot 基于 OSM 的地理编码）—— 免 Key，返回 WGS-84。
 *    实测可达，而 Nominatim 是 TLS 直接被 reset，所以把它排在 Nominatim 前面。
 * 3. **Nominatim** —— 免 Key，返回 WGS-84。国内大概率连不上，仅作最后一档。
 *
 * 关于"为什么没有免 Key 的国内接口"：高德 / 百度的网页版内部接口（poiInfo、qt=s 等）
 * 现在都被 WAF、滑块验证挡着，腾讯旧 jsapi 直接返回"此功能未被授权"，
 * 三家正经对外的接口都要 Key。这不是代码能绕过去的，所以免 Key 模式只能靠境外 OSM，
 * 失败时给用户一条明确的"去申请 Key"的路径。
 *
 * 全部是同步阻塞的 HTTPS 调用，必须在子线程执行。
 */
object GeoSearch {

    private const val UA = "ShadowLoc/1.1 (Android)"

    /**
     * [centerLat]/[centerLng] 是当前地图中心（GCJ-02），传给高德做距离加权，
     * 让"离你近的"排在前面——官方 App 搜索准的最大原因就是这个上下文。
     * 为 null 时退化为纯相关性排序。
     */
    fun search(
        query: String,
        amapWebKey: String,
        centerLat: Double? = null,
        centerLng: Double? = null
    ): GeoOutcome {
        val q = query.trim()
        require(q.isNotEmpty()) { "请输入搜索关键词" }

        // 依次尝试，每一步的失败原因攒起来，最后一起报给用户
        val failures = StringBuilder()

        if (amapWebKey.isNotBlank()) {
            try {
                val hits = amap(q, amapWebKey, centerLat, centerLng)
                if (hits.isNotEmpty()) return GeoOutcome("高德", hits, null)
                failures.append("高德：无匹配结果\n")
            } catch (e: Exception) {
                failures.append("高德：${e.brief()}\n")
            }
        } else {
            failures.append("高德：未填 Web 服务 Key\n")
        }

        try {
            val hits = photon(q)
            if (hits.isNotEmpty()) {
                val note =
                    if (amapWebKey.isBlank()) "免 Key 模式：结果来自 OSM，中文 POI 不如高德全" else null
                return GeoOutcome("OSM", hits, note)
            }
            failures.append("Photon：无匹配结果\n")
        } catch (e: Exception) {
            failures.append("Photon：${e.brief()}\n")
        }

        try {
            val hits = nominatim(q)
            if (hits.isNotEmpty()) return GeoOutcome("OSM", hits, "免 Key 模式：结果来自 OSM")
            failures.append("Nominatim：无匹配结果")
        } catch (e: Exception) {
            failures.append("Nominatim：${e.brief()}")
        }

        throw IllegalStateException(failures.toString().trim())
    }

    // ---------------------------------------------------------------- 高德

    /**
     * v5 place/text（搜索 2.0）。
     *
     * 与 v3 的关键差异：
     *  - 参数：`offset` → `page_size`（上限 25），`extensions` → `show_fields`
     *  - 坐标字段仍是 `location`（"lng,lat"），但 `address` 可能是字符串也可能是数组，
     *    必须做双形态解析
     *  - `location` 参数把地图中心传进去，服务端按距离加权排序
     */
    private fun amap(
        q: String,
        key: String,
        centerLat: Double?,
        centerLng: Double?
    ): List<GeoHit> {
        val sb = StringBuilder(
            "https://restapi.amap.com/v5/place/text" +
                    "?key=${enc(key)}&keywords=${enc(q)}" +
                    "&page_size=10&page_num=1&show_fields=name,address,location"
        )
        // GCJ-02 正是高德要的坐标系，内部状态直接可用
        if (centerLat != null && centerLng != null) {
            sb.append("&location=")
                .append(enc(String.format(java.util.Locale.US, "%.6f,%.6f", centerLng, centerLat)))
        }
        val root = JSONObject(httpGet(sb.toString()))

        if (root.optString("status") != "1") {
            throw IllegalStateException(root.optString("info").ifBlank { "未知错误" })
        }

        val pois: JSONArray = root.optJSONArray("pois") ?: return emptyList()
        val out = ArrayList<GeoHit>(pois.length())
        for (i in 0 until pois.length()) {
            val p = pois.optJSONObject(i) ?: continue
            val parts = p.optString("location").split(",")
            if (parts.size != 2) continue
            val lng = parts[0].toDoubleOrNull() ?: continue
            val lat = parts[1].toDoubleOrNull() ?: continue

            val name = p.optString("name").clean()

            // v5 的 address 偶尔返回 JSON 数组（多段地址），两种形态都要接住
            val addrRaw = p.optJSONArray("address")?.let { arr ->
                (0 until arr.length()).joinToString(" ") { arr.optString(it) }
            } ?: p.optString("address")
            val addr = addrRaw.clean().ifBlank {
                p.optString("pname").clean() +
                        p.optString("cityname").clean() +
                        p.optString("adname").clean()
            }
            out.add(GeoHit(name.ifBlank { q }, addr, lat, lng, gcj = true))
        }
        return out
    }

    // ---------------------------------------------------------------- Photon

    /**
     * Photon 是 komoot 基于 OSM 的地理编码服务，免 Key、无严格频控（礼貌使用即可）。
     * 返回 GeoJSON，坐标在 geometry.coordinates = [lng, lat]。
     */
    private fun photon(q: String): List<GeoHit> {
        val url = "https://photon.komoot.io/api/?q=${enc(q)}&limit=10"
        val root = JSONObject(httpGet(url, connectMs = 4000, readMs = 6000))
        val feats = root.optJSONArray("features") ?: return emptyList()

        val out = ArrayList<GeoHit>(feats.length())
        for (i in 0 until feats.length()) {
            val f = feats.optJSONObject(i) ?: continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lng = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (lat.isNaN() || lng.isNaN()) continue

            val p = f.optJSONObject("properties") ?: JSONObject()
            val street = p.optString("street").clean()
            val houseNo = p.optString("housenumber").clean()
            val city = p.optString("city").clean()
            val district = p.optString("district").clean()
            val state = p.optString("state").clean()
            val country = p.optString("country").clean()

            val name = p.optString("name").clean()
                .ifBlank { street }
                .ifBlank { city }
                .ifBlank { q }

            val addr = buildString {
                if (street.isNotBlank()) {
                    append(if (houseNo.isBlank()) street else "$street $houseNo")
                }
                if (district.isNotBlank() && district != city) append(" $district")
                if (city.isNotBlank()) append(" $city")
                if (state.isNotBlank() && state != city) append(" $state")
                if (country.isNotBlank()) append(" $country")
            }.trim()

            out.add(GeoHit(name, addr, lat, lng, gcj = false))
        }
        return out
    }

    // ---------------------------------------------------------------- Nominatim

    private fun nominatim(q: String): List<GeoHit> {
        val url = "https://nominatim.openstreetmap.org/search" +
                "?format=jsonv2&limit=8&accept-language=zh-CN,zh&q=${enc(q)}"
        val arr = JSONArray(httpGet(url, connectMs = 3000, readMs = 5000))

        val out = ArrayList<GeoHit>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = o.optString("lat").toDoubleOrNull() ?: continue
            val lon = o.optString("lon").toDoubleOrNull() ?: continue
            val display = o.optString("display_name")
            val name = o.optString("name").clean().ifBlank { display.substringBefore(",").trim() }
            out.add(GeoHit(name.ifBlank { q }, display, lat, lon, gcj = false))
        }
        return out
    }

    // ---------------------------------------------------------------- 网络

    private fun httpGet(urlStr: String, connectMs: Int = 8000, readMs: Int = 12000): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "application/json")

            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val detail = conn.errorStream?.let { String(it.readBytes(), Charsets.UTF_8) }
                    .orEmpty().replace(Regex("\\s+"), " ").take(100)
                throw IllegalStateException("HTTP $code $detail")
            }

            val body = conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
            // 被 WAF 拦下时返回的是 HTML 验证页，不是 JSON
            if (body.trimStart().startsWith("<")) {
                throw IllegalStateException("接口被拦截（返回网页而非数据）")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** 高德偶尔把空字符串返回成 "[]"，直接当空处理 */
    private fun String.clean(): String = trim().let { if (it == "[]" || it == "null") "" else it }

    /** 异常信息截断，免得一长串 HTML 塞满弹窗 */
    private fun Throwable.brief(): String =
        (message ?: javaClass.simpleName).replace(Regex("\\s+"), " ").take(70)
}
