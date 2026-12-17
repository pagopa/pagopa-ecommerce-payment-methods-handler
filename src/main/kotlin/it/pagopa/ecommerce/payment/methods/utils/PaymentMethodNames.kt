package it.pagopa.ecommerce.payment.methods.utils

/**
 * Resolves the payment method name returned by the calculateFees API.
 *
 * [PAYMENT_TYPE_CODE_TO_NAME] is a local copy of the `NpgClient.PaymentMethod` enum of
 * pagopa-ecommerce-commons: it maps every payment type code (`methodTypeCode`) to the name of the
 * corresponding enum constant (`PaymentMethod.name()`), NOT to its `serviceName` (e.g. SATISPAY has
 * `serviceName` SATISPAY_DIRECT but name SATISPAY).
 *
 * Commons is deliberately not a runtime dependency of this service: it is only a test dependency
 * and `PaymentMethodNamesTest` fails whenever this map diverges from the one in commons, so a
 * Renovate bump of commons surfaces any needed update.
 */
object PaymentMethodNames {

    val PAYMENT_TYPE_CODE_TO_NAME: Map<String, String> =
        mapOf(
            "CP" to "CARDS",
            "PPAL" to "PAYPAL",
            "MYBK" to "MYBANK",
            "GOOG" to "GOOGLEPAY",
            "APPL" to "APPLEPAY",
            "BPAY" to "BANCOMATPAY",
            "SATY" to "SATISPAY",
        )

    /**
     * Returns the payment method name for the given AFM payment type code. When the code is null or
     * unknown it falls back to [localizedName] (the name localized from the AFM response). The
     * match is exact (case sensitive), as in commons `fromMethodTypeCode`.
     */
    fun resolve(paymentTypeCode: String?, localizedName: String?): String? =
        paymentTypeCode?.let { PAYMENT_TYPE_CODE_TO_NAME[it] } ?: localizedName
}
