package com.shadowloc

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 坐标系换算。
 *
 * WGS-84   GPS 原始坐标，LocationManager 注入时用的就是它
 * GCJ-02   国测局火星坐标，高德 / 腾讯地图、国内 Web 地图瓦片用的都是它
 * BD-09    百度坐标，百度地图 SDK 用它
 *
 * 直接拿地图上点选的经纬度去注入，在国内会偏移 50~500 米，必须先反算成 WGS-84。
 */
object GoUtils {

    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323
    private const val X_PI = Math.PI * 3000.0 / 180.0

    /** 粗略判断是否在境外（境外不做偏移） */
    fun outOfChina(lat: Double, lng: Double): Boolean =
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * Math.PI) + 20.0 * sin(2.0 * x * Math.PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * Math.PI) + 40.0 * sin(y / 3.0 * Math.PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * Math.PI) + 320.0 * sin(y * Math.PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * Math.PI) + 20.0 * sin(2.0 * x * Math.PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * Math.PI) + 40.0 * sin(x / 3.0 * Math.PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * Math.PI) + 300.0 * sin(x / 30.0 * Math.PI)) * 2.0 / 3.0
        return ret
    }

    /** WGS-84 → GCJ-02 */
    fun wgs84ToGcj02(lat: Double, lng: Double): DoubleArray {
        if (outOfChina(lat, lng)) return doubleArrayOf(lat, lng)
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * Math.PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * Math.PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * Math.PI)
        return doubleArrayOf(lat + dLat, lng + dLng)
    }

    /** GCJ-02 → WGS-84，迭代逼近，3 次后误差 < 1e-6 度（约 0.1 米） */
    fun gcj02ToWgs84(lat: Double, lng: Double): DoubleArray {
        if (outOfChina(lat, lng)) return doubleArrayOf(lat, lng)
        var wLat = lat
        var wLng = lng
        repeat(3) {
            val g = wgs84ToGcj02(wLat, wLng)
            wLat -= g[0] - lat
            wLng -= g[1] - lng
        }
        return doubleArrayOf(wLat, wLng)
    }

    /** GCJ-02 → BD-09 */
    fun gcj02ToBd09(lat: Double, lng: Double): DoubleArray {
        val z = sqrt(lng * lng + lat * lat) + 0.00002 * sin(lat * X_PI)
        val theta = atan2(lat, lng) + 0.000003 * cos(lng * X_PI)
        return doubleArrayOf(z * sin(theta) + 0.006, z * cos(theta) + 0.0065)
    }

    /** BD-09 → GCJ-02 */
    fun bd09ToGcj02(lat: Double, lng: Double): DoubleArray {
        val x = lng - 0.0065
        val y = lat - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * X_PI)
        val theta = atan2(y, x) - 0.000003 * cos(x * X_PI)
        return doubleArrayOf(z * sin(theta), z * cos(theta))
    }

    /** 1 米对应的纬度度数（近似） */
    fun metersToLatDeg(meters: Double): Double = meters / 111320.0

    /** 1 米对应的经度度数（随纬度收缩） */
    fun metersToLngDeg(meters: Double, lat: Double): Double =
        meters / (111320.0 * cos(Math.toRadians(lat)))

    fun format(lat: Double, lng: Double): String =
        String.format(java.util.Locale.US, "%.6f, %.6f", lat, lng)
}
