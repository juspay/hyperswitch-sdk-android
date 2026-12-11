package io.hyperswitch.click_to_pay.webview

import org.json.JSONObject

internal fun js(value: String?): String = if (value == null) "null" else JSONObject.quote(value)
