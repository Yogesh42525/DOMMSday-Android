package com.dommsday.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ModelCfg(
    val uid: String = "m" + UUID.randomUUID().toString().take(6),
    val id: String = "",
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = ""
)

data class AgentCfg(
    val uid: String = "a" + UUID.randomUUID().toString().take(6),
    val name: String = "",
    val modelId: String = "",
    val personality: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val active: Boolean = true,
    val color: String = "#4D6BFE",
    val photo: String = ""
)

data class SearchItem(val title: String, val url: String, val snippet: String)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val content: String,
    val reasoning: String = "",
    val speaker: String? = null,
    val modelId: String? = null,
    val searchQuery: String? = null,
    val searchResults: List<SearchItem> = emptyList()
)

data class ChatSession(
    val id: String = "c" + System.currentTimeMillis(),
    var title: String = "New chat",
    val createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    val messages: MutableList<ChatMessage> = mutableListOf()
)

data class SearchCfg(
    var provider: String = "ddg",
    var tavily: String = "",
    var serper: String = "",
    var brave: String = "",
    var searx: String = ""
)

data class McpServer(
    val uid: String = "mcp" + UUID.randomUUID().toString().take(5),
    var name: String = "",
    var url: String = "",
    var apiKey: String = "",
    var enabled: Boolean = true,
    var toolsJson: String = "[]"
)

data class DoomCfg(
    var enabled: Boolean = false,
    var alias: String = "Doom Castle",
    var color: String = "#EF4444",
    var modelId: String = "",
    var voice: String = "short",
    var workdir: String = "",
    var canRead: Boolean = true,
    var canWrite: Boolean = true,
    var canCreate: Boolean = true,
    var canModify: Boolean = true,
    var canDelete: Boolean = false,
    var canMove: Boolean = false,
    var canExec: Boolean = true,
    var cmdAllow: String = "npm, pytest, git, node, ls, cat, pwd, echo",
    var cmdBlock: String = "rm -rf, sudo, dd, mkfs",
    var canNet: Boolean = false,
    var canGit: Boolean = false,
    var approval: String = "autoRead",
    var maxActions: Int = 20,
    var maxLoop: Int = 8,
    var dryRun: Boolean = false,
    var pathJail: Boolean = true,
    val audit: MutableList<String> = mutableListOf()
)

val COLORS = listOf("#4D6BFE", "#10B981", "#F97316", "#EC4899", "#8B5CF6", "#06B6D4", "#EAB308", "#EF4444")

class AppData {
    var gBase: String = ""
    var gKey: String = ""
    var mode: String = "parallel"
    var searchOn: Boolean = false
    val models = mutableListOf<ModelCfg>()
    val selected = mutableSetOf<String>()
    val agents = mutableListOf<AgentCfg>()
    val chats = mutableListOf<ChatSession>()
    var searchCfg = SearchCfg()
    val mcpServers = mutableListOf<McpServer>()
    var doom = DoomCfg()
}

object Store {
    private const val PREF = "dommsday_prefs"

