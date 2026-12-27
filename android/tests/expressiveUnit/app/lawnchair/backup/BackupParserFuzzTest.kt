/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package app.lawnchair.backup

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.xml.sax.SAXException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class BackupParserFuzzTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun fuzzCorpus_sharedPrefsAndProtoInputsNeverCrashWithUnexpectedErrors() {
        val xmlSeeds = listOf(
            "",
            "<map/>",
            "<map><string name=\"k\">v</string><int name=\"i\" value=\"42\"/><boolean name=\"b\" value=\"true\"/></map>",
            "<map><int name=\"bad\" value=\"notanumber\"/><float name=\"f\" value=\"NaN\"/></map>",
            "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><map><string name=\"a\">&xxe;</string></map>",
            "<?xml version=\"1.0\"?><!ENTITY a \"b\"><map/>",
            "<map><set name=\"s\"><string>one</string><notstring>two</notstring></set></map>",
            "<map><unclosed>",
        )

        val context = ApplicationProvider.getApplicationContext<Application>()
        xmlSeeds.forEach { seed ->
            BackupParserFuzzTarget.fuzzerTestOneInput(FixedFuzzedDataProvider(0, seed, ByteArray(0)))
            BackupParserFuzzTarget.fuzzNovaConfigXml(seed, context)
        }

        val protoSeeds = listOf(
            ByteArray(0),
            byteArrayOf(0x08, 0x01),
            byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F),
            "not-a-protobuf-payload".toByteArray(),
        )
        protoSeeds.forEach { bytes ->
            BackupParserFuzzTarget.fuzzerTestOneInput(FixedFuzzedDataProvider(1, "", bytes))
        }
    }

    @Test
    fun novaConfigXml_rejectsDoctypeAndParsesValidGrid() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val xxeFile = temporaryFolder.newFile("nova_xxe.xml").apply {
            writeText("<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><map/>")
        }
        assertThrows(SAXException::class.java) {
            NovaBackupConverter(context, Uri.fromFile(xxeFile)).parseNovaConfig(xxeFile)
        }

        val validFile = temporaryFolder.newFile("nova_valid.xml").apply {
            writeText(
                """
                <map>
                    <string name="desktop_grid">6x5</string>
                    <string name="theme_icon_pack">custom:0:com.example.icons</string>
                    <int name="dock_grid_cols" value="5" />
                </map>
                """.trimIndent(),
            )
        }
        val parsed = NovaBackupConverter(context, Uri.fromFile(validFile)).parseNovaConfig(validFile)
        assertThat(parsed.rows).isEqualTo(6)
        assertThat(parsed.columns).isEqualTo(5)
        assertThat(parsed.dockCols).isEqualTo(5)
        assertThat(parsed.iconPackPackage).isEqualTo("com.example.icons")
    }

    private class FixedFuzzedDataProvider(
        private val mode: Int,
        private val text: String,
        private val bytes: ByteArray,
    ) : FuzzedDataProvider {
        override fun consumeBoolean(): Boolean = false
        override fun consumeBooleans(maxLength: Int): BooleanArray = BooleanArray(0)
        override fun consumeByte(): Byte = 0
        override fun consumeByte(min: Byte, max: Byte): Byte = min
        override fun consumeShort(): Short = 0
        override fun consumeShort(min: Short, max: Short): Short = min
        override fun consumeShorts(maxLength: Int): ShortArray = ShortArray(0)
        override fun consumeInt(): Int = mode
        override fun consumeInt(min: Int, max: Int): Int = mode.coerceIn(min, max)
        override fun consumeInts(maxLength: Int): IntArray = IntArray(0)
        override fun consumeLong(): Long = 0L
        override fun consumeLong(min: Long, max: Long): Long = min
        override fun consumeLongs(maxLength: Int): LongArray = LongArray(0)
        override fun consumeFloat(): Float = 0f
        override fun consumeRegularFloat(min: Float, max: Float): Float = min
        override fun consumeRegularFloat(): Float = 0f
        override fun consumeProbabilityFloat(): Float = 0f
        override fun consumeDouble(): Double = 0.0
        override fun consumeRegularDouble(min: Double, max: Double): Double = min
        override fun consumeRegularDouble(): Double = 0.0
        override fun consumeProbabilityDouble(): Double = 0.0
        override fun consumeChar(): Char = 'a'
        override fun consumeChar(min: Char, max: Char): Char = min
        override fun consumeCharNoSurrogates(): Char = 'a'
        override fun consumeAsciiString(maxLength: Int): String = text.take(maxLength)
        override fun consumeRemainingAsAsciiString(): String = text
        override fun consumeString(maxLength: Int): String = text.take(maxLength)
        override fun consumeRemainingAsString(): String = text
        override fun consumeBytes(maxLength: Int): ByteArray = bytes.take(maxLength).toByteArray()
        override fun consumeRemainingAsBytes(): ByteArray = bytes
        override fun remainingBytes(): Int = bytes.size
    }
}
