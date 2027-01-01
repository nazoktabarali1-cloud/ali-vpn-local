package com.ali.vpn.core

import com.ali.vpn.VpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

enum class NodeHealthGrade(val labelFa: String) {
    EXCELLENT("عالی"),
    GOOD("خوب"),
    FAIR("متوسط"),
    POOR("ضعیف"),
    DEAD("قطع")
}

data class BenchmarkConfig(
    val groupName: String = "PROXY",
    val quickTimeoutMs: Int = 3000,
    val deepTimeoutMs: Int = 4500,
    val deepRounds: Int = 4,
    val roundDelayMs: Long = 220L,
    val concurrency: Int = 5,
    val maxDeepTestNodes: Int = 12,
    val excludeInfoNodes: Boolean = true,
    val probeUrls: List<String> = ResiliencePrefs.FALLBACK_PROBE_URLS
)

data class BenchmarkProgress(
    val stage: Int, // 1 = quick screening, 2 = deep stress test
    val stageTitleFa: String,
    val completed: Int,
    val total: Int,
    val currentNode: String = ""
)

data class NodeBenchmarkResult(
    val name: String,
    val samples: List<Int>,
    val avgMs: Int,
    val minMs: Int,
    val maxMs: Int,
    val jitterMs: Int,
    val lossPercent: Int,
    val score: Int,
    val grade: NodeHealthGrade,
    val recommendedProfile: ResilienceProfile
)

data class BenchmarkReport(
    val ok: Boolean,
    val testedAtMs: Long = System.currentTimeMillis(),
    val totalCandidates: Int = 0,
    val survivedQuickCount: Int = 0,
    val healthyCount: Int = 0,
    val bestNode: NodeBenchmarkResult? = null,
    val results: List<NodeBenchmarkResult> = emptyList(),
    val error: String = ""
)

object DisruptionBenchmark {

    /**
     * اجرای بنچمارک دومرحله‌ای روی سرورهای گروه مشخص‌شده در کنترلر Mihomo.
     */
    suspend fun runForGroup(
        config: BenchmarkConfig = BenchmarkConfig(),
        onProgress: (BenchmarkProgress) -> Unit = {}
    ): BenchmarkReport = withContext(Dispatchers.IO) {
        if (!VpnState.isConnected) {
            return@withContext BenchmarkReport(
                ok = false,
                error = "ابتدا VPN را متصل کنید."
            )
        }

        val candidates = fetchGroupCandidates(
            groupName = config.groupName,
            excludeInfoNodes = config.excludeInfoNodes
        )
        if (candidates.isEmpty()) {
            return@withContext BenchmarkReport(
                ok = false,
                error = "هیچ نود معتبری برای بنچمارک پیدا نشد."
            )
        }

        runForNodes(
            nodeNames = candidates,
            config = config,
            onProgress = onProgress
        )
    }

