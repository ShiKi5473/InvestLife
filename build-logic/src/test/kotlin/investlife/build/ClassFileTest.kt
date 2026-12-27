package investlife.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassFileTest {

    @Suppress("unused")
    private class Sample : Exception() {
        fun mixedSignature(count: Int, flag: Boolean, target: ClassFileTest?, list: List<PassedTests>) = Unit
        val big = 1L + System.nanoTime()
        val byName = "investlife.build.TestRun"
    }

    @Test
    fun readsSuperclassAndEveryMentionedName() {
        val path = Sample::class.java.name.replace('.', '/')
        val classFile = ClassFile(checkNotNull(javaClass.getResource("/$path.class")).readBytes())
        val names = classFile.mentionedNames()

        assertEquals("java/lang/Exception", classFile.superName)
        assertTrue("方法簽章中緊接在基本型別後面的類別", "investlife/build/ClassFileTest" in names)
        assertTrue("泛型參數", "investlife/build/PassedTests" in names)
        assertTrue("以字串指定的類別", "investlife/build/TestRun" in names)
    }
}
