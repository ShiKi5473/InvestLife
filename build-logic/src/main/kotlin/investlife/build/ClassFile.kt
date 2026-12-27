package investlife.build

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.security.MessageDigest

/** 讀取 .class 的常數池。編譯後用到的類別名稱、方法簽章、字串全部都在裡面，不需要解析原始碼 */
internal class ClassFile(bytes: ByteArray) {
    val strings: List<String>
    val superName: String?
    val isAbstract: Boolean
    val hash: ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    init {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        require(input.readInt() == MAGIC) { "不是 .class 檔" }
        input.skipNBytes(4)
        val count = input.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count)
        val classNameIndex = IntArray(count)
        var index = 1
        while (index < count) {
            when (val tag = input.readUnsignedByte()) {
                1 -> utf8[index] = input.readUTF()
                7 -> classNameIndex[index] = input.readUnsignedShort()
                3, 4, 9, 10, 11, 12, 17, 18 -> input.skipNBytes(4)
                // long 與 double 佔兩格
                5, 6 -> input.skipNBytes(8).also { index++ }
                8, 16, 19, 20 -> input.skipNBytes(2)
                15 -> input.skipNBytes(3)
                else -> error("未知的常數池標記 $tag")
            }
            index++
        }
        isAbstract = input.readUnsignedShort() and ACC_ABSTRACT != 0
        input.skipNBytes(2)
        superName = utf8[classNameIndex[input.readUnsignedShort()]]
        strings = utf8.filterNotNull()
    }

    /** 常數池提到的所有可能類別名稱（斜線形式），包括方法簽章、泛型、註解與 Class.forName 的字串 */
    fun mentionedNames(): Set<String> = buildSet {
        strings.forEach { text ->
            NAME.findAll(text).forEach { match ->
                val token = match.value
                add(token.replace('.', '/'))
                // 方法簽章會把型別前綴黏在一起，例如 (ILtw/com/Foo;)V
                val firstSegment = token.substringBefore('/')
                firstSegment.forEachIndexed { i, char -> if (char == 'L') add(token.substring(i + 1)) }
            }
        }
    }

    private companion object {
        const val MAGIC = 0xCAFEBABE.toInt()
        const val ACC_ABSTRACT = 0x0400
        val NAME = Regex("""[\w$./-]+""")
    }
}