    /**
     * اجرای بنچمارک دومرحله‌ای روی لیست مشخصی از نام نودها.
     */
    suspend fun runForNodes(
        nodeNames: List<String>,
        config: BenchmarkConfig = BenchmarkConfig(),
        onProgress: (BenchmarkProgress) -> Unit = {}
    ): BenchmarkReport = withContext(Dispatchers.IO) {
        val uniqueNodes = nodeNames
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        if (uniqueNodes.isEmpty()) {
            return@withContext BenchmarkReport(
                ok = false,
                error = "لیست نودها خالی است."
            )
        }

        val safeConcurrency = config.concurrency.coerceIn(1, 10)
        val probeList = config.probeUrls.ifEmpty { listOf(ResiliencePrefs.DEFAULT_PROBE_URL) }

        // --- مرحله ۱: غربالگری سریع ---
        val stage1Done = AtomicInteger(0)
        val stage1Sem = Semaphore(safeConcurrency)
        val quickResults = coroutineScope {
            uniqueNodes.map { nodeName ->
                async {
                    stage1Sem.withPermit {
                        val ms = queryNodeDelay(
                            proxyName = nodeName,
                            timeoutMs = config.quickTimeoutMs,
                            testUrl = probeList.first()
                        )
                        val done = stage1Done.incrementAndGet()
                        onProgress(
                            BenchmarkProgress(
                                stage = 1,
                                stageTitleFa = "مرحله ۱: غربالگری سریع",
                                completed = done,
                                total = uniqueNodes.size,
                                currentNode = nodeName
                            )
                        )
                        nodeName to ms
                    }
                }
            }.awaitAll()
        }

        val survivors = quickResults
            .filter { it.second > 0 }
            .sortedBy { it.second }
            .take(config.maxDeepTestNodes.coerceAtLeast(1))

        if (survivors.isEmpty()) {
            val deadResults = uniqueNodes.map { name ->
                VpnLatencyHistory.record(name, -1)
                evaluateSamples(name, listOf(-1))
            }
            return@withContext BenchmarkReport(
                ok = true,
                totalCandidates = uniqueNodes.size,
                survivedQuickCount = 0,
                healthyCount = 0,
                bestNode = null,
                results = deadResults
            )
        }

        // --- مرحله ۲: تست پایداری چنددوره‌ای روی سرورهای زنده ---
        val deepRounds = config.deepRounds.coerceIn(2, 8)
        val stage2Done = AtomicInteger(0)
        val stage2Sem = Semaphore(safeConcurrency.coerceAtMost(4))

        val deepResults = coroutineScope {
            survivors.map { (nodeName, firstSample) ->
                async {
                    stage2Sem.withPermit {
                        val samples = mutableListOf<Int>()
                        samples.add(firstSample)

                        for (round in 1 until deepRounds) {
                            if (config.roundDelayMs > 0L) {
                                delay(config.roundDelayMs)
                            }
                            val url = probeList[round % probeList.size]
                            val ms = queryNodeDelay(
                                proxyName = nodeName,
                                timeoutMs = config.deepTimeoutMs,
                                testUrl = url
                            )
                            samples.add(ms)
                            VpnLatencyHistory.record(nodeName, if (ms > 0) ms else -1)
                        }

                        val done = stage2Done.incrementAndGet()
                        onProgress(
                            BenchmarkProgress(
                                stage = 2,
                                stageTitleFa = "مرحله ۲: سنجش پایداری و Jitter",
                                completed = done,
                                total = survivors.size,
                                currentNode = nodeName
                            )
                        )

                        evaluateSamples(nodeName, samples)
                    }
                }
            }.awaitAll()
        }

        // نودهای حذف‌شده در مرحله اول هم در انتهای گزارش با وضعیت قطع ثبت می‌شوند
        val testedSet = survivors.map { it.first }.toSet()
        val droppedResults = quickResults
            .filter { it.first !in testedSet }
            .map { (name, quickMs) ->
                if (quickMs <= 0) {
                    VpnLatencyHistory.record(name, -1)
                    evaluateSamples(name, listOf(-1))
                } else {
                    evaluateSamples(name, listOf(quickMs))
                }
            }

        val allSorted = (deepResults + droppedResults).sortedWith(
            compareByDescending<NodeBenchmarkResult> { it.score }
                .thenBy { if (it.avgMs > 0) it.avgMs else Int.MAX_VALUE }
                .thenBy { it.lossPercent }
                .thenBy { it.jitterMs }
        )

        val healthyCount = allSorted.count { it.avgMs > 0 }
        val best = allSorted.firstOrNull { it.avgMs > 0 }

        BenchmarkReport(
            ok = true,
            totalCandidates = uniqueNodes.size,
            survivedQuickCount = survivors.size,
            healthyCount = healthyCount,
            bestNode = best,
            results = allSorted
        )
    }

