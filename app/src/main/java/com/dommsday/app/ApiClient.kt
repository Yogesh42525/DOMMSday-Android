package com.dommsday.app

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object ApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .build()

    private val JSON = "application/json; charset=utf-8".toMediaType()

    fun normalizeChatUrl(baseUrl: String): String {
        val b = baseUrl.trim().trimEnd('/')
        if (b.endsWith("/chat/completions")) return b
        if (b.endsWith("/v1") || b.endsWith("/openai") || b.contains("/v1beta/openai")) return "$b/chat/completions"
        return "$b/v1/chat/completions"
    }

    fun normalizeModelsUrl(baseUrl: String): String {
        val b = baseUrl.trim().trimEnd('/')
        if (b.endsWith("/models")) return b
        if (b.endsWith("/v1") || b.endsWith("/openai") || b.contains("/v1beta/openai")) return "$b/models"
        return "$b/v1/models"
    }

    fun streamChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<Pair<String, String>>,
        onDelta: (String) -> Unit,
        onReasoning: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit
    ): Call {
        val url = normalizeChatUrl(baseUrl)
        val msgArr = JSONArray()
        messages.forEach { (role, content) ->
            msgArr.put(JSONObject().apply { put("role", role); put("content", content) })
        }
        val body = JSONObject().apply {
            put("model", model)
            put("messages", msgArr)
            put("stream", true)
            put("temperature", 0.7)
        }.toString().toRequestBody(JSON)

        val builder = Request.Builder().url(url).post(body)
        if (apiKey.isNotBlank() && !apiKey.equals("not-needed", true)) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        builder.header("Accept", "text/event-stream, application/json")
        val call = client.newCall(builder.build())

        Thread {
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string() ?: ""
                        onError("HTTP ${resp.code}: ${errBody.take(300)}")
                        return@use
                    }
                    val ct = resp.header("Content-Type") ?: ""
                    val source = resp.body?.source()
                    if (source == null) {
                        onError("Empty response body")
                        return@use
                    }

                    if (ct.contains("application/json") && !ct.contains("event-stream")) {
                        val full = source.readUtf8()
                        try {
                            val jo = JSONObject(full)
                            val choice = jo.optJSONArray("choices")?.optJSONObject(0)
                            val msg = choice?.optJSONObject("message")
                            val content = msg?.optString("content") ?: ""
                            val reasoning = msg?.optString("reasoning_content") ?: msg?.optString("reasoning") ?: ""
                            if (reasoning.isNotEmpty()) onReasoning(reasoning)
                            if (content.isNotEmpty()) onDelta(content)
                            onDone(content)
                        } catch (e: Exception) {
                            onError("Parse error: ${e.message}")
                        }
                        return@use
                    }

                    val sb = StringBuilder()
                    var finished = false
                    while (!source.exhausted() && !finished) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload == "[DONE]") {
                            finished = true
                            break
                        }
                        try {
                            val jo = JSONObject(payload)
                            val choice = jo.optJSONArray("choices")?.optJSONObject(0) ?: continue
                            val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message")
                            val r = delta?.optString("reasoning_content")?.ifBlank { delta.optString("reasoning") } ?: ""
                            val c = delta?.optString("content") ?: ""
                            if (r.isNotEmpty()) onReasoning(r)
                            if (c.isNotEmpty()) {
                                sb.append(c)
                                onDelta(c)
                            }
                        } catch (_: Exception) {}
                    }
                    onDone(sb.toString())
                }
            } catch (e: Exception) {
                if (e.message?.contains("Canceled") != true) {
                    onError(e.message ?: "Network error")
                }
            }
        }.start()

        return call
    }

    fun fetchModels(baseUrl: String, apiKey: String): List<String> {
        val url = normalizeModelsUrl(baseUrl)
        val rb = Request.Builder().url(url).get()
        if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer $apiKey")
        client.newCall(rb.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val txt = resp.body?.string() ?: "{}"
            val jo = JSONObject(txt)
            val out = mutableListOf<String>()
            val dataArr = jo.optJSONArray("data") ?: jo.optJSONArray("models")
            if (dataArr != null) {
                for (i in 0 until dataArr.length()) {
                    val item = dataArr.opt(i)
                    if (item is String) out.add(item)
                    else if (item is JSONObject) {
                        val id = item.optString("id").ifBlank { item.optString("name") }
                        if (id.isNotBlank()) out.add(id)
                    }
                }
            }
            return out
        }
    }

    fun webSearch(query: String, cfg: SearchCfg): List<SearchItem> {
        val chain = listOf(cfg.provider, "tavily", "serper", "brave", "searx", "ddg").distinct()
        for (p in chain) {
            try {
                val res = when (p) {
                    "tavily" -> searchTavily(query, cfg.tavily)
                    "serper" -> searchSerper(query, cfg.serper)
                    "brave" -> searchBrave(query, cfg.brave)
                    "searx" -> searchSearx(query, cfg.searx)
                    else -> searchDDG(query)
                }
                if (res.isNotEmpty()) return res.take(6)
            } catch (_: Exception) {}
        }
        return emptyList()
    }

    private fun searchTavily(q: String, key: String): List<SearchItem> {
        if (key.isBlank()) return emptyList()
        val body = JSONObject().apply {
            put("api_key", key); put("query", q); put("max_results", 6); put("search_depth", "basic")
        }.toString().toRequestBody(JSON)
        val req = Request.Builder().url("https://api.tavily.com/search").post(body).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            val jo = JSONObject(r.body?.string() ?: "{}")
            val arr = jo.optJSONArray("results") ?: return emptyList()
            val out = mutableListOf<SearchItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(SearchItem(o.optString("title"), o.optString("url"), o.optString("content")))
            }
            return out
        }
    }

    private fun searchSerper(q: String, key: String): List<SearchItem> {
        if (key.isBlank()) return emptyList()
        val body = JSONObject().apply { put("q", q); put("num", 6) }.toString().toRequestBody(JSON)
        val req = Request.Builder().url("https://google.serper.dev/search")
            .header("X-API-KEY", key).post(body).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            val jo = JSONObject(r.body?.string() ?: "{}")
            val arr = jo.optJSONArray("organic") ?: return emptyList()
            val out = mutableListOf<SearchItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(SearchItem(o.optString("title"), o.optString("link"), o.optString("snippet")))
            }
            return out
        }
    }

    private fun searchBrave(q: String, key: String): List<SearchItem> {
        if (key.isBlank()) return emptyList()
        val req = Request.Builder()
            .url("https://api.search.brave.com/res/v1/web/search?q=${URLEncoder.encode(q, "UTF-8")}&count=6")
            .header("Accept", "application/json")
            .header("X-Subscription-Token", key)
            .build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            val jo = JSONObject(r.body?.string() ?: "{}")
            val arr = jo.optJSONObject("web")?.optJSONArray("results") ?: return emptyList()
            val out = mutableListOf<SearchItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(SearchItem(o.optString("title"), o.optString("url"), o.optString("description")))
            }
            return out
        }
    }

    private fun searchSearx(q: String, base: String): List<SearchItem> {
        if (base.isBlank()) return emptyList()
        val url = base.trimEnd('/') + "/search?format=json&q=" + URLEncoder.encode(q, "UTF-8")
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return emptyList()
            val jo = JSONObject(r.body?.string() ?: "{}")
            val arr = jo.optJSONArray("results") ?: return emptyList()
            val out = mutableListOf<SearchItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(SearchItem(o.optString("title"), o.optString("url"), o.optString("content")))
            }
            return out
        }
    }

    private fun searchDDG(q: String): List<SearchItem> {
        val out = mutableListOf<SearchItem>()
        try {
            val url = "https://api.duckduckgo.com/?q=${URLEncoder.encode(q, "UTF-8")}&format=json&no_html=1&skip_disambig=1"
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful) {
                    val jo = JSONObject(r.body?.string() ?: "{}")
                    val abs = jo.optString("AbstractText")
                    if (abs.isNotBlank()) out.add(SearchItem(jo.optString("Heading"), jo.optString("AbstractURL"), abs))
                    val rel = jo.optJSONArray("RelatedTopics")
                    if (rel != null) {
                        for (i in 0 until rel.length()) {
                            val o = rel.optJSONObject(i) ?: continue
                            val t = o.optString("Text")
                            val u = o.optString("FirstURL")
                            if (t.isNotBlank() && u.isNotBlank()) out.add(SearchItem(t.take(90), u, t))
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun mcpRpc(server: McpServer, sessionId: StringBuilder?, method: String, params: JSONObject): JSONObject {
        val headers = mutableMapOf("Content-Type" to "application/json")
        if (server.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${server.apiKey}"
        sessionId?.takeIf { it.isNotBlank() }?.let { headers["Mcp-Session-Id"] = it.toString() }
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", System.currentTimeMillis())
            put("method", method)
            put("params", params)
        }.toString()
        val rb = Request.Builder().url(server.url).post(payload.toRequestBody(JSON))
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { r ->
            r.header("Mcp-Session-Id")?.let { if (sessionId != null) { sessionId.clear(); sessionId.append(it) } }
            if (!r.isSuccessful) throw IOException("MCP HTTP ${r.code}")
            val jo = JSONObject(r.body?.string() ?: "{}")
            if (jo.has("error")) throw IOException(jo.optJSONObject("error")?.optString("message") ?: "MCP error")
            return jo.optJSONObject("result") ?: JSONObject()
        }
    }

    fun refreshMcpTools(server: McpServer): JSONArray {
        val sid = StringBuilder()
        try {
            mcpRpc(server, sid, "initialize", JSONObject().apply {
                put("protocolVersion", "2024-11-05")
                put("capabilities", JSONObject())
                put("clientInfo", JSONObject().apply { put("name", "DOMMSday"); put("version", "1.0") })
            })
        } catch (_: Exception) {}
        val res = mcpRpc(server, sid, "tools/list", JSONObject())
        return res.optJSONArray("tools") ?: JSONArray()
    }
}
