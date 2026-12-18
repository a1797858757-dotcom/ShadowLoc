package com.shadowloc

import android.content.Context
import android.widget.EditText
import android.widget.Toast
import android.view.LayoutInflater
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** 主界面「设置 → Key 设置」与地图页 Key 按钮共用的弹窗，避免两处逻辑漂移。 */
object KeyDialogs {
    fun show(context: Context, onSaved: () -> Unit = {}) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_keys, null)
        val etAmap = view.findViewById<EditText>(R.id.etAmapKey)
        val etWeb = view.findViewById<EditText>(R.id.etAmapWebKey)
        val etSec = view.findViewById<EditText>(R.id.etAmapSec)
        val etBaidu = view.findViewById<EditText>(R.id.etBaiduAk)
        etAmap.setText(Prefs.amapKey(context))
        etWeb.setText(Prefs.amapWebKey(context))
        etSec.setText(Prefs.amapSecurity(context))
        etBaidu.setText(Prefs.baiduAk(context))

        MaterialAlertDialogBuilder(context)
            .setTitle("地图 Key")
            .setView(view)
            .setMessage(
                "高德底图：控制台创建「Web 端(JS API)」Key，安全域名留空\n" +
                    "高德搜索：另外创建「Web 服务」Key（两类 Key 不通用），不填则搜索走 OSM\n" +
                    "百度：创建「浏览器端」ak"
            )
            .setPositiveButton("保存") { _, _ ->
                Prefs.setKeys(
                    context,
                    etAmap.text.toString().trim(),
                    etWeb.text.toString().trim(),
                    etSec.text.toString().trim(),
                    etBaidu.text.toString().trim()
                )
                Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                onSaved()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
