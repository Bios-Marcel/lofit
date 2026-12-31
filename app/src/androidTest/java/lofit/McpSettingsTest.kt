package lofit

import android.content.Intent
import android.os.SystemClock
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.ConnectException
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.startsWith
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpSettingsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var savedState: org.json.JSONObject? = null

    @Before
    fun setup() {
        // A running workout service would give MainActivity the previous test's repository.
        instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
        instrumentation.waitForIdleSync()
        savedState = context.readRepositoryState()
        LofitRepository(context).apply {
            reset()
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            save()
        }
    }

    @After
    fun restore() {
        context.writeRepositoryState(savedState)
    }

    private fun usePlainHttp() {
        LofitRepository(context).apply {
            data.mcpNetworks =
                McpNetwork.entries.associateWith {
                    if (it == McpNetwork.LOCAL) McpTransport.HTTP else McpTransport.OFF
                }
            data.mcpAuth = false
            save()
        }
    }

    private fun securePing(pem: String, key: String? = null, host: String = "127.0.0.1"): String {
        val cert =
            CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream())
        val trust =
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setCertificateEntry("test", cert)
            }
        val managers =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(trust)
            }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) }
        val port = McpHttpServer.PORT
        return connect(host, port).use { raw ->
            (ssl.socketFactory.createSocket(raw, host, port, true) as SSLSocket).use { socket ->
                socket.soTimeout = 10000
                socket.sslParameters =
                    socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                socket.startHandshake()
                val body = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
                val auth = if (key == null) "" else "Authorization: Bearer $key\r\n"
                socket
                    .getOutputStream()
                    .write(
                        ("POST /mcp HTTP/1.1\r\nHost: $host:$port\r\n" +
                                "Origin: https://$host:$port\r\n" +
                                auth +
                                "Content-Type: application/json\r\nAccept: application/json\r\n" +
                                "Content-Length: ${body.length}\r\n\r\n$body")
                            .toByteArray()
                    )
                socket.getInputStream().bufferedReader().readText()
            }
        }
    }

    @Test
    fun enablingMcpKeepsSettingsScrollWhenNetworkAddressesArrive() {
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            val draft = onView(withContentDescription("Hevy bearer token"))
            draft.perform(scrollTo(), replaceText("unsaved"))
            val toggle = onView(withContentDescription("MCP server"))
            toggle.perform(scrollTo(), waitForStableLayout())
            var before = 0
            onView(displayedScrollView()).check { view, _ -> before = view.scrollY }
            assertTrue(before > 0)

            toggle.perform(tap())
            onView(displayedScrollView())
                .perform(
                    waitUntil("LAN URL appears") { root ->
                        hasDescendant(
                                withText(
                                    allOf(startsWith("https://"), not(startsWith("https://127.")))
                                )
                            )
                            .matches(root)
                    },
                    waitForStableLayout(),
                )
                .check { view, _ -> assertEquals(before, view.scrollY) }
            toggle.check(matches(isDisplayed()))
            draft.check(matches(withText("unsaved")))
        }
    }

    @Test
    fun secureDefaultsKeysAndNetworkModesSurviveRecreation() {
        val keys = McpApiKeys(context, McpTool.permissions)
        val name = "Test-${System.nanoTime()}"
        val other = keys.create(name, setOf("exercise_read"))
        val label = "$name-ui"
        try {
            withMainActivity { scenario ->
                openTestScreen(R.string.nav_settings)
                onView(withContentDescription("MCP port")).check(doesNotExist())
                onView(withText("Download PEM")).check(doesNotExist())
                onView(withContentDescription("Require API key")).check(doesNotExist())
                onView(withText("API keys")).check(doesNotExist())
                onView(withText("Add API key")).check(doesNotExist())
                onView(withText(name)).check(doesNotExist())
                onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
                for (network in McpNetwork.entries) {
                    onView(withContentDescription("${network.label} HTTPS"))
                        .check(matches(isChecked()))
                }
                onView(withContentDescription("Require API key")).check(matches(isChecked()))
                val pem = McpTls.load().pem()
                assertFalse(pem.contains("PRIVATE KEY"))
                assertTrue(securePing(pem).startsWith("HTTP/1.1 401"))
                assertTrue(securePing(pem, "wrong").startsWith("HTTP/1.1 401"))
                assertTrue(securePing(pem, other).startsWith("HTTP/1.1 200"))
                onView(withText("Add API key")).perform(scrollTo(), tap())
                onView(withContentDescription("API key name"))
                    .inRoot(isDialog())
                    .perform(
                        systemTap(),
                        waitUntil("API key keyboard opens") {
                            it.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime())
                        },
                        replaceText(label),
                        closeSoftKeyboard(),
                        waitForStableLayout(),
                    )
                onView(withText("routine_read"))
                    .inRoot(isDialog())
                    .check(matches(not(isChecked())))
                    .perform(tap())
                onView(withText("Create")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                var token = ""
                onView(withId(android.R.id.message)).inRoot(isDialog()).check { view, _ ->
                    token =
                        (view as android.widget.TextView).text.toString().substringAfterLast("\n")
                }
                onView(withText("Close")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                assertTrue(securePing(pem, token).startsWith("HTTP/1.1 200"))
                assertEquals(setOf("routine_read"), keys.permissionsFor("Bearer $token"))
                onView(withContentDescription("Private LAN Off")).perform(scrollTo(), tap())
                onView(withText("VPN")).perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText("100.64.0.0/10, fd7a:115c:a1e0::/48")).check(matches(isDisplayed()))
                onView(withContentDescription("VPN HTTP")).perform(scrollTo(), tap())
                scenario.recreate()
                openTestScreen(R.string.nav_settings)
                onView(withContentDescription("Private LAN Off")).check(matches(isChecked()))
                onView(withContentDescription("VPN HTTP")).check(matches(isChecked()))
                assertTrue(securePing(pem, token).startsWith("HTTP/1.1 200"))
                onView(withContentDescription("Revoke $label")).perform(scrollTo(), tap())
                onView(withText("Revoke")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                assertTrue(securePing(pem, token).startsWith("HTTP/1.1 401"))
                assertTrue(securePing(pem, other).startsWith("HTTP/1.1 200"))
                onView(withContentDescription("Require API key")).perform(scrollTo(), tap())
                onView(withContentDescription("Localhost / USB HTTP")).perform(scrollTo(), tap())
                assertTrue(post("ping").has("result"))
                onView(withContentDescription("Localhost / USB HTTPS")).perform(scrollTo(), tap())
                assertEquals(pem, McpTls.load().pem())
                assertTrue(securePing(pem).startsWith("HTTP/1.1 200"))
            }
        } finally {
            keys.revoke(label)
            keys.revoke(name)
        }
    }

    @Test
    fun oldKeyRetainsItsGrantsAfterAnonymousPermissionsChange() {
        val dir =
            java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "keys").toFile()
        val isolated =
            object : android.content.ContextWrapper(context) {
                override fun getNoBackupFilesDir() = dir
            }
        try {
            val hash =
                java.util.Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(
                        java.security.MessageDigest.getInstance("SHA-256")
                            .digest("legacy".toByteArray())
                    )
            java.io.File(dir, "mcp-keys.json").writeText(JSONObject().put("old", hash).toString())
            val before = McpApiKeys(isolated, setOf("routine_read"))
            assertEquals(setOf("routine_read"), before.permissionsFor("Bearer legacy"))
            val after = McpApiKeys(isolated, McpTool.permissions)
            assertEquals(setOf("routine_read"), after.permissionsFor("Bearer legacy"))
            after.updatePermissions("old", emptySet())
            assertEquals(emptySet<String>(), after.permissionsFor("Bearer legacy"))
            after.revoke("old")
            assertNull(after.permissionsFor("Bearer legacy"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun keyPermissionsAreIndependentEditableAndEnforcedOnDirectCalls() {
        val keys = McpApiKeys(context, McpTool.permissions)
        val name = "Reader-${System.nanoTime()}"
        val first = keys.create(name, setOf("routine_read"))
        val second = keys.create("$name-2", setOf("exercise_read"))
        fun tools(key: String?): Set<String> {
            val list = post("tools/list", key = key).getJSONObject("result").getJSONArray("tools")
            return (0 until list.length()).map { list.getJSONObject(it).getString("name") }.toSet()
        }
        fun routines(key: String) =
            post("tools/call", JSONObject().put("name", "get_routines"), key = key)
        try {
            LofitRepository(context).apply {
                data.mcpNetworks =
                    McpNetwork.entries.associateWith {
                        if (it == McpNetwork.LOCAL) McpTransport.HTTP else McpTransport.OFF
                    }
                data.mcpEnabled = true
                data.mcpPermissions = setOf("history_read")
                save()
            }
            withMainActivity { scenario ->
                openTestScreen(R.string.nav_settings)
                onView(withText("Permissions without a key")).check(doesNotExist())
                val mcpCard =
                    allOf(
                        isAssignableFrom(
                            com.google.android.material.card.MaterialCardView::class.java
                        ),
                        hasDescendant(withContentDescription("MCP server")),
                    )
                for (title in
                    listOf(
                        "Network access",
                        "HTTPS certificate",
                        "Authentication",
                        "API keys",
                        "Server URLs",
                    )) {
                    onView(withText(title)).check(matches(isDescendantOfA(mcpCard)))
                }
                onView(withText("API keys")).perform(scrollTo()).check(matches(isDisplayed()))
                for (keyName in listOf(name, "$name-2")) {
                    onView(withText(keyName)).perform(scrollTo()).check(matches(isDisplayed()))
                    for (label in listOf("Permissions for $keyName", "Revoke $keyName")) {
                        onView(withContentDescription(label))
                            .check(
                                matches(
                                    allOf(
                                        isAssignableFrom(android.widget.ImageButton::class.java),
                                        hasSibling(withText(keyName)),
                                        isDisplayed(),
                                    )
                                )
                            )
                    }
                }
                assertEquals(setOf("get_routines"), tools(first))
                assertEquals(setOf("get_exercises"), tools(second))
                assertTrue(routines(first).has("result"))
                assertEquals(-32602, routines(second).getJSONObject("error").getInt("code"))
                onView(withContentDescription("Permissions for $name")).perform(scrollTo(), tap())
                onView(withText("routine_read"))
                    .inRoot(isDialog())
                    .check(matches(isChecked()))
                    .perform(tap())
                onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                assertTrue(tools(first).isEmpty())
                assertEquals(-32602, routines(first).getJSONObject("error").getInt("code"))
                assertEquals(setOf("get_exercises"), tools(second))
                onView(withContentDescription("Permissions for $name")).perform(scrollTo(), tap())
                onView(withText("routine_write")).inRoot(isDialog()).perform(tap())
                onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                val writes = setOf("create_routine", "edit_routine", "delete_routine")
                assertEquals(writes, tools(first))
                assertEquals(-32602, routines(first).getJSONObject("error").getInt("code"))
                scenario.recreate()
                openTestScreen(R.string.nav_settings)
                assertEquals(writes, tools(first))
                onView(withContentDescription("Require API key")).perform(scrollTo(), tap())
                assertEquals(setOf("get_history"), tools(null))
                assertEquals(writes, tools(first))
                assertEquals(setOf("get_exercises"), tools(second))
                onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
                onView(withContentDescription("Permissions for $name")).check(doesNotExist())
                onView(withText("Permissions without a key")).check(doesNotExist())
                onView(withText("Regenerate")).check(doesNotExist())
            }
        } finally {
            keys.revoke(name)
            keys.revoke("$name-2")
        }
    }

    @Test
    fun privateLanAndLoopbackUseDifferentProtocolsOnOnePort() {
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                android.Manifest.permission.ACCESS_LOCAL_NETWORK,
            )
        }
        val available = java.util.concurrent.CountDownLatch(1)
        McpInterfaces(context) { available.countDown() }
            .use { interfaces ->
                assertTrue(available.await(5, java.util.concurrent.TimeUnit.SECONDS))
                val host =
                    interfaces.addresses.first { McpNetwork.of(it) == McpNetwork.LAN }.hostAddress!!
                val pem = McpTls.load().pem()
                val modes =
                    mapOf(
                        McpNetwork.LAN to McpTransport.HTTPS,
                        McpNetwork.LOCAL to McpTransport.HTTP,
                    )
                McpHttpServer(McpHttpServer.PORT, interfaces = interfaces, networks = modes) {
                        """{"result":{}}"""
                    }
                    .use {
                        assertTrue(post("ping").has("result"))
                        assertTrue(securePing(pem, host = host).startsWith("HTTP/1.1 200"))
                        assertTrue(runCatching { post("ping", host = host) }.isFailure)
                    }
                val swapped =
                    mapOf(
                        McpNetwork.LAN to McpTransport.HTTP,
                        McpNetwork.LOCAL to McpTransport.HTTPS,
                    )
                McpHttpServer(McpHttpServer.PORT, interfaces = interfaces, networks = swapped) {
                        """{"result":{}}"""
                    }
                    .use {
                        assertTrue(post("ping", host = host).has("result"))
                        assertTrue(securePing(pem).startsWith("HTTP/1.1 200"))
                    }
            }
    }

    @Test
    fun regenerateWarnsAndReplacesOnlyOnConfirmation() {
        val initial = McpTls.load().pem()
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
            assertTrue(securePing(initial).startsWith("HTTP/1.1 401"))
            onView(withText("Download PEM")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Regenerate")).perform(scrollTo(), tap())
            onView(withSubstring("All clients")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(initial, McpTls.load().pem())
            onView(withText("Regenerate")).perform(scrollTo(), tap())
            onView(withText("Regenerate")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (true) {
                check(SystemClock.elapsedRealtime() < deadline) {
                    "New certificate never became active"
                }
                val pem = McpTls.load().pem()
                if (
                    pem != initial &&
                        runCatching { securePing(pem) }.getOrNull()?.startsWith("HTTP/1.1 401") ==
                            true
                )
                    break
                instrumentation.waitForIdleSync()
            }
            assertThrows(javax.net.ssl.SSLHandshakeException::class.java) { securePing(initial) }
        }
    }

    @Test
    fun toggleControlsRealMcpRequestsPersistsAcrossRecreationAndShowsNewRoutines() {
        usePlainHttp()
        val intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        withMainActivity(intent) { scenario ->
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("MCP server")).check(matches(not(isChecked())))
            assertClosed()
            onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
            assertTrue(LofitRepository(context).data.mcpEnabled)
            onView(withContentDescription("MCP server")).check(matches(isDisplayed()))
            onView(withText("http://127.0.0.1:${McpHttpServer.PORT}/mcp"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            val initialized =
                post(
                    "initialize",
                    JSONObject()
                        .put("protocolVersion", "2025-11-25")
                        .put("capabilities", JSONObject())
                        .put("clientInfo", JSONObject().put("name", "test").put("version", "1")),
                )
            assertEquals(
                "lofit",
                initialized.getJSONObject("result").getJSONObject("serverInfo").getString("name"),
            )
            assertTrue(post("ping", host = "::1").has("result"))
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("MCP server")).check(matches(isChecked()))
            assertEquals(
                McpTool.entries.size,
                post("tools/list").getJSONObject("result").getJSONArray("tools").length(),
            )

            onView(withText("Permissions without a key")).perform(scrollTo(), tap())
            onView(withText("routine_read")).inRoot(isDialog()).perform(tap())
            onView(withText("workout_read")).inRoot(isDialog()).check(matches(isChecked()))
            onView(withText("workout_write")).inRoot(isDialog()).perform(tap())
            onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertFalse("routine_read" in LofitRepository(context).data.mcpPermissions)
            assertFalse("workout_write" in LofitRepository(context).data.mcpPermissions)
            val tools = post("tools/list").getJSONObject("result").getJSONArray("tools")
            assertEquals(
                McpTool.entries.count { it.permission !in setOf("workout_write", "routine_read") },
                tools.length(),
            )
            assertEquals(
                -32602,
                post("tools/call", JSONObject().put("name", "get_routines"))
                    .getJSONObject("error")
                    .getInt("code"),
            )
            onView(withText("Permissions without a key")).perform(scrollTo(), tap())
            onView(withText("routine_read")).inRoot(isDialog()).perform(tap())
            onView(withText("workout_write")).inRoot(isDialog()).perform(tap())
            onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertTrue(post("tools/call", JSONObject().put("name", "get_routines")).has("result"))

            openTestScreen(R.string.nav_routines)
            val exerciseId =
                post(
                        "tools/call",
                        JSONObject()
                            .put("name", "get_exercises")
                            .put("arguments", JSONObject().put("query", "cable rope face pull")),
                    )
                    .getJSONObject("result")
                    .getJSONObject("structuredContent")
                    .getJSONArray("exercises")
                    .getJSONObject(0)
                    .getLong("id")
            assertEquals(catalogId("face-pull"), exerciseId)
            val created =
                post(
                    "tools/call",
                    JSONObject()
                        .put("name", "create_routine")
                        .put(
                            "arguments",
                            JSONObject()
                                .put("name", "MCP strength")
                                .put(
                                    "exercises",
                                    JSONArray().put(JSONObject().put("exerciseId", exerciseId)),
                                ),
                        ),
                )
            assertFalse(created.getJSONObject("result").getBoolean("isError"))
            onView(withText("MCP strength")).check(matches(isDisplayed()))
            assertEquals("MCP strength", LofitRepository(context).data.routines.single().name)
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
            assertFalse(LofitRepository(context).data.mcpEnabled)
            assertClosed()
            scenario.recreate()
            assertClosed()
        }
        assertClosed()
    }

    @Test
    fun activeChangesRefreshOpenWorkoutAndDiscardReturnsHome() {
        usePlainHttp()
        val row = WorkoutExercise(exerciseId = catalogId("bench-press"))
        val workout = WorkoutSession(name = "Before", exercises = mutableListOf(row))
        LofitRepository(context).apply {
            data.activeWorkout = workout
            data.mcpEnabled = true
            save()
        }
        fun change(name: String, args: JSONObject) {
            val response = post("tools/call", JSONObject().put("name", name).put("arguments", args))
            assertFalse(response.toString(), response.getJSONObject("result").getBoolean("isError"))
        }
        withMainActivity {
            onView(allOf(withText("Before"), isDisplayed())).check(matches(isDisplayed()))
            change(
                "edit_workout_exercise",
                JSONObject()
                    .put("workoutId", workout.id)
                    .put("workoutExerciseId", row.id)
                    .put("note", "Keep elbows tucked"),
            )
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("Keep elbows tucked")))
            onView(withText("Bench press")).check(matches(isDisplayed()))
            change(
                "delete_workout_exercise",
                JSONObject().put("workoutId", workout.id).put("workoutExerciseId", row.id),
            )
            onView(withText("This workout is empty. Add any exercise when you’re ready."))
                .check(matches(isDisplayed()))
            change("delete_active_workout", JSONObject().put("workoutId", workout.id))
            onView(withText(R.string.start_workout))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            assertNull(LofitRepository(context).data.activeWorkout)
        }
    }

    @Test
    fun unavailablePortAtStartupDisablesServerAndLeavesSettingsUsable() {
        ServerSocket(0).use { occupied ->
            LofitRepository(context).apply {
                data.mcpPort = occupied.localPort
                data.mcpEnabled = true
                save()
            }
            withMainActivity {
                openTestScreen(R.string.nav_settings)
                onView(withContentDescription("MCP server"))
                    .perform(scrollTo(), waitUntilMatches(not(isChecked())))
                assertFalse(LofitRepository(context).data.mcpEnabled)
                onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
                onView(isRoot())
                    .perform(
                        waitUntil("MCP port recovery") {
                            hasDescendant(withSubstring("MCP could not start")).matches(it)
                        }
                    )
                val free = ServerSocket(0).use { it.localPort }
                onView(withContentDescription("MCP port"))
                    .perform(scrollTo(), replaceText(free.toString()))
                onView(withText("Apply")).perform(scrollTo(), tap())
                onView(isRoot())
                    .perform(
                        waitUntil("new port bound") {
                            hasDescendant(withText("https://127.0.0.1:$free/mcp")).matches(it)
                        }
                    )
            }
        }
    }

    @Test
    fun portOverrideRestartsServerAndPersists() {
        usePlainHttp()
        val port = ServerSocket(0).use { it.localPort }
        val intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        withMainActivity(intent) { scenario ->
            openTestScreen(R.string.nav_settings)
            onView(withText("Port")).check(doesNotExist())
            onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
            onView(withText("Port")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withContentDescription("MCP port")).perform(scrollTo(), replaceText("0"))
            onView(withText("Apply")).perform(scrollTo(), tap())
            assertEquals(McpHttpServer.PORT, LofitRepository(context).data.mcpPort)
            onView(withContentDescription("MCP port"))
                .perform(scrollTo(), replaceText(port.toString()))
            onView(withText("Apply")).perform(scrollTo(), tap())
            onView(isRoot())
                .perform(
                    waitUntil("new MCP URL") { root ->
                        hasDescendant(withText("http://127.0.0.1:$port/mcp")).matches(root)
                    }
                )
            assertEquals(port, LofitRepository(context).data.mcpPort)
            onView(withText("Apply")).check(matches(isDisplayed()))
            onView(withText("http://127.0.0.1:$port/mcp"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            assertClosed()
            assertTrue(post("ping", port = port).has("result"))
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            assertEquals(port, LofitRepository(context).data.mcpPort)
            assertTrue(post("ping", port = port).has("result"))
            ServerSocket(0).use { occupied ->
                onView(withContentDescription("MCP port"))
                    .perform(scrollTo(), replaceText(occupied.localPort.toString()))
                onView(withText("Apply")).perform(scrollTo(), tap())
                onView(withContentDescription("MCP port"))
                    .perform(waitUntilMatches(hasErrorText("Port unavailable")))
                assertEquals(port, LofitRepository(context).data.mcpPort)
                assertTrue(post("ping", port = port).has("result"))
            }
            onView(withContentDescription("MCP server")).perform(scrollTo(), tap())
            assertClosed(port)
        }
    }

    @Test
    fun lanConnectionsCannotDispatchEvenWithALocalhostHeader() {
        val address =
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .flatMap { it.inetAddresses.toList() }
                .first {
                    it.address.size == 4 &&
                        !it.isLoopbackAddress &&
                        McpNetwork.of(it) == McpNetwork.LAN
                }
        var calls = 0
        McpHttpServer(0) {
                calls++
                "{}"
            }
            .use { server ->
                Socket(address, server.port).use { socket ->
                    socket.soTimeout = 5_000
                    socket
                        .getOutputStream()
                        .write(
                            ("POST /mcp HTTP/1.1\r\nHost: localhost:${server.port}\r\n" +
                                    "Content-Type: application/json\r\nAccept: application/json\r\nContent-Length: 2\r\n\r\n{}")
                                .toByteArray()
                        )
                    assertTrue(
                        socket
                            .getInputStream()
                            .bufferedReader()
                            .readLine()
                            .startsWith("HTTP/1.1 403")
                    )
                }
                assertEquals(0, calls)
            }
    }

    private fun assertClosed(port: Int = McpHttpServer.PORT) {
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (true) {
            try {
                Socket("127.0.0.1", port).close()
            } catch (_: ConnectException) {
                return
            }
            check(SystemClock.elapsedRealtime() < deadline) { "MCP port should be closed" }
            instrumentation.waitForIdleSync()
        }
    }

    private fun connect(host: String, port: Int): Socket {
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (true) {
            try {
                return Socket(host, port)
            } catch (failure: ConnectException) {
                if (SystemClock.elapsedRealtime() >= deadline) throw failure
                instrumentation.waitForIdleSync()
            }
        }
    }

    private fun post(
        method: String,
        params: JSONObject = JSONObject(),
        host: String = "127.0.0.1",
        port: Int = McpHttpServer.PORT,
        key: String? = null,
    ): JSONObject {
        val body =
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
                .toString()
                .toByteArray()
        return connect(host, port).use { socket ->
            socket.soTimeout = 15_000
            socket.getOutputStream().apply {
                val auth = if (key == null) "" else "Authorization: Bearer $key\r\n"
                val authority = if (':' in host) "[$host]" else host
                write(
                    ("POST /mcp HTTP/1.1\r\nHost: $authority:$port\r\n" +
                            auth +
                            "Content-Type: application/json\r\nAccept: application/json, text/event-stream\r\n" +
                            "MCP-Protocol-Version: 2025-11-25\r\nContent-Length: ${body.size}\r\n\r\n")
                        .toByteArray()
                )
                write(body)
                flush()
            }
            val response = socket.getInputStream().bufferedReader().readText()
            assertTrue(response, response.startsWith("HTTP/1.1 200"))
            JSONObject(response.substringAfter("\r\n\r\n"))
        }
    }
}
