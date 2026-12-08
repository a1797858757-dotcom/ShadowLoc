package com.shadowloc

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings

/** 系统层面的状态检查：开发者选项、模拟位置应用授权。 */
object MockUtils {

    /** 开发者选项是否开启 */
    fun isDevModeOn(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    } catch (e: Exception) {
        false
    }

    /**
     * 本应用是否已在开发者选项里被选为「模拟位置信息应用」。
     *
     * 底层是 app-op "android:mock_location"。部分定制 ROM 的 checkOpNoThrow 返回值不可靠，
     * 因此服务启动时还会用 try/catch addTestProvider 做二次校验。
     */
    fun isMockAppSelected(context: Context): Boolean = try {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = ops.checkOpNoThrow(
            AppOpsManager.OPSTR_MOCK_LOCATION,
            Process.myUid(),
            context.packageName
        )
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }

    fun openDevSettings(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (i in intents) {
            try {
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // 换下一个入口
            }
        }
    }

    /** adb 兜底命令，部分机型把「选择模拟位置信息应用」藏起来了 */
    fun adbHint(pkg: String): String = """
        部分机型隐藏了「选择模拟位置信息应用」，可用 adb 直接设置：

        adb shell appops set $pkg android:mock_location allow

        adb shell settings put secure mock_location $pkg

        adb shell settings put global development_settings_enabled 1

        设置完请强制停止并重新打开「瞬影」。
    """.trimIndent()
}
