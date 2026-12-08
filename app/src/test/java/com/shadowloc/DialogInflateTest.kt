package com.shadowloc

import android.view.LayoutInflater
import androidx.appcompat.view.ContextThemeWrapper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 用真实编译资源 + 真实主题链复现弹窗崩溃：
 * 应用主题 Theme.ShadowLoc → materialAlertDialogTheme → ThemeOverlay.ShadowLoc.Dialog，
 * 与手机上的解析路径一致。任何一个弹窗 inflate/show 失败都会在这里抛出完整堆栈。
 *
 * 注意必须调 show()：Material 弹窗的标题/按钮/内容布局是 show() 时才真正 inflate 的，
 * 只 create() 测不到内容布局的主题解析。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DialogInflateTest {

    private fun themedContext() = ContextThemeWrapper(
        RuntimeEnvironment.getApplication(),
        R.style.Theme_ShadowLoc
    )

    /** 纯文字弹窗（引导 / adb / 工具菜单） */
    @Test
    fun simpleDialog_shows() {
        MaterialAlertDialogBuilder(themedContext())
            .setTitle("标题")
            .setMessage("内容")
            .setPositiveButton("确定", null)
            .setNegativeButton("取消", null)
            .show()
    }

    /** 列表弹窗（工具菜单 setItems） */
    @Test
    fun itemsDialog_shows() {
        MaterialAlertDialogBuilder(themedContext())
            .setTitle("工具")
            .setItems(arrayOf("a", "b", "c"), null)
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 输入坐标弹窗（TextInputLayout + InputBox 样式） */
    @Test
    fun inputDialog_shows() {
        val ctx = themedContext()
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_input, null)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("输入坐标（GCJ-02）")
            .setView(view)
            .setPositiveButton("确定", null)
            .show()
    }

    /** 收藏命名弹窗 */
    @Test
    fun favNameDialog_shows() {
        val ctx = themedContext()
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_fav_name, null)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("收藏地点")
            .setView(view)
            .setPositiveButton("保存", null)
            .show()
    }

    /** Key 弹窗（7 项输入 + 最重的布局） */
    @Test
    fun keysDialog_shows() {
        val ctx = themedContext()
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_keys, null)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Key 设置")
            .setView(view)
            .setPositiveButton("确定", null)
            .show()
    }

    /**
     * 弹窗主题 token 断言：防止真机「圆角/颜色不生效」回归。
     * 背景 = 纸色，弹窗圆角档（CornerExtraLarge，M3 弹窗真正使用的档位）= 0dp。
     */
    @Test
    fun dialogTheme_tokensResolve() {
        val builder = MaterialAlertDialogBuilder(themedContext())
        val ctx = builder.context // 已套弹窗主题的上下文
        val ta = ctx.obtainStyledAttributes(
            intArrayOf(
                com.google.android.material.R.attr.colorSurfaceContainerHigh,      // M3 弹窗背景色来源
                com.google.android.material.R.attr.shapeAppearanceCornerExtraLarge // M3 弹窗圆角档
            )
        )
        assertEquals(0xFFF2F1EC.toInt(), ta.getColor(0, 0))
        val shapeRes = ta.getResourceId(1, 0)
        ta.recycle()
        assert(shapeRes != 0)
        val shape = ctx.obtainStyledAttributes(
            shapeRes, intArrayOf(com.google.android.material.R.attr.cornerSize)
        )
        assertEquals(0f, shape.getDimension(0, -1f))
        shape.recycle()
    }

    /**
     * 容器背景色断言：完全复刻 MaterialAlertDialogBuilder 构造函数的取值路径——
     * obtainStyledAttributes(defStyleAttr=alertDialogStyle) 读 backgroundTint。
     * 该值必须是直接 @color/paper（不经 ?attr 二跳），
     * 否则 Android 12+ 壁纸取色 / 厂商主题引擎覆盖 M3 颜色 attr 时正文会变桃色。
     * 注意：不能用 material R.styleable.MaterialAlertDialog_backgroundTint——
     * 测试环境里该 styleable 子常量是废值（0x4），attr 同名合并后等价于
     * androidx.appcompat.R.attr.backgroundTint，用后者。
     */
    @Test
    fun dialogBackgroundTint_isDirectPaper() {
        val builder = MaterialAlertDialogBuilder(themedContext())
        val ctx = builder.context
        val a = ctx.obtainStyledAttributes(
            /* set = */ null,
            intArrayOf(androidx.appcompat.R.attr.backgroundTint),
            com.google.android.material.R.attr.alertDialogStyle,
            0
        )
        val has = a.hasValue(0)
        val color = a.getColor(0, 0)
        a.recycle()
        assert(has)
        assertEquals(0xFFF2F1EC.toInt(), color)
    }

    /**
     * elevation overlay（surface tint）断言：弹窗上下文里必须关闭。
     * M3 默认把 colorPrimary（我们的安全橙）按海拔比例混进弹窗容器——
     * paper 与橙 α≈0.10 混合 = #F3DFD4，正是真机截图采样的桃色。
     */
    @Test
    fun dialogContext_elevationOverlayDisabled() {
        val builder = MaterialAlertDialogBuilder(themedContext())
        val ctx = builder.context
        val ta = ctx.obtainStyledAttributes(
            intArrayOf(
                com.google.android.material.R.attr.elevationOverlayEnabled,
                com.google.android.material.R.attr.elevationOverlayColor
            )
        )
        assertEquals(false, ta.getBoolean(0, true))
        assertEquals(0xFFF2F1EC.toInt(), ta.getColor(1, 0))
        ta.recycle()
    }
}
