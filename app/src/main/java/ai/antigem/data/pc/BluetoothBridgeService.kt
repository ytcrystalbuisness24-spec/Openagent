package ai.antigem.data.pc

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

data class PairedBtDevice(
    val name: String,
    val address: String
)

data class BluetoothBridgeState(
    val supported: Boolean = true,
    val enabled: Boolean = false,
    val hasPermission: Boolean = false,
    val listening: Boolean = false,
    val connectedPcName: String = "",
    val pairedDevices: List<PairedBtDevice> = emptyList(),
    val lastStatus: String = "Idle"
)

/**
 * Offline Bluetooth RFCOMM/SPP Direct Bridge & Paired PC Remote Control.
 * Allows PCs to pair and control Openagent without Wi-Fi/router or internet, and lets the phone
 * execute commands on a paired PC over local Bluetooth serial/RFCOMM.
 */
object BluetoothBridgeService {

    private const val TAG = "BluetoothBridge"
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(BluetoothBridgeState())
    val state: StateFlow<BluetoothBridgeState> = _state.asStateFlow()

    @Volatile private var serverSocket: BluetoothServerSocket? = null
    @Volatile private var acceptJob: Job? = null
    private val clientSockets = CopyOnWriteArrayList<BluetoothSocket>()

    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun adapter(context: Context): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter ?: @Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter()
    }

    @SuppressLint("MissingPermission")
    fun refreshState(context: Context) {
        val btAdapter = adapter(context)
        val perm = hasBluetoothPermission(context)
        val devices = if (btAdapter != null && btAdapter.isEnabled && perm) {
            runCatching {
                btAdapter.bondedDevices.orEmpty().map { d ->
                    PairedBtDevice(d.name ?: "Bluetooth PC", d.address)
                }.sortedBy { it.name.lowercase() }
            }.getOrDefault(emptyList())
        } else emptyList()

        _state.value = _state.value.copy(
            supported = btAdapter != null,
            enabled = btAdapter?.isEnabled == true,
            hasPermission = perm,
            pairedDevices = devices
        )
    }

    @SuppressLint("MissingPermission")
    fun startListening(context: Context) {
        val app = context.applicationContext
        refreshState(app)
        val btAdapter = adapter(app)
        if (btAdapter == null || !btAdapter.isEnabled || !hasBluetoothPermission(app)) {
            _state.value = _state.value.copy(lastStatus = "Enable Bluetooth & grant Bluetooth Connect permission")
            return
        }
        if (_state.value.listening && serverSocket != null) return

        runCatching {
            serverSocket = btAdapter.listenUsingRfcommWithServiceRecord("OpenagentPCBridge", SPP_UUID)
            _state.value = _state.value.copy(listening = true, lastStatus = "Listening on Bluetooth SPP (RFCOMM)")
            acceptJob?.cancel()
            acceptJob = scope.launch {
                while (_state.value.listening) {
                    val sock = runCatching { serverSocket?.accept() }.getOrNull() ?: break
                    clientSockets.add(sock)
                    launch { handleRfcommClient(app, sock) }
                }
            }
        }.onFailure { err ->
            _state.value = _state.value.copy(listening = false, lastStatus = "Bluetooth listener error: ${err.message}")
        }
    }

    fun stopListening() {
        _state.value = _state.value.copy(listening = false, connectedPcName = "", lastStatus = "Stopped")
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        disconnectClients()
    }

    fun disconnectClients() {
        clientSockets.forEach { runCatching { it.close() } }
        clientSockets.clear()
        _state.value = _state.value.copy(connectedPcName = "")
    }

    @SuppressLint("MissingPermission")
    private fun handleRfcommClient(context: Context, sock: BluetoothSocket) {
        val devName = runCatching { sock.remoteDevice?.name ?: sock.remoteDevice?.address }.getOrNull() ?: "Paired PC"
        var authenticated = false
        _state.value = _state.value.copy(connectedPcName = devName, lastStatus = "Connected to $devName")
        LocalDeviceBridge.markExternalRemoteSession("Bluetooth SPP", devName)

        try {
            val reader = BufferedReader(InputStreamReader(sock.inputStream))
            val out = sock.outputStream
            while (_state.value.listening && sock.isConnected) {
                val line = reader.readLine() ?: break
                val req = runCatching { JSONObject(line) }.getOrNull() ?: continue
                if (!authenticated) {
                    val pin = req.optString("pin")
                    val expected = LocalDeviceBridge.state.value.pin
                    if (expected.isNotBlank() && pin == expected) {
                        authenticated = true
                        out.write((JSONObject().put("ok", true).put("msg", "Authenticated over Bluetooth SPP").toString() + "\n").toByteArray())
                        out.flush()
                    } else {
                        out.write((JSONObject().put("ok", false).put("error", "Invalid 6-digit PIN").toString() + "\n").toByteArray())
                        out.flush()
                    }
                    continue
                }
                req.put("transport", "Bluetooth SPP").put("client", devName)
                val resp = LocalDeviceBridge.handleBridgeRpc(context, req)
                out.write((resp.toString() + "\n").toByteArray())
                out.flush()
            }
        } catch (_: Exception) {
        } finally {
            clientSockets.remove(sock)
            runCatching { sock.close() }
            if (clientSockets.isEmpty()) {
                _state.value = _state.value.copy(connectedPcName = "", lastStatus = "Listening on Bluetooth SPP (RFCOMM)")
            }
        }
    }

    /** Phone-to-PC outgoing Bluetooth RFCOMM command for local paired PCs (offline, no internet). */
    @SuppressLint("MissingPermission")
    suspend fun sendCommandToPairedPc(
        context: Context,
        deviceAddress: String,
        pin: String,
        command: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(hasBluetoothPermission(context)) { "Bluetooth permission not granted" }
            val btAdapter = adapter(context) ?: error("Bluetooth unavailable")
            val dev = btAdapter.getRemoteDevice(deviceAddress)
            btAdapter.cancelDiscovery()
            dev.createRfcommSocketToServiceRecord(SPP_UUID).use { sock ->
                sock.connect()
                val out = sock.outputStream
                val reader = BufferedReader(InputStreamReader(sock.inputStream))
                val authLine = JSONObject().put("pin", pin).toString() + "\n"
                out.write(authLine.toByteArray())
                out.flush()
                val cmdLine = JSONObject().put("action", "exec").put("command", command).toString() + "\n"
                out.write(cmdLine.toByteArray())
                out.flush()
                reader.readLine() ?: "{\"ok\":true,\"output\":\"Sent over Bluetooth\"}"
            }
        }
    }

    fun pcCompanionScript(pin: String): String = """
        |# Openagent Bluetooth SPP Companion Bridge (Run on PC with Python 3)
        |import http.server, json, socket
        |PHONE_BT_MAC = "XX:XX:XX:XX:XX:XX"  # Replace with Phone Bluetooth MAC
        |PIN = "$pin"
        |bt = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
        |bt.connect((PHONE_BT_MAC, 1))
        |bt.sendall((json.dumps({"pin": PIN}) + "\n").encode())
        |print(bt.recv(4096).decode())
        |while True:
        |    cmd = input("openagent-bt> ")
        |    bt.sendall((json.dumps({"action": "exec", "command": cmd}) + "\n").encode())
        |    print(bt.recv(65536).decode())
    """.trimMargin()
}
