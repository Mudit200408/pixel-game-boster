package com.pixel.gamebooster

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pixel.gamebooster.ui.navigation.AppScreen
import com.pixel.gamebooster.ui.navigation.NavDestination
import com.pixel.gamebooster.utils.PermissionHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PermissionHelperTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PermissionHelper.resetShizukuRecoveryListenerForTest()
    }

    @After
    fun tearDown() {
        PermissionHelper.resetShizukuRecoveryListenerForTest()
    }

    @Test
    fun verifyShizukuConstants() {
        assertEquals(1001, PermissionHelper.SHIZUKU_REQUEST_CODE)
        assertEquals("moe.shizuku.privileged.api", PermissionHelper.SHIZUKU_PACKAGE)
        assertEquals("https://shizuku.rikka.app", PermissionHelper.SHIZUKU_URL)
    }

    @Test
    fun verifyPermissionHelperOverlayAndWriteSettingsMethodsExist() {
        assertNotNull(PermissionHelper::class.java.getMethod("hasOverlayPermission", Context::class.java))
        assertNotNull(PermissionHelper::class.java.getMethod("openOverlaySettings", Context::class.java))
        assertNotNull(PermissionHelper::class.java.getMethod("grantOverlayPermissionViaShizuku", Context::class.java, Function1::class.java))
        assertNotNull(PermissionHelper::class.java.getMethod("hasWriteSettingsPermission", Context::class.java))
        assertNotNull(PermissionHelper::class.java.getMethod("openWriteSettings", Context::class.java))
        assertNotNull(PermissionHelper::class.java.getMethod("grantWriteSettingsViaShizuku", Context::class.java, Function1::class.java))
    }

    @Test
    fun verifyAppScreenEnumRoutes() {
        val screens = AppScreen.values()
        assertEquals(4, screens.size)
        assertTrue(screens.contains(AppScreen.ONBOARDING))
        assertTrue(screens.contains(AppScreen.PERMISSIONS))
        assertTrue(screens.contains(AppScreen.GAME_SCANNING))
        assertTrue(screens.contains(AppScreen.MAIN))
    }

    @Test
    fun verifyNavDestinations() {
        val destinations = NavDestination.values()
        assertEquals(4, destinations.size)
        assertEquals("Dashboard", NavDestination.DASHBOARD.label)
        assertEquals("Display", NavDestination.PERFORMANCE.label)
        assertEquals("Suspension", NavDestination.FREEZER.label)
        assertEquals("Network", NavDestination.NETWORK.label)
    }

    @Test
    fun ensureShizukuRecoveryListener_isIdempotent() {
        assertNotNull(
            PermissionHelper::class.java.getMethod("ensureShizukuRecoveryListener", Context::class.java),
        )
        assertFalse(PermissionHelper.recoveryListenerRegistered.get())

        PermissionHelper.ensureShizukuRecoveryListener(context)
        assertTrue(PermissionHelper.recoveryListenerRegistered.get())

        // Subsequent calls remain a safe no-op
        PermissionHelper.ensureShizukuRecoveryListener(context)
        PermissionHelper.ensureShizukuRecoveryListener(context)
        assertTrue(PermissionHelper.recoveryListenerRegistered.get())
    }

    @Test
    fun handleShizukuRecovery_withoutPermission_skipsDndAndGameModeInit() {
        var dndCalled = false
        var initCalled = false

        PermissionHelper.handleShizukuRecovery(
            appContext = context,
            hasPermission = { false },
            onEnsureDnd = { dndCalled = true },
            isGameModeActive = { false },
            onInitGameMode = { initCalled = true },
        )

        assertFalse(dndCalled)
        assertFalse(initCalled)
    }

    @Test
    fun handleShizukuRecovery_withPermissionAndGameModeActive_runsDndOnly() {
        var dndCalled = false
        var initCalled = false

        PermissionHelper.handleShizukuRecovery(
            appContext = context,
            hasPermission = { true },
            onEnsureDnd = { dndCalled = true },
            isGameModeActive = { true },
            onInitGameMode = { initCalled = true },
        )

        assertTrue(dndCalled)
        assertFalse(initCalled)
    }

    @Test
    fun handleShizukuRecovery_withPermissionAndGameModeInactive_runsDndAndInitOnIoDispatcher() {
        var dndCalled = false
        val initLatch = CountDownLatch(1)
        var initThreadName: String? = null
        val callerThreadName = Thread.currentThread().name

        PermissionHelper.handleShizukuRecovery(
            appContext = context,
            hasPermission = { true },
            onEnsureDnd = { dndCalled = true },
            isGameModeActive = { false },
            onInitGameMode = {
                initThreadName = Thread.currentThread().name
                initLatch.countDown()
            },
        )

        assertTrue(dndCalled)
        assertTrue("Expected GameModeManager init to run asynchronously", initLatch.await(3, TimeUnit.SECONDS))
        assertNotNull(initThreadName)
        assertFalse(
            "Expected background IO dispatcher thread instead of $callerThreadName",
            initThreadName == callerThreadName,
        )
    }
}
