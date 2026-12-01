package com.pixel.gamebooster.diagnostics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionLogParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseStreamingExtractsCulpritsScoresAndExcludesGameAndSelf() = runBlocking {
        val logFile = tempFolder.newFile("diag_1700000000000_com_example_game.log")
        logFile.writeText(
            """
            11-30 12:00:01.100  1000  1000 I ActivityManager: Start proc 2001:com.social.app:push/u0a123 for service {com.social.app/com.social.app.PushService}
            11-30 12:00:02.200  1000  1000 I JobScheduler: Scheduling job for {com.social.app/com.social.app.SyncJob}
            11-30 12:00:03.300  1000  1000 I SyncManager: Performing sync for com.social.app/com.social.app.SyncAdapter
            11-30 12:00:04.400  1000  1000 I AlarmManager: Triggering alarm for com.social.app/com.social.app.AlarmReceiver
            11-30 12:00:05.500   500   500 I lmkd    : Kill 'com.social.app:push' (2001), uid 10123, oom_adj 900
            11-30 12:00:06.600  1000  1000 I ActivityManager: Start proc 2002:com.example.game/u0a200 for activity {com.example.game/.MainActivity}
            11-30 12:00:07.700  1000  1000 I ActivityManager: Start proc 2003:com.pixel.gamebooster/u0a201 for service {com.pixel.gamebooster/.AppDetectionService}
            11-30 12:00:08.800  1000  1000 I ActivityManager: Start proc 2004:com.light.app/u0a202 for broadcast {com.light.app/.Receiver}
            11-30 12:00:09.900  1000  1000 W WifiClientModeImpl: Network DISCONNECTED due to beacon loss
            11-30 12:00:10.000  1000  1000 W ThermalManagerService: onThermalStatusChanged SEVERE throttling
            """.trimIndent()
        )

        val report = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )

        assertEquals(2, report.culprits.size)
        val top = report.culprits[0]
        assertEquals("com.social.app", top.packageName)
        assertEquals(1, top.startCount)
        assertEquals(1, top.jobCount)
        assertEquals(1, top.syncCount)
        assertEquals(1, top.alarmCount)
        assertEquals(1, top.lmkKillCount)
        assertEquals(13, top.score) // 3 + 2 + 2 + 2 + 4
        assertEquals(1.0f, top.relativeImpact, 0.001f)

        val second = report.culprits[1]
        assertEquals("com.light.app", second.packageName)
        assertEquals(3, second.score)
        assertEquals(3f / 13f, second.relativeImpact, 0.001f)

        assertEquals(1, report.networkDropCount)
        assertEquals(1, report.thermalWarningCount)
        assertEquals(1, report.lmkKillCount)
        assertFalse(report.culprits.any { it.packageName == "com.example.game" })
        assertFalse(report.culprits.any { it.packageName == "com.pixel.gamebooster" })
    }

    @Test
    fun pidMappingCorrelatesLmkdKillWithoutProcNameAndDeduplicatesAmProcStart() = runBlocking {
        val logFile = tempFolder.newFile("diag_pid_map.log")
        logFile.writeText(
            """
            11-30 12:00:01.100  1000  1000 I ActivityManager: Start proc 3050:com.chat.app:bg/u0a150 for service {com.chat.app/.BgService}
            11-30 12:00:01.105  1000  1000 I am_proc_start: [0,3050,10150,com.chat.app:bg,service,{com.chat.app/.BgService}]
            11-30 12:00:02.000   500   500 I lmkd    : Kill 'unknown_alias' (3050), uid 10150
            """.trimIndent()
        )

        val report = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )

        assertEquals(1, report.culprits.size)
        val chat = report.culprits.first()
        assertEquals("com.chat.app", chat.packageName)
        // Deduplicated: Start proc + am_proc_start for same PID counts once
        assertEquals(1, chat.startCount)
    }

    @Test
    fun sidecarJsonRoundTripUsesCachedReportWhenLastModifiedMatches() = runBlocking {
        val logFile = tempFolder.newFile("diag_cache.log")
        logFile.writeText(
            "11-30 12:00:01.100  1000  1000 I ActivityManager: Start proc 4001:com.cached.app/u0a199 for service {com.cached.app/.Svc}\n"
        )

        val first = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )
        val sidecar = SessionLogParser.sidecarFileFor(logFile)
        assertTrue(sidecar.isFile)

        // Overwrite logFile without changing lastModified to verify cache hit
        val savedModified = logFile.lastModified()
        logFile.writeText("")
        logFile.setLastModified(savedModified)

        val cached = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )
        assertEquals(first, cached)

        // Changing lastModified triggers re-parse
        logFile.setLastModified(savedModified + 5_000L)
        val reparsed = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )
        assertTrue(reparsed.culprits.isEmpty())
    }

    @Test
    fun buildAiPromptFormatsMetricsCleanly() {
        val logFile = File("diag_test.log")
        val labels = AiPromptLabels(
            headerTemplate = "Session: %1\$s (%2\$s)",
            systemSummaryTemplate = "Thermal: %1\$d, Net: %2\$d, LMK: %3\$d",
            culpritsHeader = "Culprits:",
            culpritLineTemplate = "- %1\$s: score=%2\$d (%3\$d,%4\$d,%5\$d,%6\$d,%7\$d)",
            noCulpritsText = "None",
            footerInstruction = "Analyze please.",
        )
        val report = SessionLogParser.run {
            com.pixel.gamebooster.data.model.SessionDiagnosticReport(
                logFileName = logFile.name,
                logLastModified = 100L,
                gamePackage = "com.example.game",
                totalEvents = 5,
                networkDropCount = 1,
                thermalWarningCount = 2,
                lmkKillCount = 0,
                culprits = listOf(
                    com.pixel.gamebooster.data.model.CulpritAppSummary(
                        packageName = "com.social.app",
                        score = 7,
                        relativeImpact = 1f,
                        startCount = 1,
                        jobCount = 2,
                        syncCount = 0,
                        alarmCount = 0,
                        lmkKillCount = 0,
                    )
                ),
            )
        }

        val prompt = SessionLogParser.buildAiPrompt(report, 2 * 1024 * 1024L, labels)
        assertTrue(prompt.contains("Session: com.example.game (2.0 MB)"))
        assertTrue(prompt.contains("Thermal: 2, Net: 1, LMK: 0"))
        assertTrue(prompt.contains("- com.social.app: score=7 (1,2,0,0,0)"))
        assertTrue(prompt.contains("Analyze please."))
    }

    @Test
    fun ignoresEventsDuringBackgroundGracePeriodMarkers() = runBlocking {
        val logFile = tempFolder.newFile("diag_3000_com.example.game.log")
        logFile.writeText(
            """
            --------- [PGB_GAME_FOREGROUND] 1000
            11-30 12:00:01.100  1000  1000 I ActivityManager: Start proc 5001:com.ingame.culprit/u0a201 for service {com.ingame.culprit/.BgService}
            --------- [PGB_GAME_BACKGROUND] 2000
            11-30 12:00:10.200  1000  1000 I ActivityManager: Start proc 5002:com.postexit.unsuspended/u0a202 for broadcast {com.postexit.unsuspended/.Receiver}
            11-30 12:00:11.300  1000  1000 I JobScheduler: Scheduling job for com.postexit.unsuspended
            --------- [PGB_GAME_FOREGROUND] 3000
            11-30 12:00:20.400  1000  1000 I JobScheduler: Scheduling job for com.ingame.culprit
            --------- [PGB_GAME_BACKGROUND] 4000
            11-30 12:00:30.500  1000  1000 I ActivityManager: Start proc 5003:com.afterexit.app/u0a203 for activity {com.afterexit.app/.Main}
            """.trimIndent()
        )

        val report = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )

        assertEquals(1, report.culprits.size)
        val onlyCulprit = report.culprits.first()
        assertEquals("com.ingame.culprit", onlyCulprit.packageName)
        assertEquals(1, onlyCulprit.startCount)
        assertEquals(1, onlyCulprit.jobCount)
    }

    @Test
    fun ignoresKillAllBackgroundAndInternalWorkManagerClassNames() = runBlocking {
        val logFile = tempFolder.newFile("diag_4000_com.example.game.log")
        logFile.writeText(
            """
            11-30 12:00:01.100  1587  2543 I am_kill : [0,9001,com.cached.app,915,kill all background,80000]
            11-30 12:00:01.200  1587  2543 I am_kill : [0,9002,com.real.lmkapp,900,lmk,95000]
            11-30 12:00:02.100  1587  1807 I ActivityManager: Start proc 30416:com.google.android.apps.wellbeing/u0a150 for service {com.google.android.apps.wellbeing/.BgService}
            11-30 12:00:02.200 30416 30456 I WM-WorkerWrapper: Worker result SUCCESS for Work [ id=1, class=com.google.apps.tiktok.contrib.work.TikTokListenableWorker ]
            """.trimIndent()
        )

        val report = SessionLogParser.parseOrLoadCached(
            logFile = logFile,
            gamePackage = "com.example.game",
            selfPackage = "com.pixel.gamebooster",
        )

        assertEquals(1, report.lmkKillCount)
        val packages = report.culprits.map { it.packageName }.toSet()
        assertFalse(packages.contains("com.cached.app"))
        assertFalse(packages.contains("com.google.apps.tiktok.contrib.work.TikTokListenableWorker"))
        assertTrue(packages.contains("com.real.lmkapp"))
        assertTrue(packages.contains("com.google.android.apps.wellbeing"))
    }
}
