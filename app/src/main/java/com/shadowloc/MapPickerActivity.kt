package com.shadowloc

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shadowloc.databinding.ActivityMapPickerBinding
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 地图选点。
 *
 * 三种底图来源：
 *  amap  高德 JS API 2.0，需要 Web 端 Key（可在右上角 Key 按钮里填）
 *  baidu 百度 JS API GL，需要 ak，坐标为 BD-09
 *  tile  Leaflet + 高德瓦片，完全不需要 Key，作为兜底
 *
 * 高德 / 瓦片返回的是 GCJ-02，百度返回 BD-09，统一换算成 GCJ-02 回传给主界面。
 */
class MapPickerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_LAT = "extra_lat"
        const val EXTRA_LNG = "extra_lng"
        const val RESULT_LAT = "result_lat"
        const val RESULT_LNG = "result_lng"

        private const val BASE_URL = "https://appassets.androidplatform.net/"
        private const val SRC_AMAP = "amap"
        private const val SRC_BAIDU = "baidu"
        private const val SRC_TILE = "tile"
    }

    private lateinit var b: ActivityMapPickerBinding

    private var lat = 39.90923
    private var lng = 116.397428
    private var source = SRC_TILE

    /** 搜索是阻塞网络请求，单独一条线程串行执行，避免连续点击并发发起 */
    private val executor = Executors.newSingleThreadExecutor()
    private val hits = ArrayList<GeoHit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMapPickerBinding.inflate(layoutInflater)
        setContentView(b.root)

        lat = intent.getDoubleExtra(EXTRA_LAT, Prefs.lastLat(this))
        lng = intent.getDoubleExtra(EXTRA_LNG, Prefs.lastLng(this))

        setupWebView()
        setupButtons()
        setupSearch()

        val saved = Prefs.mapSource(this)
        // 高德 Key 没填就直接落到免 Key 底图，保证开箱可用
        val effective = if (saved == SRC_AMAP && Prefs.amapKey(this).isBlank()) {
            Toast.makeText(this, "未填写高德 Key，已切换到免 Key 底图", Toast.LENGTH_LONG).show()
            SRC_TILE
        } else {
            saved
        }

        source = effective
        load(effective)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        b.web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = false
        }
        b.web.webChromeClient = WebChromeClient()
        b.web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                b.progress.visibility = View.GONE
            }
        }
        b.web.addJavascriptInterface(JsBridge(), "Bridge")
    }

    private fun setupButtons() {
        b.btnBack.setOnClickListener { finish() }
        b.btnCancel.setOnClickListener { finish() }
        b.btnKeys.setOnClickListener { showKeyDialog() }
        b.btnConfirm.setOnClickListener {
            setResult(
                RESULT_OK,
                Intent()
                    .putExtra(RESULT_LAT, lat)
                    .putExtra(RESULT_LNG, lng)
            )
            finish()
        }
        b.btnSrcAmap.setOnClickListener { onSourceTapped(SRC_AMAP) }
        b.btnSrcBaidu.setOnClickListener { onSourceTapped(SRC_BAIDU) }
        b.btnSrcTile.setOnClickListener { onSourceTapped(SRC_TILE) }
    }

    /** 分格标签的选中态：橙色填满当前底图 */
    private fun setSourceTabs(src: String) {
        b.btnSrcAmap.isSelected = src == SRC_AMAP
        b.btnSrcBaidu.isSelected = src == SRC_BAIDU
        b.btnSrcTile.isSelected = src == SRC_TILE
    }

    private fun onSourceTapped(next: String) {
        if (next == source) return
        if (next == SRC_AMAP && Prefs.amapKey(this).isBlank()) {
            Toast.makeText(this, "请先填写高德 Key（右下角 Key 按钮）", Toast.LENGTH_LONG).show()
            return
        }
        load(next)
    }

    private fun load(src: String) {
        source = src
        Prefs.setMapSource(this, src)
        setSourceTabs(src)
        b.progress.visibility = View.VISIBLE
        b.tvCoord.text = getString(R.string.pick_tap_hint)

        val latS = String.format(Locale.US, "%.6f", lat)
        val lngS = String.format(Locale.US, "%.6f", lng)

        val html = when (src) {
            SRC_BAIDU -> readAsset("baidu.html")
                .replace("__AK__", Prefs.baiduAk(this))
                .replace("__LAT__", latS)
                .replace("__LNG__", lngS)

            SRC_AMAP -> readAsset("amap.html")
                .replace("__KEY__", Prefs.amapKey(this))
                .replace("__SECURITY__", Prefs.amapSecurity(this))
                .replace("__LAT__", latS)
                .replace("__LNG__", lngS)

            else -> readAsset("tile.html")
                .replace("__LAT__", latS)
                .replace("__LNG__", lngS)
        }

        b.web.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", null)
    }

    private fun readAsset(name: String): String =
        assets.open(name).bufferedReader().use { it.readText() }

    /**
     * 地图回调。注意：JavascriptInterface 的回调发生在 WebView 的 JS 线程，
     * 必须切回主线程再改 UI / 改状态。
     * 类与方法都保持 public，避免反射调用时 IllegalAccessException。
     */
    inner class JsBridge {
        @JavascriptInterface
        fun onPick(pLat: Double, pLng: Double) {
            runOnUiThread { accept(pLat, pLng) }
        }

        @JavascriptInterface
        fun onReady() {
            runOnUiThread { b.progress.visibility = View.GONE }
        }

        @JavascriptInterface
        fun onError(msg: String?) {
            runOnUiThread {
                b.progress.visibility = View.GONE
                b.tvCoord.text = "底图加载失败：${msg ?: "未知错误"}"
            }
        }
    }

    private fun accept(pLat: Double, pLng: Double) {
        val p = if (source == SRC_BAIDU) GoUtils.bd09ToGcj02(pLat, pLng) else doubleArrayOf(pLat, pLng)
        lat = p[0]
        lng = p[1]
        b.tvCoord.text = String.format(Locale.US, "GCJ-02  %.6f, %.6f", lat, lng)
    }

    // ------------------------------------------------------------ 地点搜索

    private fun setupSearch() {
        b.btnSearch.setOnClickListener { doSearch() }
        b.etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                doSearch()
                true
            } else {
                false
            }
        }
    }

    private fun doSearch() {
        val q = b.etSearch.text?.toString()?.trim().orEmpty()
        if (q.isEmpty()) {
            Toast.makeText(this, "请输入要搜索的地点", Toast.LENGTH_SHORT).show()
            return
        }
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(b.etSearch.windowToken, 0)
        b.cardResults.visibility = View.GONE
        b.searchProgress.visibility = View.VISIBLE

        val webKey = Prefs.amapWebKey(this)
        // 当前视野中心（GCJ-02）传给高德做距离加权，让"离得近的"排前面
        val cLat = lat
        val cLng = lng
        executor.execute {
            val result = runCatching { GeoSearch.search(q, webKey, cLat, cLng) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                b.searchProgress.visibility = View.GONE
                result.onSuccess { renderResults(it) }.onFailure { showSearchError(it) }
            }
        }
    }

    private fun renderResults(o: GeoOutcome) {
        hits.clear()
        hits.addAll(o.hits)
        b.containerResults.removeAllViews()

        if (hits.isEmpty()) {
            b.cardResults.visibility = View.GONE
            Toast.makeText(this, o.note ?: "没有找到匹配地点", Toast.LENGTH_SHORT).show()
            return
        }

        hits.forEach { hit ->
            val row = layoutInflater.inflate(R.layout.item_search_result, b.containerResults, false)
            row.findViewById<TextView>(R.id.tvResTitle).text = hit.title
            val addr = row.findViewById<TextView>(R.id.tvResAddr)
            if (hit.address.isBlank() || hit.address == hit.title) {
                addr.visibility = View.GONE
            } else {
                addr.text = hit.address
            }
            row.setOnClickListener { gotoHit(hit) }
            b.containerResults.addView(row)
        }
        b.cardResults.visibility = View.VISIBLE
        b.tvCoord.text = "找到 ${hits.size} 条结果 · 来自${o.source}"
        o.note?.let { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
    }

    /**
     * 所有搜索源都失败。这时光弹一句 "Connection reset" 没用，
     * 得把"为什么"和"怎么办"一起说清楚。
     */
    private fun showSearchError(e: Throwable) {
        b.cardResults.visibility = View.GONE
        MaterialAlertDialogBuilder(this)
            .setTitle("搜索源都不可用")
            .setMessage(
                "已依次尝试：\n${e.message ?: "网络异常"}\n\n" +
                    "免 Key 模式只能依赖境外 OSM 服务（Photon / Nominatim），国内网络对它们干扰很大；" +
                    "高德、百度的搜索接口都必须带 Key，网页版内部接口已被滑块验证挡住，绕不过去。\n\n" +
                    "在高德控制台免费申请一个「Web 服务」Key（约 5 分钟），" +
                    "填进上面「高德 Web 服务 Key」后搜索就稳定了。"
            )
            .setPositiveButton("去申请") { _, _ ->
                openUrl("https://console.amap.com/dev/key/app")
            }
            .setNeutralButton("现在填 Key") { _, _ -> showKeyDialog() }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 跳到某条结果。
     *
     * 内部状态统一以 GCJ-02 保存，推给 WebView 前再按当前底图换算：
     * 高德 / 瓦片要 GCJ-02，百度要 BD-09。
     */
    private fun gotoHit(hit: GeoHit) {
        b.cardResults.visibility = View.GONE
        val gcj = if (hit.gcj) doubleArrayOf(hit.lat, hit.lng)
        else GoUtils.wgs84ToGcj02(hit.lat, hit.lng)
        lat = gcj[0]
        lng = gcj[1]
        b.tvCoord.text = String.format(Locale.US, "GCJ-02  %.6f, %.6f", lat, lng)

        val js = if (source == SRC_BAIDU) GoUtils.gcj02ToBd09(lat, lng)
        else doubleArrayOf(lat, lng)
        b.web.evaluateJavascript(
            String.format(
                Locale.US, "window.setPicked && window.setPicked(%.6f, %.6f)", js[0], js[1]
            ),
            null
        )
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun showKeyDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_keys, null)
        val etAmap = view.findViewById<EditText>(R.id.etAmapKey)
        val etWeb = view.findViewById<EditText>(R.id.etAmapWebKey)
        val etSec = view.findViewById<EditText>(R.id.etAmapSec)
        val etBaidu = view.findViewById<EditText>(R.id.etBaiduAk)
        etAmap.setText(Prefs.amapKey(this))
        etWeb.setText(Prefs.amapWebKey(this))
        etSec.setText(Prefs.amapSecurity(this))
        etBaidu.setText(Prefs.baiduAk(this))

        MaterialAlertDialogBuilder(this)
            .setTitle("地图 Key")
            .setView(view)
            .setMessage(
                "高德底图：控制台创建「Web 端(JS API)」Key，安全域名留空\n" +
                        "高德搜索：另外创建「Web 服务」Key（两类 Key 不通用），不填则搜索走 OSM\n" +
                        "百度：创建「浏览器端」ak"
            )
            .setPositiveButton("保存") { _, _ ->
                Prefs.setKeys(
                    this,
                    etAmap.text.toString().trim(),
                    etWeb.text.toString().trim(),
                    etSec.text.toString().trim(),
                    etBaidu.text.toString().trim()
                )
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
                load(source)
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
