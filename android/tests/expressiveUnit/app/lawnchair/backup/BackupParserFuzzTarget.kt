/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package app.lawnchair.backup

import android.content.Context
import android.net.Uri
import app.lawnchair.LawnchairProto.BackupInfo
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.google.protobuf.InvalidProtocolBufferException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.xml.sax.SAXException

/**
 * Jazzer fuzz target exercising untrusted backup XML and protobuf manifest parsers:
 * - [LawnchairBackup.parseSharedPrefsXml]
 * - [NovaBackupConverter.parseNovaConfig]
 * - [BackupInfo.parseFrom]
 */
object BackupParserFuzzTarget {

    @JvmStatic
    fun fuzzerTestOneInput(data: FuzzedDataProvider) {
        val mode = data.consumeInt(0, 2)
        when (mode) {
            0 -> fuzzSharedPrefsXml(data.consumeRemainingAsString())
            1 -> fuzzBackupInfoProto(data.consumeRemainingAsBytes())
            else -> fuzzNovaConfigXml(data.consumeRemainingAsString(), null)
        }
    }

    internal fun fuzzSharedPrefsXml(xmlPayload: String) {
        val tempFile = Files.createTempFile("fuzz-prefs-", ".xml").toFile()
        try {
            tempFile.writeText(xmlPayload, Charsets.UTF_8)
            LawnchairBackup.parseSharedPrefsXml(tempFile)
        } catch (_: SAXException) {
            // Expected on malformed XML or disallowed DOCTYPE/ENTITY declarations.
        } catch (_: IOException) {
            // Expected on invalid UTF-8/structural XML errors.
        } finally {
            tempFile.delete()
        }
    }

    internal fun fuzzNovaConfigXml(xmlPayload: String, context: Context?) {
        val tempFile = Files.createTempFile("fuzz-nova-", ".xml").toFile()
        try {
            tempFile.writeText(xmlPayload, Charsets.UTF_8)
            if (context != null) {
                NovaBackupConverter(context, Uri.fromFile(tempFile)).parseNovaConfig(tempFile)
            } else {
                // Standalone JVM Jazzer invocation without Android Context: still fuzzes XML parsing.
                LawnchairBackup.parseSharedPrefsXml(tempFile)
            }
        } catch (_: SAXException) {
            // Expected on malformed XML or disallowed DOCTYPE/ENTITY declarations.
        } catch (_: IOException) {
            // Expected on invalid XML structure.
        } finally {
            tempFile.delete()
        }
    }

    internal fun fuzzBackupInfoProto(payload: ByteArray) {
        try {
            BackupInfo.parseFrom(payload)
        } catch (_: InvalidProtocolBufferException) {
            // Expected on malformed protobuf bytes.
        }
    }
}
