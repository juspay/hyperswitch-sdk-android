package io.hyperswitch.demoapp.core

import android.content.res.ColorStateList
import android.util.Patterns
import android.view.LayoutInflater
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.hyperswitch.demoapp.R
import kotlinx.coroutines.launch

class DeveloperSettingsSheet(
    private val activity: AppCompatActivity,
    private val server: DemoServer,
    private val onSaved: () -> Unit,
) {

    fun show() {
        val dialog = BottomSheetDialog(activity)
        val view = LayoutInflater.from(activity).inflate(R.layout.sheet_settings, null)
        val layout = view.findViewById<TextInputLayout>(R.id.serverUrlLayout)
        val input = view.findViewById<TextInputEditText>(R.id.serverUrl)
        val connection = view.findViewById<TextView>(R.id.connection)
        val test = view.findViewById<Button>(R.id.test)

        input.setText(server.baseUrl)
        input.doAfterTextChanged {
            layout.error = null
            connection.isVisible = false
        }

        fun validUrl(): String? {
            val url = input.text?.toString()?.trim().orEmpty().trimEnd('/')
            val valid = (url.startsWith("http://") || url.startsWith("https://")) &&
                Patterns.WEB_URL.matcher(url).matches()
            layout.error = if (valid) null else activity.getString(R.string.settings_invalid_url)
            return url.takeIf { valid }
        }

        test.setOnClickListener {
            val url = validUrl() ?: return@setOnClickListener
            test.isEnabled = false
            activity.lifecycleScope.launch {
                connection.showConnection(server.isReachable(url))
                test.isEnabled = true
            }
        }

        view.findViewById<Button>(R.id.save).setOnClickListener {
            val url = validUrl() ?: return@setOnClickListener
            server.baseUrl = url
            dialog.dismiss()
            onSaved()
        }

        dialog.setContentView(view)
        dialog.show()
    }

    private fun TextView.showConnection(reachable: Boolean) {
        val color = if (reachable) {
            ContextCompat.getColor(context, R.color.hs_success)
        } else {
            MaterialColors.getColor(this, com.google.android.material.R.attr.colorError)
        }
        text = context.getString(if (reachable) R.string.settings_reachable else R.string.settings_unreachable)
        setTextColor(color)
        setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (reachable) R.drawable.ic_check_circle else R.drawable.ic_error, 0, 0, 0,
        )
        TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(color))
        isVisible = true
    }
}
