# HyperswitchInstance names the payment sheet's PaymentSession and Elements, which are in
# io.hyperswitch:hyperswitch-sdk-android. An app without the payment sheet does not have them,
# and never reaches them: PaymentsRuntime answers that the payment sheet is missing first.
-dontwarn io.hyperswitch.sdk.PaymentSession
-dontwarn io.hyperswitch.sdk.Elements
