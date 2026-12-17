package it.pagopa.ecommerce.payment.methods.utils

import it.pagopa.ecommerce.commons.client.NpgClient as CommonsNpgClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PaymentMethodNamesTest {

    /**
     * Every commons payment method that has a methodTypeCode must be covered by the local map and
     * resolve to the same name. When a new payment method is added in commons (and picked up by a
     * dependency bump) this test fails until PaymentMethodNames is updated.
     */
    @Test
    fun `local map covers every commons payment method with a methodTypeCode`() {
        val commonsMethodsWithCode =
            CommonsNpgClient.PaymentMethod.entries.filter { it.methodTypeCode != null }

        commonsMethodsWithCode.forEach {
            assertEquals(
                it.name,
                PaymentMethodNames.PAYMENT_TYPE_CODE_TO_NAME[it.methodTypeCode],
                "Commons payment method ${it.name} (${it.methodTypeCode}) is missing or " +
                    "mismatched in PaymentMethodNames.PAYMENT_TYPE_CODE_TO_NAME",
            )
        }
    }

    /**
     * Every entry of the local map must exist in commons with the same name, so that entries
     * removed or renamed in commons are not left behind in the handler.
     */
    @Test
    fun `local map has no entry that does not exist in commons`() {
        PaymentMethodNames.PAYMENT_TYPE_CODE_TO_NAME.forEach { (code, name) ->
            val commonsMethod =
                runCatching { CommonsNpgClient.PaymentMethod.fromMethodTypeCode(code) }
                    .getOrElse {
                        throw AssertionError(
                            "PaymentMethodNames entry '$code' -> '$name' does not exist in commons",
                            it,
                        )
                    }
            assertEquals(
                commonsMethod.name,
                name,
                "PaymentMethodNames entry '$code' has name '$name' but commons has " +
                    "'${commonsMethod.name}'",
            )
        }
    }

    @Test
    fun `should resolve the name from the payment type code`() {
        assertEquals("CARDS", PaymentMethodNames.resolve("CP", "Carte"))
        assertEquals("PAYPAL", PaymentMethodNames.resolve("PPAL", "PayPal"))
        assertEquals("MYBANK", PaymentMethodNames.resolve("MYBK", "MyBank"))
        assertEquals("GOOGLEPAY", PaymentMethodNames.resolve("GOOG", "Google Pay"))
        assertEquals("APPLEPAY", PaymentMethodNames.resolve("APPL", "Apple Pay"))
        assertEquals("BANCOMATPAY", PaymentMethodNames.resolve("BPAY", "Bancomat Pay"))
        assertEquals("SATISPAY", PaymentMethodNames.resolve("SATY", "Satispay"))
    }

    @Test
    fun `should fall back to the localized name when the payment type code is unknown`() {
        assertEquals("Carte", PaymentMethodNames.resolve("UNKNOWN", "Carte"))
    }

    @Test
    fun `should match the payment type code case sensitively as commons does`() {
        assertEquals("Carte", PaymentMethodNames.resolve("cp", "Carte"))
    }

    @Test
    fun `should fall back to the localized name when the payment type code is null`() {
        assertEquals("Carte", PaymentMethodNames.resolve(null, "Carte"))
    }

    @Test
    fun `should return null when both payment type code and localized name are missing`() {
        assertNull(PaymentMethodNames.resolve(null, null))
        assertNull(PaymentMethodNames.resolve("UNKNOWN", null))
    }
}
