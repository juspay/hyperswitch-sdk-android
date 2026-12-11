package io.hyperswitch.demoapp.core

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import io.hyperswitch.demoapp.R
import io.hyperswitch.model.CustomEndpointConfiguration
import io.hyperswitch.model.HyperswitchConfiguration
import io.hyperswitch.model.HyperswitchEnvironment
import io.hyperswitch.paymentsheet.PaymentResult
import io.hyperswitch.sdk.HyperInterface
import io.hyperswitch.sdk.Hyperswitch
import io.hyperswitch.sdk.HyperswitchInstance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

abstract class FlowActivity : AppCompatActivity(), HyperInterface {

    @get:StringRes
    protected abstract val flowTitle: Int

    protected val server by lazy { DemoServer(this) }

    protected lateinit var content: LinearLayout
        private set

    private lateinit var root: View
    private lateinit var scroll: NestedScrollView
    private lateinit var actions: LinearLayout
    private lateinit var progress: LinearProgressIndicator
    private var bottomInset = 0
    private var busyCount = 0

    protected abstract fun onFlowCreated()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_flow)

        root = findViewById(R.id.root)
        scroll = findViewById(R.id.scroll)
        content = findViewById(R.id.content)
        actions = findViewById(R.id.actions)
        progress = findViewById(R.id.progress)

        findViewById<CollapsingToolbarLayout>(R.id.collapsingToolbar).title = getString(flowTitle)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        val actionsPadding = actions.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            bottomInset = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            ).bottom
            actions.updatePadding(bottom = actionsPadding + bottomInset)
            syncScrollPadding()
            insets
        }
        actions.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) syncScrollPadding()
        }

        onFlowCreated()
    }

    private fun syncScrollPadding() {
        scroll.updatePadding(bottom = if (actions.isVisible) actions.height else bottomInset)
    }

    protected fun primaryButton(text: CharSequence, onClick: () -> Unit): MaterialButton =
        actionButton(MaterialButton(this), text, onClick)

    protected fun secondaryButton(text: CharSequence, onClick: () -> Unit): MaterialButton =
        actionButton(
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle),
            text,
            onClick,
        )

    private fun actionButton(button: MaterialButton, text: CharSequence, onClick: () -> Unit): MaterialButton {
        button.text = text
        button.isEnabled = false
        button.setOnClickListener { onClick() }
        actions.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        actions.isVisible = true
        actions.post { syncScrollPadding() }
        return button
    }

    protected fun task(
        showProgress: Boolean = true,
        onError: (() -> Unit)? = null,
        block: suspend () -> Unit,
    ): Job =
        lifecycleScope.launch {
            if (showProgress) setBusy(true)
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(e.message ?: e.javaClass.simpleName, onError)
            } finally {
                if (showProgress) setBusy(false)
            }
        }

    private fun setBusy(busy: Boolean) {
        busyCount = (busyCount + if (busy) 1 else -1).coerceAtLeast(0)
        if (busyCount > 0) progress.show() else progress.hide()
    }

    protected fun showError(message: CharSequence, retry: (() -> Unit)? = null) {
        Snackbar.make(root, message, if (retry != null) Snackbar.LENGTH_INDEFINITE else Snackbar.LENGTH_LONG).apply {
            if (actions.isVisible) anchorView = actions
            retry?.let { setAction(R.string.retry) { it() } }
        }.show()
    }

    protected fun showPaymentResult(result: PaymentResult, amount: Money?, onNewPayment: () -> Unit) {
        ResultSheet.forPayment(this, result, amount, onNewPayment)
    }

    protected fun hyperswitch(
        publishableKey: String,
        profileId: String?,
        commonEndpoint: String? = null,
    ): HyperswitchInstance = Hyperswitch.init(
        activity = this,
        config = configuration(publishableKey, profileId, commonEndpoint),
    )

    protected fun configuration(
        publishableKey: String,
        profileId: String?,
        commonEndpoint: String? = null,
    ) = HyperswitchConfiguration(
        publishableKey = publishableKey,
        profileId = profileId,
        environment = HyperswitchEnvironment.SANDBOX,
        customConfig = commonEndpoint?.let { CustomEndpointConfiguration(commonEndpoint = it) },
    )
}
