package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LayerDependencyTest {

    /** 反向依賴會讓資料層與背景工作的測試連帶用到所有畫面，改任何畫面都得重跑 */
    @Test
    fun lowerLayers_doNotDependOnHigherOnes() {
        val forbidden = mapOf(
            "util" to listOf("data", "worker", "security", "ui", "di", "MainActivity"),
            "data" to listOf("worker", "security", "ui", "di", "MainActivity"),
            "worker" to listOf("security", "ui", "di", "MainActivity"),
            "ui" to listOf("di"),
        )
        val offenders = forbidden.flatMap { (layer, higherLayers) ->
            val dir = File("src/main/java/tw/com/investlife/$layer")
            assertTrue("找不到 $dir", dir.isDirectory)
            val reference = Regex("""tw\.com\.investlife\.(${higherLayers.joinToString("|")})\b""")
            dir.walk().filter { it.extension == "kt" }.flatMap { file ->
                reference.findAll(file.readText()).map { "$layer/${file.name} → ${it.groupValues[1]}" }
            }.toList()
        }

        assertEquals("需要呼叫上層時，請在 domain/repository 定義介面", emptyList<String>(), offenders.distinct())
    }
}
