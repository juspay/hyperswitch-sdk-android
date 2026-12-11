package io.hyperswitch.paymentmethods

import io.hyperswitch.model.HyperswitchEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the native types become on the way to the bundle (hosted/protocol.ts, core/types.ts). */
class WireTest {

    private val blue = 0xFF006DF9.toInt()
    private val ink = 0xFF111111.toInt()
    private val grey = 0xFFCCCCCC.toInt()

    /** Stands in for the font manager: a font resource's name is its id here. */
    private val fonts: (Int) -> String = { "font_$it" }

    @Test
    fun `colors are spelled out channel by channel`() {
        assertEquals("rgba(0, 109, 249, 1.000)", cssColor(blue))
        assertEquals("rgba(255, 0, 0, 0.502)", cssColor(0x80FF0000.toInt()))
        assertEquals("rgba(0, 0, 0, 0.000)", cssColor(0))
    }

    @Test
    fun `an appearance maps to the bundle's names`() {
        val appearance = CardForm.Appearance(
            colorsLight = CardForm.Colors(primary = blue, onComponent = ink),
            colorsDark = CardForm.Colors(onComponent = grey),
            shapes = CardForm.Shapes(cornerRadiusDp = 8f, inputHeight = 44f),
            typography = CardForm.Typography(fontResId = 7),
            labels = CardFieldOptions.LabelBehavior.FLOATING,
            fields = mapOf(CardElementType.CARD_CVC to FieldStyles(container = ContainerStyle(borderColor = grey))),
        )
        assertEquals(
            mapOf(
                "colors" to mapOf(
                    "light" to mapOf("primary" to cssColor(blue), "componentText" to cssColor(ink)),
                    "dark" to mapOf("componentText" to cssColor(grey)),
                ),
                "shapes" to mapOf("borderRadius" to 8f, "inputHeight" to 44f),
                "font" to mapOf("family" to "font_7"),
                "labels" to "floating",
                "fields" to mapOf("cardCvc" to mapOf("container" to mapOf("borderColor" to cssColor(grey)))),
            ),
            appearance.toWire(fonts),
        )
        assertEquals(emptyMap<String, Any>(), CardForm.Appearance().toWire(fonts))
    }

    @Test
    fun `every color has its bundle name`() {
        val all = CardForm.Colors(
            primary = 1, component = 2, componentBorder = 3, onComponent = 4, placeholderText = 5, error = 6,
        )
        assertEquals(
            mapOf(
                "primary" to cssColor(1),
                "componentBackground" to cssColor(2),
                "componentBorder" to cssColor(3),
                "componentText" to cssColor(4),
                "placeholderText" to cssColor(5),
                "error" to cssColor(6),
            ),
            all.toWire(),
        )
    }

    @Test
    fun `the form's appearance wins over the session's, value by value`() {
        val session = CardForm.Appearance(
            colorsLight = CardForm.Colors(primary = blue),
            shapes = CardForm.Shapes(cornerRadiusDp = 4f),
            labels = CardFieldOptions.LabelBehavior.ABOVE,
            container = ContainerStyle(borderWidth = 1f, borderColor = grey),
            fields = mapOf(CardElementType.CARD_NUMBER to FieldStyles(input = InputStyle(textSize = 14f))),
        )
        val form = CardForm.Appearance(
            shapes = CardForm.Shapes(cornerRadiusDp = 12f),
            container = ContainerStyle(borderColor = ink),
            fields = mapOf(CardElementType.CARD_NUMBER to FieldStyles(input = InputStyle(textColor = ink))),
        )
        assertEquals(
            mapOf(
                "colors" to mapOf("light" to mapOf("primary" to cssColor(blue))),
                "shapes" to mapOf("borderRadius" to 12f),
                "labels" to "above",
                "container" to mapOf("borderColor" to cssColor(ink), "borderWidth" to 1f),
                "fields" to mapOf("cardNumber" to mapOf("input" to mapOf("color" to cssColor(ink), "fontSize" to 14f))),
            ),
            session.toWire(fonts).overlaid(form.toWire(fonts)),
        )
    }

