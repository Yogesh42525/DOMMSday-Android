package com.dommsday.app

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CountDownLatch

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    var data: AppData = Store.loadAll(ctx)
    var dataVersion by mutableStateOf(0)
    var curChatId by mutableStateOf<String?>(null)
    var liveGenerating by mutableStateOf(false)
    var streamingText by mutableStateOf("")
    var streamingReasoning by mutableStateOf("")
    var streamingSpeaker by mutableStateOf<String?>(null)
    var streamingModelId by mutableStateOf<String?>(null)
    var statusMessage by mutableStateOf("")
    var roomRunning by mutableStateOf(false)
    var roomPresence by mutableStateOf<Map<String, String>>(emptyMap())

    private var activeCall: Call? = null
    private var stopFlag = false

    private fun save() {
        Store.saveAll(ctx, data)
        dataVersion++
    }

    fun currentChat(): ChatSession? {
        val id = curChatId ?: return null
        return data.chats.find { it.id == id }
    }

    fun ensureChat(): ChatSession {
        val existing = currentChat()
        if (existing != null) return existing
        val c = ChatSession()
        data.chats.add(0, c)
        curChatId = c.id
        save()
        return c
    }

    fun newChat() {
        stopGeneration()
        val c = ChatSession()
        data.chats.add(0, c)
        curChatId = c.id
        save()
    }

    fun selectChat(id: String) {
        stopGeneration()
        curChatId = id
    }

    fun deleteChat(id: String) {
        stopGeneration()
        data.chats.removeAll { it.id == id }
        if (curChatId == id) curChatId = data.chats.firstOrNull()?.id
        save()
    }

    fun updateChatTitle(chat: ChatSession) {
        val firstUser = chat.messages.firstOrNull { it.role == "user" }
        if (firstUser != null) {
            chat.title = firstUser.content.trim().replace("\n", " ").take(42).ifBlank { "New chat" }
        }
        chat.updatedAt = System.currentTimeMillis()
    }

    fun sendMessage(text: String) {
        val prompt = text.trim()
        if (prompt.isBlank() || liveGenerating || roomRunning) return
        val chat = ensureChat()
        chat.messages.add(ChatMessage(role = "user", content = prompt))
        updateChatTitle(chat)
        save()
        generateReply(chat, prompt)
    }

    fun stopGeneration() {
        stopFlag = true
        activeCall?.cancel()
        activeCall = null
        liveGenerating = false
        roomRunning = false
        streamingText = ""
        streamingReasoning = ""
        streamingSpeaker = null
        streamingModelId = null
        statusMessage = "Stopped"
    }

    private fun selectedModels(): List<ModelCfg> =
        data.models.filter { data.selected.contains(it.uid) }.ifEmpty {
            if (data.models.isNotEmpty()) listOf(data.models.first()) else emptyList()
        }

    private fun activeAgents(): List<AgentCfg> = data.agents.filter { it.active }

    fun generateReply(chat: ChatSession, prompt: String) {
        viewModelScope.launch {
            liveGenerating = true
            stopFlag = false
            statusMessage = ""

            var augmentedPrompt = prompt
            if (data.searchOn) {
                statusMessage = "Searching web…"
                val results = withContext(Dispatchers.IO) { ApiClient.webSearch(prompt, data.searchCfg) }
                if (results.isNotEmpty()) {
                    chat.messages.add(ChatMessage(
                        role = "note",
                        content = "Searched ${results.size} sources for: $prompt",
                        searchQuery = prompt,
                        searchResults = results
                    ))
                    val lines = results.mapIndexed { i, r -> "[${i + 1}] ${r.title}\nURL: ${r.url}\n${r.snippet}" }.joinToString("\n\n")
                    augmentedPrompt = "Web search results for \"$prompt\":\n\n$lines\n\nUse these if relevant.\n\nUser: $prompt"
                }
                save()
            }

            if (data.mode == "group" || roomRunning) {
                roomRunning = true
                runGroupTurns(chat, prompt)
                liveGenerating = false
                roomRunning = false
                save()
                return@launch
            }

            val sel = selectedModels()
            if (sel.isEmpty()) {
                chat.messages.add(ChatMessage(role = "error", content = "No model configured. Open Models → Add Custom Model (enter your Base URL and Model ID)."))
                liveGenerating = false
                save()
                return@launch
            }

            val modelAnswers = mutableListOf<Pair<ModelCfg, String>>()
            for (m in sel) {
                if (stopFlag) break
                val base = m.baseUrl.ifBlank { data.gBase }
                val key = m.apiKey.ifBlank { data.gKey }
                if (base.isBlank()) {
                    chat.messages.add(ChatMessage(role = "error", content = "Missing Base URL for ${m.name}. Add it in Models."))
                    save()
                    continue
                }
                streamingSpeaker = null
                streamingModelId = m.id
                streamingText = ""
                streamingReasoning = ""
                statusMessage = "Generating with ${m.name}…"
                val history = buildHistory(chat)
                val answer = streamModel(base, key, m.id, history)
                if (answer.isNotBlank()) modelAnswers.add(m to answer)
            }

            if (stopFlag) { liveGenerating = false; save(); return@launch }

            when (data.mode) {
                "summary" -> {
                    val first = sel.first()
                    val base = first.baseUrl.ifBlank { data.gBase }
                    val key = first.apiKey.ifBlank { data.gKey }
                    val joined = modelAnswers.joinToString("\n\n---\n\n") { (m, a) -> "### ${m.name} (${m.id})\n$a" }
                    val synth = listOf("user" to prompt, "user" to "Merge the following answers into one clear final reply:\n\n$joined")
                    statusMessage = "Council synthesizing…"
                    streamingText = ""; streamingReasoning = ""
                    val finalAns = streamModel(base, key, first.id, synth)
                    chat.messages.add(ChatMessage(role = "assistant", content = finalAns, reasoning = streamingReasoning, modelId = first.id))
                }
                "debate" -> {
                    val first = sel.first()
                    val base = first.baseUrl.ifBlank { data.gBase }
                    val key = first.apiKey.ifBlank { data.gKey }
                    val round1 = modelAnswers.joinToString("\n\n---\n\n") { (m, a) -> "### ${m.name}\n$a" }
                    val rev = listOf("user" to prompt, "user" to "Round 1 answers:\n\n$round1\n\nRevise your answer and point out disagreements.")
                    statusMessage = "Think Together round 2…"
                    streamingText = ""; streamingReasoning = ""
                    val revised = streamModel(base, key, first.id, rev)
                    chat.messages.add(ChatMessage(role = "assistant", content = revised.ifBlank { round1 }, reasoning = streamingReasoning, modelId = first.id))
                }
                "device" -> {
                    val first = sel.first()
                    val combined = modelAnswers.joinToString("\n\n---\n\n") { (m, a) -> "### ${m.name}\n$a" }
                    chat.messages.add(ChatMessage(role = "assistant", content = combined.ifBlank { "No action plan generated." }, modelId = first.id))
                }
                else -> {
                    modelAnswers.forEach { (m, ans) ->
                        chat.messages.add(ChatMessage(role = "assistant", content = ans, modelId = m.id))
                    }
                    if (modelAnswers.isEmpty()) chat.messages.add(ChatMessage(role = "error", content = "No response. Check Base URL, Model ID, and that llama-server is running."))
                }
            }
            updateChatTitle(chat)
            chat.updatedAt = System.currentTimeMillis()
            save()
            liveGenerating = false
            statusMessage = ""
        }
    }

    private suspend fun streamModel(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        messages: List<Pair<String, String>>
    ): String {
        val finalText = StringBuilder()
        withContext(Dispatchers.IO) {
            val latch = CountDownLatch(1)
            var errorMsg: String? = null
            val call = ApiClient.streamChat(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = modelId,
                messages = messages,
                onDelta = { delta ->
                    finalText.append(delta)
                    mainHandler.post { streamingText += delta }
                },
                onReasoning = { r ->
                    mainHandler.post { streamingReasoning += r }
                },
                onDone = { latch.countDown() },
                onError = { err -> errorMsg = err; latch.countDown() }
            )
            activeCall = call
            latch.await()
            if (errorMsg != null && finalText.isEmpty()) {
                mainHandler.post { statusMessage = "Error: ${errorMsg!!.take(180)}" }
            }
        }
        return finalText.toString()
    }

    private fun buildHistory(chat: ChatSession, limit: Int = 20): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        val msgs = chat.messages.filter { it.role == "user" || (it.role == "assistant" && it.speaker == null) }
        msgs.takeLast(limit).forEach { m ->
            list.add((if (m.role == "user") "user" else "assistant") to m.content)
        }
        if (list.isEmpty() || list.last().first != "user") {
            val firstUser = chat.messages.lastOrNull { it.role == "user" }
            if (firstUser != null) list.add("user" to firstUser.content)
        }
        return list
    }

    fun startRoom() {
        val chat = ensureChat()
        val act = activeAgents()
        if (act.isEmpty()) { statusMessage = "No active agents. Add agents in Group tab."; return }
        roomRunning = true
        roomPresence = act.associate { it.uid to "listening" }
        viewModelScope.launch {
            liveGenerating = true
            runGroupTurns(chat, null)
            liveGenerating = false
            roomRunning = false
            save()
        }
    }

    private fun runGroupTurns(chat: ChatSession, userPrompt: String?) {
        if (stopFlag) return
        val act = activeAgents()
        if (act.isEmpty()) return
        var aiCount = 0
        val maxPerTurn = 3
        var queue = act.toMutableList()
        val lastUserText = userPrompt ?: chat.messages.lastOrNull { it.role == "user" }?.content ?: ""
        val mentioned = act.filter { a ->
            val nm = a.name.lowercase()
            lastUserText.lowercase().contains(nm) || (nm.length >= 4 && lastUserText.lowercase().contains(nm.take(5)))
        }
        if (mentioned.isNotEmpty()) queue = (mentioned + act.filter { it !in mentioned }).toMutableList()

        while (queue.isNotEmpty() && aiCount < maxPerTurn && !stopFlag) {
            val agent = queue.removeAt(0)
            roomPresence = roomPresence + (agent.uid to "thinking")
            val model = data.models.find { it.id == agent.modelId }
            val base = agent.baseUrl.ifBlank { model?.baseUrl?.ifBlank { data.gBase } ?: data.gBase }
            val key = agent.apiKey.ifBlank { model?.apiKey?.ifBlank { data.gKey } ?: data.gKey }
            if (base.isBlank()) {
                chat.messages.add(ChatMessage(role = "error", content = "No Base URL for agent ${agent.name} (${agent.modelId})"))
                roomPresence = roomPresence + (agent.uid to "quiet")
                aiCount++; continue
            }
            streamingSpeaker = agent.name
            streamingModelId = agent.modelId
            streamingText = ""
            streamingReasoning = ""
            val ans = kotlinx.coroutines.runBlocking { streamModel(base, key, agent.modelId, buildGroupContext(chat, agent, act)) }
            if (ans.isNotBlank()) {
                chat.messages.add(ChatMessage(role = "assistant", content = ans, speaker = agent.name, modelId = agent.modelId, reasoning = streamingReasoning))
                updateChatTitle(chat)
                save()
                aiCount++
                roomPresence = roomPresence + (agent.uid to "listening")
            } else {
                roomPresence = roomPresence + (agent.uid to "quiet")
            }
        }
        if (aiCount >= maxPerTurn) statusMessage = "Room auto-paused after $maxPerTurn AI messages. Speak again to continue."
        roomRunning = false
    }

    private fun buildGroupContext(chat: ChatSession, agent: AgentCfg, act: List<AgentCfg>): List<Pair<String, String>> {
        val sys = buildString {
            append("You are ${agent.name} in a live group chat room with other AI agents and the user.\n")
            append("Your personality: ${agent.personality}\n")
            append("Other active participants: ${act.filter { it.uid != agent.uid }.joinToString(", ") { it.name }}.\n")
            append("You see all messages. Speak naturally, in character, concise (1-4 sentences or short texts/emojis). Always respond when it's your turn.\n")
        }
        val out = mutableListOf("system" to sys)
        chat.messages.takeLast(30).forEach { m ->
            when {
                m.role == "user" -> out.add("user" to m.content)
                m.role == "assistant" && m.speaker != null -> out.add("user" to "[${m.speaker}]: ${m.content}")
                m.role == "assistant" -> out.add("assistant" to m.content)
            }
        }
        out.add("user" to "[System]: It's your turn, ${agent.name}. Reply now.")
        return out
    }

    fun queueAgentInRoom(agent: AgentCfg) {
        val chat = ensureChat()
        viewModelScope.launch {
            if (roomRunning) { statusMessage = "${agent.name} is queued…"; return@launch }
            roomRunning = true; liveGenerating = true
            roomPresence = roomPresence + (agent.uid to "thinking")
            val model = data.models.find { it.id == agent.modelId }
            val base = agent.baseUrl.ifBlank { model?.baseUrl?.ifBlank { data.gBase } ?: data.gBase }
            val key = agent.apiKey.ifBlank { model?.apiKey?.ifBlank { data.gKey } ?: data.gKey }
            if (base.isNotBlank()) {
                streamingSpeaker = agent.name; streamingModelId = agent.modelId
                streamingText = ""; streamingReasoning = ""
                val ans = streamModel(base, key, agent.modelId, buildGroupContext(chat, agent, activeAgents()))
                if (ans.isNotBlank()) {
                    chat.messages.add(ChatMessage(role = "assistant", content = ans, speaker = agent.name, modelId = agent.modelId, reasoning = streamingReasoning))
                    save()
                }
            }
            roomPresence = roomPresence + (agent.uid to "listening")
            liveGenerating = false; roomRunning = false
        }
    }

    fun saveSettings(
        gBase: String, gKey: String, searchCfg: SearchCfg,
        models: List<ModelCfg>, selected: Set<String>,
        agents: List<AgentCfg>, mode: String, searchOn: Boolean
    ) {
        val mCopy = models.toList()
        val aCopy = agents.toList()
        val selCopy = selected.toSet()
        data.gBase = gBase.trim()
        data.gKey = gKey.trim()
        data.searchCfg = searchCfg
        data.models.clear(); data.models.addAll(mCopy)
        data.selected.clear(); data.selected.addAll(selCopy)
        data.agents.clear(); data.agents.addAll(aCopy)
        data.mode = mode
        data.searchOn = searchOn
        save()
    }

    fun addModel(id: String, name: String, base: String, key: String) {
        val cleanId = id.trim()
        if (cleanId.isBlank()) return
        val existing = data.models.find { it.id == cleanId && it.baseUrl == base.trim() }
        if (existing != null) data.selected.add(existing.uid)
        else {
            val m = ModelCfg(
                uid = "m" + UUID.randomUUID().toString().take(5),
                id = cleanId,
                name = name.trim().ifBlank { cleanId.substringAfterLast('/') },
                baseUrl = base.trim(),
                apiKey = key.trim()
            )
            data.models.add(m)
            data.selected.add(m.uid)
        }
        save()
    }

    fun removeModel(uid: String) {
        if (data.models.size <= 1) return
        data.models.removeAll { it.uid == uid }
        data.selected.remove(uid)
        if (data.selected.isEmpty() && data.models.isNotEmpty()) data.selected.add(data.models.first().uid)
        save()
    }

    fun toggleModel(uid: String) {
        if (data.selected.contains(uid)) { if (data.selected.size > 1) data.selected.remove(uid) }
        else data.selected.add(uid)
        save()
    }

    fun fetchModelsFromGlobal() {
        viewModelScope.launch {
            statusMessage = "Fetching models…"
            try {
                val list = withContext(Dispatchers.IO) { ApiClient.fetchModels(data.gBase, data.gKey) }
                var added = 0
                list.forEach { id ->
                    if (data.models.none { it.id == id && it.baseUrl.isBlank() }) {
                        data.models.add(ModelCfg(uid = "m" + UUID.randomUUID().toString().take(5), id = id, name = id.substringAfterLast('/')))
                        added++
                    }
                }
                save()
                statusMessage = "Fetched ${list.size} models ($added new)."
            } catch (e: Exception) {
                statusMessage = "Fetch failed: ${e.message}"
            }
        }
    }

    fun addMcpServer(name: String, url: String, key: String) {
        if (name.isBlank() || url.isBlank()) return
        data.mcpServers.add(McpServer(name = name.trim(), url = url.trim(), apiKey = key.trim()))
        save()
    }

    fun removeMcpServer(uid: String) {
        data.mcpServers.removeAll { it.uid == uid }
        save()
    }

    fun refreshMcp() {
        viewModelScope.launch {
            statusMessage = "Refreshing MCP tools…"
            var ok = 0
            withContext(Dispatchers.IO) {
                data.mcpServers.forEach { s ->
                    if (s.enabled) {
                        try { s.toolsJson = ApiClient.refreshMcpTools(s).toString(); ok++ }
                        catch (_: Exception) { s.toolsJson = "[]" }
                    }
                }
            }
            save()
            statusMessage = "Refreshed $ok/${data.mcpServers.size} MCP servers."
        }
    }

    fun runDoomCastle(chat: ChatSession, prompt: String) {
        viewModelScope.launch {
            data.doom.enabled = true
            data.doom.audit.add("${System.currentTimeMillis()}: Prompt -> $prompt")
            val model = data.models.find { it.id == data.doom.modelId } ?: selectedModels().firstOrNull()
            val base = model?.baseUrl?.ifBlank { data.gBase } ?: data.gBase
            val key = model?.apiKey?.ifBlank { data.gKey } ?: data.gKey
            val modelId = data.doom.modelId.ifBlank { model?.id ?: "" }
            if (base.isBlank() || modelId.isBlank()) {
                chat.messages.add(ChatMessage(role = "error", content = "Doom Castle needs a valid model & Base URL."))
                save(); return@launch
            }
            liveGenerating = true
            streamingSpeaker = data.doom.alias
            streamingModelId = modelId
            streamingText = ""; streamingReasoning = ""
            val system = """
                You are ${data.doom.alias}, a coding agent similar to Claude Code.
                Working directory: ${data.doom.workdir.ifBlank { "/storage/emulated/0" }}
                File perms: read=${data.doom.canRead}, write=${data.doom.canWrite}, create=${data.doom.canCreate}, modify=${data.doom.canModify}, delete=${data.doom.canDelete}
                Exec perms: shell=${data.doom.canExec}, allowlist=${data.doom.cmdAllow}, blocklist=${data.doom.cmdBlock}
                Approval: ${data.doom.approval}. Dry run: ${data.doom.dryRun}.
                When proposing an action, output a JSON block:
                ```action
                {"type":"shell","cmd":"ls -la"} or {"type":"read","path":"..."} or {"type":"write","path":"...","content":"..."}
                ```
            """.trimIndent()
            val ans = streamModel(base, key, modelId, listOf("system" to system, "user" to prompt))
            chat.messages.add(ChatMessage(
                role = "assistant",
                content = ans.ifBlank { "Doom Castle finished with no output." },
                speaker = data.doom.alias,
                modelId = modelId,
                reasoning = streamingReasoning
            ))
            val actionRegex = Regex("```action\\s*(\\{[\\s\\S]*?\\})\\s*```")
            actionRegex.findAll(ans).forEach { match ->
                try {
                    val o = JSONObject(match.groupValues[1])
                    val type = o.optString("type")
                    data.doom.audit.add("${System.currentTimeMillis()}: action pending -> $type (dryRun=${data.doom.dryRun})")
                    if (!data.doom.dryRun && data.doom.canExec && type == "shell" && data.doom.approval != "ask") {
                        val cmd = o.optString("cmd")
                        val blocked = data.doom.cmdBlock.split(",").any { it.isNotBlank() && cmd.contains(it.trim(), ignoreCase = true) }
                        if (!blocked) {
                            val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
                            val out = p.inputStream.bufferedReader().readText()
                            data.doom.audit.add("${System.currentTimeMillis()}: shell executed -> $cmd\n$out")
                        }
                    }
                } catch (_: Exception) {}
            }
            updateChatTitle(chat)
            save()
            liveGenerating = false
            statusMessage = ""
        }
    }
}
