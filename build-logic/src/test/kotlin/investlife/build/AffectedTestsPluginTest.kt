package investlife.build

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 在一個小專案上實際執行 Gradle，確認每種修改會選到哪些測試 */
class AffectedTestsPluginTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val root get() = folder.root

    @Before
    fun createProject() {
        write("settings.gradle", "rootProject.name = 'sample'")
        write(
            "build.gradle",
            """
            plugins {
                id 'java'
                id 'investlife.affected-tests'
            }
            dependencies { testImplementation files(${testLibraries()}) }
            affectedTests {
                fullTestTask = 'test'
                watch('sample/SchemaReader', 'schemas')
            }
            """,
        )
        write("schemas/1.json", "{}")
        write("src/main/java/sample/Rates.java", "package sample; public class Rates { public static final int FEE = 1; }")
        write("src/main/java/sample/Cost.java", "package sample; public class Cost { public static int fee() { return Rates.FEE; } }")
        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"a\"; } }")
        write("src/main/java/sample/SchemaReader.java", "package sample; public class SchemaReader { }")
        write("src/test/resources/cases.txt", "1")
        writeTest("CostTest", "assertEquals(sample.Rates.FEE, Cost.fee());")
        writeTest("LabelTest", "assertEquals(1, Label.text().length());")
        writeTest("SchemaTest", "assertNotNull(new SchemaReader());")
        writeTest("ResourceTest", "assertNotNull(getClass().getResource(\"/cases.txt\"));")
    }

    @Test
    fun runsOnlyTestsWhoseCodeOrFilesChanged() {
        assertEquals(ALL, runAffected())
        assertEquals("沒有改變時不必重跑", emptySet<String>(), runAffected())

        // 常數會直接寫進用到它的類別，類別之間看不出參照
        write("src/main/java/sample/Rates.java", "package sample; public class Rates { public static final int FEE = 2; }")
        assertEquals(setOf("CostTest"), runAffected())

        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"b\"; } }")
        assertEquals(setOf("LabelTest"), runAffected())

        write("schemas/2.json", "{}")
        assertEquals(setOf("SchemaTest"), runAffected())

        write("src/test/resources/cases.txt", "2")
        assertEquals(setOf("ResourceTest"), runAffected())

        write("src/test/resources/shared.properties", "a=1")
        assertEquals("不知道誰會讀取的檔案，全部都要跑", ALL, runAffected())
    }

    @Test
    fun failedTestsRunAgainAndPassedOnesDoNot() {
        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"\"; } }")
        assertEquals(ALL, runAffected(expectFailure = true))
        assertEquals(setOf("LabelTest"), runAffected(expectFailure = true))

        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"a\"; } }")
        assertEquals(setOf("LabelTest"), runAffected())
    }

    /** 結果取決於無法得知的東西時（例如日期），失敗要撤銷先前的通過 */
    @Test
    fun failureRevokesAnEarlierPassOfTheSameCode() {
        writeTest("LabelTest", "assertFalse(new java.io.File(\"broken\").exists());")
        runAffected()
        write("broken", "")
        gradle("test", "--rerun").buildAndFail()

        assertEquals(setOf("LabelTest"), runAffected(expectFailure = true))
        root.resolve("broken").delete()
        assertEquals(setOf("LabelTest"), runAffected())
    }

    @Test
    fun runsThatSkipMethods_areNotRecordedAsPassed() {
        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"\"; } }")
        gradle("test", "--test-dry-run").build()
        gradle("test", "--tests", "*LabelTest.alsoWorks").build()
        val build = root.resolve("build.gradle").readText()
        root.resolve("build.gradle").writeText("$build\ntest { filter { includeTestsMatching '*LabelTest.alsoWorks' } }")
        gradle("test").build()
        root.resolve("build.gradle").writeText(build)

        assertEquals(ALL, runAffected(expectFailure = true))
    }

    @Test
    fun changedJvmOptions_runEverything() {
        runAffected()
        root.resolve("build.gradle").appendText("\ntest { systemProperty 'mode', 'x' }")
        assertEquals(ALL, runAffected())
    }

    @Test
    fun nestedAndInheritedTests_areRunAndRecorded() {
        write(
            "src/test/java/sample/BaseTest.java",
            "package sample; public abstract class BaseTest { @org.junit.Test public void inherited() { } }",
        )
        write("src/test/java/sample/ChildTest.java", "package sample; public class ChildTest extends BaseTest { }")
        write(
            "src/test/java/sample/OuterTest.java",
            """
            package sample;
            public class OuterTest {
                public static class Inner { @org.junit.Test public void nested() { org.junit.Assert.assertEquals(1, Label.text().length()); } }
            }
            """,
        )
        val all = ALL + "ChildTest" + "OuterTest"
        assertEquals(all, runAffected(total = 6))
        assertEquals(emptySet<String>(), runAffected(total = 6))

        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"\"; } }")
        assertEquals(setOf("LabelTest", "OuterTest"), runAffected(expectFailure = true, total = 6))
        assertEquals(setOf("LabelTest", "OuterTest"), runAffected(expectFailure = true, total = 6))
    }

    @Test
    fun fullRunCounts_soNothingIsLeftToRun() {
        runAffected()

        write("src/main/java/sample/Label.java", "package sample; public class Label { public static String text() { return \"b\"; } }")
        gradle("testAll").build()
        assertEquals(emptySet<String>(), runAffected())
    }

    /** @return 這次實際執行的測試類別 */
    private fun runAffected(expectFailure: Boolean = false, total: Int = ALL.size): Set<String> {
        val results = root.resolve("build/test-results/testAffected")
        results.deleteRecursively()
        val runner = gradle("testAffected")
        val result = if (expectFailure) runner.buildAndFail() else runner.build()
        val ran = results.listFiles { file -> file.extension == "xml" }.orEmpty()
            .mapTo(mutableSetOf()) { it.name.removePrefix("TEST-sample.").removeSuffix(".xml").substringBefore('$') }
        assertEquals(ran.isEmpty(), result.task(":testAffected")?.outcome == TaskOutcome.SKIPPED)
        assertTrue(result.output, "需要執行 ${ran.size}／$total 個測試類別" in result.output)
        return ran
    }

    private fun gradle(vararg arguments: String): GradleRunner = GradleRunner.create()
        .withProjectDir(root)
        .withPluginClasspath()
        .withArguments(*arguments, "--configuration-cache", "--console=plain", "--stacktrace")

    private fun writeTest(name: String, body: String) = write(
        "src/test/java/sample/$name.java",
        """
        package sample;
        import static org.junit.Assert.*;
        public class $name {
            @org.junit.Test public void works() { $body }
            @org.junit.Test public void alsoWorks() { }
        }
        """,
    )

    private fun write(path: String, content: String) {
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(content.trimIndent())
    }

    private fun testLibraries(): String =
        System.getProperty("testClasspath").split(File.pathSeparator).joinToString { "'${it.replace('\\', '/')}'" }

    private companion object {
        val ALL = setOf("CostTest", "LabelTest", "SchemaTest", "ResourceTest")
    }
}