    @Test
    fun `field options carry cardBrandIcon and savedCard in options, styles beside them`() {
        val options = CardFieldOptions(
            placeholder = "CVC",
            labelBehavior = CardFieldOptions.LabelBehavior.NEVER,
            errorDisplay = CardFieldOptions.ErrorDisplay.COLOR_ONLY,
            unstyled = false,
            cvcIcon = CardFieldOptions.CvcIcon.STANDARD,
            cardBrandIcon = CardFieldOptions.CardBrandIcon.HIDE_GENERIC,
            savedCard = SavedCard(paymentMethodToken = "token_1", cardNetwork = "Visa"),
            styles = FieldStyles(input = InputStyle(textSize = 16f, fontResId = 3)),
        )
        assertEquals(
            mapOf(
                "placeholder" to "CVC",
                "labelBehavior" to "never",
                "errorDisplay" to "colorOnly",
                "unstyled" to false,
                "cvcIcon" to "default",
                "options" to mapOf(
                    "cardBrandIcon" to "hideGeneric",
                    "savedCard" to mapOf(
                        "paymentMethodToken" to "token_1",
                        "paymentMethodData" to mapOf("card" to mapOf("cardNetwork" to "Visa")),
                    ),
                ),
                "styles" to mapOf("input" to mapOf("fontSize" to 16f, "fontFamily" to "font_3")),
            ),
            options.toWire(fonts),
        )
        assertEquals(emptyMap<String, Any>(), CardFieldOptions().toWire(fonts))
    }

    @Test
    fun `an update keeps what it leaves null`() {
        val current = CardFieldOptions(
            placeholder = "CVC",
            unstyled = true,
            styles = FieldStyles(container = ContainerStyle(borderWidth = 1f)),
        )
        val update = CardFieldOptions(
            savedCard = SavedCard("token_2"),
            styles = FieldStyles(container = ContainerStyle(borderColor = grey)),
        )
        assertEquals(
            mapOf(
                "placeholder" to "CVC",
                "unstyled" to true,
                "options" to mapOf("savedCard" to mapOf("paymentMethodToken" to "token_2")),
                "styles" to mapOf("container" to mapOf("borderWidth" to 1f, "borderColor" to cssColor(grey))),
            ),
            current.toWire(fonts).overlaid(update.toWire(fonts)),
        )
    }

    @Test
    fun `vault details are the bundle's VaultDetails`() {
        assertEquals(
            mapOf("vaultType" to "hyperswitch", "vaultData" to mapOf("sdkAuthorization" to "auth_1")),
            VaultDetails.Hyperswitch("auth_1").toWire(),
        )
        assertEquals(
            mapOf("vaultType" to "hyperswitch", "vaultData" to mapOf("sdkAuthorization" to "auth_1", "environment" to "SANDBOX")),
            VaultDetails.Hyperswitch("auth_1", HyperswitchEnvironment.SANDBOX).toWire(),
        )
        assertEquals(
            mapOf(
                "vaultType" to "vgs",
                "vaultData" to mapOf("vaultId" to "tnt1", "environment" to "sandbox", "routeId" to "r1", "cname" to "c1"),
            ),
            VaultDetails.Vgs("tnt1", "sandbox", "r1", "c1").toWire(),
        )
    }

    @Test
    fun `credentials stay out of toString`() {
        assertFalse(VaultDetails.Hyperswitch("auth_secret").toString().contains("auth_secret"))
        assertFalse(SavedCard("token_secret", "Visa").toString().contains("token_secret"))
        assertFalse(CardFieldOptions(savedCard = SavedCard("token_secret")).toString().contains("token_secret"))
        assertTrue(SavedCard("token_secret", "Visa").toString().contains("Visa"))
    }

    @Test
    fun `a number that is not finite is left out of a field's props`() {
        val wire = CardFieldOptions(
            placeholder = "CVC",
            styles = FieldStyles(
                container = ContainerStyle(borderWidth = Float.NaN, borderRadius = 4f),
                input = InputStyle(textSize = Float.POSITIVE_INFINITY),
            ),
        ).toWire(fonts)
        assertEquals(mapOf("container" to mapOf("borderRadius" to 4f)), wire["styles"])
        assertEquals("CVC", wire["placeholder"])
    }

    @Test
    fun `provider data keeps its nesting`() {
        val data = providerDataOf(
            mapOf("routeId" to "r_1", "list" to listOf(1, mapOf("a" to arrayOf("b"))), "nested" to mapOf("x" to null))
        )
        assertEquals(
            mapOf("routeId" to "r_1", "list" to listOf(1, mapOf("a" to listOf("b"))), "nested" to mapOf("x" to null)),
            data,
        )
    }

    @Test
    fun `provider data JSON cannot hold is refused, wherever it sits`() {
        val refused = listOf(
            mapOf("amount" to Double.NaN),
            mapOf("nested" to mapOf("limit" to Double.POSITIVE_INFINITY)),
            mapOf("list" to listOf(1, Float.NEGATIVE_INFINITY)),
            mapOf("when" to java.util.Date(0)),
        )
        refused.forEach { data ->
            assertThrows(IllegalArgumentException::class.java) { providerDataOf(data) }
        }
        assertEquals(mapOf("amount" to 1.5, "count" to 2L), providerDataOf(mapOf("amount" to 1.5, "count" to 2L)))
    }
}

class TokenizeResultTest {

