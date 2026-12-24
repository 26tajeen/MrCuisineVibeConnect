package app.toque.core

import app.toque.core.machine.RootSerialTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Le Connect tourne sous Android 6 (API 23). `core/` se compile contre le Java du PC : une fonction plus récente y
 * passe sans alerte, puis lève NoSuchMethodError sur le robot (#78, #198). Ces essais lisent les classes compilées.
 */
class Android6ApiTest {
    /** Une [Process] telle que sur Android 6 : sans `isAlive` ni `destroyForcibly`. */
    private class OldProcess(private val endsAfter: Int) : Process() {
        var destroyed = false
        private var asked = 0
        override fun exitValue(): Int = if (destroyed || asked++ >= endsAfter) 0 else throw IllegalThreadStateException()
        override fun isAlive(): Boolean = throw NoSuchMethodError("isAlive")
        override fun destroyForcibly(): Process = throw NoSuchMethodError("destroyForcibly")
        override fun destroy() { destroyed = true }
        override fun waitFor(): Int = 0
        override fun getOutputStream(): OutputStream = throw UnsupportedOperationException()
        override fun getInputStream(): InputStream = throw UnsupportedOperationException()
        override fun getErrorStream(): InputStream = throw UnsupportedOperationException()
    }

    @Test
    fun aBridgeThatEndsByItselfIsNotKilled() {
        val p = OldProcess(endsAfter = 2)
        RootSerialTransport.endBridge(p)
        assertFalse("le pont a fini seul, après ses trames STOP", p.destroyed)
    }

    @Test
    fun aStuckBridgeIsKilledEvenWhenTheThreadIsInterrupted() {
        val p = OldProcess(endsAfter = Int.MAX_VALUE)
        Thread.currentThread().interrupt()
        val start = System.nanoTime()
        RootSerialTransport.endBridge(p, maxMs = 200)
        assertTrue("l'interruption est rendue à l'appelant", Thread.interrupted())
        assertTrue("un pont coincé est coupé de force", p.destroyed)
        assertTrue("les trames STOP ont eu le temps de partir", System.nanoTime() - start >= 200_000_000)
    }

    @Test
    fun coreCallsNothingNewerThanAndroid6() {
        val root = File(RootSerialTransport::class.java.protectionDomain.codeSource.location.toURI())
        val classes = root.walkTopDown().filter { it.extension == "class" }.toList()
        assertTrue("classes de core introuvables dans $root", classes.size > 100)
        val found = classes.flatMap { f -> calls(f).filter(::tooNew).map { "${f.nameWithoutExtension} : $it" } }
        assertEquals("absent d'Android 6 (API 23)", emptyList<String>(), found.sorted())
    }

    @Test
    fun theCheckKnowsWhatIsMissing() {
        for (c in listOf("java/util/HashMap.putIfAbsent", "java/util/Map.getOrDefault", "java/lang/Process.isAlive",
            "java/util/Base64.getEncoder", "java/util/List.removeIf")) assertTrue(c, tooNew(c))
        for (c in listOf("java/util/HashMap.put", "java/util/concurrent/ConcurrentHashMap.putIfAbsent",
            "java/lang/Process.destroy", "java/util/List.add")) assertFalse(c, tooNew(c))
    }

    private val packages = listOf("java/time/", "java/util/function/", "java/util/stream/", "java/nio/file/",
        "java/util/Base64", "java/util/Optional", "java/util/concurrent/CompletableFuture", "java/net/http/")
    private val onMaps = setOf("getOrDefault", "computeIfAbsent", "computeIfPresent", "compute", "merge", "replaceAll", "forEach")
    private val onCollections = setOf("removeIf", "stream", "parallelStream", "replaceAll", "sort", "forEachRemaining")
    private val onProcess = setOf("isAlive", "destroyForcibly", "onExit", "pid", "toHandle", "info")

    /** [call] = « java/util/HashMap.putIfAbsent ». Ce que l'on croise le plus ; la liste n'est pas complète. */
    private fun tooNew(call: String): Boolean {
        if (packages.any { call.startsWith(it) }) return true
        val owner = call.substringBefore('.')
        val name = call.substringAfter('.')
        if (owner == "java/lang/Process") return name in onProcess
        if (!owner.startsWith("java/util/")) return false
        if (owner.endsWith("Map")) return name in onMaps || (name == "putIfAbsent" && !owner.contains("concurrent"))
        return name in onCollections && owner != "java/util/Arrays" && owner != "java/util/Collections"
    }

    /** Les méthodes appelées par une classe compilée, lues dans sa table de constantes. */
    private fun calls(file: File): List<String> = DataInputStream(file.inputStream().buffered()).use { d ->
        d.readInt()
        d.readInt()
        val n = d.readUnsignedShort()
        val text = arrayOfNulls<String>(n)
        val a = IntArray(n)
        val b = IntArray(n)
        val refs = ArrayList<Int>()
        var i = 1
        while (i < n) {
            when (val tag = d.readUnsignedByte()) {
                1 -> text[i] = d.readUTF()
                3, 4 -> d.readInt()
                5, 6 -> { d.readLong(); i++ }
                7, 8, 16, 19, 20 -> a[i] = d.readUnsignedShort()
                9, 10, 11, 12, 17, 18 -> {
                    a[i] = d.readUnsignedShort()
                    b[i] = d.readUnsignedShort()
                    if (tag == 10 || tag == 11) refs += i
                }
                15 -> { d.readUnsignedByte(); d.readUnsignedShort() }
                else -> error("table de constantes illisible : $file ($tag)")
            }
            i++
        }
        refs.map { "${text[a[a[it]]]}.${text[a[b[it]]]}" }
    }
}
