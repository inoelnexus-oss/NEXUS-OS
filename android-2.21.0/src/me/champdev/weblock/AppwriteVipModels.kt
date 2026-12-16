package me.champdev.weblock

import androidx.annotation.Keep

/**
 * Modelos de datos para membresia Nexus VIP (Nhost + Pagos USDT BEP-20 + Modo Dios).
 * Anotados con @Keep para compatibilidad segura con R8 / ProGuard.
 */

@Keep
data class VipServerConfig(
    val endpoint: String,
    val projectId: String,
    val databaseId: String = AppwriteVipManager.DATABASE_ID,
    val usersCollectionId: String = AppwriteVipManager.USERS_COLLECTION_ID,
    val commentsCollectionId: String = AppwriteVipManager.COMMENTS_COLLECTION_ID,
    val createPaymentFunctionId: String = AppwriteVipManager.CREATE_PAYMENT_FUNCTION_ID,
    val adminManageFunctionId: String = AppwriteVipManager.ADMIN_MANAGE_FUNCTION_ID
) {
    val isConfigured: Boolean
        get() = endpoint.startsWith("http") &&
            projectId.isNotBlank() &&
            !projectId.contains("REEMPLAZAR", ignoreCase = true)
}

@Keep
data class NhostServerConfig(
    val authUrl: String = NhostVipManager.DEFAULT_AUTH_URL,
    val graphqlUrl: String = NhostVipManager.DEFAULT_GRAPHQL_URL,
    val functionsUrl: String = NhostVipManager.DEFAULT_FUNCTIONS_URL
) {
    val isConfigured: Boolean
        get() = authUrl.startsWith("http") && graphqlUrl.startsWith("http") && functionsUrl.startsWith("http")
}

@Keep
data class VipAccountInfo(
    val userId: String,
    val name: String,
    val email: String,
    val esVip: Boolean,
    val lastOrderId: String = "",
    val vipUpdatedAt: String = "",
    val profileCode: String = "",
    val vipPlan: String = NexusVipEntitlements.PLAN_NAME,
    val vipExpiresAt: String = "",
    val grantedByAdmin: String = "",
    val isGodMode: Boolean = false,
    val profileId: String = "",
    val txHash: String = ""
)

@Keep
data class AdminVipTarget(
    val userId: String = "",
    val email: String = "",
    val profileCode: String = "",
    val esVip: Boolean = false,
    val vipPlan: String = NexusVipEntitlements.PLAN_NAME,
    val vipExpiresAt: String = "",
    val grantedByAdmin: String = "",
    val vipUpdatedAt: String = "",
    val message: String = "",
    val profileId: String = "",
    val txHash: String = ""
)

@Keep
data class CloudComment(
    val id: String = "",
    val contentId: String,
    val contentTitle: String = "",
    val contentType: String = "movie",
    val userId: String = "",
    val authorName: String,
    val authorBadge: String = "",
    val text: String,
    val createdAt: String,
    val syncedToCloud: Boolean = false
)

@Keep
data class VipCheckoutResult(
    val ok: Boolean,
    val alreadyVip: Boolean = false,
    val orderId: String = "",
    val amount: Double = 0.0,
    val currency: String = "USDT",
    val network: String = "BEP20",
    val recipientWallet: String = NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET,
    val redirectUrl: String = "",
    val message: String = ""
)

@Keep
data class VerifyPaymentResult(
    val success: Boolean,
    val message: String,
    val esVip: Boolean = false,
    val txHash: String = "",
    val recipientWallet: String = NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET
)

sealed interface VipStatusState {
    data object Unconfigured : VipStatusState
    data object SignedOut : VipStatusState
    data class Loaded(val account: VipAccountInfo) : VipStatusState
}
