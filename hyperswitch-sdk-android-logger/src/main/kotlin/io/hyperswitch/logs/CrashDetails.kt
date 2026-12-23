package io.hyperswitch.logs

private const val MAX_CAUSES = 10
private const val MAX_FRAMES_PER_CAUSE = 40
private const val MAX_STACK_TRACE_LENGTH = 10_000
private const val MAX_RAW_MESSAGE_LENGTH = 4_000
private const val MAX_MESSAGE_LENGTH = 500

/** JSON bodies, URL queries, client secrets, card-length numbers and emails. */
private val sensitiveText = Regex(
    """\{[\s\S]*|\?\S+|\w+_secret_\w+|\d(?:[ -]?\d){11,18}|[\w.+-]+@[\w.-]+"""
)

/** The throwable followed by its causes; the last one is the root cause. */
internal fun Throwable.causeChain(): List<Throwable> =
    generateSequence(this) { it.cause }.take(MAX_CAUSES).toList()

/** Class names and frames only: exception messages are left out. */
internal fun Throwable.stackTraceWithoutMessages(): String =
    causeChain().joinToString("\nCaused by: ") { cause ->
        val frames = cause.stackTrace.take(MAX_FRAMES_PER_CAUSE)
        (listOf(cause.javaClass.name) + frames.map { "  at $it" }).joinToString("\n")
    }.take(MAX_STACK_TRACE_LENGTH)

internal fun Throwable.describeWithSafeMessage(): String {
    val safeMessage = message
        ?.take(MAX_RAW_MESSAGE_LENGTH)
        ?.replace(sensitiveText, "[removed]")
        ?.take(MAX_MESSAGE_LENGTH)
    return listOfNotNull(javaClass.name, safeMessage).joinToString(": ")
}
