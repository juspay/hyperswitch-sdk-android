package io.hyperswitch.paymentmethods

import android.os.Bundle
import io.hyperswitch.model.HyperswitchEnvironment

sealed class VaultDetails {

    internal abstract val vaultType: String

    internal abstract fun vaultData(): Bundle

    internal fun toBundle() = Bundle().apply {
        putString("vaultType", vaultType)
        putBundle("vaultData", vaultData())
    }

    class Hyperswitch(
        val sdkAuthorization: String,
        val environment: HyperswitchEnvironment? = null,
    ) : VaultDetails() {
        override val vaultType = "hyperswitch"

        override fun vaultData() = Bundle().apply {
            putString("sdkAuthorization", sdkAuthorization)
            environment?.let { putString("environment", it.name) }
        }

        override fun equals(other: Any?) =
            other is Hyperswitch && other.sdkAuthorization == sdkAuthorization && other.environment == environment

        override fun hashCode() = 31 * sdkAuthorization.hashCode() + (environment?.hashCode() ?: 0)

        override fun toString() = "VaultDetails.Hyperswitch(sdkAuthorization=***, environment=$environment)"
    }

    data class Vgs(
        val vaultId: String,
        val environment: String? = null,
        val routeId: String? = null,
        val cname: String? = null,
    ) : VaultDetails() {
        override val vaultType = "vgs"

        override fun vaultData() = Bundle().apply {
            putString("vaultId", vaultId)
            environment?.let { putString("environment", it) }
            routeId?.let { putString("routeId", it) }
            cname?.let { putString("cname", it) }
        }
    }
}
