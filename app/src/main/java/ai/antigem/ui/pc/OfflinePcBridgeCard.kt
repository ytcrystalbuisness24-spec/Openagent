package ai.antigem.ui.pc

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.pc.BluetoothBridgeService
import ai.antigem.data.pc.LocalBridgeForegroundService
import ai.antigem.data.pc.LocalDeviceBridge
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.ui.settings.connections.ConnectionCard
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch

@Composable
fun OfflinePcBridgeSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridgeState by LocalDeviceBridge.state.collectAsState()
    val btState by BluetoothBridgeService.state.collectAsState()

    var modeTab by remember { mutableIntStateOf(0) } // 0 = Wi-Fi / Hotspot, 1 = Bluetooth Direct
    var remoteTargetUrl by remember { mutableStateOf("") }
    var remoteTargetPin by remember { mutableStateOf("") }
    var remoteCmd by remember { mutableStateOf("") }
    var remoteOutput by remember { mutableStateOf("") }
    var sendingRemote by remember { mutableStateOf(false) }
    var selectedBtAddress by remember { mutableStateOf("") }

    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        BluetoothBridgeService.refreshState(context)
        if (BluetoothBridgeService.hasBluetoothPermission(context)) {
            LocalBridgeForegroundService.startBridge(context, withBluetooth = true)
            AppToastHelper.showToast("Bluetooth Direct Bridge ready", ChatToastType.SUCCESS)
        }
    }

    LaunchedEffect(Unit) {
        BluetoothBridgeService.refreshState(context)
    }

    // Live Remote Session Banner
    if (bridgeState.remoteSessionActive) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.size(9.dp).background(Color(0xFF16A34A), CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Remote Session Active (${bridgeState.remoteTransport})",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (bridgeState.remoteClientLabel.isNotBlank()) {
                        Text(
                            "Client: ${bridgeState.remoteClientLabel}",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    onClick = {
                        LocalDeviceBridge.killRemoteSessions()
                        AppToastHelper.showToast("Remote sessions disconnected", ChatToastType.INFO)
                    }
                ) {
                    Text("Kill Session", fontSize = 11.5.sp)
                }
            }
        }
    }

    ConnectionCard {
        Text(
            "OFFLINE LOCAL BRIDGE · WI-FI & BLUETOOTH",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
        Text(
            "Connect any PC browser or terminal strictly over your local Wi-Fi, Mobile Hotspot, or direct Bluetooth SPP — zero internet or cloud relay required.",
            fontSize = 12.sp,
            lineHeight = 16.5.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = modeTab == 0,
                onClick = { modeTab = 0 },
                leadingIcon = { Icon(Icons.Outlined.Wifi, null, Modifier.size(16.dp)) },
                label = { Text("Wi-Fi / Hotspot") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = modeTab == 1,
                onClick = {
                    modeTab = 1
                    BluetoothBridgeService.refreshState(context)
                },
                leadingIcon = { Icon(Icons.Outlined.Bluetooth, null, Modifier.size(16.dp)) },
                label = { Text("Bluetooth Direct") },
                modifier = Modifier.weight(1f)
            )
        }

        if (modeTab == 0) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (bridgeState.running) "Local Web IDE & Terminal Bridge Active" else "Local Wi-Fi / Hotspot Bridge",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp
                    )
                    Text(
                        if (bridgeState.running) "Serves xterm web terminal, workspace file editor & 25k+ Plugin Hub"
                        else "Bind local LAN/Hotspot HTTP + WebSocket dashboard with QR & 6-digit PIN",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
                Switch(
                    checked = bridgeState.running,
                    onCheckedChange = { on ->
                        if (on) LocalBridgeForegroundService.startBridge(context, withBluetooth = btState.listening)
                        else LocalBridgeForegroundService.stopBridge(context)
                    }
                )
            }

            if (bridgeState.running) {
                val qrBitmap = remember(bridgeState.wifiUrl) { renderQrBitmap(bridgeState.wifiUrl) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "PC Connect QR Code",
                            modifier = Modifier.size(116.dp).clip(RoundedCornerShape(10.dp))
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Open on PC Browser:", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(bridgeState.wifiUrl, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        if (bridgeState.btPanUrl.isNotBlank()) {
                            Text("BT PAN: ${bridgeState.btPanUrl}", fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("6-Digit Session PIN:", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            bridgeState.pin,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 20.sp,
                            letterSpacing = 3.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            copyText(context, "${bridgeState.wifiUrl}  PIN: ${bridgeState.pin}")
                            AppToastHelper.showToast("URL & PIN copied", ChatToastType.SUCCESS)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy URL & PIN")
                    }
                    OutlinedButton(
                        onClick = { LocalDeviceBridge.refreshNetworkUrls(context) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Refresh IP")
                    }
                }
            }
        } else {
            // Mode B: Offline Bluetooth Direct SPP & Paired PC Selector
            if (!btState.supported) {
                Text("Bluetooth hardware not detected on this device.", color = MaterialTheme.colorScheme.error, fontSize = 12.5.sp)
            } else if (!btState.hasPermission) {
                Text(
                    "Grant Bluetooth permission to enable offline RFCOMM / SPP PC bridge and control paired PCs without Wi-Fi.",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                        } else {
                            arrayOf(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN)
                        }
                        btPermLauncher.launch(perms)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Bluetooth, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Enable Bluetooth Direct Access")
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (btState.listening) "Bluetooth SPP Listener Active" else "Start Bluetooth Direct Bridge",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp
                        )
                        Text(
                            btState.lastStatus + if (bridgeState.pin.isNotBlank()) " · PIN ${bridgeState.pin}" else "",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = btState.listening,
                        onCheckedChange = { on ->
                            if (on) LocalBridgeForegroundService.startBridge(context, withBluetooth = true)
                            else BluetoothBridgeService.stopListening()
                        }
                    )
                }

                Text(
                    "Paired Bluetooth PCs (${btState.pairedDevices.size}):",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (btState.pairedDevices.isEmpty()) {
                    Text(
                        "No paired Bluetooth devices found. Pair your PC in Android Bluetooth Settings first.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    btState.pairedDevices.take(6).forEach { dev ->
                        val picked = selectedBtAddress == dev.address
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth().clickable { selectedBtAddress = dev.address }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Computer, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(dev.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(dev.address, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                                Text(if (picked) "Selected" else "Select", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        val pin = bridgeState.pin.ifBlank { "123456" }
                        copyText(context, BluetoothBridgeService.pcCompanionScript(pin))
                        AppToastHelper.showToast("PC Bluetooth Companion script copied", ChatToastType.SUCCESS)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Code, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy PC Bluetooth Companion Script (Python)")
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

        // Phone-to-PC Two-Way Offline Remote Control
        Text(
            "PHONE-TO-PC LOCAL REMOTE CONTROL",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
        if (modeTab == 0) {
            OutlinedTextField(
                value = remoteTargetUrl,
                onValueChange = { remoteTargetUrl = it },
                label = { Text("PC Local Bridge URL (e.g. http://192.168.1.25:7860)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = remoteTargetPin,
                onValueChange = { remoteTargetPin = it.take(8) },
                label = { Text("PC PIN") },
                singleLine = true,
                modifier = Modifier.weight(0.35f)
            )
            OutlinedTextField(
                value = remoteCmd,
                onValueChange = { remoteCmd = it },
                label = { Text("Command to run on PC") },
                singleLine = true,
                modifier = Modifier.weight(0.65f)
            )
        }
        Button(
            enabled = !sendingRemote && remoteCmd.isNotBlank() && ((modeTab == 0 && remoteTargetUrl.isNotBlank()) || (modeTab == 1 && selectedBtAddress.isNotBlank())),
            onClick = {
                scope.launch {
                    sendingRemote = true
                    val res = if (modeTab == 0) {
                        LocalDeviceBridge.sendCommandToLanPc(remoteTargetUrl, remoteTargetPin, remoteCmd)
                    } else {
                        BluetoothBridgeService.sendCommandToPairedPc(context, selectedBtAddress, remoteTargetPin, remoteCmd)
                    }
                    sendingRemote = false
                    remoteOutput = res.getOrElse { "Error: ${it.message}" }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (sendingRemote) "Sending…" else "Send Command to PC (${if (modeTab == 0) "Local Wi-Fi" else "Bluetooth SPP"})")
        }
        if (remoteOutput.isNotBlank()) {
            Text(
                remoteOutput.take(1500),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun renderQrBitmap(content: String, sizePx: Int = 380): Bitmap? = runCatching {
    if (content.isBlank()) return@runCatching null
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
    for (x in 0 until sizePx) {
        for (y in 0 until sizePx) {
            bmp.setPixel(x, y, if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE)
        }
    }
    bmp
}.getOrNull()

private fun copyText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Openagent PC Bridge", text))
}
