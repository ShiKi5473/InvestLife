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

    fun record(fingerprints: Map<String, String>) {
        fingerprints.forEach { (test, fingerprint) ->
            passed[test] = (listOf(fingerprint) + passed[test].orEmpty()).distinct().take(KEPT_PER_TEST)
        }
        file.writeFingerprintLines(passed.mapValues { (_, values) -> values.joinToString(",") })
    }

    private companion object {
        const val KEPT_PER_TEST = 10
    }
}

internal fun File.readFingerprintLines(): Map<String, String> =
    if (exists()) readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') } else emptyMap()

internal fun File.writeFingerprintLines(values: Map<String, String>) {
    parentFile.mkdirs()
    writeText(values.entries.joinToString("") { (key, value) -> "$key=$value\n" })
}

/** 一次測試執行的紀錄，讓測試失敗時也能記下其他通過的類別 */
internal class TestRun(private val dir: File) {
    private val started = dir.resolve("started.txt")
    private val completed = dir.resolve("completed.txt")
    private val resultsPath = dir.resolve("results.txt")

    fun start(fingerprints: File, xmlDir: File) {
        dir.deleteRecursively()
        fingerprints.copyTo(started)
        resultsPath.writeText(xmlDir.path)
    }

    fun complete() = completed.writeText("")

    /** 取出這次通過的類別與指紋；同一次執行只能取一次 */
    fun takePassed(): Map<String, String> {
        if (!started.exists()) return emptyMap()
        val passedByClass = readResults(File(resultsPath.readText()))
        // 沒有失敗的測試卻沒有正常結束，代表執行中斷，結果不完整
        val interrupted = !completed.exists() && passedByClass.values.all { it }
        val fingerprints = started.readFingerprintLines()
        dir.deleteRecursively()
        return if (interrupted) emptyMap() else fingerprints.filterKeys { passedByClass[it] == true }
    }

    private fun readResults(xmlDir: File): Map<String, Boolean> =
        xmlDir.listFiles { file -> file.extension == "xml" }.orEmpty().associate { file ->
            val suite = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            suite.getAttribute("name") to (suite.getAttribute("failures") == "0" && suite.getAttribute("errors") == "0")
        }
}
