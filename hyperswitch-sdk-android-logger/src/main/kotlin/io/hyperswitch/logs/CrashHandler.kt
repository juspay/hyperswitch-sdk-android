package io.hyperswitch.logs

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Looper
import android.os.StatFs
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.TimeZone

private const val BYTES_PER_MB = 1024 * 1024

/** Logs a crash for the SDK, then always passes it on to the handler that was there before. */
class CrashHandler(
    private val context: Context,
    private val sdkVersion: String,
    private val sessionId: String = "",
) : Thread.UncaughtExceptionHandler {

    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    private val logFileManager = LogFileManager(context)

    @Volatile
    private var isActive = true

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            if (isActive && isFirstTimeSeen(throwable)) saveCrashLog(thread, throwable)
        } catch (_: Throwable) {
            // Logging must never replace the app's own crash.
        } finally {
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    /** Stops logging. A handler the app installed after this one stays in place. */
    fun uninstall() {
        isActive = false
        if (Thread.getDefaultUncaughtExceptionHandler() === this) {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    /** Written straight to the file: the process is about to end, so a network call may not finish. */
    private fun saveCrashLog(thread: Thread, throwable: Throwable) {
        val crashLog = HSLog.LogBuilder()
            .logType(LogType.ERROR)
            .category(LogCategory.USER_EVENT)
            .eventName(EventName.CRASH_EVENT)
            .value(JSONObject(crashReport(thread, throwable)).toString())
            .version(sdkVersion)
            .sessionId(sessionId)
            .appId(context.packageName)
            .build()
        logFileManager.addLog(HyperLogManager.getAllLogsAsString(crashLog))
    }

    private fun crashReport(thread: Thread, throwable: Throwable): Map<String, Any> {
        val source = CrashSource.of(throwable)
        val report = mapOf(
            "label" to "crash_detected",
            "category" to "crash",
            "subcategory" to source.subcategory,
            "crash_source" to source.label,
            "crash_class" to throwable.javaClass.simpleName,
            "top_frame" to (throwable.stackTrace.firstOrNull()?.className ?: ""),
            "thread_name" to thread.name,
            "thread_id" to thread.id,
            "is_main_thread" to (thread == Looper.getMainLooper()?.thread),
            "sdk_version" to sdkVersion,
            "session_id" to sessionId,
            "timestamp_utc" to System.currentTimeMillis(),
            "timezone" to TimeZone.getDefault().id,
            "host_app" to hostAppInfo(),
            "device" to deviceInfo(),
            "memory" to memoryInfo(),
            "storage" to mapOf("free_storage_mb" to freeStorageInMb()),
        )
        return report + errorInfo(throwable, source)
    }

    /** Host app crashes are the merchant's data, so only the exception's class is logged. */
    private fun errorInfo(throwable: Throwable, source: CrashSource): Map<String, Any> {
        val rootCause = throwable.causeChain().last()
        if (source == CrashSource.HOST_APP) {
            return mapOf(
                "value" to throwable.javaClass.name,
                "root_cause" to rootCause.javaClass.name,
            )
        }
        return mapOf(
            "value" to throwable.describeWithSafeMessage(),
            "root_cause" to rootCause.describeWithSafeMessage(),
            "stack_trace" to throwable.stackTraceWithoutMessages(),
        )
    }

    private fun hostAppInfo(): Map<String, Any> {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        return mapOf(
            "package_name" to context.packageName,
            "version_name" to (versionName ?: "unknown"),
        )
    }

    private fun deviceInfo(): Map<String, Any?> = mapOf(
        "device_model" to Build.MODEL,
        "device_manufacturer" to Build.MANUFACTURER,
        "os_version" to Build.VERSION.RELEASE,
        "api_level" to Build.VERSION.SDK_INT,
        "device_arch" to (System.getProperty("os.arch") ?: "unknown"),
    )

    private fun memoryInfo(): Map<String, Any> {
        val deviceMemory = ActivityManager.MemoryInfo()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        activityManager?.getMemoryInfo(deviceMemory)

        val runtime = Runtime.getRuntime()
        val usedHeap = runtime.totalMemory() - runtime.freeMemory()
        return mapOf(
            "available_ram_mb" to deviceMemory.availMem / BYTES_PER_MB,
            "total_ram_mb" to deviceMemory.totalMem / BYTES_PER_MB,
            "is_low_memory" to deviceMemory.lowMemory,
            "app_heap_used_mb" to usedHeap / BYTES_PER_MB,
            "app_heap_max_mb" to runtime.maxMemory() / BYTES_PER_MB,
        )
    }

    private fun freeStorageInMb(): Long = runCatching {
        StatFs(Environment.getDataDirectory().path).availableBytes / BYTES_PER_MB
    }.getOrDefault(-1L)

    companion object {
        private var lastSeenCrash = WeakReference<Throwable>(null)

        /** Makes a new handler the app's default. Keep it to [uninstall] later. */
        @JvmStatic
        @JvmOverloads
        fun install(context: Context, sdkVersion: String, sessionId: String = ""): CrashHandler =
            CrashHandler(context, sdkVersion, sessionId).also {
                Thread.setDefaultUncaughtExceptionHandler(it)
            }

        /** Several SDK modules can each have a handler; one crash is logged once. */
        @Synchronized
        private fun isFirstTimeSeen(throwable: Throwable): Boolean {
            if (lastSeenCrash.get() === throwable) return false
            lastSeenCrash = WeakReference(throwable)
            return true
        }
    }
}
