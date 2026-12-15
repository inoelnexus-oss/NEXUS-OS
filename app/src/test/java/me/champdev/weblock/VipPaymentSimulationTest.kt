package me.champdev.weblock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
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
        ctx.getSharedPreferences("nexus_vip_custom_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("nexus_vip_custom_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        NexusVipEntitlements.resetVisualCustomization(ctx)
    }

    @Test(timeout = 20_000L)
    fun simulatedReal7UsdtBep20Payment_readsEsVipFromAppwrite_andUnlocksAllVipFeaturesAutomatically() = runBlocking {
        val serverEsVip = AtomicBoolean(false)
        var lastOrderId = ""

        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { ss ->
            ss.soTimeout = 15_000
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
                            for (line in lines) {
                                if (line.lowercase().startsWith("content-length:")) {
                                    cl = line.substring(15).trim().toIntOrNull() ?: 0
                                }
                            }
                            if (cl > 0) {
                                val bodyBytes = ByteArray(cl)
                                var read = 0
                                while (read < cl) {
                                    val n = ins.read(bodyBytes, read, cl - read)
                                    if (n <= 0) break
                                    read += n
                                }
                            }

                            val resp = when {
                                reqLine.contains("/account") && reqLine.startsWith("GET") -> {
                                    """{"${'$'}id":"usr_sim_7","${'$'}createdAt":"2026-12-12T23:50:00.000+00:00","${'$'}updatedAt":"2026-12-12T23:50:00.000+00:00","name":"Jugador Nexus","registration":"2026-12-12T23:50:00.000+00:00","status":true,"labels":[],"passwordUpdate":"2026-12-12T23:50:00.000+00:00","email":"vip@nexusos.app","phone":"","emailVerification":true,"phoneVerification":false,"mfa":false,"prefs":{},"targets":[],"accessedAt":"2026-12-12T23:50:00.000+00:00"}"""
                                }
                                reqLine.contains("/databases/vip_db/collections/users/documents/usr_sim_7") -> {
                                    """{"${'$'}id":"usr_sim_7","${'$'}collectionId":"users","${'$'}databaseId":"vip_db","${'$'}createdAt":"2026-12-12T23:50:00.000+00:00","${'$'}updatedAt":"2026-12-12T23:55:00.000+00:00","${'$'}permissions":[],"userId":"usr_sim_7","esVIP":${serverEsVip.get()},"lastOrderId":"$lastOrderId","vipUpdatedAt":"2026-12-12T23:55:00Z"}"""
                                }
                                reqLine.contains("/functions/create-vip-payment/executions") -> {
                                    lastOrderId = "VIP_SIM_7USDT_001"
                                    val innerJson = """{"ok":true,"plan":"Nexus VIP","orderId":"VIP_SIM_7USDT_001","amount":7.0,"currency":"USDT","network":"BEP20","recipientWallet":"0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca","redirectUrl":"https://checkout.payerurl.com/pay/VIP_SIM_7USDT_001"}"""
                                        .replace("\"", "\\\"")
                                    """{"${'$'}id":"exec_1","${'$'}createdAt":"2026-12-12T23:51:00.000+00:00","${'$'}updatedAt":"2026-12-12T23:51:01.000+00:00","${'$'}permissions":[],"functionId":"create-vip-payment","trigger":"http","status":"completed","requestMethod":"POST","requestPath":"/","requestHeaders":[],"responseStatusCode":200,"responseBody":"$innerJson","responseHeaders":[],"logs":"","errors":"","duration":0.12}"""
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

            kotlinx.coroutines.withTimeout(12_000L) {
                AppwriteVipManager.saveServerConfig(ctx, "http://127.0.0.1:$port/v1", "sim_proj_7usdt")

                // 1. Before payment: signed-in user works normally with esVIP = false
                val preState = AppwriteVipManager.readVipStatus(ctx).getOrThrow()
                assertTrue(preState is VipStatusState.Loaded)
                assertFalse((preState as VipStatusState.Loaded).account.esVip)
                assertFalse(NexusVipEntitlements.isVipUnlocked(ctx))
                assertEquals(2, NexusVipEntitlements.maxDownloadThreads(ctx))
                assertEquals(1080, NexusVipEntitlements.maxAllowedVideoHeight(ctx))
                assertFalse(NexusVipEntitlements.selectThemePreset(ctx, "quantum_hyperion"))
                assertFalse(NexusVipEntitlements.setGlobalBadgeId(ctx, "crown"))
                assertFalse(NexusVipEntitlements.canUseBiometricOrPatternLock(ctx))

                val expectedWallet = "0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca"
                assertEquals(expectedWallet, NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET)
                assertEquals(expectedWallet, Home.USDT_BEP20_ADDR)

                // 2. User taps "Pagar con USDT BEP-20" -> server returns 7.00 USDT PayerURL redirectUrl & verified wallet
                val checkout = AppwriteVipManager.createVipCheckout(ctx).getOrThrow()
                assertTrue(checkout.ok)
                assertFalse(checkout.alreadyVip)
                assertEquals("VIP_SIM_7USDT_001", checkout.orderId)
                assertEquals(7.0, checkout.amount, 0.001)
                assertEquals("USDT", checkout.currency)
                assertEquals("BEP20", checkout.network)
                assertEquals(expectedWallet, checkout.recipientWallet)
                assertTrue(checkout.redirectUrl.contains("VIP_SIM_7USDT_001"))

                // 3. Simulated PayerURL webhook updates esVIP = true in Appwrite DB on backend
                serverEsVip.set(true)

                // 4. App syncs esVIP from Appwrite -> all Nexus VIP perks unlock automatically
                val postState = AppwriteVipManager.readVipStatus(ctx).getOrThrow()
                assertTrue(postState is VipStatusState.Loaded)
                assertTrue((postState as VipStatusState.Loaded).account.esVip)
                assertTrue(NexusVipEntitlements.isVipUnlocked(ctx))
                assertEquals(12, NexusVipEntitlements.maxDownloadThreads(ctx))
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
            }

            ss.close()
        }
    }
}
