package com.shadowloc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import kotlin.math.cos
import kotlin.math.sin

/**
 * 模拟定位服务（核心）。
 *
 * 原理：通过 Android 官方调试接口把 "gps" / "network" 两个 Provider 注册成测试源，
 * 然后每 100ms 推一次伪造的 Location。前提是用户在「开发者选项 → 选择模拟位置信息应用」
 * 里选中了本应用，否则 addTestProvider 会抛 SecurityException。
 */
class MockService : Service() {

    companion object {
        const val ACTION_START = "com.shadowloc.action.START"
        const val ACTION_STOP = "com.shadowloc.action.STOP"
        const val EXTRA_LAT = "extra_lat"
        const val EXTRA_LNG = "extra_lng"

        private const val CHANNEL_ID = "mock_location"
        private const val NOTI_ID = 1001
        private const val TICK_MS = 100L

        /** 服务是否正在推送。UI 直接读这个值。 */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** 当前模拟位置，WGS-84（注入值），展示时再转 GCJ-02 */
        @Volatile
        var lat: Double = 39.90923
            private set

        @Volatile
        var lng: Double = 116.397428
            private set

        @Volatile
        var curSpeed: Float = 0f
            private set

        @Volatile
        var bearing: Float = 0f
            private set

        /** 摇杆输出：0 = 正上方（北），顺时针增加，弧度 */
        @Volatile
        private var moveAngle: Float = 0f

        /** 摇杆输出：0~1 的推杆量 */
        @Volatile
        private var moveMagnitude: Float = 0f

        @Volatile
        var speedMode: String = "walk"
            private set

        private var lastError: String? = null

        fun speedOf(mode: String): Float = when (mode) {
            "run" -> 3.2f
            "bike" -> 5.5f
            "drive" -> 15f
            else -> 1.4f
        }

        fun setPosition(newLat: Double, newLng: Double) {
            lat = newLat
            lng = newLng
        }

        fun setSpeedMode(mode: String) {
            speedMode = mode
        }

        fun pushMove(angle: Float, magnitude: Float) {
            moveAngle = angle
            moveMagnitude = magnitude
        }

        /** 取出一次错误信息（取出即清空） */
        fun consumeError(): String? {
            val e = lastError
            lastError = null
            return e
        }

        fun start(ctx: Context, lat: Double, lng: Double) {
            val i = Intent(ctx, MockService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_LAT, lat)
                .putExtra(EXTRA_LNG, lng)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MockService::class.java))
        }
    }

    private lateinit var lm: LocationManager
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var overlay: OverlayController? = null

    private var currentSpeed = 0f
    private var tick = 0L

    private val providers = arrayOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER
    )

    private val ticker = object : Runnable {
        override fun run() {
            if (!isRunning) return
            try {
                step()
                for (p in providers) push(p)
            } catch (e: Throwable) {
                lastError = e.message ?: e.javaClass.simpleName
            }
            tick++
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        thread = HandlerThread("mock-location").also { it.start() }
        handler = Handler(thread.looper)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 无论哪个分支都必须先 startForeground，否则 startForegroundService 启动后
        // 5 秒内没有调用会被系统判定 ANR 并抛异常
        startForegroundCompat()

        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        intent?.let {
            if (it.hasExtra(EXTRA_LAT)) {
                lat = it.getDoubleExtra(EXTRA_LAT, lat)
                lng = it.getDoubleExtra(EXTRA_LNG, lng)
            }
        }

        if (!MockUtils.isMockAppSelected(this)) {
            lastError = "未在开发者选项中选择「瞬影」为模拟位置信息应用"
            stopSelf()
            return START_NOT_STICKY
        }

        return try {
            addProviders()
            currentSpeed = 0f
            curSpeed = 0f
            isRunning = true
            handler.removeCallbacks(ticker)
            handler.post(ticker)
            overlay = OverlayController(this).also { it.show() }
            START_NOT_STICKY
        } catch (e: Exception) {
            lastError = when (e) {
                is SecurityException -> "系统拒绝注入定位（模拟位置权限未生效）"
                is IllegalArgumentException -> "该机型不支持测试 Provider：${e.message}"
                else -> e.message ?: e.javaClass.simpleName
            }
            removeProviders()
            stopSelf()
            START_NOT_STICKY
        }
    }

    @Suppress("DEPRECATION")
    private fun addProviders() {
        for (p in providers) {
            try {
                lm.removeTestProvider(p)
            } catch (ignored: Exception) {
            }
            val isGps = p == LocationManager.GPS_PROVIDER
            lm.addTestProvider(
                p,
                !isGps,   // requiresNetwork
                isGps,    // requiresSatellite
                false,    // requiresCell
                false,    // hasMonetaryCost
                true,     // supportsAltitude
                true,     // supportsSpeed
                true,     // supportsBearing
                // 这两个参数用 ProviderProperties 的常量（与旧 Criteria.POWER_LOW /
                // ACCURACY_FINE 数值完全相同，编译期内联，低版本也不会加载该类）
                if (isGps) ProviderProperties.POWER_USAGE_LOW else ProviderProperties.POWER_USAGE_MEDIUM,
                if (isGps) ProviderProperties.ACCURACY_FINE else ProviderProperties.ACCURACY_COARSE
            )
            lm.setTestProviderEnabled(p, true)
        }
    }

    private fun removeProviders() {
        for (p in providers) {
            try {
                lm.setTestProviderEnabled(p, false)
            } catch (ignored: Exception) {
            }
            try {
                lm.removeTestProvider(p)
            } catch (ignored: Exception) {
            }
        }
    }

    /** 摇杆推动时按速度模式位移 */
    private fun step() {
        val mag = moveMagnitude
        val base = speedOf(speedMode)
        if (mag > 0.08f) {
            val dt = TICK_MS / 1000.0
            val dist = base * mag * dt
            val dLat = cos(moveAngle.toDouble()) * dist / 111320.0
            val dLng = sin(moveAngle.toDouble()) * dist / (111320.0 * cos(Math.toRadians(lat)))
            lat += dLat
            lng += dLng
            currentSpeed = base * mag
            bearing = (((Math.toDegrees(moveAngle.toDouble()) + 360.0) % 360.0)).toFloat()
        } else {
            currentSpeed = 0f
        }
        curSpeed = currentSpeed
    }

    private fun push(provider: String) {
        val isGps = provider == LocationManager.GPS_PROVIDER
        val loc = Location(provider)
        // 轻微抖动，避免出现「坐标小数位永远一模一样」的机械特征
        loc.latitude = lat + (Math.random() - 0.5) * 1.0E-5
        loc.longitude = lng + (Math.random() - 0.5) * 1.0E-5
        loc.time = System.currentTimeMillis()
        loc.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        loc.accuracy = if (isGps) {
            (3.0 + Math.random() * 4.0).toFloat()
        } else {
            (25.0 + Math.random() * 30.0).toFloat()
        }
        loc.altitude = 32.0 + sin(tick / 9.0) * 1.2
        loc.speed = currentSpeed
        loc.bearing = if (currentSpeed > 0.1f) bearing else 0f
        loc.verticalAccuracyMeters = 2.0f
        loc.speedAccuracyMetersPerSecond = 0.3f
        loc.bearingAccuracyDegrees = 5f
        loc.extras = Bundle().apply {
            putInt("satellites", if (isGps) 10 + (tick % 5).toInt() else 0)
        }
        lm.setTestProviderLocation(provider, loc)
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTI_ID, n)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, MockService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("瞬影 · 正在模拟定位")
            .setContentText("位置已注入 gps / network")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, "停止", stop)
            .build()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID, "模拟定位", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "显示模拟定位的运行状态"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        isRunning = false
        moveMagnitude = 0f
        curSpeed = 0f
        currentSpeed = 0f
        handler.removeCallbacksAndMessages(null)
        removeProviders()
        overlay?.hide()
        overlay = null
        if (thread.isAlive) thread.quitSafely()
        super.onDestroy()
    }
}
