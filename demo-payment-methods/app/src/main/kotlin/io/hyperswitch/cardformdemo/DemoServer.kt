package io.hyperswitch.cardformdemo

import android.os.SystemClock
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** One call to the demo server. `status` is null when the server did not answer, `body` when it sent no JSON. */
class ServerCall(val method: String, val url: String, val status: Int?, val durationMs: Long, val body: JSONObject?) {
    val isOk get() = status == HttpURLConnection.HTTP_OK && body != null
}

/** The merchant server from section 1 of the guide, see `server/server.js`. */
object DemoServer {

    // The device's localhost reaches your machine through `adb reverse tcp:5390 tcp:5390`.
    private const val BASE_URL = "http://localhost:5390"

    suspend fun call(method: String, route: String): ServerCall = withContext(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        var status: Int? = null
        var body: JSONObject? = null
        val connection = URL(BASE_URL + route).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            body = stream?.bufferedReader()?.use { JSONObject(it.readText()) }
        } catch (_: IOException) {
            // No answer: status stays null.
        } catch (_: JSONException) {
            // Not JSON: body stays null.
        } finally {
            connection.disconnect()
        }
        ServerCall(method, BASE_URL + route, status, SystemClock.elapsedRealtime() - start, body)
    }
}
