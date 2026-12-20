package com.kinolog.app.sync

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.util.UUID

/**
 * Hybrid Logical Clock — exact port of hlc.py from KinoLog.
 * Provides conflict-free ordering of edits across devices during sync.
 */
data class Hlc(val time: Long, val counter: Long, val deviceId: String)

class HlcClock(context: Context) {
    private val stateFile = File(context.filesDir, "hlc_state.json")
    private val gson = Gson()
    private var lastTime = 0L
    private var lastCounter = 0L
    private var deviceId = ""
    private var loaded = false

    private fun loadState() {
        if (stateFile.exists()) {
            try {
                val data = JsonParser.parseString(stateFile.readText()).getAsJsonObject()
                lastTime = if (data.has("last_hlc_time")) data.get("last_hlc_time").asLong else 0L
                lastCounter = if (data.has("last_counter")) data.get("last_counter").asLong else 0L
            } catch (_: Exception) { }
        }
        loaded = true
    }

    private fun saveState() {
        val obj = JsonObject()
        obj.addProperty("last_hlc_time", lastTime)
        obj.addProperty("last_counter", lastCounter)
        obj.addProperty("device_id", deviceId)
        stateFile.writeText(gson.toJson(obj))
    }

    fun getDeviceId(): String {
        if (deviceId.isEmpty()) {
            if (stateFile.exists()) {
                try {
                    val data = JsonParser.parseString(stateFile.readText()).getAsJsonObject()
                    if (data.has("device_id")) deviceId = data.get("device_id").asString
                } catch (_: Exception) { }
            }
            if (deviceId.isEmpty()) {
                deviceId = UUID.randomUUID().toString().replace("-", "").substring(0, 12)
            }
            saveState()
        }
        return deviceId
    }

    fun tick(): Hlc {
        if (!loaded) loadState()
        val now = System.currentTimeMillis()
        if (now > lastTime) {
            lastTime = now
            lastCounter = 0L
        } else {
            lastCounter += 1
        }
        saveState()
        return Hlc(lastTime, lastCounter, getDeviceId())
    }

    fun updateFrom(remoteTime: Long, remoteCounter: Long) {
        if (!loaded) loadState()
        val now = System.currentTimeMillis()
        val candidate = maxOf(now, lastTime, remoteTime)
        if (candidate == lastTime && candidate == remoteTime) {
            lastCounter = maxOf(lastCounter, remoteCounter) + 1
        } else if (candidate == lastTime) {
            lastCounter += 1
        } else {
            lastCounter = 0L
        }
        lastTime = candidate
        saveState()
    }

    fun snapshot(): Hlc {
        if (!loaded) loadState()
        return Hlc(lastTime, lastCounter, getDeviceId())
    }

    companion object {
        fun compare(a: Hlc, b: Hlc): Int {
            if (a.time != b.time) return if (a.time > b.time) 1 else -1
            if (a.counter != b.counter) return if (a.counter > b.counter) 1 else -1
            return a.deviceId.compareTo(b.deviceId)
        }
    }
}
