package com.dommsday.app

import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import io.noties.markwon.Markwon
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import org.json.JSONArray

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: ChatViewModel = viewModel()
            DommsdayApp(vm)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DommsdayApp(vm: ChatViewModel) {
    val version = vm.dataVersion
    val data = vm.data
    var showSheet by remember { mutableStateOf(false) }
    var sheetTab by remember { mutableStateOf("models") }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (vm.curChatId == null) {
            if (data.chats.isEmpty()) vm.newChat() else vm.selectChat(data.chats.first().id)
        }
    }

    val chat = vm.currentChat()
    val messages = chat?.messages ?: emptyList()

    LaunchedEffect(messages.size, vm.streamingText, version) {
        if (messages.isNotEmpty()) listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
    }

    Scaffold(
        containerColor = Color(0xFF0B0B0D),
        topBar = {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF141518)).padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF4D6BFE)),
                        contentAlignment = Alignment.Center
                    ) { Text("D", color = Color.White, fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("DOMMSday", color = Color(0xFFF1F3F5), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            when (data.mode) {
                                "group" -> "Group (${data.agents.count { it.active }})"
                                "summary" -> "Council"
                                "debate" -> "Think Together"
                                "device" -> "Device Agent"
                                else -> "Parallel · ${data.models.count { data.selected.contains(it.uid) }} model(s)"
                            },
                            color = Color(0xFF8B909A), fontSize = 10.sp
                        )
                    }
                    IconButton(onClick = { sheetTab = "models"; showSheet = true }) {
                        Icon(Icons.Default.Storage, contentDescription = "Models", tint = Color(0xFF7B93FF))
                    }
                    IconButton(onClick = { sheetTab = "group"; showSheet = true }) {
                        Icon(Icons.Default.Group, contentDescription = "Group", tint = Color(0xFFF1F3F5))
                    }
                    IconButton(onClick = { sheetTab = "chats"; showSheet = true }) {
                        Icon(Icons.Default.Chat, contentDescription = "Chats", tint = Color(0xFFF1F3F5))
                    }
                    IconButton(onClick = { sheetTab = "settings"; showSheet = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color(0xFFF1F3F5))
                    }
                    IconButton(onClick = { vm.newChat() }) {
                        Icon(Icons.Default.Add, contentDescription = "New Chat", tint = Color(0xFF4D6BFE))
                    }
                }
                if (vm.statusMessage.isNotBlank()) {
                    Text(
                        vm.statusMessage,
                        color = Color(0xFF7B93FF), fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth().background(Color(0xFF141518)).padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF141518)).padding(8.dp)) {
                if (data.mode == "group") {
                    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (vm.roomRunning) "Group Room · Live" else "Group Room · Paused",
                            color = Color(0xFF8B909A), fontSize = 11.sp, modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { if (vm.roomRunning) vm.stopGeneration() else vm.startRoom() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (vm.roomRunning) Color(0xFF7A1F1F) else Color(0xFF1E2444)
                            )
                        ) { Text(if (vm.roomRunning) "Stop Room" else "Start Room", fontSize = 11.sp) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        data.agents.filter { it.active }.forEach { ag ->
                            val st = vm.roomPresence[ag.uid] ?: "listening"
                            AssistChip(
                                onClick = { vm.queueAgentInRoom(ag) },
                                label = { Text(ag.name + if (st == "thinking") " · thinking…" else "", fontSize = 10.sp) }
                            )
                        }
                    }
                }
                FilterChip(
                    selected = data.searchOn,
                    onClick = {
                        vm.saveSettings(
                            data.gBase, data.gKey, data.searchCfg, data.models, data.selected,
                            data.agents, data.mode, !data.searchOn
                        )
                    },
                    label = { Text("🌐 Web Search", fontSize = 11.sp) }
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xFF1B1D22)).padding(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message DOMMSday…", color = Color(0xFF8B909A)) },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = Color(0xFFF1F3F5),
                            unfocusedTextColor = Color(0xFFF1F3F5)
                        ),
                        maxLines = 4
                    )
                    IconButton(
                        onClick = {
                            if (vm.liveGenerating || vm.roomRunning) vm.stopGeneration()
                            else if (input.isNotBlank()) { vm.sendMessage(input); input = "" }
                        },
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF4D6BFE))
                    ) {
                        Icon(
                            if (vm.liveGenerating || vm.roomRunning) Icons.Default.Stop else Icons.Default.Send,
                            contentDescription = "Send", tint = Color.White
                        )
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 10.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            if (messages.isEmpty() && vm.streamingText.isBlank()) {
                item {
                    Text(
                        "No model yet. Tap the Storage icon (top bar) → Add Custom Model, enter your tunnel URL (https://xxxx.trycloudflare.com/v1) and Model ID (deepseek).",
                        color = Color(0xFF8B909A), fontSize = 13.sp, modifier = Modifier.padding(30.dp)
                    )
                }
            }
            items(messages) { m -> MessageItem(m) }
            if (vm.liveGenerating && (vm.streamingText.isNotBlank() || vm.streamingReasoning.isNotBlank())) {
                item {
                    StreamingItem(vm.streamingSpeaker, vm.streamingModelId, vm.streamingText, vm.streamingReasoning)
                }
            }
        }
    }

    if (showSheet) {
        ModalBottomSheet(onDismissRequest = { showSheet = false }, containerColor = Color(0xFF141518)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 700.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("models" to "Models", "group" to "Group", "chats" to "Chats", "settings" to "Settings")
                        .forEach { (key, label) ->
                            FilterChip(selected = sheetTab == key, onClick = { sheetTab = key }, label = { Text(label, fontSize = 12.sp) })
                        }
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    when (sheetTab) {
                        "models" -> ModelsTab(vm)
                        "group" -> GroupTab(vm)
                        "chats" -> ChatsTab(vm) { showSheet = false }
                        "settings" -> SettingsTab(vm)
                    }
                }
            }
        }
    }
}

