package com.example.myapplication

import com.example.myapplication.core.KernelAutoInput
import com.example.myapplication.core.KernelInputStep
import com.example.myapplication.core.extractGzipPayload
import com.example.myapplication.core.findGzipPayloadOffset
import com.example.myapplication.data.driverVersionLabel
import com.example.myapplication.data.parseKernelKey
import com.example.myapplication.data.parseKernelVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class CoreLogicTest {

    private fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private fun temp(prefix: String): File = File.createTempFile(prefix, ".bin")

    @Test
    fun gzipPayload_usesDeclaredTailLine() {
        val decoy = gzip("DECOY-BYTES-1234567890".toByteArray()).let { String(it, Charsets.ISO_8859_1).toByteArray(Charsets.ISO_8859_1) }
        val real = "REAL-ELF-PAYLOAD-".repeat(20).toByteArray()
        val script = File.createTempFile("selfext", ".sh")
        val header = "#!/system/bin/sh\n# tail -n +5 | gzip -cd\necho decoy:\n"
        val decoyBytes = decoy
        // lines 1..4 header; line5 decoy start? declared tail line 5 -> starts at decoy
        val bytes = ByteArrayOutputStream()
        bytes.write(header.toByteArray())
        bytes.write(decoyBytes)
        bytes.write('\n'.code)
        bytes.write(gzip(real))
        script.writeBytes(bytes.toByteArray())

        val offset = findGzipPayloadOffset(script)
        assertNotNull(offset)
        val target = temp("out")
        val size = extractGzipPayload(script, target)
        assertEquals(real.size.toLong(), size)
        assertEquals(String(real), target.readText())
        script.delete(); target.delete()
    }

    @Test
    fun gzipPayload_withoutDeclaration_takesLastValidCandidate() {
        val first = gzip("DECOY-BYTES-1234567890".toByteArray())
        val real = "REAL-ELF-PAYLOAD-".repeat(20).toByteArray()
        val bytes = ByteArrayOutputStream()
        bytes.write("#!/system/bin/sh\necho start\n".toByteArray())
        bytes.write(first)
        bytes.write("\necho mid\n".toByteArray())
        bytes.write(gzip(real))
        val file = temp("no-decl")
        file.writeBytes(bytes.toByteArray())

        val target = temp("out2")
        val size = extractGzipPayload(file, target)
        assertEquals(real.size.toLong(), size)
        assertEquals(String(real), target.readText())
        file.delete(); target.delete()
    }

    @Test
    fun autoInput_ignoresDeviceInfoListAndTriggersOnPrompt() {
        val input = KernelAutoInput(listOf(KernelInputStep("1", 5)))
        assertNull(input.onOutput("1. 处理器: ARM\n2. 内存: 4GB\n"))
        val answered = input.onOutput("请选择:\n1. 通用驱动\n2. 一加专用\n")
        assertNotNull(answered)
        assertEquals("1", answered!!.value)
        assertEquals(1, input.answeredCount)
    }

    @Test
    fun kernelVersionParsing() {
        assertEquals("6.6.11", parseKernelVersion("Linux version 6.6.11-android15-8-gabc (build@host)"))
        assertEquals("6.6", parseKernelKey("6.6.11"))
        assertNull(parseKernelKey("6"))
        assertEquals("4.19.157", driverVersionLabel("4.19.157一加8t.sh"))
        assertEquals("5.4", driverVersionLabel("5.4c.sh"))
        assertNull(driverVersionLabel("note12pro.sh"))
    }
}
