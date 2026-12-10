package com.pixel.gamebooster.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OtaUpdaterTest {

    @Test
    fun isNewerVersion_handlesSemverAndPrereleases() {
        assertTrue(OtaUpdater.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(OtaUpdater.isNewerVersion("1.1.0", "1.0.9"))
        assertTrue(OtaUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(OtaUpdater.isNewerVersion("1.0.0", "1.0.0-beta.1"))
        assertTrue(OtaUpdater.isNewerVersion("1.0.0-beta.2", "1.0.0-beta.1"))

        assertFalse(OtaUpdater.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(OtaUpdater.isNewerVersion("1.0.0-beta.1", "1.0.0"))
        assertFalse(OtaUpdater.isNewerVersion("0.9.9", "1.0.0"))
    }

    @Test
    fun parseReleaseJson_extractsApkAssetAndSkipsDraftsOrPrereleases() {
        val validJson = """
            {
              "tag_name": "v1.2.0",
              "name": "v1.2.0",
              "body": "- Added OTA updater\n- Fixed bugs",
              "prerelease": false,
              "draft": false,
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://example.com/checksums.txt",
                  "size": 128
                },
                {
                  "name": "pixel-game-booster-v1.2.0.apk",
                  "browser_download_url": "https://example.com/pixel-game-booster-v1.2.0.apk",
                  "size": 6500000
                }
              ]
            }
        """.trimIndent()

        val parsed = OtaUpdater.parseReleaseJson(validJson)
        assertNotNull(parsed)
        assertEquals("1.2.0", parsed?.versionName)
        assertEquals("v1.2.0", parsed?.tagName)
        assertEquals("pixel-game-booster-v1.2.0.apk", parsed?.apkName)
        assertEquals("https://example.com/pixel-game-booster-v1.2.0.apk", parsed?.apkUrl)
        assertEquals(6500000L, parsed?.apkSizeBytes)

        val draftJson = validJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(OtaUpdater.parseReleaseJson(draftJson))

        val preJson = validJson.replace("\"prerelease\": false", "\"prerelease\": true")
        assertNull(OtaUpdater.parseReleaseJson(preJson, includePrereleases = false))
        assertNotNull(OtaUpdater.parseReleaseJson(preJson, includePrereleases = true))
    }

    @Test
    fun checkForUpdateAndDownloadApk_worksAgainstLocalHttpServer(): Unit = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val fakeApkBytes = ByteArray(32 * 1024) { (it % 127).toByte() }
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort

        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    while (true) {
                        val header = reader.readLine()
                        if (header.isNullOrEmpty()) break
                    }
                    val out = s.getOutputStream()
                    if (requestLine.contains("/releases/latest")) {
                        val body = """
                            {
                              "tag_name": "v9.9.9",
                              "body": "Local test release",
                              "prerelease": false,
                              "draft": false,
                              "assets": [
                                {
                                  "name": "pixel-game-booster-v9.9.9.apk",
                                  "browser_download_url": "http://127.0.0.1:$port/download/app.apk",
                                  "size": ${fakeApkBytes.size}
                                }
                              ]
                            }
                        """.trimIndent().toByteArray(Charsets.UTF_8)
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                        out.write(body)
                    } else {
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${fakeApkBytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                        out.write(fakeApkBytes)
                    }
                    out.flush()
                }
            }
        }

        try {
            val checkResult = OtaUpdater.checkForUpdate(
                context = context,
                releaseApiUrl = "http://127.0.0.1:$port/releases/latest",
            ).getOrThrow()

            assertTrue(checkResult is OtaUpdater.UpdateCheckResult.UpdateAvailable)
            val release = (checkResult as OtaUpdater.UpdateCheckResult.UpdateAvailable).release
            assertEquals("9.9.9", release.versionName)

            val progressUpdates = mutableListOf<Float>()
            val downloadedFile = OtaUpdater.downloadApk(context, release) { p ->
                progressUpdates.add(p)
            }.getOrThrow()

            assertTrue(downloadedFile.exists())
            assertEquals(fakeApkBytes.size.toLong(), downloadedFile.length())
            assertTrue(progressUpdates.isNotEmpty())
            assertEquals(1f, progressUpdates.last(), 0.001f)
            downloadedFile.delete()
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }
}
