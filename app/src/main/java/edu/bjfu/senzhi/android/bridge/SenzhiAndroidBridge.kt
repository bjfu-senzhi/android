package edu.bjfu.senzhi.android.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToLong

class SenzhiAndroidBridge(
    private val context: Context,
    private val requestLocationPermissionSync: () -> Boolean,
    private val onOpenServerSettings: () -> Unit
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 提供给前端 `window.AndroidBridge.getLocation()` 调用。
     * 返回标准 WGS84 坐标 JSON，兼容 `src/utils/androidBridge.ts` 的 `parseNativeLocationPayload`。
     */
    @JavascriptInterface
    fun getLocation(): String {
        if (!hasLocationPermission()) {
            val granted = requestLocationPermissionSync()
            if (!granted) {
                throw SecurityException("定位权限被拒绝，请在系统设置中授予定位权限，或改用手动输入/地图选点")
            }
        }

        val locationManager =
            context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: throw IllegalStateException("当前设备不支持定位服务")

        val location = fetchBestLocation(locationManager)
            ?: throw IllegalStateException(
                "暂未获取到有效 GPS 坐标，请确认已开启定位服务（模拟器请在扩展控制中发送模拟坐标）"
            )

        val longitude = roundTo6Decimals(location.longitude)
        val latitude = roundTo6Decimals(location.latitude)

        val json = JSONObject().apply {
            put("longitude", longitude)
            put("latitude", latitude)
            if (location.hasAccuracy()) {
                put("accuracy", (location.accuracy * 10.0).roundToLong() / 10.0)
            }
            put("coordinateSystem", "WGS84")
            put("provider", location.provider ?: "gps")
            put("timestamp", location.time)
            put("source", "android-bridge")
        }
        return json.toString()
    }

    @JavascriptInterface
    fun getDeviceInfo(): String {
        val packageInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()

        return JSONObject().apply {
            put("platform", "android-webview")
            put("bridgeVersion", 1)
            put("appVersion", packageInfo?.versionName ?: "1.0")
            put("sdkInt", Build.VERSION.SDK_INT)
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
        }.toString()
    }

    @JavascriptInterface
    fun openServerSettings() {
        mainHandler.post(onOpenServerSettings)
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private fun fetchBestLocation(locationManager: LocationManager): Location? {
        val candidateProviders = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { provider ->
            runCatching { locationManager.isProviderEnabled(provider) }.getOrDefault(false)
        }

        // 若近期（15 秒内）已有高精度缓存定位，直接返回以提升响应速度
        val recentCached = findBestLastKnownLocation(locationManager)
        if (recentCached != null &&
            System.currentTimeMillis() - recentCached.time <= 15_000L &&
            (!recentCached.hasAccuracy() || recentCached.accuracy <= 50f)
        ) {
            return recentCached
        }

        for (provider in candidateProviders) {
            val fresh = requestSingleFix(locationManager, provider, timeoutMs = 5_000L)
            if (fresh != null) {
                return fresh
            }
        }

        return recentCached
    }

    @SuppressLint("MissingPermission")
    private fun requestSingleFix(
        locationManager: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? {
        val resultRef = AtomicReference<Location?>(null)
        val latch = CountDownLatch(1)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val signal = CancellationSignal()
            try {
                locationManager.getCurrentLocation(
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(context)
                ) { loc ->
                    resultRef.set(loc)
                    latch.countDown()
                }
                if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    signal.cancel()
                }
            } catch (_: Exception) {
                signal.cancel()
            }
            return resultRef.get()
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                resultRef.set(location)
                latch.countDown()
            }

            @Deprecated("Deprecated in API 29")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        mainHandler.post {
            runCatching {
                @Suppress("DEPRECATION")
                locationManager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }.onFailure {
                latch.countDown()
            }
        }

        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        mainHandler.post {
            runCatching { locationManager.removeUpdates(listener) }
        }
        return resultRef.get()
    }

    @SuppressLint("MissingPermission")
    private fun findBestLastKnownLocation(locationManager: LocationManager): Location? {
        val providers = runCatching { locationManager.getProviders(true) }
            .getOrDefault(emptyList())
            .ifEmpty {
                listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER
                )
            }

        var best: Location? = null
        for (provider in providers) {
            val candidate = runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
                ?: continue
            if (best == null) {
                best = candidate
            } else {
                val timeDelta = candidate.time - best.time
                val isSignificantlyNewer = timeDelta > 60_000L
                val isSignificantlyOlder = timeDelta < -60_000L
                val isMoreAccurate = candidate.accuracy < best.accuracy
                if (isSignificantlyNewer || (!isSignificantlyOlder && isMoreAccurate)) {
                    best = candidate
                }
            }
        }
        return best
    }

    private fun roundTo6Decimals(value: Double): Double {
        return (value * 1_000_000.0).roundToLong() / 1_000_000.0
    }
}
