package com.jj.tracker

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * Read-only bridge between the page and Health Connect, exposed to the page as window.JJH.
 * Every call takes a callback id; results come back through window.__jjh(id, json).
 * Nothing is written to Health Connect and nothing leaves the phone.
 */
class HealthBridge(private val activity: Activity, private val web: WebView) {

    companion object {
        const val REQUEST_CODE = 4242
        private const val PROVIDER = "com.google.android.apps.healthdata"
        val PERMISSIONS = setOf(
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val contract = PermissionController.createRequestPermissionResultContract()
    private var pendingCallback: String? = null

    private fun client() = HealthConnectClient.getOrCreate(activity)

    private fun reply(cb: String, json: String) {
        val script = "window.__jjh&&window.__jjh(" + JSONObject.quote(cb) + "," + JSONObject.quote(json) + ")"
        activity.runOnUiThread { web.evaluateJavascript(script, null) }
    }

    private fun error(cb: String, e: Throwable) =
        reply(cb, JSONObject().put("error", e.javaClass.simpleName).toString())

    @JavascriptInterface
    fun status(cb: String) {
        scope.launch {
            val out = JSONObject()
            try {
                when (HealthConnectClient.getSdkStatus(activity, PROVIDER)) {
                    HealthConnectClient.SDK_AVAILABLE -> {
                        val granted = client().permissionController.getGrantedPermissions()
                        out.put("state", "available")
                        out.put("granted", granted.containsAll(PERMISSIONS))
                        out.put("some", granted.any { it in PERMISSIONS })
                    }
                    HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> out.put("state", "update")
                    else -> out.put("state", "unavailable")
                }
            } catch (e: Exception) {
                out.put("state", "unavailable").put("error", e.javaClass.simpleName)
            }
            reply(cb, out.toString())
        }
    }

    private var requestedAt = 0L

    @JavascriptInterface
    fun request(cb: String) {
        activity.runOnUiThread {
            pendingCallback = cb
            try {
                requestedAt = System.currentTimeMillis()
                activity.startActivityForResult(contract.createIntent(activity, PERMISSIONS), REQUEST_CODE)
            } catch (e: Exception) {
                pendingCallback = null
                reply(cb, JSONObject().put("ok", false).put("launched", false)
                    .put("error", e.javaClass.simpleName + ": " + (e.message ?: "")).toString())
            }
        }
    }

    /** Called from MainActivity.onActivityResult. */
    fun onPermissionResult(resultCode: Int, data: Intent?) {
        val cb = pendingCallback ?: return
        pendingCallback = null
        val granted = try { contract.parseResult(resultCode, data) } catch (e: Exception) { emptySet() }
        reply(cb, JSONObject()
            .put("ok", granted.containsAll(PERMISSIONS))
            .put("launched", true)
            .put("count", granted.size)
            .put("resultCode", resultCode)
            .put("ms", System.currentTimeMillis() - requestedAt)
            .toString())
    }

    /** Opens Gym Tracker's own page in Health Connect where permissions can be switched on by hand. */
    @JavascriptInterface
    fun openSettings() {
        activity.runOnUiThread {
            val attempts = mutableListOf<Intent>()
            if (Build.VERSION.SDK_INT >= 34) {
                attempts += Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS")
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, activity.packageName)
            }
            attempts += Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
            for (i in attempts) {
                try { activity.startActivity(i); return@runOnUiThread } catch (e: Exception) { /* try next */ }
            }
            openStore()
        }
    }

    @JavascriptInterface
    fun openStore() {
        activity.runOnUiThread {
            val uri = Uri.parse("market://details?id=$PROVIDER&url=healthconnect%3A%2F%2Fonboarding")
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.vending"))
            } catch (e: Exception) { /* no Play Store */ }
        }
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, from: Instant, to: Instant): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val resp = client().readRecords(
                ReadRecordsRequest(recordType = type, timeRangeFilter = TimeRangeFilter.between(from, to), pageToken = token)
            )
            out.addAll(resp.records)
            token = resp.pageToken
        } while (token != null && out.size < 20000)
        return out
    }

    /** Average/peak heart rate and active calories for each workout's start–end window. */
    @JavascriptInterface
    fun workoutStats(cb: String, json: String) {
        scope.launch {
            val out = JSONObject()
            try {
                val list = JSONArray(json)
                for (i in 0 until list.length()) {
                    val w = list.getJSONObject(i)
                    val id = w.getString("id")
                    try {
                        val r = client().aggregate(
                            AggregateRequest(
                                metrics = setOf(
                                    HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MAX, HeartRateRecord.BPM_MIN,
                                    ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL
                                ),
                                timeRangeFilter = TimeRangeFilter.between(
                                    Instant.ofEpochMilli(w.getLong("st")), Instant.ofEpochMilli(w.getLong("en"))
                                )
                            )
                        )
                        val o = JSONObject()
                        r[HeartRateRecord.BPM_AVG]?.let { o.put("avg", it) }
                        r[HeartRateRecord.BPM_MAX]?.let { o.put("max", it) }
                        r[HeartRateRecord.BPM_MIN]?.let { o.put("min", it) }
                        r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { o.put("kcal", it.inKilocalories) }
                        out.put(id, o)
                    } catch (e: Exception) {
                        out.put(id, JSONObject().put("error", e.javaClass.simpleName))
                    }
                }
                reply(cb, out.toString())
            } catch (e: Exception) { error(cb, e) }
        }
    }

    /** Last night's sleep plus resting heart rate and HRV compared with the past 30 days. */
    @JavascriptInterface
    fun readiness(cb: String) {
        scope.launch {
            try {
                val now = Instant.now()
                val zone = ZoneId.systemDefault()
                val out = JSONObject()

                // Sleep: sessions that ended in the last 18 hours, overlapping sessions merged.
                val sleeps = readAll(SleepSessionRecord::class, now.minus(Duration.ofHours(36)), now)
                    .filter { it.endTime.isAfter(now.minus(Duration.ofHours(18))) }
                    .sortedBy { it.startTime }
                if (sleeps.isNotEmpty()) {
                    var total = 0L
                    var curStart = sleeps[0].startTime
                    var curEnd = sleeps[0].endTime
                    for (s in sleeps.drop(1)) {
                        if (s.startTime.isAfter(curEnd)) {
                            total += Duration.between(curStart, curEnd).toMinutes()
                            curStart = s.startTime; curEnd = s.endTime
                        } else if (s.endTime.isAfter(curEnd)) curEnd = s.endTime
                    }
                    total += Duration.between(curStart, curEnd).toMinutes()
                    out.put("sleepMin", total)
                }

                val from = now.minus(Duration.ofDays(30))

                // Resting heart rate: last value per day; today vs the average of earlier days.
                val rhrByDay = readAll(RestingHeartRateRecord::class, from, now)
                    .sortedBy { it.time }
                    .groupBy { it.time.atZone(zone).toLocalDate() }
                    .mapValues { it.value.last().beatsPerMinute.toDouble() }
                    .toSortedMap()
                if (rhrByDay.isNotEmpty()) {
                    val latest = rhrByDay.lastKey()
                    if (!latest.isBefore(now.atZone(zone).toLocalDate().minusDays(1))) {
                        out.put("rhr", rhrByDay[latest])
                        val base = rhrByDay.filterKeys { it != latest }.values
                        if (base.size >= 5) out.put("rhrBase", base.average())
                    }
                }

                // HRV (RMSSD): daily average; latest day vs the average of earlier days.
                val hrvByDay = readAll(HeartRateVariabilityRmssdRecord::class, from, now)
                    .groupBy { it.time.atZone(zone).toLocalDate() }
                    .mapValues { e -> e.value.map { it.heartRateVariabilityMillis }.average() }
                    .toSortedMap()
                if (hrvByDay.isNotEmpty()) {
                    val latest = hrvByDay.lastKey()
                    if (!latest.isBefore(now.atZone(zone).toLocalDate().minusDays(1))) {
                        out.put("hrv", hrvByDay[latest])
                        val base = hrvByDay.filterKeys { it != latest }.values
                        if (base.size >= 5) out.put("hrvBase", base.average())
                    }
                }
                reply(cb, out.toString())
            } catch (e: Exception) { error(cb, e) }
        }
    }

    /** Exercise sessions recorded by the watch in the last few days (runs, walks, classes…). */
    @JavascriptInterface
    fun sessions(cb: String, days: String) {
        scope.launch {
            try {
                val now = Instant.now()
                val d = days.toLongOrNull()?.coerceIn(1, 30) ?: 14
                val arr = JSONArray()
                for (s in readAll(ExerciseSessionRecord::class, now.minus(Duration.ofDays(d)), now).sortedBy { it.startTime }) {
                    val (label, kind) = describe(s.exerciseType)
                    arr.put(
                        JSONObject()
                            .put("st", s.startTime.toEpochMilli())
                            .put("en", s.endTime.toEpochMilli())
                            .put("label", label)
                            .put("kind", kind)
                    )
                }
                reply(cb, arr.toString())
            } catch (e: Exception) { error(cb, e) }
        }
    }

    private fun describe(type: Int): Pair<String, String> = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Weights" to "strength"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Run" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hike" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Cycle" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "Rowing" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT" to "cardio"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga" to "other"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "Pilates" to "other"
        else -> "Workout" to "other"
    }

    fun destroy() = scope.cancel()
}