    fun loadAll(ctx: Context): AppData {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val data = AppData()
        data.gBase = sp.getString("gBase", "") ?: ""
        data.gKey = sp.getString("gKey", "") ?: ""
        data.mode = sp.getString("mode", "parallel") ?: "parallel"
        data.searchOn = sp.getBoolean("searchOn", false)

        val modelsJson = sp.getString("models", null)
        if (modelsJson != null) {
            try {
                val arr = JSONArray(modelsJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    data.models.add(ModelCfg(
                        uid = o.optString("uid").ifBlank { "m$i" },
                        id = o.optString("id"),
                        name = o.optString("name").ifBlank { o.optString("id").substringAfterLast('/') },
                        baseUrl = o.optString("baseUrl"),
                        apiKey = o.optString("apiKey")
                    ))
                }
            } catch (_: Exception) {}
        }

        val selJson = sp.getString("selected", null)
        if (selJson != null) {
            try {
                val arr = JSONArray(selJson)
                for (i in 0 until arr.length()) data.selected.add(arr.getString(i))
            } catch (_: Exception) {}
        }
        if (data.selected.isEmpty() && data.models.isNotEmpty()) data.selected.add(data.models.first().uid)

        val agentsJson = sp.getString("agents", null)
        if (agentsJson != null) {
            try {
                val arr = JSONArray(agentsJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    data.agents.add(AgentCfg(
                        uid = o.optString("uid").ifBlank { "a$i" },
                        name = o.optString("name"),
                        modelId = o.optString("modelId"),
                        personality = o.optString("personality"),
                        baseUrl = o.optString("baseUrl"),
                        apiKey = o.optString("apiKey"),
                        active = o.optBoolean("active", true),
                        color = o.optString("color").ifBlank { COLORS[i % COLORS.size] },
                        photo = o.optString("photo")
                    ))
                }
            } catch (_: Exception) {}
        }

        data.searchCfg = SearchCfg(
            provider = sp.getString("wsProvider", "ddg") ?: "ddg",
            tavily = sp.getString("wsTavily", "") ?: "",
            serper = sp.getString("wsSerper", "") ?: "",
            brave = sp.getString("wsBrave", "") ?: "",
            searx = sp.getString("wsSearx", "") ?: ""
        )

        val mcpJson = sp.getString("mcpServers", null)
        if (mcpJson != null) {
            try {
                val arr = JSONArray(mcpJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    data.mcpServers.add(McpServer(
                        uid = o.optString("uid").ifBlank { "mcp$i" },
                        name = o.optString("name"),
                        url = o.optString("url"),
                        apiKey = o.optString("apiKey"),
                        enabled = o.optBoolean("enabled", true),
                        toolsJson = o.optString("toolsJson", "[]")
                    ))
                }
            } catch (_: Exception) {}
        }

        val doomJson = sp.getString("doom", null)
        if (doomJson != null) {
            try {
                val o = JSONObject(doomJson)
                data.doom = DoomCfg(
                    enabled = o.optBoolean("enabled", false),
                    alias = o.optString("alias", "Doom Castle"),
                    color = o.optString("color", "#EF4444"),
                    modelId = o.optString("modelId", ""),
                    voice = o.optString("voice", "short"),
                    workdir = o.optString("workdir", ""),
                    canRead = o.optBoolean("canRead", true),
                    canWrite = o.optBoolean("canWrite", true),
                    canCreate = o.optBoolean("canCreate", true),
                    canModify = o.optBoolean("canModify", true),
                    canDelete = o.optBoolean("canDelete", false),
                    canMove = o.optBoolean("canMove", false),
                    canExec = o.optBoolean("canExec", true),
                    cmdAllow = o.optString("cmdAllow", "npm, pytest, git, node, ls, cat, pwd, echo"),
                    cmdBlock = o.optString("cmdBlock", "rm -rf, sudo, dd, mkfs"),
                    canNet = o.optBoolean("canNet", false),
                    canGit = o.optBoolean("canGit", false),
                    approval = o.optString("approval", "autoRead"),
                    maxActions = o.optInt("maxActions", 20),
                    maxLoop = o.optInt("maxLoop", 8),
                    dryRun = o.optBoolean("dryRun", false),
                    pathJail = o.optBoolean("pathJail", true)
                )
                val auditArr = o.optJSONArray("audit")
                if (auditArr != null) {
                    for (i in 0 until auditArr.length()) data.doom.audit.add(auditArr.optString(i))
                }
            } catch (_: Exception) {}
        }

        val chatsJson = sp.getString("chats", null)
        if (chatsJson != null) {
            try {
                val arr = JSONArray(chatsJson)
                for (i in 0 until arr.length()) {
                    val co = arr.getJSONObject(i)
                    val msgs = mutableListOf<ChatMessage>()
                    val marr = co.optJSONArray("messages") ?: JSONArray()
                    for (j in 0 until marr.length()) {
                        val mo = marr.getJSONObject(j)
                        val sarr = mo.optJSONArray("searchResults")
                        val sres = mutableListOf<SearchItem>()
                        if (sarr != null) {
                            for (k in 0 until sarr.length()) {
                                val so = sarr.getJSONObject(k)
                                sres.add(SearchItem(so.optString("title"), so.optString("url"), so.optString("snippet")))
                            }
                        }
                        msgs.add(ChatMessage(
                            id = mo.optString("id").ifBlank { UUID.randomUUID().toString() },
                            role = mo.optString("role"),
                            content = mo.optString("content"),
                            reasoning = mo.optString("reasoning"),
                            speaker = if (mo.isNull("speaker")) null else mo.optString("speaker"),
                            modelId = if (mo.isNull("modelId")) null else mo.optString("modelId"),
                            searchQuery = if (mo.isNull("searchQuery")) null else mo.optString("searchQuery"),
                            searchResults = sres
                        ))
                    }
                    data.chats.add(ChatSession(
                        id = co.optString("id"),
                        title = co.optString("title", "New chat"),
                        createdAt = co.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = co.optLong("updatedAt", System.currentTimeMillis()),
                        messages = msgs
                    ))
                }
            } catch (_: Exception) {}
        }
        return data
    }

