package com.relayx.app.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object DeveloperChecks {
    private val repo = Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}")
    private val tokenChars = Regex("[A-Za-z0-9_]{1,255}")
    private val botToken = Regex("[0-9]{1,20}:[A-Za-z0-9_-]{20,128}")
    enum class GitView(val path: String) { RUN("actions/runs?per_page=1"), DEPLOYMENT("deployments?per_page=1") }
    fun validRepo(value: String): Boolean = repo.matches(value) && value.substringAfter('/') !in setOf(".", "..")
    fun validGitToken(value: String): Boolean = value.isEmpty() || tokenChars.matches(value)
    fun validBot(value: String): Boolean = botToken.matches(value)
    fun gitUrl(name: String, view: GitView): URL {
        require(validRepo(name))
        return URL("https://api.github.com/repos/$name/${view.path}")
    }
    fun httpIssue(status: Int): String = when (status) {
        401 -> "Credential rejected."
        403 -> "Access denied or API rate limit reached."
        404 -> "Not found, or access is not permitted."
        429 -> "Rate limited. Wait before trying again."
        in 300..399 -> "Redirect declined. Enter the current repository name."
        else -> "Service returned HTTP $status."
    }
    internal fun bounded(input: InputStream, limit: Int = 256 * 1024): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw java.io.IOException("Response too large")
            out.write(buffer, 0, n)
        }
    }

    // Uses only fixed API origins, with automatic redirects and disk caching disabled.
    // Never surface exception messages or error bodies: bot API paths contain a credential.
    private suspend fun read(url: URL, bearer: String?, decode: (String) -> String): String = withContext(Dispatchers.IO) {
        var connection: HttpsURLConnection? = null
        try {
            connection = url.openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = 6_000
            connection.readTimeout = 8_000
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.setRequestProperty("User-Agent", "RelayX-Android")
            if (url.host == "api.github.com") {
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                if (!bearer.isNullOrEmpty()) connection.setRequestProperty("Authorization", "Bearer $bearer")
            }
            val status = connection.responseCode
            if (status != 200) httpIssue(status)
            else decode(connection.inputStream.use { bounded(it).toString(Charsets.UTF_8) })
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { "Could not read a valid response from the service." }
          finally { connection?.disconnect() }
    }
    private fun field(value: String) = value.filter { it.isLetterOrDigit() || it in " _.:/#-" }.take(72)
    suspend fun github(name: String, token: String, view: GitView): String {
        if (!validRepo(name) || !validGitToken(token)) return "Invalid repository or token format."
        return read(gitUrl(name, view), token) { body ->
            when (view) {
                GitView.RUN -> {
                    val runs = JSONObject(body).getJSONArray("workflow_runs")
                    if (runs.length() == 0) "No workflow runs reported." else {
                        val r = runs.getJSONObject(0)
                        val state = if (r.isNull("conclusion")) r.getString("status") else r.getString("conclusion")
                        "${field(r.getString("name"))} #${r.getLong("run_number")}: ${field(state)}"
                    }
                }
                GitView.DEPLOYMENT -> {
                    val list = JSONArray(body)
                    if (list.length() == 0) "No deployments reported." else {
                        val d = list.getJSONObject(0)
                        "Latest deployment: ${field(d.getString("environment"))}, ${field(d.getString("sha")).take(7)}. Created ${field(d.getString("created_at"))}."
                    }
                }
            }
        }
    }
    suspend fun bot(token: String): String {
        if (!validBot(token)) return "Invalid bot token format."
        return read(URL("https://api.telegram.org/bot$token/getMe"), null) { body ->
            val result = JSONObject(body)
            if (!result.getBoolean("ok")) return@read "Bot identity was not verified."
            val bot = result.getJSONObject("result")
            if (!bot.getBoolean("is_bot")) return@read "Unexpected bot identity."
            val name = field(bot.optString("username"))
            "Verified bot ${if (name.isEmpty()) "" else "@$name "}(ID ${bot.getLong("id")})."
        }
    }
}
