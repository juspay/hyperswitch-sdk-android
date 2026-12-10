package io.hyperswitch.paymentmethods

enum class CardElementType(internal val wire: String) {
    CARD_NUMBER("cardNumber"),
    CARD_EXPIRY("cardExpiry"),
    CARD_CVC("cardCvc"),
    CARDHOLDER_NAME("cardholderName");

    internal companion object {
        fun of(wire: Any?): CardElementType? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * What is known about the card without knowing the card. The number and the security code
 * are never part of any value this SDK hands out.
 */
data class CardDetails(
    val bin: String?,
    val extendedBin: String?,
    val last4: String?,
    val brand: String?,
    val expiryMonth: String?,
    val expiryYear: String?,
    /** The expiry as the field shows it, such as `12 / 30`. */
    val formattedExpiry: String? = null,
    val isCardNumberComplete: Boolean = false,
    val isCvcComplete: Boolean = false,
    val isExpiryComplete: Boolean = false,
    val isCardNumberValid: Boolean = false,
    val isExpiryValid: Boolean = false,
) {
    internal companion object {
        fun from(payload: Map<*, *>) = CardDetails(
            bin = payload["bin"] as? String,
            extendedBin = payload["extendedBin"] as? String,
            last4 = payload["last4"] as? String,
            brand = payload["brand"] as? String,
            expiryMonth = payload["expiryMonth"] as? String,
            expiryYear = payload["expiryYear"] as? String,
            formattedExpiry = payload["formattedExpiry"] as? String,
            isCardNumberComplete = payload["isCardNumberComplete"] as? Boolean ?: false,
            isCvcComplete = payload["isCvcComplete"] as? Boolean ?: false,
            isExpiryComplete = payload["isExpiryComplete"] as? Boolean ?: false,
            isCardNumberValid = payload["isCardNumberValid"] as? Boolean ?: false,
            isExpiryValid = payload["isExpiryValid"] as? Boolean ?: false,
        )
    }
}

/**
 * A card the customer saved earlier, for collecting its security code again: pass it to the CVC
 * field ([CardFieldOptions.savedCard]), which must then be the form's only field.
 */
class SavedCard(
    /** The saved card's `payment_method_token`. */
    val paymentMethodToken: String,
    /** The card network, such as `Visa`, so the field can check the code's length. */
    val cardNetwork: String? = null,
) {
    internal fun toWire(): WireMap = wireOf(
        "paymentMethodToken" to paymentMethodToken,
        "paymentMethodData" to cardNetwork?.let { mapOf("card" to mapOf("cardNetwork" to it)) },
    )

    override fun equals(other: Any?) =
        other is SavedCard && other.paymentMethodToken == paymentMethodToken && other.cardNetwork == cardNetwork

    override fun hashCode() = 31 * paymentMethodToken.hashCode() + (cardNetwork?.hashCode() ?: 0)

    /** The token is left out, so that logging this value is safe. */
    override fun toString() = "SavedCard(paymentMethodToken=***, cardNetwork=$cardNetwork)"

    internal companion object {
        fun from(payload: Map<*, *>): SavedCard? {
            val token = payload["paymentMethodToken"] as? String ?: return null
            val card = (payload["paymentMethodData"] as? Map<*, *>)?.get("card") as? Map<*, *>
            return SavedCard(token, card?.get("cardNetwork") as? String)
        }
    }
}

data class CardFieldState(
    val elementType: CardElementType,
    val isEmpty: Boolean,
    val isComplete: Boolean,
    val isValid: Boolean,
    val isTouched: Boolean,
    val brand: String?,
    val error: String?,
) {
    internal companion object {
        fun from(payload: Map<*, *>): CardFieldState? {
            val elementType = CardElementType.of(payload["elementType"]) ?: return null
            return CardFieldState(
                elementType = elementType,
                isEmpty = payload["empty"] as? Boolean ?: true,
                isComplete = payload["complete"] as? Boolean ?: false,
                isValid = payload["valid"] as? Boolean ?: false,
                isTouched = payload["touched"] as? Boolean ?: false,
                brand = payload["brand"] as? String,
                error = payload["error"] as? String,
            )
        }
    }
}

data class CardFormState(
    /** Every field on screen is complete. */
    val isComplete: Boolean,
    /** Every field on screen is valid. */
    val isValid: Boolean,
    val card: CardDetails,
    /** The fields currently on screen, by type. */
    val fields: Map<CardElementType, CardFieldState>,
) {
    internal companion object {
        fun from(payload: Map<*, *>) = CardFormState(
            isComplete = payload["complete"] as? Boolean ?: false,
            isValid = payload["valid"] as? Boolean ?: false,
            card = CardDetails.from(payload["payload"] as? Map<*, *> ?: emptyMap<String, Any?>()),
            fields = (payload["fields"] as? Map<*, *>).orEmpty().values
                .mapNotNull { (it as? Map<*, *>)?.let(CardFieldState::from) }
                .associateBy { it.elementType },
        )
    }
}

/**
 * Why the form, or one of its fields, cannot work. [elementType] is null when the form itself
 * failed: it cannot tokenize. When it names a field, only that field failed: it shows nothing and
 * takes no room, and the form keeps running.
 */
data class CardFormError(
    val message: String,
    val elementType: CardElementType? = null,
)

data class TokenizedCard(
    val vaultType: String?,
    /** The vault's tokens by name. The Hyperswitch vault returns `payment_method_token`. */
    val tokens: Map<String, String>,
    /** The vault's own response, as it returned it. */
    val raw: Any? = null,
    /** For a CVC field given a [SavedCard]: that card, whose code was collected. */
    val savedCard: SavedCard? = null,
    val card: CardDetails? = null,
) {
    val paymentMethodToken: String? get() = tokens["payment_method_token"]

    /** The tokens and the vault's response stay out of logs, as [SavedCard] and [VaultDetails] values do. */
    override fun toString() =
        "TokenizedCard(vaultType=$vaultType, tokens=${tokens.keys.map { "$it=***" }}, raw=${if (raw == null) "null" else "***"}, " +
            "savedCard=$savedCard, card=$card)"
}

data class TokenizeError(val kind: Kind, val code: String, val message: String) {
    enum class Kind(internal val wire: String) {
        /** The card as entered cannot be tokenized; the fields say why. */
        VALIDATION("validation_error"),
        API("api_error"),
        CARD("card_error");

        internal companion object {
            fun of(wire: Any?): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    internal companion object {
        fun local(code: String, message: String) = TokenizeError(Kind.VALIDATION, code, message)
    }
}

sealed interface TokenizeResult {
    data class Success(val card: TokenizedCard) : TokenizeResult
    data class Failure(val error: TokenizeError) : TokenizeResult
}

private const val TOKENIZE_FALLBACK = "The card could not be tokenized."

/** From the bundle's answer to a tokenize command (`CommandResultPayload`). */
internal fun tokenizeResultOf(payload: Map<*, *>): TokenizeResult {
    val result = payload["result"] as? Map<*, *>
    if (payload["ok"] != true || result == null) {
        return TokenizeResult.Failure(
            TokenizeError(TokenizeError.Kind.API, "tokenization_failed", payload["message"] as? String ?: TOKENIZE_FALLBACK)
        )
    }
    if (result["status"] != "success") {
        val error = result["error"] as? Map<*, *> ?: emptyMap<String, Any?>()
        return TokenizeResult.Failure(
            TokenizeError(
                kind = TokenizeError.Kind.of(error["type"]) ?: TokenizeError.Kind.API,
                code = error["code"] as? String ?: "tokenization_failed",
                message = error["message"] as? String ?: TOKENIZE_FALLBACK,
            )
        )
    }
    val data = result["data"] as? Map<*, *>
    val tokens = (data?.get("tokens") as? Map<*, *>).orEmpty()
        .mapNotNull { (name, value) -> (name as? String)?.let { it to (value as? String ?: value.toString()) } }
        .toMap()
    return TokenizeResult.Success(
        TokenizedCard(
            vaultType = result["vaultType"] as? String,
            tokens = tokens,
            raw = data?.get("raw"),
            savedCard = (data?.get("savedCard") as? Map<*, *>)?.let(SavedCard::from),
            card = (result["card"] as? Map<*, *>)?.let(CardDetails::from),
        )
    )
}

/** A field's options. The names are the web SDK's. An option left null takes the default. */
data class CardFieldOptions(
    val placeholder: String? = null,
    val label: String? = null,
    val labelBehavior: LabelBehavior? = null,
    val errorDisplay: ErrorDisplay? = null,
    /** Opt out of the default styling. */
    val unstyled: Boolean? = null,
    /** Read by the CVC field only. */
    val cvcIcon: CvcIcon? = null,
    /** Read by the card number field only. */
    val cardBrandIcon: CardBrandIcon? = null,
    /** CVC field only: collect the code again for this saved card. See [SavedCard]. */
    val savedCard: SavedCard? = null,
    /** The field's own styles, above every appearance. */
    val styles: FieldStyles? = null,
) {
    enum class LabelBehavior(internal val wire: String) { ABOVE("above"), FLOATING("floating"), NEVER("never") }
    enum class ErrorDisplay(internal val wire: String) { NONE("none"), COLOR_ONLY("colorOnly"), INLINE("inline") }
    enum class CvcIcon(internal val wire: String) { STANDARD("default"), HIDDEN("hidden") }
    enum class CardBrandIcon(internal val wire: String) {
        STANDARD("standard"), HIDDEN("hidden"), ANIMATED("animated"), HIDE_GENERIC("hideGeneric")
    }

    /** These options with [base] beneath them: an option set here wins, one left null comes from [base]. */
    internal fun over(base: CardFieldOptions): CardFieldOptions = CardFieldOptions(
        placeholder = placeholder ?: base.placeholder,
        label = label ?: base.label,
        labelBehavior = labelBehavior ?: base.labelBehavior,
        errorDisplay = errorDisplay ?: base.errorDisplay,
        unstyled = unstyled ?: base.unstyled,
        cvcIcon = cvcIcon ?: base.cvcIcon,
        cardBrandIcon = cardBrandIcon ?: base.cardBrandIcon,
        savedCard = savedCard ?: base.savedCard,
        styles = styles.over(base.styles),
    )

    /** The field descriptor's options (`FieldDescriptor` in hosted/protocol.ts). */
    internal fun toWire(): WireMap {
        val fieldOptions = wireOf("cardBrandIcon" to cardBrandIcon?.wire, "savedCard" to savedCard?.toWire())
        return wireOf(
            "placeholder" to placeholder,
            "label" to label,
            "labelBehavior" to labelBehavior?.wire,
            "errorDisplay" to errorDisplay?.wire,
            "unstyled" to unstyled,
            "cvcIcon" to cvcIcon?.wire,
            "options" to fieldOptions.takeIf { it.isNotEmpty() },
            "styles" to styles?.toWire()?.takeIf { it.isNotEmpty() },
        )
    }
}
