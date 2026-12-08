package com.shadowloc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/**
 * 坐标系换算是这个 App 里唯一"算错了也不会报错、但会让注入位置偏移几百米"的部分，
 * 用纯 JVM 单测把它锁住。
 */
class GoUtilsTest {

    private val latGcj = 39.90923      // 天安门，GCJ-02
    private val lngGcj = 116.397428

    @Test
    fun gcj02_to_wgs84_roundtrip_is_stable() {
        val w = GoUtils.gcj02ToWgs84(latGcj, lngGcj)
        val back = GoUtils.wgs84ToGcj02(w[0], w[1])
        // 迭代 3 次后残差应在 1e-5 度（约 1 米）以内
        assertEquals(latGcj, back[0], 1e-5)
        assertEquals(lngGcj, back[1], 1e-5)
    }

    @Test
    fun gcj02_offset_is_not_a_noop() {
        val w = GoUtils.gcj02ToWgs84(latGcj, lngGcj)
        val dLat = (latGcj - w[0]) * 111320.0
        val dLng = (lngGcj - w[1]) * 111320.0 * cos(Math.toRadians(latGcj))
        val dist = Math.hypot(dLat, dLng)
        // 北京一带火星偏移量级在几百米，若为 0 说明公式没生效
        assertTrue("offset too small: $dist m", dist > 100.0)
        assertTrue("offset too large: $dist m", dist < 1500.0)
    }

    @Test
    fun bd09_roundtrip_is_stable() {
        val bd = GoUtils.gcj02ToBd09(latGcj, lngGcj)
        val gcj = GoUtils.bd09ToGcj02(bd[0], bd[1])
        assertEquals(latGcj, gcj[0], 1e-5)
        assertEquals(lngGcj, gcj[1], 1e-5)
    }

    @Test
    fun outside_china_is_untouched() {
        // 东京，境外不做偏移
        val w = GoUtils.gcj02ToWgs84(35.6812, 139.7671)
        assertEquals(35.6812, w[0], 0.0)
        assertEquals(139.7671, w[1], 0.0)
    }

    @Test
    fun meters_to_degrees_shrinks_with_latitude() {
        val atEquator = GoUtils.metersToLngDeg(100.0, 0.0)
        val atBeijing = GoUtils.metersToLngDeg(100.0, 39.9)
        assertTrue(atBeijing > atEquator)
        // 纬度 60° 处，经度 1 度的实际距离约为赤道的一半
        assertEquals(2.0, GoUtils.metersToLngDeg(100.0, 60.0) / atEquator, 0.01)
    }
}
