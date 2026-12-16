package me.champdev.weblock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VipPaymentSimulationTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("nexus_nhost_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("nexus_vip_custom_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("nexus_nhost_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("nexus_vip_custom_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        NexusVipEntitlements.resetVisualCustomization(ctx)
    }

    @Test(timeout = 25_000L)
    fun nhostDirectUsdtBep20Flow_verifiesPayment_readsGraphqlEsVip_andRunsGodMode() = runBlocking {
        val targetEsVip = AtomicBoolean(false)
        val recordedTxHash = java.util.concurrent.atomic.AtomicReference("")
        val currentEmail = java.util.concurrent.atomic.AtomicReference("usuario@nexusos.app")
        val targetProfileId = "11111111-1111-4111-8111-111111111111"
        val targetUserId = "22222222-2222-4222-8222-222222222222"
        val sampleTxHash = "0x" + "ab".repeat(32)
        val expectedWallet = "0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca"

        // Verify mandatory login gate is active when signed out and auth-gate Intent targets VIP tab
        assertTrue(NhostVipManager.isLoginRequired(ctx))
        val gateIntent = NexusComposeActivity.openAuthGate(ctx)
        assertTrue(gateIntent.getBooleanExtra(NexusComposeActivity.EXTRA_REQUIRE_LOGIN, false))
        assertEquals(NexusComposeActivity.TAB_VIP, gateIntent.getStringExtra(NexusComposeActivity.EXTRA_START_TAB))

        // Verify optional login counter stays compatible
        assertFalse(NhostVipManager.recordAppLaunchAndShouldPromptLogin(ctx))
        assertFalse(NhostVipManager.recordAppLaunchAndShouldPromptLogin(ctx))
        assertTrue(NhostVipManager.recordAppLaunchAndShouldPromptLogin(ctx))

        // Verify ZXing QR generation for BEP-20 wallet
        val qrBmp = NhostVipManager.generateWalletQrBitmap(expectedWallet, 256)
        assertNotNull(qrBmp)
        assertEquals(256, qrBmp!!.width)
        assertEquals(256, qrBmp.height)

        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { ss ->
            ss.soTimeout = 20_000
            val port = ss.localPort
            val serverThread = Thread {
                while (!ss.isClosed) {
                    try {
                        ss.accept().use { s ->
                            s.soTimeout = 5_000
                            val ins = s.getInputStream()
                            val hdrBuf = java.io.ByteArrayOutputStream()
                            var prev4 = 0
                            while (true) {
                                val b = ins.read()
                                if (b < 0) break
                                hdrBuf.write(b)
                                prev4 = (prev4 shl 8) or (b and 0xFF)
                                if (prev4 == 0x0D0A0D0A) break
                            }
                            val hdrStr = hdrBuf.toString(StandardCharsets.US_ASCII.name())
                            val lines = hdrStr.split("\r\n")
                            val reqLine = lines.firstOrNull() ?: return@use
                            var cl = 0
                            var authHdr = ""
                            for (line in lines) {
                                if (line.lowercase().startsWith("content-length:")) {
                                    cl = line.substring(15).trim().toIntOrNull() ?: 0
                                } else if (line.lowercase().startsWith("authorization:")) {
                                    authHdr = line.substring(14).trim()
                                }
                            }
                            var bodyText = ""
                            if (cl > 0) {
                                val bodyBytes = ByteArray(cl)
                                var read = 0
                                while (read < cl) {
                                    val n = ins.read(bodyBytes, read, cl - read)
                                    if (n <= 0) break
                                    read += n
                                }
                                bodyText = String(bodyBytes, StandardCharsets.UTF_8)
                            }

                            val resp = when {
                                reqLine.contains("/auth/signin/email-password") -> {
                                    val reqJson = JSONObject(bodyText.ifBlank { "{}" })
                                    val loginEmail = reqJson.optString("email", "usuario@nexusos.app")
                                    currentEmail.set(loginEmail)
                                    val token = if (loginEmail.equals("yeusatorres78@gmail.com", ignoreCase = true)) {
                                        "jwt_god_admin_token"
                                    } else {
                                        "jwt_regular_user_token"
                                    }
                                    JSONObject()
                                        .put(
                                            "session",
                                            JSONObject()
                                                .put("accessToken", token)
                                                .put("refreshToken", "refresh_tok_123")
                                        )
                                        .toString()
                                }
                                reqLine.contains("/auth/user") && reqLine.startsWith("GET") -> {
                                    val isGodToken = authHdr.contains("jwt_god_admin_token")
                                    val em = if (isGodToken) "yeusatorres78@gmail.com" else currentEmail.get()
                                    val uid = if (isGodToken) "99999999-9999-4999-8999-999999999999" else targetUserId
                                    JSONObject()
                                        .put("id", uid)
                                        .put("email", em)
                                        .put("displayName", if (isGodToken) "Admin Dios" else "Usuario Nexus")
                                        .toString()
                                }
                                reqLine.contains("/graphql ") -> {
                                    val row = JSONObject()
                                        .put("id", targetProfileId)
                                        .put("user_id", targetUserId)
                                        .put("esVIP", targetEsVip.get())
                                    JSONObject()
                                        .put("data", JSONObject().put("public_profile", JSONArray().put(row)))
                                        .toString()
                                }
                                reqLine.contains("/functions/verify-payment") -> {
                                    val reqJson = JSONObject(bodyText.ifBlank { "{}" })
                                    val tx = reqJson.optString("txHash", "")
                                    if (tx == sampleTxHash && recordedTxHash.get().isEmpty()) {
                                        recordedTxHash.set(tx)
                                        targetEsVip.set(true)
                                        JSONObject()
                                            .put("success", true)
                                            .put("message", "VIP activado")
                                            .put("esVIP", true)
                                            .put("txHash", tx)
                                            .put("recipientWallet", expectedWallet)
                                            .toString()
                                    } else {
                                        JSONObject()
                                            .put("success", false)
                                            .put("message", "Este TxHash ya fue utilizado anteriormente (anti-replay).")
                                            .toString()
                                    }
                                }
                                reqLine.contains("/functions/admin-manage-vip") -> {
                                    val reqJson = JSONObject(bodyText.ifBlank { "{}" })
                                    val action = reqJson.optString("action", "")
                                    val isGodToken = authHdr.contains("jwt_god_admin_token")
                                    if (!isGodToken) {
                                        JSONObject()
                                            .put("success", false)
                                            .put("authorized", false)
                                            .put("message", "No autorizado")
                                            .toString()
                                    } else {
                                        when (action) {
                                            "check" -> JSONObject()
                                                .put("success", true)
                                                .put("authorized", true)
                                                .put("email", "yeusatorres78@gmail.com")
                                                .toString()
                                            "list" -> {
                                                val p = JSONObject()
                                                    .put("id", targetProfileId)
                                                    .put("user_id", targetUserId)
                                                    .put("email", "usuario@nexusos.app")
                                                    .put("esVIP", targetEsVip.get())
                                                    .put("tx_hash", recordedTxHash.get().ifEmpty { JSONObject.NULL })
                                                JSONObject()
                                                    .put("success", true)
                                                    .put("profiles", JSONArray().put(p))
                                                    .toString()
                                            }
                                            "activate", "force_vip" -> {
                                                targetEsVip.set(true)
                                                val p = JSONObject()
                                                    .put("id", targetProfileId)
                                                    .put("user_id", targetUserId)
                                                    .put("email", "usuario@nexusos.app")
                                                    .put("esVIP", true)
                                                    .put("tx_hash", recordedTxHash.get().ifEmpty { JSONObject.NULL })
                                                JSONObject()
                                                    .put("success", true)
                                                    .put("message", "VIP activado en Modo Dios")
                                                    .put("profile", p)
                                                    .toString()
                                            }
                                            "deactivate" -> {
                                                targetEsVip.set(false)
                                                val p = JSONObject()
                                                    .put("id", targetProfileId)
                                                    .put("user_id", targetUserId)
                                                    .put("email", "usuario@nexusos.app")
                                                    .put("esVIP", false)
                                                    .put("tx_hash", recordedTxHash.get().ifEmpty { JSONObject.NULL })
                                                JSONObject()
                                                    .put("success", true)
                                                    .put("message", "VIP revocado en Modo Dios")
                                                    .put("profile", p)
                                                    .toString()
                                            }
                                            else -> JSONObject().put("success", false).put("message", "Acción inválida").toString()
                                        }
                                    }
                                }
                                else -> """{"ok":true}"""
                            }

                            val bytes = resp.toByteArray(StandardCharsets.UTF_8)
                            val os = s.getOutputStream()
                            os.write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                                    .toByteArray(StandardCharsets.US_ASCII)
                            )
                            os.write(bytes)
                            os.flush()
                        }
                    } catch (_: Exception) {
                        if (ss.isClosed) break
                    }
                }
            }
            serverThread.isDaemon = true
            serverThread.start()

            kotlinx.coroutines.withTimeout(15_000L) {
                NhostVipManager.saveServerConfig(
                    ctx,
                    authUrl = "http://127.0.0.1:$port/auth",
                    graphqlUrl = "http://127.0.0.1:$port/graphql",
                    functionsUrl = "http://127.0.0.1:$port/functions"
                )

                assertEquals(expectedWallet, NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET)
                assertEquals(expectedWallet, Home.USDT_BEP20_ADDR)

                // 1. Regular user signs in -> esVIP = false via GraphQL read, Modo Dios denied
                val preState = NhostVipManager.signIn(ctx, "usuario@nexusos.app", "NexusPass123").getOrThrow()
                assertTrue(preState is VipStatusState.Loaded)
                val preAcc = (preState as VipStatusState.Loaded).account
                assertFalse(preAcc.esVip)
                assertFalse(preAcc.isGodMode)
                assertFalse(NexusVipEntitlements.isVipUnlocked(ctx))
                assertEquals(2, NexusVipEntitlements.maxDownloadThreads(ctx))
                assertEquals(50L * 1024L * 1024L, NexusVipEntitlements.maxDownloadBytesPerSec(ctx))
                assertTrue(NexusVipEntitlements.isDownloadSpeedLimited(ctx))
                assertEquals(1080, NexusVipEntitlements.maxAllowedVideoHeight(ctx))
                assertFalse(NexusVipEntitlements.selectThemePreset(ctx, "quantum_hyperion"))
                assertFalse(NexusVipEntitlements.setGlobalBadgeId(ctx, "crown"))
                assertFalse(NexusVipEntitlements.canUseBiometricOrPatternLock(ctx))

                // Once signed in, mandatory login gate & launch prompt stay satisfied
                assertFalse(NhostVipManager.isLoginRequired(ctx))
                assertFalse(NhostVipManager.recordAppLaunchAndShouldPromptLogin(ctx))
                assertFalse(NhostVipManager.recordAppLaunchAndShouldPromptLogin(ctx))
                assertFalse(NhostVipManager.recordAppLaunchAndShouldPromptLogin(ctx))

                // Regular user cannot call Modo Dios
                assertTrue(NhostVipManager.adminListProfiles(ctx).isFailure)

                // 2. Verify direct 7 USDT BEP-20 TxHash via Nhost function -> activates VIP & GraphQL returns esVIP = true
                val verifyRes = NhostVipManager.verifyPayment(ctx, sampleTxHash).getOrThrow()
                assertTrue(verifyRes.success)
                assertEquals("VIP activado", verifyRes.message)
                assertEquals(expectedWallet, verifyRes.recipientWallet)

                val postState = NhostVipManager.readVipStatus(ctx).getOrThrow()
                assertTrue(postState is VipStatusState.Loaded)
                assertTrue((postState as VipStatusState.Loaded).account.esVip)
                assertTrue(NexusVipEntitlements.isVipUnlocked(ctx))
                assertEquals(12, NexusVipEntitlements.maxDownloadThreads(ctx))
                assertEquals(0L, NexusVipEntitlements.maxDownloadBytesPerSec(ctx))
                assertFalse(NexusVipEntitlements.isDownloadSpeedLimited(ctx))
                assertEquals(4320, NexusVipEntitlements.maxAllowedVideoHeight(ctx))
                assertTrue(NexusVipEntitlements.canUseBiometricOrPatternLock(ctx))
                assertTrue(NexusVipEntitlements.canUseVipThemes(ctx))
                assertTrue(NexusVipEntitlements.selectThemePreset(ctx, "obsidian_matrix"))
                assertTrue(
                    NexusVipEntitlements.saveCustomVisualStyle(
                        context = ctx,
                        accentArgb = 0xFF00F0FF.toInt(),
                        secondaryArgb = 0xFF7C3AED.toInt(),
                        bgArgb = 0xFF040712.toInt(),
                        cardArgb = 0xFF0F1838.toInt(),
                        cornerRadiusDp = 20,
                        borderGlowAlpha = 96
                    )
                )
                assertTrue(NexusVipEntitlements.setGlobalBadgeId(ctx, "diamond"))
                assertEquals("💎", NexusVipEntitlements.activeBadgeEmoji(ctx, null))

                // 3. Anti-replay: reusing same TxHash fails
                val replayRes = NhostVipManager.verifyPayment(ctx, sampleTxHash).getOrThrow()
                assertFalse(replayRes.success)
                assertTrue(replayRes.message.contains("anti-replay", ignoreCase = true))

                // 4. Modo Dios admin sign-in verifies backend authorization, lists profiles & toggles VIP without payment
                val godState = NhostVipManager.signIn(ctx, "Yeusatorres78@gmail.com", "AdminPass123").getOrThrow()
                assertTrue(godState is VipStatusState.Loaded)
                assertTrue((godState as VipStatusState.Loaded).account.isGodMode)
                assertTrue(NexusVipEntitlements.isGodModeActive(ctx))

                val profiles = NhostVipManager.adminListProfiles(ctx).getOrThrow()
                assertEquals(1, profiles.size)
                assertEquals(targetProfileId, profiles[0].profileId)
                assertTrue(profiles[0].esVip)
                assertEquals(sampleTxHash, profiles[0].txHash)

                val deactivated = NhostVipManager.adminManageVip(ctx, "deactivate", targetProfileId).getOrThrow()
                assertFalse(deactivated.esVip)
                assertFalse(targetEsVip.get())

                val activated = NhostVipManager.adminManageVip(ctx, "activate", targetUserId).getOrThrow()
                assertTrue(activated.esVip)
                assertTrue(targetEsVip.get())

                // 5. Signing out re-enables the mandatory Nexus OS login gate
                NhostVipManager.signOut(ctx)
                assertTrue(NhostVipManager.isLoginRequired(ctx))
            }

            ss.close()
        }
    }
}
