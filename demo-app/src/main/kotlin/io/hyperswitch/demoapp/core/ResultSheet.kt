package io.hyperswitch.demoapp.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import io.hyperswitch.demoapp.R
import io.hyperswitch.paymentsheet.PaymentResult

class ResultSheet private constructor(
    private val context: Context,
    private val outcome: Outcome,
) {

    enum class Outcome { Success, Neutral, Failure }

    data class Action(val label: CharSequence, val onClick: () -> Unit)

    fun show(
        title: CharSequence,
        message: CharSequence,
        details: CharSequence,
        amount: Money? = null,
        action: Action? = null,
    ) {
        val dialog = BottomSheetDialog(context)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_result, null)

        val (container, onContainer, icon) = style()
        view.findViewById<View>(R.id.iconContainer).backgroundTintList = ColorStateList.valueOf(container)
        view.findViewById<ImageView>(R.id.icon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(onContainer)
        }
        view.findViewById<TextView>(R.id.title).text = title
        view.findViewById<TextView>(R.id.message).apply {
            text = message
            isVisible = message.isNotBlank()
        }
        view.findViewById<TextView>(R.id.amount).apply {
            isVisible = amount != null
            text = amount?.format()
        }
        view.findViewById<TextView>(R.id.raw).text = details

        view.findViewById<Button>(R.id.copy).apply {
            setOnClickListener {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText(title, details))
                text = context.getString(R.string.copied)
            }
        }
        view.findViewById<Button>(R.id.primary).apply {
            text = action?.label ?: context.getString(R.string.done)
            setOnClickListener {
                dialog.dismiss()
                action?.onClick?.invoke()
            }
        }

        dialog.setContentView(view)
        dialog.show()
    }

    private fun style(): Triple<Int, Int, Int> = when (outcome) {
        Outcome.Success -> Triple(
            ContextCompat.getColor(context, R.color.hs_success_container),
            ContextCompat.getColor(context, R.color.hs_on_success_container),
            R.drawable.ic_check_circle,
        )
        Outcome.Neutral -> Triple(
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerHighest, 0),
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0),
            R.drawable.ic_cancel,
        )
        Outcome.Failure -> Triple(
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorErrorContainer, 0),
            MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnErrorContainer, 0),
            R.drawable.ic_error,
        )
    }

    companion object {

        fun of(context: Context, outcome: Outcome) = ResultSheet(context, outcome)

        fun forPayment(context: Context, result: PaymentResult, amount: Money?, onNewPayment: () -> Unit) {
            when (result) {
                is PaymentResult.Completed -> of(context, Outcome.Success).show(
                    title = context.getString(R.string.result_completed),
                    message = result.data,
                    details = "status: completed\ndata: ${result.data}",
                    amount = amount,
                    action = Action(context.getString(R.string.new_payment), onNewPayment),
                )
                is PaymentResult.Canceled -> of(context, Outcome.Neutral).show(
                    title = context.getString(R.string.result_canceled),
                    message = "",
                    details = "status: canceled\ndata: ${result.data}",
                )
                is PaymentResult.Failed -> of(context, Outcome.Failure).show(
                    title = context.getString(R.string.result_failed),
                    message = result.throwable.message.orEmpty(),
                    details = buildString {
                        append("status: failed\nmessage: ${result.throwable.message}")
                        result.throwable.cause?.message?.let { append("\ncode: $it") }
                    },
                )
            }
        }
    }
}