@Composable
fun MarkdownText(text: String, color: Color = Color(0xFFF1F3F5)) {
    val ctx = LocalContext.current
    val markwon = remember {
        Markwon.builder(ctx)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TablePlugin.create(ctx))
            .build()
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { TextView(it) },
        update = { tv ->
            tv.setTextColor(color.toArgb())
            tv.setBackgroundColor(0x00000000)
            markwon.setMarkdown(tv, text)
        }
    )
}

@Composable
fun MessageItem(m: ChatMessage) {
    when (m.role) {
        "user" -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                        .background(Color(0xFF1E2444)).padding(10.dp)
                ) { Text(m.content, color = Color(0xFFF1F3F5), fontSize = 14.sp) }
            }
        }
        "error" -> {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF2C1717)).padding(10.dp)) {
                Text("Error: ${m.content}", color = Color(0xFFFFB3B3), fontSize = 12.sp)
            }
        }
        "note" -> {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141518)).padding(10.dp)) {
                Text(m.content, color = Color(0xFF7B93FF), fontSize = 11.sp)
                m.searchResults.take(4).forEach { s ->
                    Text("• ${s.title} — ${s.url}", color = Color(0xFF8B909A), fontSize = 10.sp)
                }
            }
        }
        else -> {
            Column(Modifier.fillMaxWidth()) {
                if (!m.speaker.isNullOrBlank()) {
                    Text(
                        m.speaker + (m.modelId?.let { " · ${it.substringAfterLast('/')}" } ?: ""),
                        color = Color(0xFF7B93FF), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
                if (m.reasoning.isNotBlank()) {
                    var expanded by remember { mutableStateOf(false) }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF1B1D22))
                            .padding(8.dp).clickable { expanded = !expanded }
                    ) {
                        Text(if (expanded) "Thinking trace ▾" else "Thinking trace ▸", color = Color(0xFF8B909A), fontSize = 11.sp)
                        if (expanded) Text(m.reasoning, color = Color(0xFF8B909A), fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                }
                MarkdownText(m.content)
            }
        }
    }
}

