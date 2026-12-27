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
            javaVersion.set(fullTests.map { it.javaVersion.majorVersion })
            watched.set(extension.watched)
            fingerprints.set(fingerprintsFile)
        }

        val affected = tasks.register<Test>("testAffected") {
            group = "verification"
            description = "只跑程式改變過、或上次沒有通過的測試類別"
            val full = fullTests.get()
            testClassesDirs = full.testClassesDirs
            classpath = full.classpath
            systemProperties(full.systemProperties)
            jvmArgs(full.jvmArgs.orEmpty())
            maxParallelForks = full.maxParallelForks
            maxHeapSize = full.maxHeapSize
            dependsOn(fingerprint)
            outputs.upToDateWhen { false }
            outputs.doNotCacheIf("執行哪些測試取決於上次通過的結果") { true }
            val fingerprints = fingerprintsFile.get().asFile
            onlyIf("有測試需要執行") {
                val all = fingerprints.readFingerprintLines()
                val selected = PassedTests(passedFile).notYetPassed(all)
                logger.lifecycle("$path：需要執行 ${selected.size}／${all.size} 個測試類別" + selected.joinToString("") { "\n  $it" })
                selected.isNotEmpty()
            }
            doFirst {
                PassedTests(passedFile).notYetPassed(fingerprints.readFingerprintLines())
                    .forEach { filter.includeTestsMatching(it) }
            }
        }
        val runsDir = layout.buildDirectory.dir("affected-tests/runs")
        val record = tasks.register<RecordPassedTestsTask>("recordPassedTests") {
            runs.set(runsDir)
            passed.set(passedFile)
        }
        // 只跑部分方法時，不可以把整個類別記為通過
        val wholeClasses = gradle.startParameter.taskRequests.none { request -> request.args.any { it.startsWith("--tests") } }
        tasks.withType(Test::class.java).configureEach {
            if (name == extension.fullTestTask.orNull) {
                // Gradle 判斷能否沿用上次結果時，也要考慮這些檔案
                inputs.files(extension.watched.map { all -> all.map { it.files } })
                    .withPropertyName("watchedFiles").withPathSensitivity(PathSensitivity.RELATIVE)
            }
            if (wholeClasses && (name == "testAffected" || name == extension.fullTestTask.orNull)) {
                dependsOn(fingerprint)
                finalizedBy(record)
                markRun(this, runsDir.get().asFile.resolve(name), fingerprintsFile.get().asFile)
            }
        }
        tasks.register("testAll") {
            group = "verification"
            description = "跑全部測試"
            dependsOn(fullTests)
        }
        affected.configure { mustRunAfter(fullTests) }
    }

    private fun markRun(test: Test, run: File, fingerprints: File) {
        val xmlDir = test.reports.junitXml.outputLocation
        test.doFirst {
            // 避免把先前留下的結果當成這次通過
            xmlDir.get().asFile.deleteRecursively()
            TestRun(run).start(fingerprints, xmlDir.get().asFile)
        }
        test.doLast { TestRun(run).complete() }
    }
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
    abstract val javaVersion: Property<String>

    @get:Nested
    abstract val watched: ListProperty<Watch>

    @get:Internal
    abstract val fingerprints: RegularFileProperty

    @TaskAction
    fun compute() {
        val watchedFiles = watched.get().map { WatchedFiles(it.marker.get(), it.files.files) }
        fingerprints.get().asFile.writeFingerprintLines(
            TestFingerprints(projectRoot.get(), watchedFiles).compute(testClassesDirs.files, classpath.files, javaVersion.get()),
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
            PassedTests(passed.get().asFile).record(TestRun(dir).takePassed())
        }
    }
}
