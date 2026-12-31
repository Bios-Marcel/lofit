package lofit

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HevySettingsTest {
    @Test
    fun removesOldKeyAndKeepsTokensAndExportHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "hevy-test-${UUID.randomUUID()}"
        val preferences = context.getSharedPreferences(name, 0)
        try {
            val settings = HevySettings(context, name)
            val workout = WorkoutSession(name = "Bench", startedAt = 1000, completedAt = 2000)
            settings.saveTokenPair("access", "refresh")
            assertTrue(settings.canExport(workout))
            settings.markExported(workout, "remote-id")
            preferences.edit().putString("api-key", "old-key").commit()

            val reloaded = HevySettings(context, name)
            assertFalse(preferences.contains("api-key"))
            assertEquals("access", reloaded.accessToken)
            assertEquals("refresh", reloaded.refreshToken)
            assertEquals("remote-id", reloaded.remoteWorkoutId(workout))
            assertFalse(reloaded.canExport(workout))
        } finally {
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun rotatedTokenPairIsSavedTogether() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "hevy-test-${UUID.randomUUID()}"
        try {
            val settings = HevySettings(context, name)
            settings.saveTokenPair("Bearer first-access", "first-refresh")
            assertEquals("first-access", settings.accessToken)
            assertEquals("first-refresh", settings.refreshToken)

            settings.saveTokenPair("second-access", "second-refresh")
            val reloaded = HevySettings(context, name)
            assertEquals("second-access", reloaded.accessToken)
            assertEquals("second-refresh", reloaded.refreshToken)
        } finally {
            context.getSharedPreferences(name, 0).edit().clear().commit()
        }
    }

    @Test
    fun unauthorizedRequestRefreshesAndRetriesWithNewPair() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "hevy-test-${UUID.randomUUID()}"
        try {
            val settings = HevySettings(context, name)
            settings.saveTokenPair("old-access", "old-refresh")
            val usedTokens = mutableListOf<String>()
            val session =
                HevySession(settings) { method, path, body, bearer, refresh ->
                    if (refresh) {
                        assertEquals("POST", method)
                        assertEquals("/auth/refresh_token", path)
                        assertEquals("old-access", bearer)
                        assertEquals("old-refresh", JSONObject(body!!).getString("refresh_token"))
                        HevyResponse(
                            200,
                            """{"access_token":"new-access","refresh_token":"new-refresh"}""",
                        )
                    } else {
                        assertEquals("GET", method)
                        assertEquals("/custom_exercise_templates", path)
                        usedTokens.add(bearer)
                        HevyResponse(if (bearer == "old-access") 401 else 200, "{}")
                    }
                }

            assertEquals(
                200,
                session.request("GET", "/custom_exercise_templates").status,
            )
            assertEquals(listOf("old-access", "new-access"), usedTokens)
            assertEquals("new-access", HevySettings(context, name).accessToken)
            assertEquals("new-refresh", HevySettings(context, name).refreshToken)
            assertFalse(settings.refreshToken == "old-refresh")
        } finally {
            context.getSharedPreferences(name, 0).edit().clear().commit()
        }
    }
}
