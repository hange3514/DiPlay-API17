package local.headunit.diplay

/** A conclusion about one attachment's host transport, following two parsed service refusals. */
internal object WiredHostCompatibility {
    const val USB_STALL = -32

    fun confirmedRefusal(
        stalledAfterTrustOnStableEnumeration: Boolean,
        hasFullCarPlayConfiguration: Boolean,
        configurationBefore: Int,
        configurationAfter: Int,
    ): Boolean = stalledAfterTrustOnStableEnumeration && !hasFullCarPlayConfiguration &&
        configurationBefore == configurationAfter
}
