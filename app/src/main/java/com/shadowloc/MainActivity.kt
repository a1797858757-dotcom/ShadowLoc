package com.shadowloc

import android.Manifest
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
import java.util.Locale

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
        b.btnTools.setOnClickListener { showToolsDialog() }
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
                    "部分机型隐藏了该选项，可用「工具 → adb 兜底命令」。\n" +
                    "这一步本质是把系统留给开发者的定位测试通道指向本应用，不需要 Root。"
            )
            .setPositiveButton("去开发者选项") { _, _ -> MockUtils.openDevSettings(this) }
            .setNeutralButton("adb 命令") { _, _ -> showAdbDialog() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAdbDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("adb 兜底命令")
            .setMessage(MockUtils.adbHint(packageName))
            .setPositiveButton("知道了", null)
            .show()
    }

    /** 牌头之外的杂项入口都收在这里，主界面只留读数与主操作 */
    private fun showToolsDialog() {
        val overlay = if (Settings.canDrawOverlays(this)) "已授权" else "未授权"
        val dev = if (MockUtils.isDevModeOn(this)) "已开启" else "未开启"
        MaterialAlertDialogBuilder(this)
            .setTitle("工具")
            .setItems(
                arrayOf(
                    "开发者选项（当前$dev）",
                    "adb 兜底命令",
                    "悬浮摇杆授权（当前$overlay）"
                )
            ) { _, which ->
                when (which) {
                    0 -> MockUtils.openDevSettings(this)
                    1 -> showAdbDialog()
                    else -> requestOverlay()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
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
