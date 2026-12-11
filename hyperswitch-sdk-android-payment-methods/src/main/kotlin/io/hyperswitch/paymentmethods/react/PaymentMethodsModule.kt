package io.hyperswitch.paymentmethods.react

import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider
import io.hyperswitch.react.SurfaceOwners
import io.hyperswitch.react.codegen.NativeHyperPaymentMethodsSpec

/**
 * The contract with the Payment Methods bundle (`hosted/protocol.ts`). A form or a field is named
 * by its root tag, and a request is a change to its props that names a new `attempt`.
 */
internal object PaymentMethodsProtocol {
    const val VERSION = 2

    const val FORM_COMPONENT = "HyperPaymentMethodsForm"
    const val FIELD_COMPONENT = "HyperPaymentMethodsField"

    const val FORM_TYPE = "paymentMethodsForm"
    const val FIELD_TYPE = "paymentMethodsField"

    const val FIELD_READY = "PM_FIELD_READY"
    const val FIELD_CHANGE = "PM_FIELD_CHANGE"
    const val FIELD_FOCUS = "PM_FIELD_FOCUS"
    const val FIELD_BLUR = "PM_FIELD_BLUR"
    const val FIELD_LAYOUT = "PM_LAYOUT"
    const val FIELD_ERROR = "PM_FIELD_ERROR"

    const val FORM_READY = "PM_FORM_READY"
    const val FORM_CHANGE = "PM_FORM_CHANGE"
    const val FORM_ERROR = "PM_FORM_ERROR"
    const val TOKENIZE_RESULT = "PM_TOKENIZE_RESULT"
}

/** Receives what the bundle says about a Payment Methods root. */
internal fun interface PaymentMethodsEventTarget {
    fun onPaymentMethodsEvent(name: String, payload: Map<String, Any?>)
}

internal class PaymentMethodsModule(
    private val rct: ReactApplicationContext,
) : NativeHyperPaymentMethodsSpec(rct) {

    override fun emitFieldEvent(rootTag: Double, eventName: String, payload: ReadableMap) =
        deliver(rootTag, eventName, payload)

    override fun emitFormEvent(rootTag: Double, eventName: String, payload: ReadableMap) =
        deliver(rootTag, eventName, payload)

    /** Finds the event's form or field through its root view's owner. */
    private fun deliver(rootTag: Double, eventName: String, payload: ReadableMap) {
        val map = payload.toHashMap()
        SurfaceOwners.resolve(rct, rootTag.toInt()) { owner ->
            (owner as? PaymentMethodsEventTarget)?.onPaymentMethodsEvent(eventName, map)
        }
    }
}

/** The Payment Methods host's package. */
internal class PaymentMethodsPackage : BaseReactPackage() {

    override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
        if (name == NativeHyperPaymentMethodsSpec.NAME) PaymentMethodsModule(reactContext) else null

    override fun getReactModuleInfoProvider(): ReactModuleInfoProvider = ReactModuleInfoProvider {
        mapOf(
            NativeHyperPaymentMethodsSpec.NAME to ReactModuleInfo(
                NativeHyperPaymentMethodsSpec.NAME,
                NativeHyperPaymentMethodsSpec.NAME,
                canOverrideExistingModule = false,
                needsEagerInit = false,
                isCxxModule = false,
                isTurboModule = true,
            ),
        )
    }
}
