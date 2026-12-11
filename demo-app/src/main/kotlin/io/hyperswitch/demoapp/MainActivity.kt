package io.hyperswitch.demoapp

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import io.hyperswitch.demoapp.core.DemoServer
import io.hyperswitch.demoapp.core.DeveloperSettingsSheet
import io.hyperswitch.demoapp.core.row
import io.hyperswitch.demoapp.core.rowGroup
import io.hyperswitch.demoapp.core.sectionHeader
import io.hyperswitch.demoapp.flows.paymentmethods.CardFormActivity
import io.hyperswitch.demoapp.flows.payments.HeadlessActivity
import io.hyperswitch.demoapp.flows.payments.PaymentSheetActivity
import io.hyperswitch.demoapp.flows.payments.PaymentWidgetActivity
import io.hyperswitch.demoapp.flows.paymentmethodmanagement.PmmSheetActivity
import io.hyperswitch.demoapp.flows.paymentmethodmanagement.PmmWidgetActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private class Flow(
        @StringRes val title: Int,
        @StringRes val summary: Int,
        @DrawableRes val icon: Int,
        val screen: Class<out Activity>,
    )

    private class Section(@StringRes val title: Int, val flows: List<Flow>)

    private val sections = listOf(
        Section(
            R.string.section_payments,
            listOf(
                Flow(R.string.flow_sheet, R.string.flow_sheet_summary, R.drawable.ic_shopping_bag, PaymentSheetActivity::class.java),
                Flow(R.string.flow_widget, R.string.flow_widget_summary, R.drawable.ic_dashboard_customize, PaymentWidgetActivity::class.java),
                Flow(R.string.flow_headless, R.string.flow_headless_summary, R.drawable.ic_bolt, HeadlessActivity::class.java),
            ),
        ),
        Section(
            R.string.section_payment_methods,
            listOf(
                Flow(R.string.flow_card_form, R.string.flow_card_form_summary, R.drawable.ic_add_card, CardFormActivity::class.java),
            ),
        ),
        Section(
            R.string.section_pmm,
            listOf(
                Flow(R.string.flow_pmm_sheet, R.string.flow_pmm_sheet_summary, R.drawable.ic_wallet, PmmSheetActivity::class.java),
                Flow(R.string.flow_pmm_widget, R.string.flow_pmm_widget_summary, R.drawable.ic_manage_accounts, PmmWidgetActivity::class.java),
            ),
        ),
    )

    private val server by lazy { DemoServer(this) }
    private lateinit var serverChip: Chip
    private var healthCheck: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)

        val scroll = findViewById<NestedScrollView>(R.id.scroll)
        val scrollPadding = scroll.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            view.updatePadding(bottom = scrollPadding + insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
            insets
        }

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener {
            openSettings()
            true
        }
        serverChip = findViewById(R.id.serverChip)
        serverChip.setOnClickListener { openSettings() }

        val content = findViewById<LinearLayout>(R.id.content)
        sections.forEach { section ->
            content.sectionHeader(getString(section.title))
            val group = content.rowGroup()
            section.flows.forEach { flow ->
                group.row().bind(
                    title = getString(flow.title),
                    summary = getString(flow.summary),
                    icon = flow.icon,
                ) { startActivity(Intent(this, flow.screen)) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        checkServer()
    }

    private fun openSettings() {
        DeveloperSettingsSheet(this, server, ::checkServer).show()
    }

    private fun checkServer() {
        val url = server.baseUrl
        val host = Uri.parse(url).authority ?: url
        healthCheck?.cancel()
        serverChip.text = getString(R.string.server_checking, host)
        serverChip.setChipIconResource(R.drawable.ic_dns)
        serverChip.chipIconTint = ColorStateList.valueOf(
            MaterialColors.getColor(serverChip, com.google.android.material.R.attr.colorOnSurfaceVariant)
        )
        healthCheck = lifecycleScope.launch {
            val reachable = server.isReachable(url)
            serverChip.text = getString(if (reachable) R.string.server_reachable else R.string.server_unreachable, host)
            serverChip.setChipIconResource(if (reachable) R.drawable.ic_check_circle else R.drawable.ic_error)
            serverChip.chipIconTint = ColorStateList.valueOf(
                if (reachable) {
                    ContextCompat.getColor(this@MainActivity, R.color.hs_success)
                } else {
                    MaterialColors.getColor(serverChip, com.google.android.material.R.attr.colorError)
                }
            )
        }
    }
}