    @Test
    fun `a success carries tokens, raw, the saved card and the card details`() {
        val result = tokenizeResultOf(
            mapOf(
                "status" to "success",
                "vaultType" to "hyperswitch",
                "data" to mapOf(
                    "tokens" to mapOf("payment_method_token" to "pmt_1"),
                    "raw" to mapOf("id" to "x"),
                    "savedCard" to mapOf(
                        "paymentMethodToken" to "saved_1",
                        "paymentMethodData" to mapOf("card" to mapOf("cardNetwork" to "Visa")),
                    ),
                ),
                "card" to mapOf("last4" to "4242", "brand" to "Visa"),
            )
        )
        val card = (result as TokenizeResult.Success).card
        assertEquals("pmt_1", card.paymentMethodToken)
        assertEquals(mapOf("id" to "x"), card.raw)
        assertEquals(SavedCard("saved_1", "Visa"), card.savedCard)
        assertEquals("4242", card.card?.last4)
    }

    @Test
    fun `a refusal keeps the vault's kind and code`() {
        val result = tokenizeResultOf(
            mapOf(
                "status" to "error",
                "error" to mapOf("type" to "api_error", "code" to "session_consumed", "message" to "used"),
            )
        )
        assertEquals(
            TokenizeError(TokenizeError.Kind.API, "session_consumed", "used"),
            (result as TokenizeResult.Failure).error,
        )
        val validation = tokenizeResultOf(
            mapOf(
                "status" to "validation_error",
                "error" to mapOf("type" to "validation_error", "code" to "validation_error", "message" to "bad"),
            )
        )
        assertEquals(TokenizeError.Kind.VALIDATION, (validation as TokenizeResult.Failure).error.kind)
    }

    @Test
    fun `an answer with no result in it is a tokenization failure`() {
        val result = tokenizeResultOf(emptyMap<String, Any?>())
        assertEquals(
            TokenizeError(TokenizeError.Kind.API, "tokenization_failed", "The card could not be tokenized."),
            (result as TokenizeResult.Failure).error,
        )
    }

    @Test
    fun `the form's card details include the completeness flags`() {
        val state = CardFormState.from(
            mapOf(
                "complete" to true,
                "valid" to true,
                "payload" to mapOf(
                    "last4" to "4242",
                    "formattedExpiry" to "12 / 30",
                    "isCardNumberComplete" to true,
                    "isCvcComplete" to true,
                    "isExpiryComplete" to true,
                    "isCardNumberValid" to true,
                    "isExpiryValid" to false,
                ),
                "fields" to emptyMap<String, Any>(),
            )
        )
        assertEquals("12 / 30", state.card.formattedExpiry)
        assertTrue(state.card.isCardNumberComplete && state.card.isCvcComplete && state.card.isExpiryComplete)
        assertTrue(state.card.isCardNumberValid)
        assertFalse(state.card.isExpiryValid)
        assertNull(CardDetails.from(emptyMap<String, Any>()).formattedExpiry)
    }
}

class TokenizedCardTest {

    @Test
    fun `logging a result shows neither the tokens nor the vault's response`() {
        val card = TokenizedCard(
            vaultType = "hyperswitch",
            tokens = mapOf("payment_method_token" to "token_secret_1"),
            raw = mapOf("payment_method_token" to "token_secret_1"),
            savedCard = SavedCard("token_secret_2", "Visa"),
        )
        val logged = TokenizeResult.Success(card).toString()
        assertFalse(logged, logged.contains("token_secret"))
        assertTrue(logged, logged.contains("payment_method_token=***"))
        assertEquals("token_secret_1", card.paymentMethodToken)
    }
}

/** The layout attributes name enum values by number; these must stay in the Kotlin enums' order. */
class LayoutAttributesTest {

    private val attrs = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(java.io.File("src/main/res/values/attrs.xml"))

    private fun enumOf(attr: String): Map<Int, String> {
        val nodes = attrs.getElementsByTagName("attr")
        val found = (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .first { it.getAttribute("name") == attr }
        val values = found.getElementsByTagName("enum")
        return (0 until values.length).associate {
            val value = values.item(it) as org.w3c.dom.Element
            value.getAttribute("value").toInt() to value.getAttribute("name")
        }
    }

    private fun assertInStep(attr: String, wires: List<String>) =
        assertEquals(attr, wires.withIndex().associate { it.index to it.value }, enumOf(attr))

    @Test
    fun `each XML enum value reads as the Kotlin value of the same name`() {
        assertInStep("elementType", CardElementType.entries.map { it.wire })
        assertInStep("fieldLabelBehavior", CardFieldOptions.LabelBehavior.entries.map { it.wire })
        assertInStep("errorDisplay", CardFieldOptions.ErrorDisplay.entries.map { it.wire })
        assertInStep("cardBrandIcon", CardFieldOptions.CardBrandIcon.entries.map { it.wire })
    }
}
