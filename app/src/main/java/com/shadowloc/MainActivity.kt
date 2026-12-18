package com.shadowloc

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shadowloc.databinding.ActivityMainBinding
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding

    /** UI 上展示的坐标，始终是 GCJ-02（和地图上看到的一致） */
    private var lat = 39.90923
    private var lng = 116.397428

    private val handler = Handler(Looper.getMainLooper())

    /** 速度分格：View 与模式键的对应关系 */
    private var speedCells: List<Pair<TextView, String>> = emptyList()

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh() }

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            lat = data.getDoubleExtra(MapPickerActivity.RESULT_LAT, lat)
            lng = data.getDoubleExtra(MapPickerActivity.RESULT_LNG, lng)
            applyPosition()
        }
    }

    /** 上一轮的服务状态；null = 尚未观测。用于捕捉"运行 → 空闲"的翻转 */
    private var lastRunning: Boolean? = null

    private val poller = object : Runnable {
        override fun run() {
            val running = MockService.isRunning
            if (running) {
                val g = GoUtils.wgs84ToGcj02(MockService.lat, MockService.lng)
                lat = g[0]
                lng = g[1]
                renderPosition()
                setRunningUi(true)
                b.tvStatus.text = getString(R.string.status_running)
                b.tvMeta.text = String.format(
                    Locale.US, "%.1f m/s · gps/network", MockService.curSpeed
                )
            } else if (lastRunning == true) {
                // 服务刚从运行转空闲（典型：悬浮窗 ✕ 直接 stopService，不经过本界面）。
                // 轮询只处理运行分支的话，按钮会停留在「停止模拟」——这时点按钮
                // 会因 isRunning=false 走进 startMock()，把服务再拉起来，看起来就是"停止没反应"。
                refresh()
            }
            lastRunning = running
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        lat = Prefs.lastLat(this)
        lng = Prefs.lastLng(this)
        renderPosition()
        bindSpeedCells()
        applySpeed(Prefs.speedMode(this), persist = false)

        b.tvVersion.text = getString(R.string.version_prefix, versionName())

        b.btnToggle.setOnClickListener {
            if (MockService.isRunning) stopMock() else startMock()
        }
        b.btnPickMap.setOnClickListener {
            pickerLauncher.launch(
                Intent(this, MapPickerActivity::class.java)
                    .putExtra(MapPickerActivity.EXTRA_LAT, lat)
                    .putExtra(MapPickerActivity.EXTRA_LNG, lng)
            )
        }
        b.btnInputCoord.setOnClickListener { showInputDialog() }
        b.btnSaveFav.setOnClickListener { addFavorite() }
        b.btnTools.setOnClickListener { showSettingsDialog() }
        // 授权徽章点一下就回到引导流程
        b.tvAuth.setOnClickListener { showMockGuide() }

        renderFavorites()
        requestBasicPermission()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        handler.post(poller)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poller)
    }

    // ---------------- 状态 ----------------

    private fun refresh() {
        val devOn = MockUtils.isDevModeOn(this)
        val mockOn = MockUtils.isMockAppSelected(this)

        if (mockOn) {
            b.tvAuth.text = getString(R.string.auth_on)
            b.tvAuth.setBackgroundResource(R.drawable.bg_badge_on)
            b.tvAuth.setTextColor(ContextCompat.getColor(this, R.color.ink))
        } else {
            b.tvAuth.text = getString(
                if (devOn) R.string.auth_off else R.string.auth_dev_off
            )
            b.tvAuth.setBackgroundResource(R.drawable.bg_badge_off)
            b.tvAuth.setTextColor(ContextCompat.getColor(this, R.color.paper_dim))
        }

        b.tvHint.text = when {
            mockOn -> "已就绪：系统会把本应用推送的坐标当作真实定位"
            devOn -> "点这里：开发者选项 → 选择模拟位置信息应用 → 瞬影"
            else -> "先把「开发者选项」打开，再指定模拟位置应用"
        }

        val running = MockService.isRunning
        setRunningUi(running)
        if (!running) {
            b.tvStatus.text = getString(R.string.status_idle)
            b.tvMeta.text = getString(R.string.meta_idle)
            b.dotStatus.setBackgroundColor(ContextCompat.getColor(this, R.color.grey))
        }

        MockService.consumeError()?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
        }
    }

    /** 主按钮的两态：橙块 / 墨块，文字色跟着反白 */
    private fun setRunningUi(running: Boolean) {
        b.btnToggle.text = getString(if (running) R.string.btn_stop else R.string.btn_start)
        b.btnToggle.setTextColor(
            ContextCompat.getColor(this, if (running) R.color.paper else R.color.ink)
        )
        b.btnToggle.setBackgroundResource(
            if (running) R.drawable.bg_go_ink else R.drawable.bg_go_orange
        )
        if (running) {
            b.dotStatus.setBackgroundColor(ContextCompat.getColor(this, R.color.orange))
        }
    }

    private fun renderPosition() {
        // 两行排布：纬度在上、经度在下，和设计稿一致
        b.tvLatLng.text = String.format(Locale.US, "%.6f\n%.6f", lat, lng)
    }

    private fun applyPosition() {
        if (MockService.isRunning) {
            // 地图坐标 → 注入值，必须反算掉 GCJ-02 偏移
            val w = GoUtils.gcj02ToWgs84(lat, lng)
            MockService.setPosition(w[0], w[1])
        }
        Prefs.setLast(this, lat, lng)
        renderPosition()
    }

    // ---------------- 权限 ----------------

    private fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestBasicPermission() {
        val need = mutableListOf<String>()
        if (!hasFineLocation()) need += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            need += Manifest.permission.POST_NOTIFICATIONS
        }
        if (need.isNotEmpty()) permLauncher.launch(need.toTypedArray())
    }

    private fun requestOverlay() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "悬浮摇杆：已授权", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        }
    }

    // ---------------- 启停 ----------------

    private fun startMock() {
        if (!hasFineLocation()) {
            requestBasicPermission()
            Toast.makeText(this, "需要定位权限才能注入", Toast.LENGTH_SHORT).show()
            return
        }
        if (!MockUtils.isMockAppSelected(this)) {
            showMockGuide()
            return
        }
        val w = GoUtils.gcj02ToWgs84(lat, lng)
        MockService.start(this, w[0], w[1])
        setRunningUi(true)
        b.tvStatus.text = getString(R.string.status_running)
        b.root.postDelayed({ refresh() }, 400)
    }

    private fun stopMock() {
        MockService.stop(this)
        b.root.postDelayed({ refresh() }, 300)
        setRunningUi(false)
        b.tvStatus.text = getString(R.string.status_idle)
        b.tvMeta.text = getString(R.string.meta_idle)
        b.dotStatus.setBackgroundColor(ContextCompat.getColor(this, R.color.grey))
    }

    private fun showMockGuide() {
        MaterialAlertDialogBuilder(this)
            .setTitle("需要先指定模拟位置应用")
            .setMessage(
                "1. 打开「开发者选项」\n" +
                    "2. 找到「选择模拟位置信息应用」\n" +
                    "3. 选中「瞬影」\n\n" +
                    "部分机型隐藏了该选项，可用「设置 → 一键自检」查看 adb 兜底命令。\n" +
                    "这一步本质是把系统留给开发者的定位测试通道指向本应用，不需要 Root。"
            )
            .setPositiveButton("去开发者选项") { _, _ -> MockUtils.openDevSettings(this) }
            .setNeutralButton("adb 命令") { _, _ -> showAdbDialog() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAdbDialog() {
        val cmd = MockUtils.adbHint(packageName)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("adb 兜底命令")
            .setMessage(cmd)
            .setPositiveButton("知道了", null)
            .setNeutralButton("复制命令") { _, _ -> copyText(cmd, "adb 命令") }
        builder.show()
    }

    private fun copyText(text: String, label: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "$label 已复制", Toast.LENGTH_SHORT).show()
    }

    // ---------------- 设置弹窗 ----------------

    /** 主界面右下角「设置 ›」：Key / 收藏 / 自检 / 关于 */
    private fun showSettingsDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("设置")
            .setItems(arrayOf("Key 设置", "收藏管理", "一键自检", "关于")) { _, which ->
                when (which) {
                    0 -> KeyDialogs.show(this)
                    1 -> showFavManager()
                    2 -> showSelfCheck()
                    else -> showAbout()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 收藏管理：导出 JSON（剪贴板）/ 导入 JSON / 重命名删除已有项 */
    private fun showFavManager() {
        MaterialAlertDialogBuilder(this)
            .setTitle("收藏管理")
            .setItems(arrayOf("导出 JSON（复制）", "导入 JSON", "重命名 / 删除")) { _, which ->
                when (which) {
                    0 -> {
                        val json = Prefs.favoritesToJson(Prefs.favorites(this))
                        copyText(json, "收藏 JSON")
                    }
                    1 -> showImportFavDialog()
                    else -> showFavPickDialog()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showImportFavDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_json, null)
        val et = view.findViewById<EditText>(R.id.etJson)
        // 导出后回到导入，直接带出剪贴板里刚复制的 JSON
        runCatching {
            val clip = (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            val text = clip?.getItemAt(0)?.text?.toString().orEmpty()
            if (text.trimStart().startsWith("[")) et.setText(text)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("导入收藏")
            .setView(view)
            .setMessage("导入后与现有收藏合并（同名覆盖），最多保留 20 个")
            .setPositiveButton("导入") { _, _ ->
                val incoming = Prefs.parseFavoritesJson(et.text.toString())
                if (incoming == null) {
                    Toast.makeText(this, "JSON 格式不正确", Toast.LENGTH_SHORT).show()
                } else {
                    val merged = (incoming + Prefs.favorites(this))
                        .distinctBy { it.name }
                        .take(20)
                    Prefs.setFavorites(this, merged)
                    renderFavorites()
                    Toast.makeText(this, "已导入 ${incoming.size} 个收藏点", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showFavPickDialog() {
        val favs = Prefs.favorites(this)
        if (favs.isEmpty()) {
            Toast.makeText(this, "还没有收藏点", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择收藏点")
            .setItems(favs.map { it.name }.toTypedArray()) { _, i -> showFavMenu(favs[i]) }
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 一键自检：把启动前容易漏掉的开关逐项打勾，失败项给直达入口 */
    private fun showSelfCheck() {
        val dev = MockUtils.isDevModeOn(this)
        val mock = MockUtils.isMockAppSelected(this)
        val overlay = Settings.canDrawOverlays(this)
        val notif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val hasKey = Prefs.amapKey(this).isNotBlank() || Prefs.baiduAk(this).isNotBlank()
        val webKey = Prefs.amapWebKey(this).isNotBlank()
        val rows = mutableListOf(
            "定位权限" to hasFineLocation(),
            "通知权限" to notif,
            "开发者选项" to dev,
            "模拟位置应用" to mock,
            "悬浮窗授权" to overlay,
            "底图 Key（可免 Key）" to hasKey,
            "搜索 Key（高德 Web 服务）" to webKey,
            "注入服务" to MockService.isRunning
        )
        val report = buildString {
            append("瞬影 · 一键自检\n\n")
            rows.forEach { (name, ok) -> append(if (ok) "✓  " else "✗  ").append(name).append('\n') }
            append("\n说明：底图可用「免Key」兜底；搜索未填高德 Web 服务 Key 时走 OSM，国内可能失败。")
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("一键自检")
            .setMessage(report)
            .setPositiveButton("知道了", null)
            .setNeutralButton("复制报告") { _, _ -> copyText(report, "自检报告") }
        if (!mock || !dev) {
            builder.setNegativeButton("adb 命令") { _, _ -> showAdbDialog() }
        }
        builder.show()
    }

    /** 关于：版本 / 更新检查 / GitHub 仓库 / 作者 */
    private fun showAbout() {
        val current = versionName()
        val msg = "瞬影 ShadowLoc\n版本：v$current\n" +
            "作者：1797858757@qq.com\n\n" +
            "一款用于 LBS 功能联调的开发者工具：地图选点、坐标注入、悬浮摇杆与轨迹测试。"
        MaterialAlertDialogBuilder(this)
            .setTitle("关于")
            .setMessage(msg)
            .setPositiveButton("检查更新") { _, _ -> checkUpdate(current) }
            .setNeutralButton("GitHub") { _, _ -> openUrl("https://github.com/a1797858757-dotcom/ShadowLoc") }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    /** GitHub Releases 检查：后台线程请求，主线程弹结果；无 Release 视为已是最新 */
    private fun checkUpdate(current: String) {
        Toast.makeText(this, "正在检查更新…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                val conn = URL("https://api.github.com/repos/a1797858757-dotcom/ShadowLoc/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                val code = conn.responseCode
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                if (code != 200) "" else JSONObject(body).optString("tag_name").orEmpty()
            }.getOrDefault("")
            handler.post {
                if (result.isBlank()) {
                    Toast.makeText(this, "暂无发布版本，当前已是源码最新", Toast.LENGTH_SHORT).show()
                } else if (versionIsNewer(result, current)) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("发现新版本")
                        .setMessage("最新版本：$result\n当前版本：v$current\n\n打开 GitHub 下载更新？")
                        .setPositiveButton("去下载") { _, _ ->
                            openUrl("https://github.com/a1797858757-dotcom/ShadowLoc/releases")
                        }
                        .setNegativeButton("稍后", null)
                        .show()
                } else {
                    Toast.makeText(this, "已是最新版本", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** 版本号比较：忽略 v 前缀，按 . 分段比数字；解析失败视为不更新 */
    private fun versionIsNewer(remote: String, local: String): Boolean {
        fun numbers(s: String) = s.trim().removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val a = numbers(remote)
        val b = numbers(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    // ---------------- 坐标输入 / 收藏 ----------------

    private fun showInputDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_input, null)
        val etLat = view.findViewById<EditText>(R.id.etLat)
        val etLng = view.findViewById<EditText>(R.id.etLng)
        etLat.setText(String.format(Locale.US, "%.6f", lat))
        etLng.setText(String.format(Locale.US, "%.6f", lng))

        MaterialAlertDialogBuilder(this)
            .setTitle("输入坐标（GCJ-02）")
            .setView(view)
            .setPositiveButton("确定") { _, _ ->
                val la = etLat.text.toString().trim().toDoubleOrNull()
                val ln = etLng.text.toString().trim().toDoubleOrNull()
                if (la == null || ln == null || la < -90 || la > 90 || ln < -180 || ln > 180) {
                    Toast.makeText(this, "坐标格式不正确", Toast.LENGTH_SHORT).show()
                } else {
                    lat = la
                    lng = ln
                    applyPosition()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addFavorite() {
        val list = Prefs.favorites(this)
        val def = "收藏点 ${list.size + 1}"
        showNameDialog("收藏地点", def, "保存") { name ->
            val n = name.ifBlank { def }
            // 同名覆盖，避免收藏里出现一堆同名条目
            list.removeAll { it.name == n }
            list.add(Fav(n, lat, lng))
            Prefs.setFavorites(this, list.takeLast(20))
            renderFavorites()
            Toast.makeText(this, "已收藏：$n", Toast.LENGTH_SHORT).show()
        }
    }

    /** 通用的「输入一个名字」对话框，收藏 / 重命名共用 */
    private fun showNameDialog(
        title: String,
        prefill: String,
        positive: String,
        onOk: (String) -> Unit
    ) {
        val view = layoutInflater.inflate(R.layout.dialog_fav_name, null)
        val et = view.findViewById<EditText>(R.id.etFavName)
        et.setText(prefill)
        et.setSelection(et.text?.length ?: 0)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(positive) { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("取消", null)
            .create()

        dialog.setOnShowListener {
            et.requestFocus()
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
    }

    private fun renderFavorites() {
        b.containerFav.removeAllViews()
        val favs = Prefs.favorites(this)
        if (favs.isEmpty()) {
            b.containerFav.addView(
                TextView(this).apply {
                    text = getString(R.string.fav_empty)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.grey))
                    textSize = 12f
                    setPadding(0, dp(12), 0, dp(4))
                }
            )
            return
        }
        favs.forEach { fav ->
            val row = layoutInflater.inflate(R.layout.item_favorite, b.containerFav, false)
            row.findViewById<TextView>(R.id.tvFavName).text = fav.name
            row.findViewById<TextView>(R.id.tvFavCoord).text =
                String.format(Locale.US, "%.4f, %.4f", fav.lat, fav.lng)

            row.setOnClickListener {
                lat = fav.lat
                lng = fav.lng
                applyPosition()
                Toast.makeText(this, "已切到「${fav.name}」", Toast.LENGTH_SHORT).show()
            }
            row.setOnLongClickListener {
                showFavMenu(fav)
                true
            }
            b.containerFav.addView(row)
        }
    }

    private fun showFavMenu(fav: Fav) {
        MaterialAlertDialogBuilder(this)
            .setTitle(fav.name)
            .setItems(arrayOf("重命名", "删除")) { _, which ->
                if (which == 0) {
                    showNameDialog("重命名收藏点", fav.name, "保存") { name ->
                        val list = Prefs.favorites(this)
                        val i = list.indexOfFirst { sameFav(it, fav) }
                        if (i >= 0) {
                            list[i] = list[i].copy(name = name.ifBlank { fav.name })
                            Prefs.setFavorites(this, list)
                            renderFavorites()
                        }
                    }
                } else {
                    val list = Prefs.favorites(this)
                    list.removeAll { sameFav(it, fav) }
                    Prefs.setFavorites(this, list)
                    renderFavorites()
                    Toast.makeText(this, "已删除「${fav.name}」", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun sameFav(a: Fav, b: Fav): Boolean =
        a.name == b.name && a.lat == b.lat && a.lng == b.lng

    // ---------------- 速度分格 ----------------

    private fun bindSpeedCells() {
        speedCells = listOf(
            b.btnWalk to "walk",
            b.btnRun to "run",
            b.btnBike to "bike",
            b.btnDrive to "drive"
        )
        speedCells.forEach { (cell, mode) ->
            cell.setOnClickListener { applySpeed(mode, persist = true) }
        }
    }

    /** 选中格反白：切换 isSelected，背景与文字色由 selector 处理 */
    private fun applySpeed(mode: String, persist: Boolean) {
        MockService.setSpeedMode(mode)
        if (persist) Prefs.setSpeedMode(this, mode)
        speedCells.forEach { (cell, m) -> cell.isSelected = m == mode }
    }

    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