    fun saveAll(ctx: Context, data: AppData) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val ed = sp.edit()
        ed.putString("gBase", data.gBase)
        ed.putString("gKey", data.gKey)
        ed.putString("mode", data.mode)
        ed.putBoolean("searchOn", data.searchOn)

        val marr = JSONArray()
        data.models.forEach {
            marr.put(JSONObject().apply {
                put("uid", it.uid); put("id", it.id); put("name", it.name)
                put("baseUrl", it.baseUrl); put("apiKey", it.apiKey)
            })
        }
        ed.putString("models", marr.toString())
        ed.putString("selected", JSONArray(data.selected.toList()).toString())

        val aarr = JSONArray()
        data.agents.forEach {
            aarr.put(JSONObject().apply {
                put("uid", it.uid); put("name", it.name); put("modelId", it.modelId)
                put("personality", it.personality); put("baseUrl", it.baseUrl)
                put("apiKey", it.apiKey); put("active", it.active)
                put("color", it.color); put("photo", it.photo)
            })
        }
        ed.putString("agents", aarr.toString())

        ed.putString("wsProvider", data.searchCfg.provider)
        ed.putString("wsTavily", data.searchCfg.tavily)
        ed.putString("wsSerper", data.searchCfg.serper)
        ed.putString("wsBrave", data.searchCfg.brave)
        ed.putString("wsSearx", data.searchCfg.searx)

        val mcparr = JSONArray()
        data.mcpServers.forEach {
            mcparr.put(JSONObject().apply {
                put("uid", it.uid); put("name", it.name); put("url", it.url)
                put("apiKey", it.apiKey); put("enabled", it.enabled)
                put("toolsJson", it.toolsJson)
            })
        }
        ed.putString("mcpServers", mcparr.toString())

        ed.putString("doom", JSONObject().apply {
            put("enabled", data.doom.enabled); put("alias", data.doom.alias)
            put("color", data.doom.color); put("modelId", data.doom.modelId)
            put("voice", data.doom.voice); put("workdir", data.doom.workdir)
            put("canRead", data.doom.canRead); put("canWrite", data.doom.canWrite)
            put("canCreate", data.doom.canCreate); put("canModify", data.doom.canModify)
            put("canDelete", data.doom.canDelete); put("canMove", data.doom.canMove)
            put("canExec", data.doom.canExec); put("cmdAllow", data.doom.cmdAllow)
            put("cmdBlock", data.doom.cmdBlock); put("canNet", data.doom.canNet)
            put("canGit", data.doom.canGit); put("approval", data.doom.approval)
            put("maxActions", data.doom.maxActions); put("maxLoop", data.doom.maxLoop)
            put("dryRun", data.doom.dryRun); put("pathJail", data.doom.pathJail)
            put("audit", JSONArray(data.doom.audit))
        }.toString())

        val carr = JSONArray()
        data.chats.forEach { c ->
            val msgs = JSONArray()
            c.messages.forEach { m ->
                msgs.put(JSONObject().apply {
                    put("id", m.id); put("role", m.role); put("content", m.content)
                    put("reasoning", m.reasoning)
                    put("speaker", m.speaker ?: JSONObject.NULL)
                    put("modelId", m.modelId ?: JSONObject.NULL)
                    put("searchQuery", m.searchQuery ?: JSONObject.NULL)
                    val sarr = JSONArray()
                    m.searchResults.forEach { s ->
                        sarr.put(JSONObject().apply {
                            put("title", s.title); put("url", s.url); put("snippet", s.snippet)
                        })
                    }
                    put("searchResults", sarr)
                })
            }
            carr.put(JSONObject().apply {
                put("id", c.id); put("title", c.title)
                put("createdAt", c.createdAt); put("updatedAt", c.updatedAt)
                put("messages", msgs)
            })
        }
        ed.putString("chats", carr.toString())
        ed.apply()
    }
}
