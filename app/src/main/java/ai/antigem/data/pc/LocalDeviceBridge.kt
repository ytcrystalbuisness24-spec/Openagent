package ai.antigem.data.pc

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Base64
import android.util.Log
import ai.antigem.BuildConfig
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.plugins.MarketplaceAgent
import ai.antigem.data.plugins.PluginInstallerService
import ai.antigem.data.plugins.UnifiedPluginCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

data class LocalBridgeState(
    val running: Boolean = false,
    val port: Int = 7860,
    val pin: String = "",
    val wifiUrl: String = "",
    val btPanUrl: String = "",
    val allUrls: List<String> = emptyList(),
    val activeWsClients: Int = 0,
    val remoteSessionActive: Boolean = false,
    val remoteTransport: String = "",
    val remoteClientLabel: String = "",
    val lastCommand: String = "",
    val incomingPromptQueue: List<Pair<String, String>> = emptyList()
)

/**
 * Offline Local Wi-Fi / Hotspot LAN HTTP + WebSocket bridge (binding strictly to local interfaces,
 * zero internet relays) powering Connect to PC Dashboard & Two-Way Remote Control.
 */
object LocalDeviceBridge {

    private const val TAG = "LocalDeviceBridge"
    private const val BASE_PORT = 7860

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LocalBridgeState())
    val state: StateFlow<LocalBridgeState> = _state.asStateFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var sessionToken: String = ""
    private val wsClients = CopyOnWriteArrayList<Socket>()
    private val authTokens = Collections.synchronizedSet(mutableSetOf<String>())

    fun start(context: Context) {
        val app = context.applicationContext
        if (_state.value.running && serverSocket != null) {
            refreshNetworkUrls(app)
            return
        }
        val pin = "%06d".format(SecureRandom().nextInt(900000) + 100000)
        sessionToken = UUID.randomUUID().toString().replace("-", "")
        authTokens.clear()

        var sock: ServerSocket? = null
        var chosenPort = BASE_PORT
        for (p in BASE_PORT..(BASE_PORT + 12)) {
            val attempt = runCatching { ServerSocket(p) }.getOrNull()
            if (attempt != null) {
                sock = attempt
                chosenPort = p
                break
            }
        }
        if (sock == null) {
            Log.e(TAG, "Unable to bind local LAN bridge port")
            return
        }
        serverSocket = sock
        val addrs = detectLocalAddresses(app)
        val primaryWifi = addrs.firstOrNull { !it.startsWith("bt:") }?.removePrefix("lan:")
            ?: addrs.firstOrNull()?.substringAfter(":")
            ?: "127.0.0.1"
        val btPan = addrs.firstOrNull { it.startsWith("bt:") }?.removePrefix("bt:")

        _state.value = LocalBridgeState(
            running = true,
            port = chosenPort,
            pin = pin,
            wifiUrl = "http://$primaryWifi:$chosenPort",
            btPanUrl = btPan?.let { "http://$it:$chosenPort" }.orEmpty(),
            allUrls = addrs.map { "http://${it.substringAfter(":")}:$chosenPort" }.distinct()
        )

        acceptJob?.cancel()
        acceptJob = scope.launch {
            while (_state.value.running) {
                val client = runCatching { serverSocket?.accept() }.getOrNull() ?: break
                launch { handleConnection(app, client) }
            }
        }
    }

    fun stop() {
        _state.value = LocalBridgeState()
        authTokens.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        wsClients.forEach { runCatching { it.close() } }
        wsClients.clear()
    }

    fun killRemoteSessions() {
        authTokens.clear()
        wsClients.forEach { runCatching { it.close() } }
        wsClients.clear()
        BluetoothBridgeService.disconnectClients()
        _state.value = _state.value.copy(
            activeWsClients = 0,
            remoteSessionActive = false,
            remoteTransport = "",
            remoteClientLabel = ""
        )
    }

    fun markExternalRemoteSession(transport: String, clientLabel: String, command: String = "") {
        _state.value = _state.value.copy(
            remoteSessionActive = true,
            remoteTransport = transport,
            remoteClientLabel = clientLabel,
            lastCommand = command.ifBlank { _state.value.lastCommand }
        )
    }

    fun popNextRemotePrompt(): Pair<String, String>? {
        val list = _state.value.incomingPromptQueue
        if (list.isEmpty()) return null
        val first = list.first()
        _state.value = _state.value.copy(incomingPromptQueue = list.drop(1))
        return first
    }

    fun refreshNetworkUrls(context: Context) {
        if (!_state.value.running) return
        val port = _state.value.port
        val addrs = detectLocalAddresses(context)
        val primaryWifi = addrs.firstOrNull { !it.startsWith("bt:") }?.removePrefix("lan:")
            ?: addrs.firstOrNull()?.substringAfter(":")
            ?: "127.0.0.1"
        val btPan = addrs.firstOrNull { it.startsWith("bt:") }?.removePrefix("bt:")
        _state.value = _state.value.copy(
            wifiUrl = "http://$primaryWifi:$port",
            btPanUrl = btPan?.let { "http://$it:$port" }.orEmpty(),
            allUrls = addrs.map { "http://${it.substringAfter(":")}:$port" }.distinct()
        )
    }

    /** Phone-to-PC local subnet remote control command (no internet required). */
    suspend fun sendCommandToLanPc(targetBaseUrl: String, pin: String, command: String): Result<String> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val base = targetBaseUrl.trimEnd('/')
                val payload = JSONObject().put("pin", pin).put("command", command).toString()
                val conn = (java.net.URL("$base/api/exec").openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("X-Openagent-Pin", pin)
                }
                conn.outputStream.use { it.write(payload.toByteArray()) }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                if (code !in 200..299) error("HTTP $code: $body")
                body
            }
        }

    /** Unified RPC dispatcher shared by both Wi-Fi HTTP/WS and Bluetooth RFCOMM SPP. */
    fun handleBridgeRpc(context: Context, req: JSONObject): JSONObject {
        val action = req.optString("action")
        val clientLabel = req.optString("client", "Remote PC")
        val transport = req.optString("transport", "Wi-Fi / Hotspot")
        markExternalRemoteSession(transport, clientLabel, action)

        return when (action) {
            "exec" -> {
                val cmd = req.optString("command")
                val res = executeLocalShell(context, cmd)
                _state.value = _state.value.copy(lastCommand = cmd)
                res
            }
            "files" -> {
                val rel = req.optString("path", "")
                listWorkspaceFiles(context, rel)
            }
            "file_read" -> readWorkspaceFile(context, req.optString("path"))
            "file_write" -> writeWorkspaceFile(context, req.optString("path"), req.optString("content"))
            "plugins_search" -> {
                val q = req.optString("q", "")
                val agentStr = req.optString("agent", "")
                val agent = MarketplaceAgent.entries.firstOrNull { it.name.equals(agentStr, true) || it.cliKey.equals(agentStr, true) }
                val page = runBlocking { UnifiedPluginCatalog.queryPage(context, search = q, agent = agent, limit = 40, offset = 0) }
                val arr = JSONArray()
                page.items.forEach { p ->
                    arr.put(
                        JSONObject()
                            .put("id", p.id)
                            .put("name", p.name)
                            .put("author", p.author)
                            .put("description", p.description)
                            .put("kind", p.kind.label)
                            .put("official", p.isOfficial)
                            .put("popularity", p.formattedPopularity())
                            .put("command", p.installCommand)
                    )
                }
                JSONObject().put("ok", true).put("total", page.totalCatalog).put("items", arr)
            }
            "plugin_install" -> {
                val q = req.optString("id")
                val page = runBlocking { UnifiedPluginCatalog.queryPage(context, search = q, limit = 5, offset = 0) }
                val target = page.items.firstOrNull { it.id == q } ?: page.items.firstOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "Plugin not found")
                val res = runBlocking { PluginInstallerService.install(context, target) }
                JSONObject()
                    .put("ok", res.isSuccess)
                    .put("output", res.getOrElse { it.message ?: "Failed" })
            }
            "agent_prompt" -> {
                val agent = req.optString("agent", "Antigravity")
                val prompt = req.optString("prompt").trim()
                if (prompt.isEmpty()) return JSONObject().put("ok", false).put("error", "Empty prompt")
                val q = _state.value.incomingPromptQueue + (agent to prompt)
                _state.value = _state.value.copy(incomingPromptQueue = q, lastCommand = "[$agent] $prompt")
                JSONObject().put("ok", true).put("queued", true).put("agent", agent)
            }
            else -> JSONObject().put("ok", false).put("error", "Unknown action: $action")
        }
    }

    private fun handleConnection(context: Context, socket: Socket) {
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val rawHeader = readHttpHeaders(input) ?: return
            val lines = rawHeader.split("\r\n")
            val requestLine = lines.firstOrNull()?.split(" ") ?: return
            if (requestLine.size < 2) return
            val method = requestLine[0]
            val fullPath = requestLine[1]
            val path = fullPath.substringBefore('?')
            val query = fullPath.substringAfter('?', "")

            val headers = mutableMapOf<String, String>()
            for (line in lines.drop(1)) {
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }

            if (path == "/ws/pty" && headers["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
                val token = queryParam(query, "token").ifBlank { headers["sec-websocket-protocol"].orEmpty() }
                if (token !in authTokens && queryParam(query, "pin") != _state.value.pin) {
                    writeHttp(output, 401, "text/plain", "Unauthorized".toByteArray())
                    socket.close()
                    return
                }
                handleWebSocket(context, socket, input, output, headers)
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4 * 1024 * 1024) ?: 0
            val bodyBytes = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)
            val bodyText = bodyBytes.decodeToString()

            if (method == "GET" && (path == "/" || path == "/index.html")) {
                writeHttp(output, 200, "text/html; charset=utf-8", dashboardHtml().toByteArray())
                socket.close()
                return
            }

            if (method == "POST" && path == "/api/auth") {
                val reqPin = runCatching { JSONObject(bodyText).optString("pin") }.getOrDefault("")
                if (reqPin == _state.value.pin && reqPin.isNotBlank()) {
                    val tok = UUID.randomUUID().toString()
                    authTokens.add(tok)
                    markExternalRemoteSession("Wi-Fi / Hotspot", socket.inetAddress?.hostAddress ?: "PC Browser")
                    writeHttp(output, 200, "application/json", JSONObject().put("ok", true).put("token", tok).toString().toByteArray())
                } else {
                    writeHttp(output, 401, "application/json", JSONObject().put("ok", false).put("error", "Invalid 6-digit PIN").toString().toByteArray())
                }
                socket.close()
                return
            }

            val authToken = headers["authorization"]?.removePrefix("Bearer ")?.trim().orEmpty()
            val headerPin = headers["x-openagent-pin"].orEmpty()
            val authorized = authToken in authTokens || (headerPin.isNotBlank() && headerPin == _state.value.pin)
            if (!authorized) {
                writeHttp(output, 401, "application/json", JSONObject().put("ok", false).put("error", "Unauthorized").toString().toByteArray())
                socket.close()
                return
            }

            val respJson: JSONObject = when {
                method == "GET" && path == "/api/status" -> JSONObject()
                    .put("ok", true)
                    .put("url", _state.value.wifiUrl)
                    .put("btPanUrl", _state.value.btPanUrl)
                    .put("clients", _state.value.activeWsClients)
                method == "POST" && path == "/api/exec" -> {
                    val j = runCatching { JSONObject(bodyText) }.getOrElse { JSONObject() }
                    j.put("action", "exec").put("transport", "Wi-Fi / Hotspot").put("client", socket.inetAddress?.hostAddress ?: "PC")
                    handleBridgeRpc(context, j)
                }
                method == "GET" && path == "/api/files" -> {
                    handleBridgeRpc(context, JSONObject().put("action", "files").put("path", queryParam(query, "path")))
                }
                method == "GET" && path == "/api/file" -> {
                    handleBridgeRpc(context, JSONObject().put("action", "file_read").put("path", queryParam(query, "path")))
                }
                method == "POST" && path == "/api/file" -> {
                    val j = runCatching { JSONObject(bodyText) }.getOrElse { JSONObject() }
                    j.put("action", "file_write")
                    handleBridgeRpc(context, j)
                }
                method == "GET" && path == "/api/plugins" -> {
                    handleBridgeRpc(
                        context,
                        JSONObject()
                            .put("action", "plugins_search")
                            .put("q", queryParam(query, "q"))
                            .put("agent", queryParam(query, "agent"))
                    )
                }
                method == "POST" && path == "/api/plugins/install" -> {
                    val j = runCatching { JSONObject(bodyText) }.getOrElse { JSONObject() }
                    j.put("action", "plugin_install")
                    handleBridgeRpc(context, j)
                }
                method == "POST" && path == "/api/agent/prompt" -> {
                    val j = runCatching { JSONObject(bodyText) }.getOrElse { JSONObject() }
                    j.put("action", "agent_prompt")
                    handleBridgeRpc(context, j)
                }
                else -> JSONObject().put("ok", false).put("error", "Not found: $path")
            }
            writeHttp(output, 200, "application/json", respJson.toString().toByteArray())
            socket.close()
        } catch (_: Exception) {
            runCatching { socket.close() }
        }
    }

    private fun handleWebSocket(
        context: Context,
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>
    ) {
        val key = headers["sec-websocket-key"] ?: return
        val acceptRaw = MessageDigest.getInstance("SHA-1")
            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
        val accept = Base64.encodeToString(acceptRaw, Base64.NO_WRAP)
        val hs = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        output.write(hs.toByteArray())
        output.flush()

        socket.soTimeout = 0
        wsClients.add(socket)
        _state.value = _state.value.copy(
            activeWsClients = wsClients.size,
            remoteSessionActive = true,
            remoteTransport = "Wi-Fi / Hotspot",
            remoteClientLabel = socket.inetAddress?.hostAddress ?: "PC Terminal"
        )
        sendWsText(output, JSONObject().put("type", "banner").put("data", "Openagent Local Web Terminal Connected (${_state.value.wifiUrl})\n$ ").toString())

        try {
            while (_state.value.running && !socket.isClosed) {
                val frame = readWsTextFrame(input) ?: break
                val req = runCatching { JSONObject(frame) }.getOrNull()
                if (req != null && req.optString("type") == "exec") {
                    val cmd = req.optString("cmd")
                    val res = executeLocalShell(context, cmd)
                    val outText = res.optString("output") + "\n$ "
                    sendWsText(output, JSONObject().put("type", "output").put("data", outText).toString())
                }
            }
        } catch (_: Exception) {
        } finally {
            wsClients.remove(socket)
            _state.value = _state.value.copy(
                activeWsClients = wsClients.size,
                remoteSessionActive = wsClients.isNotEmpty()
            )
            runCatching { socket.close() }
        }
    }

    private fun executeLocalShell(context: Context, cmd: String): JSONObject {
        val clean = cmd.trim()
        if (clean.isEmpty()) return JSONObject().put("ok", true).put("output", "").put("exitCode", 0)
        return runCatching {
            if (!BuildConfig.IS_PLAY_FLAVOR && LocalEnvironmentManager.isInstalled(context)) {
                val res = runBlocking { LocalEnvironmentManager.executeCommand(clean, context, timeoutSeconds = 60) }
                JSONObject().put("ok", res.exitCode == 0).put("output", res.output).put("exitCode", res.exitCode)
            } else {
                val home = LocalEnvironmentManager.getProjectsDir(context).apply { mkdirs() }
                val pb = ProcessBuilder("/system/bin/sh", "-c", clean).directory(home).redirectErrorStream(true)
                val p = pb.start()
                val out = p.inputStream.bufferedReader().readText()
                val code = p.waitFor()
                JSONObject().put("ok", code == 0).put("output", out).put("exitCode", code)
            }
        }.getOrElse {
            JSONObject().put("ok", false).put("output", it.message ?: "Command failed").put("exitCode", 1)
        }
    }

    private fun resolveWorkspaceFile(context: Context, relPath: String): File {
        val root = LocalEnvironmentManager.getHomeDir(context).canonicalFile
        val clean = relPath.trim().trimStart('/')
        val candidate = if (clean.isEmpty()) root else File(root, clean).canonicalFile
        require(candidate.path.startsWith(root.path)) { "Path escapes workspace" }
        return candidate
    }

    private fun listWorkspaceFiles(context: Context, relPath: String): JSONObject = runCatching {
        val dir = resolveWorkspaceFile(context, relPath)
        val root = LocalEnvironmentManager.getHomeDir(context).canonicalFile
        val entries = JSONArray()
        dir.listFiles().orEmpty()
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(250)
            .forEach { f ->
                entries.put(
                    JSONObject()
                        .put("name", f.name)
                        .put("isDir", f.isDirectory)
                        .put("size", if (f.isFile) f.length() else 0L)
                        .put("path", f.canonicalFile.relativeTo(root).path)
                )
            }
        JSONObject().put("ok", true).put("cwd", dir.relativeTo(root).path).put("entries", entries)
    }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "Failed") }

    private fun readWorkspaceFile(context: Context, relPath: String): JSONObject = runCatching {
        val f = resolveWorkspaceFile(context, relPath)
        if (!f.isFile || f.length() > 1024 * 1024) error("File unavailable or too large (>1MB)")
        JSONObject().put("ok", true).put("path", relPath).put("content", f.readText())
    }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "Failed") }

    private fun writeWorkspaceFile(context: Context, relPath: String, content: String): JSONObject = runCatching {
        val f = resolveWorkspaceFile(context, relPath)
        f.parentFile?.mkdirs()
        f.writeText(content)
        JSONObject().put("ok", true).put("path", relPath)
    }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "Failed") }

    private fun detectLocalAddresses(context: Context): List<String> {
        val out = mutableListOf<String>()
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wm?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                val ip = String.format(
                    "%d.%d.%d.%d",
                    ipInt and 0xff,
                    ipInt shr 8 and 0xff,
                    ipInt shr 16 and 0xff,
                    ipInt shr 24 and 0xff
                )
                if (ip != "0.0.0.0") out.add("lan:$ip")
            }
        }
        runCatching {
            for (iface in NetworkInterface.getNetworkInterfaces().toList()) {
                if (!iface.isUp || iface.isLoopback) continue
                val ifName = iface.name.lowercase()
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        val prefix = if (ifName.contains("bt") || ifName.contains("bnep")) "bt:" else "lan:"
                        if ("$prefix$host" !in out) out.add("$prefix$host")
                    }
                }
            }
        }
        return out
    }

    private fun readHttpHeaders(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var prev = 0
        var count = 0
        while (count < 16_384) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            count++
            if (buf.size() >= 4) {
                val arr = buf.toByteArray()
                val n = arr.size
                if (arr[n - 4] == '\r'.code.toByte() && arr[n - 3] == '\n'.code.toByte() &&
                    arr[n - 2] == '\r'.code.toByte() && arr[n - 1] == '\n'.code.toByte()
                ) {
                    return arr.decodeToString()
                }
            }
            prev = b
        }
        return null
    }

    private fun readExact(input: InputStream, len: Int): ByteArray {
        val out = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = input.read(out, off, len - off)
            if (r <= 0) break
            off += r
        }
        return out
    }

    private fun writeHttp(output: OutputStream, status: Int, contentType: String, body: ByteArray) {
        val msg = if (status == 200) "OK" else if (status == 401) "Unauthorized" else "Error"
        val head = "HTTP/1.1 $status $msg\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        output.write(head.toByteArray())
        output.write(body)
        output.flush()
    }

    private fun sendWsText(output: OutputStream, text: String) {
        val data = text.toByteArray()
        val header = when {
            data.size <= 125 -> byteArrayOf(0x81.toByte(), data.size.toByte())
            data.size <= 65535 -> byteArrayOf(0x81.toByte(), 126.toByte(), (data.size shr 8).toByte(), data.size.toByte())
            else -> return
        }
        synchronized(output) {
            output.write(header)
            output.write(data)
            output.flush()
        }
    }

    private fun readWsTextFrame(input: InputStream): String? {
        val b0 = input.read()
        if (b0 == -1) return null
        val opcode = b0 and 0x0F
        if (opcode == 8) return null
        val b1 = input.read()
        if (b1 == -1) return null
        val masked = (b1 and 0x80) != 0
        var len = b1 and 0x7F
        if (len == 126) {
            val hi = input.read(); val lo = input.read()
            if (hi == -1 || lo == -1) return null
            len = (hi shl 8) or lo
        } else if (len == 127) return null
        val mask = if (masked) readExact(input, 4) else null
        val payload = readExact(input, len)
        if (mask != null) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return payload.decodeToString()
    }

    private fun queryParam(query: String, key: String): String =
        query.split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx) to java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }
            .firstOrNull { it.first == key }?.second.orEmpty()

    /** Self-contained offline PC Browser Dashboard served locally over Wi-Fi/Hotspot or Bluetooth PAN. */
    private fun dashboardHtml(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Openagent Connect to PC — Local Dashboard</title>
<style>
*{box-sizing:border-box;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
body{margin:0;background:#0d1117;color:#e6edf3;display:flex;flex-direction:column;height:100vh}
header{padding:12px 18px;background:#161b22;border-bottom:1px solid #30363d;display:flex;align-items:center;justify-content:space-between}
.badge{background:#238636;color:#fff;padding:3px 9px;border-radius:12px;font-size:12px}
#authGate{margin:auto;background:#161b22;padding:28px;border:1px solid #30363d;border-radius:14px;width:340px;text-align:center}
input,button,select,textarea{background:#0d1117;color:#e6edf3;border:1px solid #30363d;border-radius:8px;padding:9px 12px;font-size:14px}
button{background:#2563eb;border:none;font-weight:600;cursor:pointer}
main{flex:1;display:none;grid-template-columns:280px 1fr;overflow:hidden}
aside{border-right:1px solid #30363d;padding:12px;overflow-y:auto;background:#161b22}
.workspace{display:flex;flex-direction:column;overflow:hidden}
.tabs{display:flex;gap:8px;padding:8px 14px;border-bottom:1px solid #30363d;background:#161b22}
.tab{background:#21262d;padding:6px 14px;border-radius:8px;cursor:pointer;font-size:13px}
.tab.active{background:#2563eb}
.pane{flex:1;padding:14px;overflow-y:auto;display:none}
.pane.active{display:flex;flex-direction:column;gap:10px}
#termOut{flex:1;background:#010409;border:1px solid #30363d;border-radius:10px;padding:12px;font-family:monospace;font-size:13px;overflow-y:auto;white-space:pre-wrap}
.row{display:flex;gap:8px}
.fileItem{padding:6px 8px;border-radius:6px;cursor:pointer;font-size:13px}
.fileItem:hover{background:#21262d}
.pluginCard{border:1px solid #30363d;border-radius:10px;padding:10px;display:flex;justify-content:space-between;align-items:center;gap:12px}
</style>
</head>
<body>
<header>
  <div><strong>Openagent Connect to PC</strong> <span style="opacity:.65;font-size:12px;">Offline Wi-Fi / Bluetooth Bridge</span></div>
  <div id="statusBadge" class="badge">Locked</div>
</header>
<div id="authGate">
  <h3>Enter 6-Digit Phone PIN</h3>
  <p style="font-size:13px;opacity:.75">Check Connect to PC on your Android phone for the session PIN.</p>
  <div class="row" style="margin-top:12px"><input id="pinInput" maxlength="6" placeholder="123456" style="flex:1;text-align:center;letter-spacing:4px;font-size:18px"><button onclick="login()">Connect</button></div>
  <div id="authErr" style="color:#f85149;font-size:12px;margin-top:8px"></div>
</div>
<main id="app">
  <aside>
    <div style="font-weight:700;font-size:12px;opacity:.7;margin-bottom:8px">WORKSPACE FILES</div>
    <div id="cwdBar" style="font-size:11px;opacity:.6;margin-bottom:8px">~/</div>
    <div id="fileList"></div>
  </aside>
  <div class="workspace">
    <div class="tabs">
      <div class="tab active" onclick="showTab(0,this)">Live Terminal</div>
      <div class="tab" onclick="showTab(1,this)">Code Editor</div>
      <div class="tab" onclick="showTab(2,this)">25k+ Plugin Hub</div>
      <div class="tab" onclick="showTab(3,this)">Remote Agent Trigger</div>
    </div>
    <div class="pane active" id="p0">
      <div id="termOut"></div>
      <div class="row"><input id="cmdIn" style="flex:1;font-family:monospace" placeholder="Type shell command (ls, git status, codex, claude)..." onkeydown="if(event.key==='Enter')runCmd()"><button onclick="runCmd()">Run</button></div>
    </div>
    <div class="pane" id="p1">
      <div class="row"><input id="editPath" style="flex:1;font-family:monospace" placeholder="Relative file path"><button onclick="saveFile()">Save to Phone</button></div>
      <textarea id="editBody" style="flex:1;font-family:monospace;line-height:1.45"></textarea>
    </div>
    <div class="pane" id="p2">
      <div class="row"><input id="plugQ" style="flex:1" placeholder="Search 25,000+ Codex / Claude / Antigravity / MCP plugins..."><button onclick="searchPlugins()">Search</button></div>
      <div id="plugList" style="display:flex;flex-direction:column;gap:8px"></div>
    </div>
    <div class="pane" id="p3">
      <div class="row"><select id="agentSel"><option>Antigravity</option><option>Codex</option><option>Claude Code</option><option>OpenCode</option><option>DeepSeek Harness</option></select><input id="promptIn" style="flex:1" placeholder="Send remote prompt straight to phone AI agent..."><button onclick="sendPrompt()">Send Prompt</button></div>
      <div id="promptRes" style="font-size:13px;opacity:.8"></div>
    </div>
  </div>
</main>
<script>
let token='', ws=null;
function api(p,o={}){o.headers=Object.assign({'Authorization':'Bearer '+token,'Content-Type':'application/json'},o.headers||{});return fetch(p,o).then(r=>r.json())}
async function login(){
  const pin=document.getElementById('pinInput').value.trim();
  const r=await fetch('/api/auth',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({pin})}).then(x=>x.json());
  if(!r.ok){document.getElementById('authErr').innerText=r.error||'Invalid PIN';return}
  token=r.token;
  document.getElementById('authGate').style.display='none';
  document.getElementById('app').style.display='grid';
  document.getElementById('statusBadge').innerText='Connected';
  connectWs(); loadFiles(''); searchPlugins();
}
function connectWs(){
  const proto=location.protocol==='https:'?'wss:':'ws:';
  ws=new WebSocket(proto+'//'+location.host+'/ws/pty?token='+encodeURIComponent(token));
  ws.onmessage=e=>{const m=JSON.parse(e.data);const el=document.getElementById('termOut');el.innerText+=m.data;el.scrollTop=el.scrollHeight};
}
function runCmd(){
  const i=document.getElementById('cmdIn');const cmd=i.value;if(!cmd)return;i.value='';
  document.getElementById('termOut').innerText+=cmd+'\n';
  if(ws&&ws.readyState===1){ws.send(JSON.stringify({type:'exec',cmd}))}else{api('/api/exec',{method:'POST',body:JSON.stringify({command:cmd})}).then(r=>{document.getElementById('termOut').innerText+=(r.output||'')+'\n$ '})}
}
function showTab(n,btn){
  document.querySelectorAll('.tab').forEach(t=>t.classList.remove('active'));
  document.querySelectorAll('.pane').forEach(p=>p.classList.remove('active'));
  btn.classList.add('active');document.getElementById('p'+n).classList.add('active');
}
async function loadFiles(p){
  const r=await api('/api/files?path='+encodeURIComponent(p));if(!r.ok)return;
  document.getElementById('cwdBar').innerText='~/'+(r.cwd||'');
  const fl=document.getElementById('fileList');fl.innerHTML='';
  if(p){const up=p.includes('/')?p.substring(0,p.lastIndexOf('/')):'';const d=document.createElement('div');d.className='fileItem';d.innerText='📁 ..';d.onclick=()=>loadFiles(up);fl.appendChild(d)}
  (r.entries||[]).forEach(e=>{const d=document.createElement('div');d.className='fileItem';d.innerText=(e.isDir?'📁 ':'📄 ')+e.name;d.onclick=()=>e.isDir?loadFiles(e.path):openFile(e.path);fl.appendChild(d)});
}
async function openFile(p){
  const r=await api('/api/file?path='+encodeURIComponent(p));if(!r.ok)return alert(r.error);
  document.getElementById('editPath').value=p;document.getElementById('editBody').value=r.content;
  showTab(1,document.querySelectorAll('.tab')[1]);
}
async function saveFile(){
  const path=document.getElementById('editPath').value,content=document.getElementById('editBody').value;
  const r=await api('/api/file',{method:'POST',body:JSON.stringify({path,content})});
  alert(r.ok?'Saved to phone!':r.error);
}
async function searchPlugins(){
  const q=document.getElementById('plugQ').value;
  const r=await api('/api/plugins?q='+encodeURIComponent(q));
  const pl=document.getElementById('plugList');pl.innerHTML='';
  (r.items||[]).forEach(p=>{const div=document.createElement('div');div.className='pluginCard';div.innerHTML='<div><strong>'+p.name+'</strong> <span style="opacity:.6;font-size:11px">['+p.kind+'] '+(p.popularity||'')+'</span><div style="font-size:12px;opacity:.75">'+p.description+'</div></div>';const b=document.createElement('button');b.innerText='Install';b.onclick=async()=>{b.innerText='Installing...';const ir=await api('/api/plugins/install',{method:'POST',body:JSON.stringify({id:p.id})});b.innerText=ir.ok?'Installed':'Failed'};div.appendChild(b);pl.appendChild(div)});
}
async function sendPrompt(){
  const agent=document.getElementById('agentSel').value,prompt=document.getElementById('promptIn').value;
  const r=await api('/api/agent/prompt',{method:'POST',body:JSON.stringify({agent,prompt})});
  document.getElementById('promptRes').innerText=r.ok?'Queued on phone for '+r.agent:r.error;
}
</script>
</body>
</html>
    """.trimIndent()
}