@Composable
fun StreamingItem(speaker: String?, modelId: String?, content: String, reasoning: String) {
    Column(Modifier.fillMaxWidth()) {
        if (!speaker.isNullOrBlank()) {
            Text("$speaker · streaming…", color = Color(0xFF7B93FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        if (reasoning.isNotBlank()) {
            Text("Thinking: ${reasoning.takeLast(300)}", color = Color(0xFF8B909A), fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
        }
        if (content.isNotBlank()) MarkdownText(content + " ▌")
    }
}

@Composable
fun ModelsTab(vm: ChatViewModel) {
    val data = vm.data
    var newId by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newBase by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var gBaseEdit by remember(data.gBase) { mutableStateOf(data.gBase) }
    var gKeyEdit by remember(data.gKey) { mutableStateOf(data.gKey) }

    Text("Chat Mode", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    listOf(
        "parallel" to "Parallel — each selected model answers separately",
        "summary" to "Council — all answer, first merges into final reply",
        "debate" to "Think Together — round 1, round 2 revise, synthesis",
        "group" to "Live Group Room — agents chat live, auto-pause after 3 msgs",
        "device" to "Device Agent — models emit click/type/screenshot plans"
    ).forEach { (m, desc) ->
        Row(
            Modifier.fillMaxWidth().clickable {
                vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, data.agents, m, data.searchOn)
            }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = data.mode == m, onClick = {
                vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, data.agents, m, data.searchOn)
            })
            Column {
                Text(m.replaceFirstChar { it.uppercase() }, color = Color(0xFFF1F3F5), fontSize = 13.sp)
                Text(desc, color = Color(0xFF8B909A), fontSize = 10.sp)
            }
        }
    }

    Spacer(Modifier.height(10.dp))
    Text("Selected Models", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    if (data.models.isEmpty()) {
        Text("No models yet. Add your tunnel URL and model ID below.", color = Color(0xFF8B909A), fontSize = 11.sp)
    }
    data.models.forEach { m ->
        val sel = data.selected.contains(m.uid)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                .background(if (sel) Color(0xFF1E2444) else Color(0xFF0B0B0D))
                .clickable { vm.toggleModel(m.uid) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = sel, onCheckedChange = { vm.toggleModel(m.uid) })
            Column(Modifier.weight(1f)) {
                Text(m.name, color = Color(0xFFF1F3F5), fontSize = 13.sp)
                Text(m.id + (if (m.baseUrl.isNotBlank()) " · ${m.baseUrl}" else " · inherits global"), color = Color(0xFF8B909A), fontSize = 10.sp)
            }
            IconButton(onClick = { vm.removeModel(m.uid) }) {
                Icon(Icons.Default.Close, contentDescription = "Remove", tint = Color(0xFF8B909A))
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    Text("Global API (fallback Base URL + Key)", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    OutlinedTextField(
        value = gBaseEdit, onValueChange = { gBaseEdit = it },
        label = { Text("Global Base URL (https://xxxx.trycloudflare.com/v1)") },
        modifier = Modifier.fillMaxWidth(), singleLine = true
    )
    OutlinedTextField(
        value = gKeyEdit, onValueChange = { gKeyEdit = it },
        label = { Text("Global API Key (not-needed)") },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(), singleLine = true
    )
    Button(
        onClick = { vm.saveSettings(gBaseEdit, gKeyEdit, data.searchCfg, data.models, data.selected, data.agents, data.mode, data.searchOn) },
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
    ) { Text("Save Global API") }

    Spacer(Modifier.height(14.dp))
    Text("Add Custom Model", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    OutlinedTextField(newId, { newId = it }, label = { Text("Model ID (e.g. deepseek)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(newName, { newName = it }, label = { Text("Display name (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(newBase, { newBase = it }, label = { Text("Base URL (e.g. https://xxxx.trycloudflare.com/v1)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(newKey, { newKey = it }, label = { Text("API Key (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { newId = "deepseek"; newName = "llama.cpp DeepSeek"; newBase = ""; newKey = "not-needed" }) {
            Text("llama.cpp", fontSize = 11.sp)
        }
        Button(onClick = { newId = "gpt-4o-mini"; newBase = "https://api.openai.com/v1"; newName = "ChatGPT" }) {
            Text("OpenAI", fontSize = 11.sp)
        }
        Button(onClick = { newId = "gemini-2.5-flash"; newBase = "https://generativelanguage.googleapis.com/v1beta/openai"; newName = "Gemini" }) {
            Text("Gemini", fontSize = 11.sp)
        }
    }
    Button(
        onClick = { vm.addModel(newId, newName, newBase, newKey); newId = ""; newName = ""; newBase = ""; newKey = "" },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        enabled = newId.isNotBlank()
    ) { Text("+ Add Model") }
    Button(onClick = { vm.fetchModelsFromGlobal() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text("Fetch models from Global API")
    }
}

@Composable
fun GroupTab(vm: ChatViewModel) {
    val data = vm.data
    var name by remember { mutableStateOf("") }
    var modelId by remember { mutableStateOf(data.models.firstOrNull()?.id ?: "") }
    var persona by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }

    Text("Group Agents (live participants)", color = Color(0xFF8B909A), fontSize = 11.sp)
    data.agents.forEach { a ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF0B0B0D)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(a.name + (if (a.active) "" else " (off)"), color = Color(0xFFF1F3F5), fontSize = 13.sp)
                Text(a.modelId, color = Color(0xFF8B909A), fontSize = 10.sp)
                Text(a.personality.take(80), color = Color(0xFF8B909A), fontSize = 10.sp)
            }
            Switch(checked = a.active, onCheckedChange = { v ->
                val list = data.agents.map { if (it.uid == a.uid) it.copy(active = v) else it }
                vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, list, data.mode, data.searchOn)
            })
            IconButton(onClick = {
                val list = data.agents.filter { it.uid != a.uid }
                vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, list, data.mode, data.searchOn)
            }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFF8B909A)) }
        }
    }

    Spacer(Modifier.height(10.dp))
    Text("Add Agent", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    OutlinedTextField(name, { name = it }, label = { Text("Name (e.g. Alex)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(modelId, { modelId = it }, label = { Text("Model ID") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(persona, { persona = it }, label = { Text("Personality prompt") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(base, { base = it }, label = { Text("Custom Base URL (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(key, { key = it }, label = { Text("Custom API Key (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    Button(
        onClick = {
            if (name.isNotBlank() && modelId.isNotBlank()) {
                val list = data.agents + AgentCfg(
                    name = name.trim(),
                    modelId = modelId.trim(),
                    personality = persona.trim().ifBlank { "Friendly and concise." },
                    baseUrl = base.trim(),
                    apiKey = key.trim(),
                    color = COLORS[data.agents.size % COLORS.size]
                )
                vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, list, data.mode, data.searchOn)
                name = ""; persona = ""; base = ""; key = ""
            }
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) { Text("+ Save Agent") }
}

@Composable
fun ChatsTab(vm: ChatViewModel, onClose: () -> Unit) {
    val data = vm.data
    Button(onClick = { vm.newChat(); onClose() }, modifier = Modifier.fillMaxWidth()) { Text("+ New Chat") }
    Spacer(Modifier.height(8.dp))
    data.chats.forEach { c ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                .background(if (c.id == vm.curChatId) Color(0xFF1E2444) else Color(0xFF0B0B0D))
                .clickable { vm.selectChat(c.id); onClose() }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(c.title, color = Color(0xFFF1F3F5), fontSize = 13.sp)
                Text("${c.messages.size} messages", color = Color(0xFF8B909A), fontSize = 10.sp)
            }
            IconButton(onClick = { vm.deleteChat(c.id) }) {
                Icon(Icons.Default.Close, contentDescription = "Delete", tint = Color(0xFF8B909A))
            }
        }
    }
}

@Composable
fun SettingsTab(vm: ChatViewModel) {
    val data = vm.data
    var provider by remember(data.searchCfg.provider) { mutableStateOf(data.searchCfg.provider) }
    var tavily by remember(data.searchCfg.tavily) { mutableStateOf(data.searchCfg.tavily) }
    var serper by remember(data.searchCfg.serper) { mutableStateOf(data.searchCfg.serper) }
    var brave by remember(data.searchCfg.brave) { mutableStateOf(data.searchCfg.brave) }
    var searx by remember(data.searchCfg.searx) { mutableStateOf(data.searchCfg.searx) }

    Text("Web Search Providers", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    OutlinedTextField(provider, { provider = it }, label = { Text("Provider: tavily | serper | brave | searx | ddg") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(tavily, { tavily = it }, label = { Text("Tavily API key") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(serper, { serper = it }, label = { Text("Serper API key") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(brave, { brave = it }, label = { Text("Brave API key") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(searx, { searx = it }, label = { Text("SearXNG base URL") }, modifier = Modifier.fillMaxWidth())
    Button(
        onClick = {
            vm.saveSettings(
                data.gBase, data.gKey,
                SearchCfg(provider.trim(), tavily.trim(), serper.trim(), brave.trim(), searx.trim()),
                data.models, data.selected, data.agents, data.mode, data.searchOn
            )
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("Save Search Settings") }

    Spacer(Modifier.height(14.dp))
    Text("MCP Servers (HTTP JSON-RPC)", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    var mcpName by remember { mutableStateOf("") }
    var mcpUrl by remember { mutableStateOf("") }
    var mcpKey by remember { mutableStateOf("") }

    data.mcpServers.forEach { s ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0B0D)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(s.name, color = Color(0xFFF1F3F5), fontSize = 12.sp)
                val count = runCatching { JSONArray(s.toolsJson).length() }.getOrDefault(0)
                Text("${s.url} · tools: $count", color = Color(0xFF8B909A), fontSize = 10.sp)
            }
            IconButton(onClick = { vm.removeMcpServer(s.uid) }) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFF8B909A))
            }
        }
    }
    OutlinedTextField(mcpName, { mcpName = it }, label = { Text("MCP Name") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(mcpUrl, { mcpUrl = it }, label = { Text("MCP Server URL") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(mcpKey, { mcpKey = it }, label = { Text("API Key (optional)") }, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { vm.addMcpServer(mcpName, mcpUrl, mcpKey); mcpName = ""; mcpUrl = ""; mcpKey = "" }, modifier = Modifier.weight(1f)) { Text("+ Add MCP") }
        Button(onClick = { vm.refreshMcp() }, modifier = Modifier.weight(1f)) { Text("Refresh Tools") }
    }

    Spacer(Modifier.height(14.dp))
    Text("Doom Castle · Coding Agent", color = Color(0xFF8B909A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Enable Doom Castle", color = Color(0xFFF1F3F5), modifier = Modifier.weight(1f))
        Switch(checked = data.doom.enabled, onCheckedChange = {
            data.doom.enabled = it
            vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, data.agents, data.mode, data.searchOn)
        })
    }
    if (data.doom.enabled) {
        var alias by remember(data.doom.alias) { mutableStateOf(data.doom.alias) }
        var workdir by remember(data.doom.workdir) { mutableStateOf(data.doom.workdir) }
        var modelId by remember(data.doom.modelId) { mutableStateOf(data.doom.modelId) }
        var approval by remember(data.doom.approval) { mutableStateOf(data.doom.approval) }
        var cmdAllow by remember(data.doom.cmdAllow) { mutableStateOf(data.doom.cmdAllow) }
        var cmdBlock by remember(data.doom.cmdBlock) { mutableStateOf(data.doom.cmdBlock) }

        OutlinedTextField(alias, { alias = it }, label = { Text("Alias") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(modelId, { modelId = it }, label = { Text("Model ID (blank = selected model)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(workdir, { workdir = it }, label = { Text("Working folder") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(approval, { approval = it }, label = { Text("Approval: ask | autoRead | autoSafe | yolo") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(cmdAllow, { cmdAllow = it }, label = { Text("Command allowlist") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(cmdBlock, { cmdBlock = it }, label = { Text("Command blocklist") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Dry run (describe, don't execute)", color = Color(0xFFF1F3F5), modifier = Modifier.weight(1f))
            Switch(checked = data.doom.dryRun, onCheckedChange = { data.doom.dryRun = it })
        }
        Button(onClick = {
            data.doom.alias = alias
            data.doom.workdir = workdir
            data.doom.modelId = modelId
            data.doom.approval = approval
            data.doom.cmdAllow = cmdAllow
            data.doom.cmdBlock = cmdBlock
            vm.saveSettings(data.gBase, data.gKey, data.searchCfg, data.models, data.selected, data.agents, data.mode, data.searchOn)
        }, modifier = Modifier.fillMaxWidth()) { Text("Save Doom Castle Settings") }

        if (data.doom.audit.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Audit log", color = Color(0xFF8B909A), fontSize = 11.sp)
            data.doom.audit.takeLast(10).forEach { Text(it, color = Color(0xFF8B909A), fontSize = 10.sp) }
        }
    }
}
