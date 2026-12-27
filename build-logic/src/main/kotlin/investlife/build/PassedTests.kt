package investlife.build

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** 每個測試類別最近通過時的指紋。保留多個，切換分支或還原修改後不必重跑 */
internal class PassedTests(private val file: File) {

    private val passed: MutableMap<String, List<String>> =
        file.readFingerprintLines().mapValuesTo(sortedMapOf()) { (_, value) -> value.split(',') }

    /** @return 沒有以目前的指紋通過過的測試類別 */
    fun notYetPassed(fingerprints: Map<String, String>): Set<String> =
        fingerprints.filterTo(sortedMapOf()) { (test, fingerprint) -> fingerprint !in passed[test].orEmpty() }.keys

    /** 沒有通過的類別要撤銷紀錄，即使程式沒有改變，之前也通過過 */
    fun update(results: List<TestResult>) {
        results.forEach { (test, fingerprint, hasPassed) ->
            val others = passed[test].orEmpty() - fingerprint
            passed[test] = if (hasPassed) (listOf(fingerprint) + others).take(KEPT_PER_TEST) else others
        }
        file.writeFingerprintLines(passed.mapValues { (_, values) -> values.joinToString(",") })
    }

    private companion object {
        const val KEPT_PER_TEST = 10
    }
}

internal data class TestResult(val test: String, val fingerprint: String, val hasPassed: Boolean)

internal fun File.readFingerprintLines(): Map<String, String> =
    if (exists()) readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') } else emptyMap()

internal fun File.writeFingerprintLines(values: Map<String, String>) {
    parentFile.mkdirs()
    writeText(values.entries.joinToString("") { (key, value) -> "$key=$value\n" })
}

/** 一次測試執行的紀錄。在測試結束後才讀取結果，測試失敗時也能記下其他類別 */
internal class TestRun(private val dir: File) {
    private val started = dir.resolve("started.txt")
    private val completed = dir.resolve("completed.txt")
    private val partial = dir.resolve("partial.txt")
    private val resultsPath = dir.resolve("results.txt")

    /** @param isPartial 只跑部分方法，通過也不代表整個類別通過 */
    fun start(fingerprints: File, xmlDir: File, isPartial: Boolean) {
        discard()
        fingerprints.copyTo(started)
        resultsPath.writeText(xmlDir.path)
        if (isPartial) partial.writeText("")
    }

    fun complete() {
        if (started.exists()) completed.writeText("")
    }

    fun discard() {
        dir.deleteRecursively()
    }

    /** 取出這次執行過的類別；同一次執行只能取一次 */
    fun takeResults(): List<TestResult> {
        if (!started.exists()) return emptyList()
        val fingerprints = started.readFingerprintLines()
        // 巢狀的測試類別各有一份結果，全部通過才算
        val suites = readSuites(File(resultsPath.readText())).groupBy { it.name.substringBefore('$') }
        val hasFailures = suites.values.flatten().any { it.hasFailures }
        val isCompleted = completed.exists()
        val isPartial = partial.exists()
        discard()
        return fingerprints.mapNotNull { (test, fingerprint) ->
            val ofTest = suites[test] ?: return@mapNotNull null
            val hasPassed = when {
                isPartial || ofTest.any { it.hasFailures } -> false
                isCompleted -> true
                // 執行到一半中斷：沒有任何失敗代表程序異常結束，略過的方法則可能是還沒輪到
                else -> hasFailures && ofTest.none { it.hasSkipped }
            }
            // 只跑部分方法時，失敗才有意義
            if (isPartial && ofTest.none { it.hasFailures }) null else TestResult(test, fingerprint, hasPassed)
        }
    }

    private class Suite(val name: String, val hasFailures: Boolean, val hasSkipped: Boolean)

    private fun readSuites(xmlDir: File): List<Suite> =
        xmlDir.listFiles { file -> file.extension == "xml" }.orEmpty().map { file ->
            val suite = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            fun isNonZero(attribute: String) = suite.getAttribute(attribute) != "0"
            Suite(suite.getAttribute("name"), isNonZero("failures") || isNonZero("errors"), isNonZero("skipped"))
        }
}
