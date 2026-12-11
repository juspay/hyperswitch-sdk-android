package io.hyperswitch.demoapp.flows.paymentmethodmanagement

import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.textview.MaterialTextView
import io.hyperswitch.demoapp.R
import io.hyperswitch.demoapp.buildDemoConfiguration
import io.hyperswitch.demoapp.core.dp

class PmmSheetActivity : PmmFlowActivity() {

    override val flowTitle = R.string.flow_pmm_sheet

    private lateinit var open: MaterialButton

    override fun onFlowCreated() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(text(R.string.pmm_sheet_body, R.style.TextAppearance_Demo_BodyLarge, com.google.android.material.R.attr.colorOnSurface))
            addView(text(R.string.pmm_session, R.style.TextAppearance_Demo_BodySmall, com.google.android.material.R.attr.colorOnSurfaceVariant).apply {
                setPadding(0, dp(12), 0, 0)
            })
        }
        content.addView(MaterialCardView(this).apply { addView(body) }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(16); marginEnd = dp(16); topMargin = dp(8) })

        open = primaryButton(getString(R.string.pmm_sheet_open)) { present() }
        open.isEnabled = true
    }

    private fun present() {
        open.isEnabled = false
        task(onError = ::present) {
            try {
                // PM-session sdkAuthorizations are short-lived (~15 min) — refetch a fresh
                // session on every launch instead of reusing the one created at app start,
                // otherwise `list-payment-methods` 401s and the sheet shows an error state.
                createManagement().presentSheet(buildDemoConfiguration(), ::showManagementResult)
            } finally {
                open.isEnabled = true
            }
        }
    }

    private fun text(text: Int, appearance: Int, color: Int): TextView = MaterialTextView(this).apply {
        setText(text)
        TextViewCompat.setTextAppearance(this, appearance)
        setTextColor(MaterialColors.getColor(this, color))
    }
}