    /**
     * محاسبه میانگین پینگ، Jitter، درصد خطا و امتیاز ۰ تا ۱۰۰ با وزن‌دهی مخصوص شرایط اختلال.
     */
    fun evaluateSamples(nodeName: String, samples: List<Int>): NodeBenchmarkResult {
        if (samples.isEmpty()) {
            return NodeBenchmarkResult(
                name = nodeName,
                samples = emptyList(),
                avgMs = -1,
                minMs = -1,
                maxMs = -1,
                jitterMs = 0,
                lossPercent = 100,
                score = 0,
                grade = NodeHealthGrade.DEAD,
                recommendedProfile = ResilienceProfile.EXTREME_BLACKOUT
            )
        }

        val valid = samples.filter { it > 0 }
        val lossPercent = (((samples.size - valid.size) * 100) / samples.size).coerceIn(0, 100)

        if (valid.isEmpty()) {
            return NodeBenchmarkResult(
                name = nodeName,
                samples = samples,
                avgMs = -1,
                minMs = -1,
                maxMs = -1,
                jitterMs = 0,
                lossPercent = 100,
                score = 0,
                grade = NodeHealthGrade.DEAD,
                recommendedProfile = ResilienceProfile.EXTREME_BLACKOUT
            )
        }

        val avgMs = valid.average().toInt()
        val minMs = valid.minOrNull() ?: avgMs
        val maxMs = valid.maxOrNull() ?: avgMs

        var jitterSum = 0
        for (i in 1 until valid.size) {
            jitterSum += abs(valid[i] - valid[i - 1])
        }
        val jitterMs = if (valid.size > 1) jitterSum / (valid.size - 1) else 0

        // فرمول امتیازدهی: در اختلال، پکت‌لاس و نوسان (Jitter) جریمه سنگین‌تری دارند
        val latencyPenalty = (avgMs / 16.0).coerceAtMost(45.0)
        val jitterPenalty = (jitterMs / 6.0).coerceAtMost(20.0)
        val lossPenalty = (lossPercent * 0.75).coerceAtMost(75.0)
        val singleSamplePenalty = if (samples.size < 2) 10.0 else 0.0

        val score = (100.0 - latencyPenalty - jitterPenalty - lossPenalty - singleSamplePenalty)
            .toInt()
            .coerceIn(0, 100)

        val grade = when {
            score >= 82 && lossPercent == 0 -> NodeHealthGrade.EXCELLENT
            score >= 65 -> NodeHealthGrade.GOOD
            score >= 42 -> NodeHealthGrade.FAIR
            score > 0 -> NodeHealthGrade.POOR
            else -> NodeHealthGrade.DEAD
        }

        val recommendation = AdaptiveResilienceAdvisor.recommend(
            ResilienceMetricsInput(
                avgPingMs = avgMs,
                jitterMs = jitterMs,
                lossPercent = lossPercent
            )
        )

        return NodeBenchmarkResult(
            name = nodeName,
            samples = samples,
            avgMs = avgMs,
            minMs = minMs,
            maxMs = maxMs,
            jitterMs = jitterMs,
            lossPercent = lossPercent,
            score = score,
            grade = grade,
            recommendedProfile = recommendation.profile
        )
    }

    /**
     * تولید خلاصه خوانای فارسی از گزارش برای نمایش در لاگ یا دیالوگ.
     */
    fun formatSummary(report: BenchmarkReport, topLimit: Int = 5): String {
        if (!report.ok) return "خطا در بنچمارک: ${report.error}"
        if (report.bestNode == null) {
            return "از ${report.totalCandidates} سرور، هیچ نود سالمی پاسخ نداد."
        }
        val header = "نتیجه بنچمارک: ${report.healthyCount} سالم از ${report.totalCandidates} سرور"
        val topLines = report.results.take(topLimit).mapIndexed { index, r ->
            val pingTxt = if (r.avgMs > 0) "${r.avgMs}ms" else "Timeout"
            "${index + 1}. ${r.name} | امتیاز: ${r.score}/100 (${r.grade.labelFa}) | $pingTxt | Jitter: ${r.jitterMs}ms | Loss: ${r.lossPercent}%"
        }
        return (listOf(header) + topLines).joinToString("\n")
    }

    private fun fetchGroupCandidates(groupName: String, excludeInfoNodes: Boolean): List<String> {
        val (code, body) = VpnState.mihomoApi("GET", "/proxies", null, 4000)
        if (code !in 200..299 || !body.startsWith("{")) return emptyList()

        return runCatching {
            val proxies = JSONObject(body).optJSONObject("proxies") ?: return@runCatching emptyList()
            val grp = proxies.optJSONObject(groupName) ?: return@runCatching emptyList()
            val all = grp.optJSONArray("all") ?: return@runCatching emptyList()
            val builtins = setOf("DIRECT", "REJECT", "PASS", "COMPATIBLE")
            buildList {
                for (i in 0 until all.length()) {
                    val name = all.optString(i).trim()
                    if (name.isEmpty() || name.uppercase(Locale.US) in builtins) continue
                    if (excludeInfoNodes && NodeFilterHelper.isInfoNode(name)) continue
                    add(name)
                }
            }.distinct()
        }.getOrDefault(emptyList())
    }

    private fun queryNodeDelay(
        proxyName: String,
        timeoutMs: Int,
        testUrl: String
    ): Int {
        val encName = URLEncoder.encode(proxyName, "UTF-8").replace("+", "%20")
        val encUrl = URLEncoder.encode(testUrl, "UTF-8")
        val (code, body) = VpnState.mihomoApi(
            method = "GET",
            path = "/proxies/$encName/delay?timeout=$timeoutMs&url=$encUrl",
            body = null,
            timeoutMs = timeoutMs + 1500
        )
        return if (code in 200..299 && body.startsWith("{")) {
            JSONObject(body).optInt("delay", 0)
        } else {
            -1
        }
    }
}
