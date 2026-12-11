package io.hyperswitch.demoapp.core

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.isVisible
import com.google.android.material.divider.MaterialDivider
import io.hyperswitch.demoapp.R

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun ViewGroup.inflate(layout: Int): View = LayoutInflater.from(context).inflate(layout, this, false)

fun LinearLayout.sectionHeader(text: CharSequence): TextView =
    (inflate(R.layout.item_section_header) as TextView).also {
        it.text = text
        addView(it)
    }

fun LinearLayout.rowGroup(): LinearLayout {
    val card = inflate(R.layout.item_row_group)
    addView(card)
    return card.findViewById(R.id.rows)
}

class Row(val view: View) {
    private val title: TextView = view.findViewById(R.id.title)
    private val summary: TextView = view.findViewById(R.id.summary)
    private val trailing: TextView = view.findViewById(R.id.trailing)
    private val icon: ImageView = view.findViewById(R.id.icon)
    private val chevron: View = view.findViewById(R.id.chevron)

    fun bind(
        title: CharSequence,
        summary: CharSequence?,
        @DrawableRes icon: Int,
        trailing: CharSequence? = null,
        onClick: (() -> Unit)? = null,
    ): Row = apply {
        this.title.text = title
        this.summary.text = summary
        this.summary.isVisible = !summary.isNullOrEmpty()
        this.icon.setImageResource(icon)
        this.trailing.text = trailing
        this.trailing.isVisible = !trailing.isNullOrEmpty()
        chevron.isVisible = onClick != null
        view.isClickable = onClick != null
        view.isFocusable = onClick != null
        view.setOnClickListener(onClick?.let { { _: View -> it() } })
    }
}

fun LinearLayout.row(): Row {
    if (childCount > 0) {
        addView(MaterialDivider(context).apply {
            dividerInsetStart = resources.getDimensionPixelSize(R.dimen.row_divider_inset)
        })
    }
    return Row(inflate(R.layout.item_row)).also { addView(it.view) }
}

fun LinearLayout.keyValue(key: CharSequence, value: CharSequence): TextView {
    val view = inflate(R.layout.item_key_value)
    view.findViewById<TextView>(R.id.key).text = key
    addView(view)
    return view.findViewById<TextView>(R.id.value).also { it.text = value }
}
