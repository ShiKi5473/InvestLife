package investlife.build

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** 類別的常數池出現 [marker] 時，測試結果也取決於 [files] 的內容 */
internal class WatchedFiles(val marker: String, val files: Collection<File>)

/**
 * 計算每個測試類別的指紋：測試本身、它直接或間接用到的專案類別、讀取的檔案與第三方函式庫。
 * 指紋和上次通過時相同，代表這個測試會執行的程式完全沒有改變。
 *
 * 以編譯結果而不是 git 差異判斷，因此常數、inline 函式、多載解析的改變都會反映在用到它們的類別上。
 * 看不出來的只有以字串組合類別名稱的反射，專案裡只有 Room 的 _Impl，已另外處理。
 */
internal class TestFingerprints(private val projectRoot: File, private val watched: List<WatchedFiles>) {

    private class Node {
        val classes = sortedMapOf<String, ByteArray>()
        val mentions = mutableSetOf<String>()
        val markers = mutableSetOf<String>()
    }

    private class Declaration(val superName: String?, val hasTests: Boolean, val isAbstract: Boolean)

    private val nodes = mutableMapOf<String, Node>()
    private val declarations = mutableMapOf<String, Declaration>()
    private val resources = sortedMapOf<String, ByteArray>()
    private val environment = MessageDigest.getInstance("SHA-256")

    /**
     * @param launchOptions Java 版本與 JVM 參數，改變時全部重跑
     * @return 最外層測試類別的完整名稱對應的指紋
     */
    fun compute(testClassesDirs: Collection<File>, classpath: Collection<File>, launchOptions: List<String>): Map<String, String> {
        launchOptions.forEach { environment.update("$it\n".toByteArray()) }
        val classFiles = linkedMapOf<String, ByteArray>()
        (testClassesDirs + classpath).distinct().filter { it.exists() }.forEach { entry ->
            if (entry.startsWith(projectRoot)) readProjectOutput(entry, classFiles) else addLibrary(entry)
        }
        val testClasses = testClassesDirs.flatMap { dir ->
            dir.walk().filter { it.extension == "class" }.map { it.relativeTo(dir).invariantSeparatorsPath.removeSuffix(".class") }
        }

        val markers = watched.map { it.marker } + resources.keys.map { it.substringAfterLast('/') }
        classFiles.forEach { (path, bytes) -> addClass(path, bytes, markers) }
        val watchedHashes = watched.associate { it.marker to it.files.contentHash() }
        val mentionedMarkers = nodes.values.flatMapTo(mutableSetOf()) { it.markers }
        // 沒有任何類別提到的資源檔，無法得知誰會用到，視為全部測試共用
        resources.filterKeys { it.substringAfterLast('/') !in mentionedMarkers }.forEach { (path, hash) ->
            environment.update(path.toByteArray())
            environment.update(hash)
        }
        val shared = environment.digest()

        return testClasses.filter(::isRunnableTest).mapTo(sortedSetOf()) { it.nodeName() }.associate { test ->
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(shared)
            val used = reachableFrom(test)
            used.forEach { name ->
                nodes.getValue(name).classes.forEach { (path, hash) ->
                    digest.update(path.toByteArray())
                    digest.update(hash)
                }
            }
            used.flatMapTo(sortedSetOf()) { nodes.getValue(it).markers }.forEach { marker ->
                digest.update(marker.toByteArray())
                watchedHashes[marker]?.let(digest::update)
                resources.filterKeys { it.substringAfterLast('/') == marker }.values.forEach(digest::update)
            }
            test.replace('/', '.') to digest.digest().toHex()
        }
    }

    private fun readProjectOutput(entry: File, classFiles: MutableMap<String, ByteArray>) {
        fun add(path: String, read: () -> ByteArray) {
            when {
                path.endsWith(".class") -> if (!path.isResourceIdClass()) classFiles.computeIfAbsent(path) { read() }
                // 模組資訊隨任何頂層函式改變，只供編譯使用
                path.endsWith(".kotlin_module") || path.endsWith("MANIFEST.MF") -> Unit
                else -> resources.computeIfAbsent(path) { sha256(read()) }
            }
        }
        if (entry.isDirectory) {
            entry.walk().filter { it.isFile }.forEach { file -> add(file.relativeTo(entry).invariantSeparatorsPath, file::readBytes) }
        } else {
            ZipFile(entry).use { zip ->
                zip.entries().asSequence().filterNot { it.isDirectory }.forEach { item ->
                    add(item.name) { zip.getInputStream(item).use { it.readBytes() } }
                }
            }
        }
    }

    /** 函式庫只看壓縮檔目錄裡的檢查碼，路徑與時間不影響 */
    private fun addLibrary(entry: File) {
        if (entry.isDirectory) {
            environment.update(listOf(entry).contentHash())
        } else {
            ZipFile(entry).use { zip ->
                zip.entries().asSequence().map { "${it.name}:${it.crc}:${it.size}" }.sorted()
                    .forEach { environment.update(it.toByteArray()) }
            }
        }
    }

    private fun addClass(path: String, bytes: ByteArray, markers: List<String>) {
        val classFile = ClassFile(bytes)
        val node = nodes.getOrPut(path.nodeName()) { Node() }
        node.classes[path] = classFile.hash
        node.mentions += classFile.mentionedNames().map { it.nodeName() }
        node.markers += markers.filter { marker -> classFile.strings.any { marker in it } }
        declarations[path.removeSuffix(".class")] =
            Declaration(classFile.superName, hasTests = TEST_ANNOTATION in classFile.strings, classFile.isAbstract)
    }

    /** 測試方法可以寫在抽象的父類別，由子類別執行 */
    private fun isRunnableTest(name: String): Boolean =
        declarations[name]?.isAbstract == false &&
            generateSequence(declarations[name]) { declarations[it.superName] }.any { it.hasTests }

    private fun reachableFrom(start: String): Set<String> {
        val seen = sortedSetOf(start)
        val pending = ArrayDeque(listOf(start))
        while (pending.isNotEmpty()) {
            val name = pending.removeLast()
            (nodes.getValue(name).mentions + "${name}_Impl").forEach { mentioned ->
                if (mentioned in nodes && seen.add(mentioned)) pending += mentioned
            }
        }
        return seen
    }

    private companion object {
        const val TEST_ANNOTATION = "Lorg/junit/Test;"

        /** 巢狀類別、lambda 與外層類別視為同一個 */
        fun String.nodeName(): String {
            val name = removeSuffix(".class")
            val nested = name.indexOf('$', name.lastIndexOf('/') + 2)
            return if (nested < 0) name else name.substring(0, nested)
        }

        /** 新增任何文字或圖片都會讓 R 的編號重排，編號本身不影響測試結果 */
        fun String.isResourceIdClass(): Boolean =
            substringAfterLast('/').let { it == "R.class" || it.startsWith("R$") }

        fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

        fun Collection<File>.contentHash(): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            forEach { root ->
                root.walk().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath to it }.sortedBy { it.first }
                    .forEach { (path, file) ->
                        digest.update(path.toByteArray())
                        digest.update(file.readBytes())
                    }
            }
            return digest.digest()
        }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
