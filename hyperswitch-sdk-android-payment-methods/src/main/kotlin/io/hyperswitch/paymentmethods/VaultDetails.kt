package io.hyperswitch.paymentmethods

import io.hyperswitch.model.HyperswitchEnvironment

/**
 * The vault that keeps the card, from the `vault_details` of your server's payment method
 * session: `vault_type` picks the case and `vault_data` fills it.
 */
sealed class VaultDetails {

    internal abstract fun toWire(): WireMap

    /** `vault_type: "hyperswitch"`. [environment] defaults to the one the publishable key belongs to. */
    class Hyperswitch(
        val sdkAuthorization: String,
        val environment: HyperswitchEnvironment? = null,
    ) : VaultDetails() {
        override fun toWire() = wireOf(
            "vaultType" to "hyperswitch",
            "vaultData" to wireOf("sdkAuthorization" to sdkAuthorization, "environment" to environment?.name),
        )

        override fun equals(other: Any?) =
            other is Hyperswitch && other.sdkAuthorization == sdkAuthorization && other.environment == environment

        override fun hashCode() = 31 * sdkAuthorization.hashCode() + (environment?.hashCode() ?: 0)

        /** The authorization is a credential: it is left out, so that logging this value is safe. */
        override fun toString() = "VaultDetails.Hyperswitch(sdkAuthorization=***, environment=$environment)"
    }

    /** `vault_type: "vgs"`. */
    data class Vgs(
        val vaultId: String,
        val environment: String? = null,
        val routeId: String? = null,
        val cname: String? = null,
    ) : VaultDetails() {
        override fun toWire() = wireOf(
            "vaultType" to "vgs",
            "vaultData" to wireOf("vaultId" to vaultId, "environment" to environment, "routeId" to routeId, "cname" to cname),
        )
    }
}
