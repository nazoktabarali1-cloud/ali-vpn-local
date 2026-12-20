package com.ali.vpn.core

import kotlin.math.abs

data class LatencyStats(
    val serverKey: String,
    val sampleCount: Int,
    val avgMs: Int,
    val minMs: Int,
    val maxMs: Int,
    val jitterMs: Int,
    val lossPercent: Int
)

object VpnLatencyHistory {
    private const val MAX_SAMPLES_PER_NODE = 20
    private val historyMap = LinkedHashMap<String, ArrayDeque<Int>>()

    @Synchronized
    fun record(serverKey: String, pingMs: Int) {
        val key = serverKey.trim()
        if (key.isEmpty()) return
        val deque = historyMap.getOrPut(key) { ArrayDeque() }
        if (deque.size >= MAX_SAMPLES_PER_NODE) deque.removeFirst()
        deque.addLast(pingMs)
    }

    @Synchronized
    fun getSamples(serverKey: String): List<Int> =
        historyMap[serverKey.trim()]?.toList() ?: emptyList()

    @Synchronized
    fun getStats(serverKey: String): LatencyStats? {
        val samples = historyMap[serverKey.trim()]?.toList() ?: return null
        if (samples.isEmpty()) return null

        val valid = samples.filter { it > 0 }
        val lostCount = samples.size - valid.size
        val lossPct = (lostCount * 100) / samples.size

        if (valid.isEmpty()) {
            return LatencyStats(
                serverKey = serverKey,
                sampleCount = samples.size,
                avgMs = -1,
                minMs = -1,
                maxMs = -1,
                jitterMs = 0,
                lossPercent = lossPct
            )
        }

        val avg = valid.sum() / valid.size
        val jitter = if (valid.size > 1) {
            var diffSum = 0
            for (i in 1 until valid.size) {
                diffSum += abs(valid[i] - valid[i - 1])
            }
            diffSum / (valid.size - 1)
        } else {
            0
        }

        return LatencyStats(
            serverKey = serverKey,
            sampleCount = samples.size,
            avgMs = avg,
            minMs = valid.minOrNull() ?: avg,
            maxMs = valid.maxOrNull() ?: avg,
            jitterMs = jitter,
            lossPercent = lossPct
        )
    }

    @Synchronized
    fun clear() {
        historyMap.clear()
    }
}
