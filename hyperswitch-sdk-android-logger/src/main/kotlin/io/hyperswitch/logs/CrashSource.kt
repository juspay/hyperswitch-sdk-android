package io.hyperswitch.logs

internal enum class CrashSource(val label: String, val subcategory: String) {
    SDK("sdk", "sdk_crash"),
    POSSIBLE_SDK("possible_sdk", "possible_sdk_crash"),
    HOST_APP("host_app", "host_app_crash");

    companion object {
        private val sdkPackages = listOf(
            "io.hyperswitch.",
            "com.reactnativehyperswitch",
            "com.juspaytech.reactnativehyperswitch",
        )

        // The host app may use these libraries too.
        private val sharedLibraryPackages = listOf(
            "com.netcetera.",
            "com.paypal.",
            "com.proyecto26.inappbrowser.",
            "com.facebook.react.",
            "com.facebook.soloader.",
            "org.chromium.",
            "android.webkit.",
        )

        private val platformPackages = listOf(
            "java.", "javax.", "jdk.", "sun.", "kotlin.", "kotlinx.",
            "android.", "androidx.", "com.android.", "dalvik.", "libcore.", "org.json.",
        )

        fun of(throwable: Throwable): CrashSource {
            val causes = throwable.causeChain()
            val classNames = causes.flatMap { cause -> cause.stackTrace.map { it.className } }
            val throwingClass = causes.last().stackTrace
                .map { it.className }
                .firstOrNull { !it.startsWithAny(platformPackages) }

            return when {
                throwingClass != null && throwingClass.startsWithAny(sdkPackages) -> SDK
                classNames.any { it.startsWithAny(sdkPackages + sharedLibraryPackages) } -> POSSIBLE_SDK
                else -> HOST_APP
            }
        }

        private fun String.startsWithAny(prefixes: List<String>) = prefixes.any { startsWith(it) }
    }
}
