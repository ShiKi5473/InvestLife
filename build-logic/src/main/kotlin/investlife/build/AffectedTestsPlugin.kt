package investlife.build

import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.create
import org.gradle.kotlin.dsl.newInstance
import org.gradle.kotlin.dsl.register
import java.io.File
import java.io.Serializable
import javax.inject.Inject

/**
 * 加入兩個 task：
 * - testAffected：只跑程式改變過、或上次沒有通過的測試類別
 * - testAll：跑全部測試，通過的結果 testAffected 也會採用
 */
class AffectedTestsPlugin : Plugin<Project> {

    override fun apply(project: Project): Unit = with(project) {
        val extension = extensions.create<AffectedTestsExtension>("affectedTests")
        val passedFile = rootDir.resolve(".gradle/affected-tests/$name.txt")
        val fullTests = provider { tasks.named(extension.fullTestTask.get(), Test::class.java).get() }

        val fingerprintsFile = layout.buildDirectory.file("affected-tests/fingerprints.txt")

        val fingerprint = tasks.register<FingerprintTestsTask>("fingerprintTests") {
            projectRoot.set(rootDir)
            testClassesDirs.from(fullTests.map { it.testClassesDirs })
            classpath.from(fullTests.map { it.classpath })
            launchOptions.set(fullTests.map { listOf(it.javaVersion.majorVersion) + it.allJvmArgs })
            watched.set(extension.watched)
            fingerprints.set(fingerprintsFile)
        }
        val runsDir = layout.buildDirectory.dir("affected-tests/runs")
        val record = tasks.register<RecordPassedTestsTask>("recordPassedTests") {
            runs.set(runsDir)
            passed.set(passedFile)
        }
        val hasTestsOption = gradle.startParameter.taskRequests.any { request -> request.args.any { it.startsWith("--tests") } }

        /** [beforeRun] 在判斷是否只跑部分方法之後才執行 */
        fun recordResults(test: Test, beforeRun: Test.() -> Unit = {}) {
            val run = TestRunFiles(runsDir.get().asFile.resolve(test.name), fingerprintsFile.get().asFile, hasTestsOption)
            test.dependsOn(fingerprint)
            test.finalizedBy(record)
            test.doFirst {
                run.start(test)
                test.beforeRun()
            }
            test.doLast { run.complete() }
        }

        val affected = tasks.register<Test>("testAffected") {
            group = "verification"
            description = "只跑程式改變過、或上次沒有通過的測試類別"
            val full = fullTests.get()
            testClassesDirs = full.testClassesDirs
            classpath = full.classpath
            systemProperties(full.systemProperties)
            jvmArgs(full.jvmArgs.orEmpty())
            jvmArgumentProviders.addAll(full.jvmArgumentProviders)
            maxParallelForks = full.maxParallelForks
            maxHeapSize = full.maxHeapSize
            outputs.upToDateWhen { false }
            outputs.doNotCacheIf("執行哪些測試取決於上次通過的結果") { true }
            val fingerprints = fingerprintsFile.get().asFile
            onlyIf("有測試需要執行") {
                val all = fingerprints.readFingerprintLines()
                val selected = PassedTests(passedFile).notYetPassed(all)
                logger.lifecycle("$path：需要執行 ${selected.size}／${all.size} 個測試類別" + selected.joinToString("") { "\n  $it" })
                selected.isNotEmpty()
            }
            recordResults(this) {
                PassedTests(passedFile).notYetPassed(fingerprints.readFingerprintLines()).forEach {
                    filter.includeTestsMatching(it)
                    filter.includeTestsMatching("$it\$*")
                }
            }
        }
        tasks.withType(Test::class.java).configureEach {
            if (name == extension.fullTestTask.orNull) {
                // Gradle 判斷能否沿用上次結果時，也要考慮這些檔案
                inputs.files(extension.watched.map { all -> all.map { it.files } })
                    .withPropertyName("watchedFiles").withPathSensitivity(PathSensitivity.RELATIVE)
                recordResults(this)
            }
        }
        tasks.register("testAll") {
            group = "verification"
            description = "跑全部測試"
            dependsOn(fullTests)
        }
        affected.configure { mustRunAfter(fullTests) }
    }
}

private class TestRunFiles(private val dir: File, private val fingerprints: File, private val hasTestsOption: Boolean) : Serializable {

    fun start(test: Test) {
        val xmlDir = test.reports.junitXml.outputLocation.get().asFile
        // 避免把先前留下的結果當成這次的
        xmlDir.deleteRecursively()
        if (test.dryRun.get()) return TestRun(dir).discard()
        // IDE 可能不經過命令列的 --tests，直接設定要跑的方法
        val patterns = test.filter.includePatterns + test.filter.excludePatterns + test.includes + test.excludes
        TestRun(dir).start(fingerprints, xmlDir, isPartial = hasTestsOption || patterns.isNotEmpty())
    }

    fun complete() = TestRun(dir).complete()
}

abstract class AffectedTestsExtension @Inject constructor(private val objects: ObjectFactory) {
    /** 完整測試的 task 名稱 */
    abstract val fullTestTask: Property<String>
    internal abstract val watched: ListProperty<Watch>

    /** 測試用到的類別提到 [marker]（類別名稱或字串的一部分）時，[files] 改變也要重跑 */
    fun watch(marker: String, vararg files: Any) {
        watched.add(
            objects.newInstance<Watch>().also {
                it.marker.set(marker)
                it.files.from(*files)
            },
        )
    }
}

abstract class Watch {
    @get:Input
    abstract val marker: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val files: ConfigurableFileCollection
}

@UntrackedTask(because = "計算很快，不需要另外記錄輸入")
abstract class FingerprintTestsTask : DefaultTask() {
    @get:Internal
    abstract val projectRoot: Property<File>

    @get:Classpath
    abstract val testClassesDirs: ConfigurableFileCollection

    @get:Classpath
    abstract val classpath: ConfigurableFileCollection

    @get:Input
    abstract val launchOptions: ListProperty<String>

    @get:Nested
    abstract val watched: ListProperty<Watch>

    @get:Internal
    abstract val fingerprints: RegularFileProperty

    @TaskAction
    fun compute() {
        val watchedFiles = watched.get().map { WatchedFiles(it.marker.get(), it.files.files) }
        fingerprints.get().asFile.writeFingerprintLines(
            TestFingerprints(projectRoot.get(), watchedFiles).compute(testClassesDirs.files, classpath.files, launchOptions.get()),
        )
    }
}

@UntrackedTask(because = "更新先前通過的紀錄")
abstract class RecordPassedTestsTask : DefaultTask() {
    @get:Internal
    abstract val runs: DirectoryProperty

    @get:Internal
    abstract val passed: RegularFileProperty

    @TaskAction
    fun record() {
        runs.get().asFile.listFiles().orEmpty().forEach { dir ->
            PassedTests(passed.get().asFile).update(TestRun(dir).takeResults())
        }
    }
}
