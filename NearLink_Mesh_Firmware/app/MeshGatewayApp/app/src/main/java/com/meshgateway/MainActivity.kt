package com.meshgateway

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.*
import java.io.File
import java.io.FileOutputStream
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class AppTab { MESH, AI, MONITOR }

class MainActivity : ComponentActivity() {

    private lateinit var ble: BleManager
    private val handler = Handler(Looper.getMainLooper())

    private val _pickedImageUri = mutableStateOf<Uri?>(null)

    private val imagePicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        _pickedImageUri.value = uri
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filter { !it.value }.keys
        if (denied.isEmpty()) {
            handler.postDelayed({ doScan() }, 600)
        } else {
            Toast.makeText(this, "权限被拒绝: $denied", Toast.LENGTH_LONG).show()
        }
    }

    private fun doScan() {
        try {
            val result = ble.startScan()
            if (result != "OK") Toast.makeText(this, result, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "doScan崩溃: ${t.javaClass.simpleName}: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun scanWithPermission() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        val needed = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) doScan() else permLauncher.launch(needed.toTypedArray())
    }

    private val _crashLog = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("crash", MODE_PRIVATE)
        val lastCrash = prefs.getString("last_crash", "") ?: ""
        if (lastCrash.isNotEmpty()) {
            _crashLog.value = "上次崩溃: $lastCrash"
            prefs.edit().remove("last_crash").apply()
        }
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val msg = "${throwable.javaClass.simpleName}: ${throwable.message}\n${throwable.stackTrace.take(5).joinToString("\n") { "  at ${it}" }}"
                getSharedPreferences("crash", MODE_PRIVATE).edit().putString("last_crash", msg).commit()
            } catch (_: Throwable) {}
            defaultHandler?.uncaughtException(thread, throwable)
        }

        ble = BleManager(applicationContext)
        ble.init()

        setContent {
            MeshTheme {
                MeshApp(
                    ble = ble, onScan = { scanWithPermission() }, crashLog = _crashLog,
                    pickedImageUri = _pickedImageUri,
                    onPickImage = { imagePicker.launch("image/*") },
                    contentResolver = { uri -> contentResolver.openInputStream(uri) }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { ble.disconnect() } catch (_: Exception) {}
    }
}

data class LogEntry(
    val msg: String,
    val time: String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
)

data class ImageResolution(val width: Int, val height: Int, val label: String)

val IMG_RESOLUTIONS_4IN = listOf(
    ImageResolution(MeshProtocol.EPD_PANEL_WIDTH, MeshProtocol.EPD_PANEL_HEIGHT, "400×600"),
    ImageResolution(600, 400, "600×400 横"),
)

val IMG_RESOLUTIONS_7IN3 = listOf(
    ImageResolution(800, 480, "800×480"),
    ImageResolution(480, 800, "480×800 横"),
)

val IMG_RESOLUTIONS = IMG_RESOLUTIONS_4IN + IMG_RESOLUTIONS_7IN3

fun defaultResolutionForNode(node: MeshNode, bitmap: Bitmap): ImageResolution {
    val landscape = bitmap.width > bitmap.height
    return when (MeshProtocol.effectivePanelId(node)) {
        MeshProtocol.PANEL_7IN3E ->
            if (landscape) IMG_RESOLUTIONS_7IN3[0] else IMG_RESOLUTIONS_7IN3[1]
        else ->
            if (landscape) IMG_RESOLUTIONS_4IN[1] else IMG_RESOLUTIONS_4IN[0]
    }
}

/* ════════════════════════════════════════════════════════════
 *  节点图片持久化工具
 * ════════════════════════════════════════════════════════════ */

object NodeImageStore {
    private const val DIR_NAME = "node_images"

    private fun getDir(context: Context): File {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun save(context: Context, nodeAddr: Int, bitmap: Bitmap) {
        try {
            val file = File(getDir(context), "node_${String.format("%04X", nodeAddr)}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (_: Exception) {}
    }

    fun load(context: Context, nodeAddr: Int): Bitmap? {
        return try {
            val file = File(getDir(context), "node_${String.format("%04X", nodeAddr)}.png")
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (_: Exception) { null }
    }

    fun loadAll(context: Context): Map<Int, Bitmap> {
        val dir = getDir(context)
        val map = mutableMapOf<Int, Bitmap>()
        dir.listFiles()?.forEach { file ->
            try {
                val name = file.nameWithoutExtension // e.g. "node_0A01"
                if (name.startsWith("node_")) {
                    val addrHex = name.removePrefix("node_")
                    val addr = addrHex.toInt(16)
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    if (bmp != null) map[addr] = bmp
                }
            } catch (_: Exception) {}
        }
        return map
    }
}

/* ════════════════════════════════════════════════════════════
 *  MeshApp — 主 Composable
 * ════════════════════════════════════════════════════════════ */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshApp(
    ble: BleManager, onScan: () -> Unit, crashLog: MutableState<String> = mutableStateOf(""),
    pickedImageUri: MutableState<Uri?>, onPickImage: () -> Unit,
    contentResolver: (Uri) -> java.io.InputStream?
) {
    val state by ble.connState.collectAsState()
    val devices by ble.scannedDevices.collectAsState()
    val devName by ble.deviceName.collectAsState()
    val debug by ble.debugInfo.collectAsState()

    var nodes by remember { mutableStateOf(listOf<MeshNode>()) }
    var gwAddr by remember { mutableStateOf(0) }
    var logs by remember { mutableStateOf(listOf<LogEntry>()) }

    val cccdReady by ble.cccdReady.collectAsState()
    val topoQuerying by ble.topoQuerying.collectAsState()
    val imgSendState by ble.imageSendState.collectAsState()
    val gatewayMtu by ble.gatewayMtu.collectAsState()
    val connectedRssi by ble.connectedRssi.collectAsState()

    var dlgNode by remember { mutableStateOf<MeshNode?>(null) }
    var textDlgNode by remember { mutableStateOf<MeshNode?>(null) }
    var imgTargetNode by remember { mutableStateOf<MeshNode?>(null) }
    var imgCropBitmap by remember { mutableStateOf<Bitmap?>(null) }           // 原图 → 裁剪对话框
    var imgPreviewData by remember { mutableStateOf<ImagePreviewData?>(null) } // 裁剪后 → 预览

    val appContext = LocalContext.current.applicationContext
    var lastSentBitmaps by remember { mutableStateOf(NodeImageStore.loadAll(appContext)) }

    var mcastSelected by remember { mutableStateOf(setOf<Int>()) }
    var mcastSendTargets by remember { mutableStateOf<List<Int>>(emptyList()) }
    var pendingSaveBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingSaveAddrs by remember { mutableStateOf<List<Int>>(emptyList()) }
    var activeTab by remember { mutableStateOf(AppTab.MESH) }
    var monitor by remember { mutableStateOf(GatewaySnapshot()) }

    fun monEvent(level: MonitorEventLevel, message: String) {
        monitor = monitor.pushEvent(level, message)
    }

    val imageBusy = imgSendState is BleManager.ImageSendState.Sending
            || imgSendState is BleManager.ImageSendState.WaitingAck
            || imgSendState is BleManager.ImageSendState.Finishing
            || imgSendState is BleManager.ImageSendState.MeshTransfer
            || imgSendState is BleManager.ImageSendState.MulticastTransfer

    fun clearTopologyState() { nodes = listOf(); gwAddr = 0; logs = listOf(); mcastSelected = emptySet() }
    fun addLog(s: String) { logs = (logs + LogEntry(s)).takeLast(50) }

    DisposableEffect(ble) {
        ble.onMessage = { msg ->
            when (msg) {
                is UpstreamMessage.Topology -> {
                    gwAddr = msg.gatewayAddr
                    val gwHex = h4(msg.gatewayAddr)
                    ble.updateDeviceName("sle_gw_$gwHex")
                    val gwNode = MeshProtocol.enrichNode(
                        MeshNode(msg.gatewayAddr, 0, ble.gatewayRole(), ble.gatewayPanelId())
                    )
                    val allNodes = mutableListOf(gwNode)
                    allNodes.addAll(msg.nodes.map { MeshProtocol.enrichNode(it) })
                    nodes = allNodes
                    monitor = monitor.copy(
                        gatewayAddr = msg.gatewayAddr,
                        nodes = allNodes,
                        lastTopoAt = System.currentTimeMillis(),
                        topoQueryCount = monitor.topoQueryCount + 1,
                    ).pushEvent(MonitorEventLevel.INFO, "拓扑更新: ${allNodes.size} 节点")
                    addLog("拓扑: 网关 0x$gwHex (${gwNode.summaryLabel()}), ${allNodes.size} 节点")
                }
                is UpstreamMessage.PanelCaps -> {
                    val byAddr = nodes.associateBy { it.addr }.toMutableMap()
                    for (cap in msg.entries) {
                        byAddr[cap.addr] = MeshProtocol.enrichNode(
                            MeshNode(
                                cap.addr,
                                if (cap.hops != 0) cap.hops else (byAddr[cap.addr]?.hops ?: 1),
                                cap.role,
                                cap.panelId,
                            )
                        )
                    }
                    nodes = byAddr.values.sortedWith(compareBy<MeshNode> { it.hops }.thenBy { it.addr })
                    addLog("屏型: ${msg.entries.size} 个节点已标注")
                }
                is UpstreamMessage.DataFromNode -> {
                    addLog("← [0x${h4(msg.srcAddr)}] ${msg.payload.decodeToStringOrHex()}")
                }
                is UpstreamMessage.ImageAck -> {
                    addLog("← [0x${h4(msg.srcAddr)}] 图片ACK seq=${msg.seq} status=${msg.status}")
                }
                is UpstreamMessage.ImageResult -> {
                    val t = when (msg.status) { MeshProtocol.IMG_RESULT_OK -> "成功"; MeshProtocol.IMG_RESULT_OOM -> "内存不足"; MeshProtocol.IMG_RESULT_TIMEOUT -> "超时"; MeshProtocol.IMG_RESULT_CANCEL -> "已取消"; MeshProtocol.IMG_RESULT_CRC_ERR -> "CRC校验失败"; else -> "未知(${msg.status})" }
                    val ok = msg.status == MeshProtocol.IMG_RESULT_OK
                    monitor = monitor.copy(
                        imagesSent = monitor.imagesSent + 1,
                        imagesOk = if (ok) monitor.imagesOk + 1 else monitor.imagesOk,
                        imagesFail = if (ok) monitor.imagesFail else monitor.imagesFail + 1,
                    ).pushEvent(
                        if (ok) MonitorEventLevel.SUCCESS else MonitorEventLevel.ERROR,
                        "图片结果 0x${h4(msg.srcAddr)}: $t",
                    )
                    addLog("← [0x${h4(msg.srcAddr)}] 图片结果: $t")
                }
                is UpstreamMessage.ImageMissing -> {
                    monitor = monitor.pushEvent(MonitorEventLevel.WARN, "缺包 ${msg.totalMissing}，网关补包中")
                    addLog("← [0x${h4(msg.srcAddr)}] 缺包${msg.totalMissing}个, 网关自主补包中")
                }
                is UpstreamMessage.ImageProgress -> {
                    val phase = if (msg.phase == 0) "传输" else "补包"
                    monitor = monitor.copy(meshRx = msg.rxCount, meshTotal = msg.total)
                    addLog("← [0x${h4(msg.srcAddr)}] Mesh${phase}: ${msg.rxCount}/${msg.total}")
                }
                is UpstreamMessage.MulticastProgress -> {
                    val statusText = when (msg.latestStatus) { 0 -> "成功"; 1 -> "OOM"; 2 -> "超时"; 4 -> "CRC"; else -> "失败(${msg.latestStatus})" }
                    monitor = monitor.copy(
                        multicastDone = msg.completedCount,
                        multicastTotal = msg.totalTargets,
                    )
                    addLog("← 组播 ${msg.completedCount}/${msg.totalTargets} [0x${h4(msg.latestAddr)}] $statusText")
                }
            }
        }
        onDispose { ble.onMessage = null }
    }

    LaunchedEffect(cccdReady) {
        if (cccdReady && state == BleManager.ConnState.CONNECTED) {
            kotlinx.coroutines.delay(200)
            if (ble.queryTopology()) addLog("→ 自动查询拓扑")
        }
    }

    // 定时自动查询拓扑 (每30秒, 图片传输中/操作对话框打开时跳过)
    LaunchedEffect(state, cccdReady) {
        if (state == BleManager.ConnState.CONNECTED && cccdReady) {
            while (isActive) {
                delay(30_000L)
                val inSendFlow = dlgNode != null || textDlgNode != null
                        || imgTargetNode != null || imgCropBitmap != null || imgPreviewData != null
                if (!ble.isImageBusy && !inSendFlow
                    && state == BleManager.ConnState.CONNECTED && mcastSelected.isEmpty()) {
                    if (ble.queryTopology()) addLog("→ 自动刷新拓扑")
                }
            }
        }
    }

    // 用户选图 → 打开裁剪
    LaunchedEffect(pickedImageUri.value) {
        val uri = pickedImageUri.value ?: return@LaunchedEffect
        pickedImageUri.value = null
        try {
            val bmp = loadOrientedBitmap(contentResolver, uri)
            if (bmp != null) imgCropBitmap = bmp
        } catch (e: Exception) { addLog("图片读取失败: ${e.message}") }
    }

    LaunchedEffect(state, devName, debug, gatewayMtu, connectedRssi, nodes, gwAddr, imgSendState) {
        val (phase, detail, progress) = mapImageSendState(imgSendState)
        monitor = monitor.copy(
            connState = mapConnState(state),
            deviceName = devName,
            rssi = connectedRssi,
            mtu = gatewayMtu,
            mtuReady = ble.mtuReady(),
            debugInfo = debug,
            gatewayAddr = gwAddr,
            nodes = nodes,
            transferPhase = phase,
            transferDetail = detail,
            transferProgress = progress,
        )
    }

    LaunchedEffect(state) {
        when (state) {
            BleManager.ConnState.CONNECTED -> {
                monitor = monitor.copy(connectedAt = System.currentTimeMillis())
                monEvent(MonitorEventLevel.SUCCESS, "BLE 已连接")
                ble.refreshRssi()
            }
            BleManager.ConnState.DISCONNECTED -> {
                if (monitor.connectedAt != null) {
                    monitor = monitor.copy(
                        connectedAt = null,
                        gatewayAddr = 0,
                        nodes = emptyList(),
                        meshRx = 0,
                        meshTotal = 0,
                        multicastDone = 0,
                        multicastTotal = 0,
                    )
                    monEvent(MonitorEventLevel.WARN, "BLE 已断开")
                }
            }
            else -> {}
        }
    }

    LaunchedEffect(state) {
        if (state == BleManager.ConnState.CONNECTED) {
            while (isActive) {
                delay(15_000)
                ble.refreshRssi()
            }
        }
    }

    BackHandler(enabled = state == BleManager.ConnState.CONNECTED || state == BleManager.ConnState.CONNECTING) {
        clearTopologyState(); ble.disconnect()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Mesh MAX", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text("4″ + 7.3″ 墨水屏", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                actions = {
                    Box(Modifier.padding(end = 16.dp).size(10.dp).clip(CircleShape).background(
                        when (state) {
                            BleManager.ConnState.CONNECTED -> AppColors.Connected
                            BleManager.ConnState.CONNECTING -> AppColors.Connecting
                            BleManager.ConnState.SCANNING -> AppColors.Scanning
                            else -> AppColors.Disconnected
                        }
                    ))
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = activeTab == AppTab.MESH,
                    onClick = { activeTab = AppTab.MESH },
                    icon = { Icon(Icons.Default.Image, contentDescription = null) },
                    label = { Text("发图") },
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.AI,
                    onClick = { activeTab = AppTab.AI },
                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                    label = { Text("AI") },
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.MONITOR,
                    onClick = { activeTab = AppTab.MONITOR },
                    icon = { Icon(Icons.Default.MonitorHeart, contentDescription = null) },
                    label = { Text("监控") },
                )
            }
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).background(MaterialTheme.colorScheme.background)) {
            if (activeTab == AppTab.MONITOR) {
                GatewayMonitorPanel(
                    snap = monitor,
                    topoQuerying = topoQuerying,
                    cccdReady = cccdReady,
                    imageBusy = imageBusy,
                    onQueryTopo = {
                        if (!ble.isImageBusy && ble.queryTopology()) {
                            addLog("→ 查询拓扑")
                            monEvent(MonitorEventLevel.INFO, "手动查询拓扑")
                        }
                    },
                )
            } else when (state) {
                BleManager.ConnState.DISCONNECTED, BleManager.ConnState.SCANNING ->
                    if (activeTab == AppTab.MESH) {
                        ScanPage(state == BleManager.ConnState.SCANNING, devices, onScan, debug, crashLog.value) {
                            clearTopologyState(); ble.connect(it)
                        }
                    } else {
                        AiInkTimePanel(
                            connected = false,
                            nodes = emptyList(),
                            imageBusy = imageBusy,
                            onLog = { addLog(it) },
                            onImageReady = { _, _ -> },
                        )
                    }
                BleManager.ConnState.CONNECTING -> CenterContent("正在连接 $devName ...")
                BleManager.ConnState.CONNECTED ->
                    when (activeTab) {
                        AppTab.MESH -> ConnectedPage(devName, ble.connectedDeviceType, gwAddr, nodes, logs, debug, topoQuerying, cccdReady, imgSendState,
                        multicastSelected = mcastSelected,
                        onQueryTopo = { if (!ble.isImageBusy && ble.queryTopology()) addLog("→ 查询拓扑") },
                        onDisconnect = { clearTopologyState(); ble.disconnect() },
                        onNodeClick = { if (!imageBusy) dlgNode = it },
                        onCancelImage = { ble.cancelImageSend(); addLog("→ 取消图片传输") },
                        onToggleMulticast = { addr ->
                            mcastSelected = if (addr in mcastSelected) mcastSelected - addr else mcastSelected + addr
                        },
                        onMulticastSend = {
                            if (mcastSelected.isNotEmpty() && !imageBusy) {
                                mcastSendTargets = mcastSelected.toList()
                                imgTargetNode = MeshNode(0xFFFF, 0)
                                onPickImage()
                            }
                        },
                        onNodeLongPress = { node ->
                            if (!imageBusy) {
                                if (mcastSelected.isNotEmpty()) {
                                    mcastSelected = emptySet()
                                } else {
                                    mcastSelected = mcastSelected + node.addr
                                }
                            }
                        }
                    )
                        AppTab.AI -> AiInkTimePanel(
                            connected = true,
                            nodes = nodes,
                            imageBusy = imageBusy,
                            onLog = { addLog(it) },
                            onImageReady = { bmp, node ->
                                imgTargetNode = node
                                imgCropBitmap = bmp
                                activeTab = AppTab.MESH
                            },
                        )
                        AppTab.MONITOR -> Unit
                    }
            }

            /* ── 节点操作选择 ── */
            dlgNode?.let { node ->
                NodeActionDialog(node, lastSentBitmap = lastSentBitmaps[node.addr], onDismiss = { dlgNode = null },
                    onSendText = { dlgNode = null; textDlgNode = node },
                    onSendImage = { dlgNode = null; imgTargetNode = node; onPickImage() }
                )
            }

            /* ── 文本发送 ── */
            textDlgNode?.let { node ->
                SendDialog(node, onDismiss = { textDlgNode = null }, onSend = { txt ->
                    if (!imageBusy) { ble.sendToNode(node.addr, txt.toByteArray()); addLog("→ [0x${h4(node.addr)}] $txt") }
                    textDlgNode = null
                })
            }

            /* ── 裁剪对话框 ── */
            val cropBmp = imgCropBitmap
            val cropNode = imgTargetNode
            if (cropBmp != null && cropNode != null) {
                CropImageDialog(
                    originalBitmap = cropBmp, node = cropNode,
                    multicastCount = mcastSendTargets.size,
                    onDismiss = { imgCropBitmap = null; imgTargetNode = null; mcastSendTargets = emptyList() },
                    onConfirm = { cropped, res, isLandscapeCrop ->
                        imgCropBitmap = null
                        imgPreviewData = ImagePreviewData(cropNode, cropped, res, mcastSendTargets, isLandscapeCrop)
                    }
                )
            }

            /* ── 预览 & 发送 ── */
            imgPreviewData?.let { data ->
                ImagePreviewDialog(data, onDismiss = { imgPreviewData = null; imgTargetNode = null; mcastSendTargets = emptyList() },
                    onSend = { processedData, w, h, mode, imgMode, previewBmp ->
                        val modeTip = when (imgMode) {
                            MeshProtocol.IMG_MODE_JPEG -> " JPEG"
                            MeshProtocol.IMG_MODE_RLE -> " RLE"
                            else -> " 4bpp"
                        }
                        if (data.multicastTargets.isNotEmpty()) {
                            val ok = ble.sendImageMulticast(data.multicastTargets, processedData, w, h, imgMode)
                            if (ok) {
                                pendingSaveBitmap = previewBmp
                                pendingSaveAddrs = data.multicastTargets
                                addLog("→ 组播图片 ${w}x${h} → ${data.multicastTargets.size}个节点 ${processedData.size}B$modeTip")
                            } else addLog("组播发送失败 (正在发送中或未连接)")
                        } else {
                            val ok = ble.sendImage(data.node.addr, processedData, w, h, mode, imgMode)
                            if (ok) {
                                pendingSaveBitmap = previewBmp
                                pendingSaveAddrs = listOf(data.node.addr)
                                addLog("→ 图片 ${w}x${h} → 0x${h4(data.node.addr)} ${processedData.size}B$modeTip ${if (mode == BleManager.ImageSendMode.FAST) "快速" else "ACK"} ${data.node.hops}跳")
                            } else addLog("图片发送失败 (正在发送中或未连接)")
                        }
                        imgPreviewData = null; imgTargetNode = null; mcastSendTargets = emptyList()
                    }
                )
            }

            LaunchedEffect(imgSendState) {
                val curState = imgSendState
                val bmp = pendingSaveBitmap
                if (bmp != null) {
                    when (curState) {
                        is BleManager.ImageSendState.Done -> {
                            if (curState.success) {
                                for (addr in pendingSaveAddrs) {
                                    lastSentBitmaps = lastSentBitmaps + (addr to bmp)
                                    NodeImageStore.save(appContext, addr, bmp)
                                }
                            }
                            pendingSaveBitmap = null; pendingSaveAddrs = emptyList()
                        }
                        is BleManager.ImageSendState.MulticastDone -> {
                            val successAddrs = curState.results.filter { it.value == 0 }.keys
                            for (addr in successAddrs) {
                                lastSentBitmaps = lastSentBitmaps + (addr to bmp)
                                NodeImageStore.save(appContext, addr, bmp)
                            }
                            pendingSaveBitmap = null; pendingSaveAddrs = emptyList()
                        }
                        is BleManager.ImageSendState.Cancelled -> {
                            pendingSaveBitmap = null; pendingSaveAddrs = emptyList()
                        }
                        else -> {}
                    }
                }
                if (curState is BleManager.ImageSendState.Done || curState is BleManager.ImageSendState.Cancelled
                    || curState is BleManager.ImageSendState.MulticastDone) {
                    // queryTopology() 是非挂起函数，发出 BLE 包后立即返回，响应由 BleManager 异步处理
                    // 必须在 resetImageSendState() 之前调用，否则 LaunchedEffect 重新触发导致协程被取消
                    if (ble.queryTopology()) addLog("→ 传输后自动刷新拓扑")
                    kotlinx.coroutines.delay(3000) // 卡片固定展示 3s，拓扑在此期间异步刷新
                    ble.resetImageSendState()
                }
            }
        }
    }
}

/* ════════════════════════════════════════════════════════════
 *  星闪 (NearLink/SLE) 图标 — 4 角星形
 * ════════════════════════════════════════════════════════════ */

@Composable
fun NearLinkIcon(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Image(
        painter = androidx.compose.ui.res.painterResource(R.drawable.icon),
        contentDescription = "NearLink Icon",
        modifier = modifier,
        contentScale = ContentScale.Fit
    )
}

/* ════════════════════════════════════════════════════════════
 *  扫描页
 * ════════════════════════════════════════════════════════════ */

@Composable
fun ScanPage(scanning: Boolean, devices: List<BleManager.ScannedDevice>, onScan: () -> Unit,
             debugText: String, crashLog: String, onPick: (BleManager.ScannedDevice) -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        if (debugText.isNotBlank() || crashLog.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = AppColors.SurfaceMuted),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, AppColors.Border),
            ) {
                if (debugText.isNotBlank()) {
                    Text(debugText, Modifier.padding(10.dp), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = AppColors.TextSecondary)
                }
                if (crashLog.isNotEmpty()) {
                    Text(crashLog, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = AppColors.Error)
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = AppColors.PrimaryLight),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, AppColors.Primary.copy(alpha = 0.12f)),
        ) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                NearLinkIcon(modifier = Modifier.size(48.dp), color = AppColors.Primary)
                Spacer(Modifier.height(12.dp))
                Text("连接 Mesh 网关", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = AppColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("请连接 sle_gw_ 网关发图\nsle_epd_ 为墨水屏节点（仅显示类型）", fontSize = 13.sp, color = AppColors.TextSecondary, textAlign = TextAlign.Center)
            }
        }

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onScan,
            enabled = !scanning,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            if (scanning) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("扫描中...")
            } else {
                Icon(Icons.Default.Search, null)
                Spacer(Modifier.width(8.dp))
                Text("开始扫描")
            }
        }

        Spacer(Modifier.height(20.dp))
        if (devices.isEmpty() && !scanning) {
            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), Alignment.Center) {
                Text("未发现设备\n请确认网关已上电并在附近", color = AppColors.TextMuted, textAlign = TextAlign.Center, lineHeight = 22.sp, fontSize = 14.sp)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(devices) { dev ->
                Card(
                    Modifier.fillMaxWidth().clickable { onPick(dev) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    border = BorderStroke(1.dp, AppColors.Border),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(AppColors.PrimaryLight),
                            Alignment.Center,
                        ) {
                            NearLinkIcon(modifier = Modifier.size(26.dp), color = AppColors.Primary)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(dev.name, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary)
                            Text(dev.typeLabel(), fontSize = 12.sp, color = AppColors.Primary, fontWeight = FontWeight.Medium)
                            if (!MeshProtocol.isGatewayBleName(dev.name)) {
                                Text("Mesh 节点 · 请连接 sle_gw_ 网关", fontSize = 10.sp, color = AppColors.TextMuted)
                            }
                            Text(dev.address, fontSize = 11.sp, color = AppColors.TextSecondary)
                        }
                        Text(
                            "${dev.rssi} dBm",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (dev.rssi > -65) AppColors.Success else AppColors.Warning,
                        )
                    }
                }
            }
        }
    }
}

/* ════════════════════════════════════════════════════════════
 *  连接页 (不变)
 * ════════════════════════════════════════════════════════════ */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectedPage(
    devName: String, devType: String, gwAddr: Int, nodes: List<MeshNode>, logs: List<LogEntry>, debugText: String,
    topoQuerying: Boolean, cccdReady: Boolean, imgSendState: BleManager.ImageSendState,
    multicastSelected: Set<Int> = emptySet(),
    onQueryTopo: () -> Unit, onDisconnect: () -> Unit, onNodeClick: (MeshNode) -> Unit,
    onCancelImage: () -> Unit,
    onToggleMulticast: (Int) -> Unit = {}, onMulticastSend: () -> Unit = {},
    onNodeLongPress: (MeshNode) -> Unit = {}
) {
    val inMulticastMode = multicastSelected.isNotEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (debugText.isNotBlank()) {
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = AppColors.SurfaceMuted),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, AppColors.Border),
            ) {
                Text(debugText, Modifier.padding(10.dp), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = AppColors.TextSecondary)
            }
        }
        ImageProgressBar(imgSendState, onCancelImage)
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = AppColors.SuccessLight),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, AppColors.Success.copy(alpha = 0.15f)),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                    Alignment.Center,
                ) {
                    Image(painter = painterResource(R.drawable.icon), contentDescription = null, modifier = Modifier.size(24.dp), contentScale = ContentScale.Fit)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(devName, fontWeight = FontWeight.Bold, color = AppColors.TextPrimary)
                    Text(devType, fontSize = 12.sp, color = AppColors.Success, fontWeight = FontWeight.Medium)
                    if (gwAddr != 0) Text("Mesh 0x${h4(gwAddr)}", fontSize = 11.sp, color = AppColors.TextSecondary)
                }
                IconButton(onClick = onDisconnect) { Icon(Icons.Default.Close, "断开", tint = AppColors.Error) }
            }
        }
        Button(
            onClick = onQueryTopo,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            enabled = cccdReady && !topoQuerying && !isImageBusy(imgSendState),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            if (!cccdReady) { CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text("等待就绪...") }
            else if (topoQuerying) { CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text("查询中...") }
            else if (isImageBusy(imgSendState)) { Text("图片传输中...", color = Color.White.copy(alpha = 0.85f)) }
            else { Icon(Icons.Default.AccountTree, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("查询节点") }
        }
        if (nodes.isNotEmpty()) {
            Text(
                "Mesh 节点 (${nodes.size})",
                Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.TextPrimary,
            )
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                nodes.chunked(2).forEach { rowNodes ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowNodes.forEach { node ->
                            val isSelected = node.addr in multicastSelected
                            Card(
                                Modifier.weight(1f).combinedClickable(
                                    onClick = {
                                        if (inMulticastMode) onToggleMulticast(node.addr)
                                        else onNodeClick(node)
                                    },
                                    onLongClick = { onNodeLongPress(node) }
                                ),
                                colors = CardDefaults.cardColors(
                                    containerColor = when {
                                        isSelected -> AppColors.AccentLight
                                        else -> MaterialTheme.colorScheme.surface
                                    }
                                ),
                                shape = RoundedCornerShape(12.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 0.dp else 1.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) AppColors.Accent.copy(alpha = 0.35f) else AppColors.Border
                                ),
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val iconBg = when {
                                        node.hops == 0 -> AppColors.SuccessLight
                                        node.panelId == MeshProtocol.PANEL_7IN3E -> AppColors.Panel7in3Light
                                        node.panelId == MeshProtocol.PANEL_4IN0E -> AppColors.Panel4inLight
                                        else -> AppColors.PrimaryLight
                                    }
                                    val iconTint = when {
                                        node.hops == 0 -> AppColors.Success
                                        node.panelId == MeshProtocol.PANEL_7IN3E -> AppColors.Panel7in3
                                        node.panelId == MeshProtocol.PANEL_4IN0E -> AppColors.Panel4in
                                        else -> AppColors.Primary
                                    }
                                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(iconBg), Alignment.Center) {
                                        Icon(
                                            if (node.hops == 0) Icons.Default.Router else Icons.Default.Memory,
                                            null,
                                            tint = iconTint,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("0x${h4(node.addr)}", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = AppColors.TextPrimary, fontSize = 13.sp)
                                        Text(
                                            if (node.hops == 0) node.summaryLabel()
                                            else "${node.summaryLabel()} · ${node.hops}跳",
                                            fontSize = 11.sp,
                                            color = iconTint,
                                        )
                                    }
                                    if (inMulticastMode) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { onToggleMulticast(node.addr) },
                                            modifier = Modifier.size(20.dp),
                                            colors = CheckboxDefaults.colors(checkedColor = AppColors.Accent, uncheckedColor = AppColors.TextMuted),
                                        )
                                    }
                                }
                            }
                        }
                        if (rowNodes.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        if (multicastSelected.isNotEmpty()) {
            Button(
                onClick = onMulticastSend,
                enabled = !isImageBusy(imgSendState),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent),
            ) {
                Icon(Icons.Default.Image, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("组播发送到 ${multicastSelected.size} 个节点")
            }
        }
        Text("通信日志", Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextSecondary)
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(max = 300.dp),
            colors = CardDefaults.cardColors(containerColor = AppColors.SurfaceMuted),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, AppColors.Border),
        ) {
            LazyColumn(Modifier.padding(12.dp)) {
                items(logs.reversed()) { entry ->
                    Text(
                        "${entry.time}  ${entry.msg}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = when {
                            entry.msg.startsWith("→") -> AppColors.LogSend
                            entry.msg.startsWith("←") -> AppColors.LogRecv
                            else -> AppColors.LogDefault
                        },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/* ════════════════════════════════════════════════════════════
 *  动画条纹进度条 (向右流动)
 * ════════════════════════════════════════════════════════════ */

@Composable
fun AnimatedStripeBar(
    modifier: Modifier = Modifier,
    color: Color = AppColors.Primary,
    trackColor: Color = AppColors.Border,
    barHeight: Float = 4f,
    stripeWidth: Float = 24f
) {
    val infiniteTransition = rememberInfiniteTransition(label = "stripe")
    val offset by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = stripeWidth * 2,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "stripeOffset"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight.dp)
            .clip(RoundedCornerShape(2.dp))
    ) {
        val w = size.width
        val h = size.height
        // 背景轨道
        drawRect(color = trackColor, size = Size(w, h))
        // 绘制斜条纹
        clipRect(0f, 0f, w, h) {
            val step = stripeWidth * 2
            var x = -step + (offset % step)
            while (x < w + step) {
                // 绘制斜向平行四边形作为条纹
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(x, h)
                    lineTo(x + stripeWidth * 0.5f, 0f)
                    lineTo(x + stripeWidth * 1.5f, 0f)
                    lineTo(x + stripeWidth, h)
                    close()
                }
                drawPath(path, color = color)
                x += step
            }
        }
    }
}

/* ════════════════════════════════════════════════════════════
 *  图片传输进度条
 * ════════════════════════════════════════════════════════════ */

@Composable
fun ImageProgressBar(state: BleManager.ImageSendState, onCancel: () -> Unit) {
    @Composable
    fun ProgressCard(bg: Color, border: Color, content: @Composable ColumnScope.() -> Unit) {
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = bg),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, border),
            content = { Column(Modifier.padding(12.dp), content = content) },
        )
    }

    when (state) {
        is BleManager.ImageSendState.Idle -> {}
        is BleManager.ImageSendState.Sending -> {
            ProgressCard(AppColors.PrimaryLight, AppColors.Primary.copy(alpha = 0.15f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("发送图片 ${state.seq}/${state.total}", fontSize = 12.sp, color = AppColors.TextPrimary, modifier = Modifier.weight(1f))
                    Text("${state.percent}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppColors.Primary)
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = onCancel, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, "取消", tint = AppColors.Error, modifier = Modifier.size(16.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = AppColors.Primary,
                    trackColor = AppColors.Border,
                )
            }
        }
        is BleManager.ImageSendState.WaitingAck -> {
            ProgressCard(AppColors.WarningLight, AppColors.Warning.copy(alpha = 0.2f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = AppColors.Warning, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    val p = if (state.total > 0) state.seq * 100 / state.total else 0
                    Text("等待ACK ${state.seq + 1}/${state.total} ($p%)", fontSize = 12.sp, color = AppColors.Warning, modifier = Modifier.weight(1f))
                    IconButton(onClick = onCancel, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, "取消", tint = AppColors.Error, modifier = Modifier.size(16.dp)) }
                }
            }
        }
        is BleManager.ImageSendState.MeshTransfer -> {
            ProgressCard(AppColors.Panel7in3Light, AppColors.Panel7in3.copy(alpha = 0.2f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.total > 0) {
                        Text("Mesh${state.phaseText} ${state.rxCount}/${state.total}", fontSize = 12.sp, color = AppColors.TextPrimary, modifier = Modifier.weight(1f))
                    } else {
                        Text("等待网关通知...", fontSize = 12.sp, color = AppColors.TextPrimary, modifier = Modifier.weight(1f))
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, "取消", tint = AppColors.Error, modifier = Modifier.size(16.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                AnimatedStripeBar(color = if (state.phase == 0) AppColors.Primary else AppColors.Accent, trackColor = AppColors.Border)
            }
        }
        is BleManager.ImageSendState.Finishing -> {
            ProgressCard(AppColors.SuccessLight, AppColors.Success.copy(alpha = 0.15f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = AppColors.Success, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("数据已发送完毕, 等待确认...", fontSize = 12.sp, color = AppColors.Success)
                }
            }
        }
        is BleManager.ImageSendState.Done -> {
            ProgressCard(
                if (state.success) AppColors.SuccessLight else AppColors.ErrorLight,
                if (state.success) AppColors.Success.copy(alpha = 0.15f) else AppColors.Error.copy(alpha = 0.15f),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (state.success) Icons.Default.CheckCircle else Icons.Default.Error, null, tint = if (state.success) AppColors.Success else AppColors.Error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(state.msg, fontSize = 12.sp, color = if (state.success) AppColors.Success else AppColors.Error)
                }
            }
        }
        is BleManager.ImageSendState.Cancelled -> {
            ProgressCard(AppColors.WarningLight, AppColors.Warning.copy(alpha = 0.2f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Cancel, null, tint = AppColors.Warning, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(state.msg, fontSize = 12.sp, color = AppColors.Warning)
                }
            }
        }
        is BleManager.ImageSendState.MulticastTransfer -> {
            ProgressCard(AppColors.AccentLight, AppColors.Accent.copy(alpha = 0.2f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("组播传输中 ${state.completedCount}/${state.totalTargets}", fontSize = 12.sp, color = AppColors.TextPrimary, modifier = Modifier.weight(1f))
                    IconButton(onClick = onCancel, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, "取消", tint = AppColors.Error, modifier = Modifier.size(16.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                AnimatedStripeBar(color = AppColors.Accent, trackColor = AppColors.Border)
            }
        }
        is BleManager.ImageSendState.MulticastDone -> {
            val successCount = state.results.count { it.value == 0 }
            val allSuccess = successCount == state.results.size
            ProgressCard(
                if (allSuccess) AppColors.SuccessLight else AppColors.ErrorLight,
                if (allSuccess) AppColors.Success.copy(alpha = 0.15f) else AppColors.Error.copy(alpha = 0.15f),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (allSuccess) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = if (allSuccess) AppColors.Success else AppColors.Warning, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("组播完成 $successCount/${state.results.size}", fontSize = 12.sp, color = if (allSuccess) AppColors.Success else AppColors.Error)
                }
            }
        }
    }
}

/* ════════════════════════════════════════════════════════════
 *  节点操作选择 — 左右并排居中
 * ════════════════════════════════════════════════════════════ */

@Composable
fun NodeActionDialog(node: MeshNode, lastSentBitmap: Bitmap? = null, onDismiss: () -> Unit, onSendText: () -> Unit, onSendImage: () -> Unit) {
    var zoomBitmap by remember { mutableStateOf<Bitmap?>(null) }
    zoomBitmap?.let { ZoomImageDialog(it, "上次发送的图片") { zoomBitmap = null } }

    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("0x${h4(node.addr)}", color = AppColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(when (node.hops) { 0 -> "网关 (本机)"; 1 -> "直连节点"; else -> "${node.hops} 跳路由" }, fontSize = 12.sp, color = AppColors.TextSecondary, modifier = Modifier.align(Alignment.Start))
                Spacer(Modifier.height(12.dp))

                if (lastSentBitmap != null) {
                    Text("上次发送的图片", fontSize = 11.sp, color = AppColors.TextSecondary, modifier = Modifier.align(Alignment.Start))
                    Spacer(Modifier.height(6.dp))
                    val maxPrevH = (LocalConfiguration.current.screenHeightDp * 0.38f).dp
                    Box(
                        Modifier.fillMaxWidth()
                            .heightIn(max = maxPrevH)
                            .aspectRatio(
                                lastSentBitmap.width.toFloat() / lastSentBitmap.height,
                                matchHeightConstraintsFirst = lastSentBitmap.height > lastSentBitmap.width
                            )
                            .border(1.dp, AppColors.Border, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp)).background(Color.White)
                            .clickable { zoomBitmap = lastSentBitmap },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(lastSentBitmap.asImageBitmap(), "上次发送", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    }
                } else {
                    Text("暂无发送记录", fontSize = 11.sp, color = AppColors.TextMuted)
                }

                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Card(
                        Modifier.weight(1f).clickable { onSendText() },
                        colors = CardDefaults.cardColors(containerColor = AppColors.PrimaryLight),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AppColors.Primary.copy(alpha = 0.12f)),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.TextFields, null, tint = AppColors.Primary, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("发送文本", color = AppColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    Card(
                        Modifier.weight(1f).clickable { onSendImage() },
                        colors = CardDefaults.cardColors(containerColor = AppColors.AccentLight),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.12f)),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Image, null, tint = AppColors.Accent, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("发送图片", color = AppColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = AppColors.TextSecondary) } }
    )
}

/* ════════════════════════════════════════════════════════════
 *  裁剪对话框 — 交互式裁剪框
 * ════════════════════════════════════════════════════════════ */

@Composable
fun CropImageDialog(originalBitmap: Bitmap, node: MeshNode, multicastCount: Int = 0, onDismiss: () -> Unit,
                    onConfirm: (Bitmap, ImageResolution, Boolean) -> Unit) {

    var selectedRes by remember(node.addr, node.panelId, node.role, originalBitmap.width, originalBitmap.height) {
        mutableStateOf(defaultResolutionForNode(node, originalBitmap))
    }
    var cropSwapped by remember { mutableStateOf(false) }
    val panelId = MeshProtocol.effectivePanelId(node)
    val show4in = panelId == MeshProtocol.PANEL_4IN0E || panelId == MeshProtocol.PANEL_NONE
    val show7in = panelId == MeshProtocol.PANEL_7IN3E || panelId == MeshProtocol.PANEL_NONE

    // 图片引用（保持原始方向，旋转按钮只切换裁剪框横竖比例）
    var rotatedBitmap by remember { mutableStateOf(originalBitmap) }

    // 裁剪框 — 归一化坐标 [0,1] 相对于图片
    // normAR = 裁剪框在归一化空间中的宽高比: (right-left)/(bottom-top)
    val imgW = rotatedBitmap.width.toFloat()
    val imgH = rotatedBitmap.height.toFloat()
    fun calcNormAR(res: ImageResolution): Float {
        val tw = if (cropSwapped) res.height.toFloat() else res.width.toFloat()
        val th = if (cropSwapped) res.width.toFloat() else res.height.toFloat()
        return tw * imgH / (th * imgW)
    }

    var cropL by remember { mutableFloatStateOf(0f) }
    var cropT by remember { mutableFloatStateOf(0f) }
    var cropR by remember { mutableFloatStateOf(1f) }
    var cropB by remember { mutableFloatStateOf(1f) }

    // 当分辨率或裁剪方向变化时重置裁剪框（始终在 [0,1] 范围内尽可能大）
    LaunchedEffect(selectedRes, cropSwapped) {
        val nar = calcNormAR(selectedRes)
        if (nar <= 1f) {
            // 裁剪框较窄（竖长）：高度占满，宽度按比例缩小
            cropT = 0f; cropB = 1f
            cropL = (1f - nar) / 2f; cropR = cropL + nar
        } else {
            // 裁剪框较宽（横长）：宽度占满，高度按比例缩小
            cropL = 0f; cropR = 1f
            val ch = 1f / nar
            cropT = (1f - ch) / 2f; cropB = cropT + ch
        }
    }

    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val normAR = calcNormAR(selectedRes)
    val handleRadius = 40f  // 触摸热区 (px)

    // 图片画布最大高度：屏幕高度 90% 减去标题/分辨率选择/按钮等固定高度约 210dp
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val maxImageHeight = (screenHeightDp * 0.9f - 220.dp).coerceAtLeast(160.dp)
    val isPortraitImage = imgH > imgW

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth(0.92f), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
            Column(Modifier.padding(20.dp)) {
                Text(if (multicastCount > 0) "裁剪图片 → 组播 $multicastCount 个节点" else "裁剪图片 → 0x${h4(node.addr)} (${node.summaryLabel()})", fontWeight = FontWeight.Bold, color = AppColors.TextPrimary, fontSize = 16.sp)
                Spacer(Modifier.height(4.dp))
                Text("拖动裁剪框调整区域，拖动四角缩放", fontSize = 11.sp, color = AppColors.TextSecondary)
                Spacer(Modifier.height(12.dp))

                Text("裁剪比例 · ${node.summaryLabel()}", fontSize = 12.sp, color = AppColors.TextSecondary, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                if (show4in) {
                    Text("4 寸墨水屏", fontSize = 11.sp, color = AppColors.Panel4in, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IMG_RESOLUTIONS_4IN.forEach { res ->
                            FilterChip(
                                selected = selectedRes == res,
                                onClick = { selectedRes = res },
                                label = { Text(res.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AppColors.Panel4inLight,
                                    selectedLabelColor = AppColors.Panel4in,
                                    containerColor = AppColors.SurfaceMuted,
                                    labelColor = AppColors.TextSecondary,
                                ),
                            )
                        }
                    }
                }
                if (show7in) {
                    if (show4in) Spacer(Modifier.height(8.dp))
                    Text("7.3 寸墨水屏", fontSize = 11.sp, color = AppColors.Panel7in3, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IMG_RESOLUTIONS_7IN3.forEach { res ->
                            FilterChip(
                                selected = selectedRes == res,
                                onClick = { selectedRes = res },
                                label = { Text(res.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AppColors.Panel7in3Light,
                                    selectedLabelColor = AppColors.Panel7in3,
                                    containerColor = AppColors.SurfaceMuted,
                                    labelColor = AppColors.TextSecondary,
                                ),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // 图片 + 裁剪框叠加
                // 竖版图片：以 maxImageHeight 为高度上限，宽度由宽高比推算（避免超出屏幕）
                // 横版图片：以对话框宽度为准，高度由宽高比决定（行为与原来一致）
                Box(
                    Modifier
                        .heightIn(max = maxImageHeight)
                        .aspectRatio(imgW / imgH, matchHeightConstraintsFirst = isPortraitImage)
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(8.dp))
                        .onSizeChanged { boxSize = it }
                ) {
                    // 修复：显示旋转后的图片
                    Image(bitmap = rotatedBitmap.asImageBitmap(), contentDescription = null,
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)

                    val bw = boxSize.width.toFloat()
                    val bh = boxSize.height.toFloat()

                    // 拖动手势
                    var dragMode by remember { mutableIntStateOf(0) } // 0=none 1=move 2=TL 3=TR 4=BL 5=BR
                    val primaryColor = MaterialTheme.colorScheme.primary
                    
                    // 当 cropSwapped 改变时重置拖拽状态，避免范围计算错误
                    LaunchedEffect(cropSwapped) { dragMode = 0 }
                    
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(normAR, boxSize) {
                            if (bw <= 0f || bh <= 0f) return@pointerInput
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val corners = listOf(
                                        Offset(cropL * bw, cropT * bh),
                                        Offset(cropR * bw, cropT * bh),
                                        Offset(cropL * bw, cropB * bh),
                                        Offset(cropR * bw, cropB * bh)
                                    )
                                    val dists = corners.map { (pos - it).getDistance() }
                                    val minIdx = dists.indices.minByOrNull { dists[it] } ?: -1
                                    dragMode = if (minIdx >= 0 && dists[minIdx] < handleRadius * 2.5f) {
                                        minIdx + 2  // 2=TL 3=TR 4=BL 5=BR
                                    } else if (pos.x in cropL * bw..cropR * bw && pos.y in cropT * bh..cropB * bh) {
                                        1 // move
                                    } else 0
                                },
                                onDrag = { change, drag ->
                                    change.consume()
                                    val dx = drag.x / bw
                                    val dy = drag.y / bh
                                    val minS = 0.08f  // 最小裁剪尺寸

                                    when (dragMode) {
                                        1 -> { // move
                                            val w = cropR - cropL; val h = cropB - cropT
                                            var nl = cropL + dx; var nt = cropT + dy
                                            nl = nl.coerceIn(0f, (1f - w).coerceAtLeast(0f)); nt = nt.coerceIn(0f, (1f - h).coerceAtLeast(0f))
                                            cropL = nl; cropT = nt; cropR = nl + w; cropB = nt + h
                                        }
                                        2 -> { // TL — 锚点 BR
                                            var nl = (cropL + dx).coerceIn(0f, (cropR - minS).coerceAtLeast(0f))
                                            var w = (cropR - nl).coerceAtLeast(minS); var h = w / normAR
                                            var nt = (cropB - h).coerceAtLeast(0f)
                                            if (nt == 0f && h > cropB) { h = cropB; w = h * normAR; nl = (cropR - w).coerceAtLeast(0f) }
                                            if (w >= minS && h >= minS) { cropL = nl; cropT = nt }
                                        }
                                        3 -> { // TR — 锚点 BL
                                            var nr = (cropR + dx).coerceIn((cropL + minS).coerceAtMost(1f), 1f)
                                            var w = (nr - cropL).coerceAtLeast(minS); var h = w / normAR
                                            var nt = (cropB - h).coerceAtLeast(0f)
                                            if (nt == 0f && h > cropB) { h = cropB; w = h * normAR; nr = (cropL + w).coerceAtMost(1f) }
                                            if (w >= minS && h >= minS) { cropR = nr; cropT = nt }
                                        }
                                        4 -> { // BL — 锚点 TR
                                            var nl = (cropL + dx).coerceIn(0f, (cropR - minS).coerceAtLeast(0f))
                                            var w = (cropR - nl).coerceAtLeast(minS); var h = w / normAR
                                            var nb = (cropT + h).coerceAtMost(1f)
                                            if (nb == 1f && h > (1f - cropT)) { h = 1f - cropT; w = h * normAR; nl = (cropR - w).coerceAtLeast(0f) }
                                            if (w >= minS && h >= minS) { cropL = nl; cropB = nb }
                                        }
                                        5 -> { // BR — 锚点 TL
                                            var nr = (cropR + dx).coerceIn((cropL + minS).coerceAtMost(1f), 1f)
                                            var w = (nr - cropL).coerceAtLeast(minS); var h = w / normAR
                                            var nb = (cropT + h).coerceAtMost(1f)
                                            if (nb == 1f && h > (1f - cropT)) { h = 1f - cropT; w = h * normAR; nr = (cropL + w).coerceAtMost(1f) }
                                            if (w >= minS && h >= minS) { cropR = nr; cropB = nb }
                                        }
                                    }
                                },
                                onDragEnd = { dragMode = 0 }
                            )
                        }
                    ) {
                        if (bw <= 0f || bh <= 0f) return@Canvas
                        val cL = cropL * bw; val cT = cropT * bh
                        val cR = cropR * bw; val cB = cropB * bh

                        // 半透明遮罩 (裁剪区域外)
                        val mask = Color.Black.copy(alpha = 0.55f)
                        drawRect(mask, Offset.Zero, Size(bw, cT))                       // 上
                        drawRect(mask, Offset(0f, cB), Size(bw, bh - cB))               // 下
                        drawRect(mask, Offset(0f, cT), Size(cL, cB - cT))               // 左
                        drawRect(mask, Offset(cR, cT), Size(bw - cR, cB - cT))          // 右

                        // 裁剪框白色边框
                        drawRect(Color.White, Offset(cL, cT), Size(cR - cL, cB - cT), style = Stroke(2.dp.toPx()))

                        // 三分线
                        val w3 = (cR - cL) / 3f; val h3 = (cB - cT) / 3f
                        for (i in 1..2) {
                            drawLine(Color.White.copy(alpha = 0.3f), Offset(cL + w3 * i, cT), Offset(cL + w3 * i, cB), strokeWidth = 0.5.dp.toPx())
                            drawLine(Color.White.copy(alpha = 0.3f), Offset(cL, cT + h3 * i), Offset(cR, cT + h3 * i), strokeWidth = 0.5.dp.toPx())
                        }

                        // 四角手柄
                        val hr = 8.dp.toPx()
                        listOf(Offset(cL, cT), Offset(cR, cT), Offset(cL, cB), Offset(cR, cB)).forEach { c ->
                            drawCircle(Color.White, hr, c)
                            drawCircle(primaryColor, hr - 2.dp.toPx(), c)
                        }
                    }
                    // 旋转按钮置于 Canvas 之后，确保触摸层级高于 Canvas，点击可响应
                    IconButton(
                        onClick = { cropSwapped = !cropSwapped },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(Color.White, CircleShape)
                            .size(34.dp)
                    ) {
                        Icon(Icons.Default.RotateRight, contentDescription = "横竖切换",
                            tint = Color(0xFF212121), modifier = Modifier.size(20.dp))
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 按钮行：右对齐（取消 / 确认裁剪）
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("取消", color = AppColors.TextSecondary) }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val px = (cropL * imgW).toInt().coerceAtLeast(0)
                        val py = (cropT * imgH).toInt().coerceAtLeast(0)
                        val pw = ((cropR - cropL) * imgW).toInt().coerceAtLeast(1).coerceAtMost(imgW.toInt() - px)
                        val ph = ((cropB - cropT) * imgH).toInt().coerceAtLeast(1).coerceAtMost(imgH.toInt() - py)
                        var cropped = Bitmap.createBitmap(rotatedBitmap, px, py, pw, ph)
                        if (cropSwapped) {
                            val m = Matrix()
                            m.postRotate(90f)
                            cropped = Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, m, true)
                        }
                        onConfirm(cropped, selectedRes, cropSwapped)
                    }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                        Icon(Icons.Default.Crop, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("确认裁剪")
                    }
                }
            }
        }
    }
}

/* ════════════════════════════════════════════════════════════
 *  图片预览数据
 * ════════════════════════════════════════════════════════════ */

data class ImagePreviewData(
    val node: MeshNode,
    val croppedBitmap: Bitmap,     // 用户裁剪后的原图
    val resolution: ImageResolution,
    val multicastTargets: List<Int> = emptyList(), // 组播目标节点地址 (空=单播)
    val isLandscapeCrop: Boolean = false // 横向裁剪标记
)

/* ════════════════════════════════════════════════════════════
 *  图片预览 & 发送 — 左右对比 (相同显示大小) + 点击放大
 * ════════════════════════════════════════════════════════════ */

@Composable
fun ImagePreviewDialog(data: ImagePreviewData, onDismiss: () -> Unit,
                       onSend: (ByteArray, Int, Int, BleManager.ImageSendMode, Int, Bitmap) -> Unit) {

    var selectedMode by remember { mutableStateOf(BleManager.ImageSendMode.FAST) }
    var zoomBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var zoomTitle by remember { mutableStateOf("") }

    /* 对齐 ch2/pictures/img_to_imagedata.py 默认路径（EpdImagePipeline） */
    val isJpegMode = false
    var selectedQuality by remember { mutableIntStateOf(40) }

    val processed = remember(data.croppedBitmap, data.resolution) {
        ImageUtils.processFromCropped(data.croppedBitmap, data.resolution.width, data.resolution.height)
    }

    // 用于显示和保存的正确方向 bitmap（横向裁剪时旋转回来）
    val displayPreview = remember(processed.previewBitmap, data.isLandscapeCrop) {
        if (data.isLandscapeCrop) {
            val m = Matrix()
            m.postRotate(-90f)
            Bitmap.createBitmap(processed.previewBitmap, 0, 0, processed.previewBitmap.width, processed.previewBitmap.height, m, true)
        } else processed.previewBitmap
    }

    zoomBitmap?.let { ZoomImageDialog(it, zoomTitle) { zoomBitmap = null } }

    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (data.multicastTargets.isNotEmpty()) "组播发送到 ${data.multicastTargets.size} 个节点" else "发送到 0x${h4(data.node.addr)}", color = AppColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.verticalScroll(rememberScrollState())) {

                // 横向裁剪时，croppedBitmap 已被旋转成竖向用于发送，需旋转回来显示
                val displayCropped = remember(data.croppedBitmap, data.isLandscapeCrop) {
                    if (data.isLandscapeCrop) {
                        val m = Matrix()
                        m.postRotate(-90f)
                        Bitmap.createBitmap(data.croppedBitmap, 0, 0, data.croppedBitmap.width, data.croppedBitmap.height, m, true)
                    } else data.croppedBitmap
                }

                val isLandscape = data.isLandscapeCrop
                val imgAspectRatio = displayCropped.width.toFloat() / displayCropped.height

                if (isLandscape) {
                    // 横向裁剪：上下结构
                    // 上: 裁剪原图
                    Box(
                        Modifier.fillMaxWidth()
                            .aspectRatio(imgAspectRatio)
                            .border(1.dp, AppColors.Border, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(6.dp)).background(Color.White)
                            .clickable { zoomBitmap = displayCropped; zoomTitle = "裁剪原图" },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(displayCropped.asImageBitmap(), "裁剪原图", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    }
                    Spacer(Modifier.height(6.dp))
                    // 下: 墨水屏效果
                    Box(
                        Modifier.fillMaxWidth()
                            .aspectRatio(imgAspectRatio)
                            .border(1.dp, AppColors.Border, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(6.dp)).background(Color.White)
                            .clickable { zoomBitmap = displayPreview; zoomTitle = "墨水屏效果" },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(displayPreview.asImageBitmap(), "墨水屏效果", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    }
                } else {
                    // 竖向裁剪：左右结构
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 左: 裁剪原图
                        Box(
                            Modifier.weight(1f)
                                .aspectRatio(imgAspectRatio)
                                .border(1.dp, AppColors.Border, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(6.dp)).background(Color.White)
                                .clickable { zoomBitmap = data.croppedBitmap; zoomTitle = "裁剪原图" },
                            contentAlignment = Alignment.Center
                        ) {
                            Image(data.croppedBitmap.asImageBitmap(), "裁剪原图", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        }
                        // 右: 墨水屏效果
                        Box(
                            Modifier.weight(1f)
                                .aspectRatio(imgAspectRatio)
                                .border(1.dp, AppColors.Border, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(6.dp)).background(Color.White)
                                .clickable { zoomBitmap = processed.previewBitmap; zoomTitle = "墨水屏效果" },
                            contentAlignment = Alignment.Center
                        ) {
                            Image(processed.previewBitmap.asImageBitmap(), "墨水屏效果", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                val modeText = when (processed.imageMode) {
                    MeshProtocol.IMG_MODE_JPEG -> "JPEG Q${processed.jpegQuality} ${processed.dataSize}B"
                    else -> "4bpp ${processed.dataSize}B"
                }
                Text("${data.resolution.label} | $modeText | ${processed.packetCount}包",
                    fontSize = 10.sp, color = AppColors.TextSecondary)

                // 画质 & 传输模式 — 同一行，下拉选择
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // 画质下拉
                    if (isJpegMode) {
                        var qualityExpanded by remember { mutableStateOf(false) }
                        val qualityOptions = listOf(25 to "低", 40 to "中", 55 to "高")
                        val qualityLabel = qualityOptions.firstOrNull { it.first == selectedQuality }?.second ?: "中"
                        Box {
                            OutlinedButton(onClick = { qualityExpanded = true }, border = BorderStroke(1.dp, AppColors.Border)) {
                                Text("画质: $qualityLabel", fontSize = 12.sp, color = AppColors.TextPrimary)
                                Icon(Icons.Default.ArrowDropDown, null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = qualityExpanded, onDismissRequest = { qualityExpanded = false }) {
                                qualityOptions.forEach { (q, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label, color = if (selectedQuality == q) AppColors.Accent else AppColors.TextPrimary) },
                                        onClick = { selectedQuality = q; qualityExpanded = false }
                                    )
                                }
                            }
                        }
                    }

                    // 传输模式下拉
                    if (data.multicastTargets.isEmpty()) {
                        var modeExpanded by remember { mutableStateOf(false) }
                        val modeLabel = if (selectedMode == BleManager.ImageSendMode.FAST) "快速" else "确认"
                        Box {
                            OutlinedButton(onClick = { modeExpanded = true }, border = BorderStroke(1.dp, AppColors.Border)) {
                                Text("模式: $modeLabel", fontSize = 12.sp, color = AppColors.TextPrimary)
                                Icon(Icons.Default.ArrowDropDown, null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = modeExpanded, onDismissRequest = { modeExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("快速", color = if (selectedMode == BleManager.ImageSendMode.FAST) AppColors.Success else AppColors.TextPrimary) },
                                    onClick = { selectedMode = BleManager.ImageSendMode.FAST; modeExpanded = false }
                                )
                                DropdownMenuItem(
                                    text = { Text("逐包确认", color = if (selectedMode == BleManager.ImageSendMode.ACK) AppColors.Warning else AppColors.TextPrimary) },
                                    onClick = { selectedMode = BleManager.ImageSendMode.ACK; modeExpanded = false }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val sizeLabel = when (processed.imageMode) {
                MeshProtocol.IMG_MODE_JPEG -> "${processed.dataSize}B JPEG"
                else -> "${processed.dataSize}B 4bpp"
            }
            Row {
                OutlinedButton(
                    onClick = {
                        val bar = ImageUtils.buildColorBarTest()
                        onSend(bar, MeshProtocol.EPD_PANEL_WIDTH, MeshProtocol.EPD_PANEL_HEIGHT,
                            selectedMode, MeshProtocol.IMG_MODE_H_LSB, displayPreview)
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Warning),
                    border = BorderStroke(1.dp, AppColors.Warning.copy(alpha = 0.4f)),
                ) {
                    Text("色条测试", fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onSend(processed.imageData, processed.transmitWidth, processed.transmitHeight, selectedMode, processed.imageMode, displayPreview) },
                    colors = ButtonDefaults.buttonColors(containerColor = if (data.multicastTargets.isNotEmpty()) AppColors.Accent else MaterialTheme.colorScheme.primary)) {
                    Icon(Icons.Default.Send, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(if (data.multicastTargets.isNotEmpty()) "组播发送 ($sizeLabel)" else "发送 ($sizeLabel)")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = AppColors.TextSecondary) } }
    )
}

/* ════════════════════════════════════════════════════════════
 *  图片放大查看
 * ════════════════════════════════════════════════════════════ */

@Composable
fun ZoomImageDialog(bitmap: Bitmap, title: String, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Color.White, modifier = Modifier.fillMaxWidth(0.95f),
        title = { Text(title, color = AppColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            val maxZoomHeight = (LocalConfiguration.current.screenHeightDp * 0.65f).dp
            val bitmapAr = bitmap.width.toFloat() / bitmap.height
            Box(Modifier.fillMaxWidth().heightIn(max = maxZoomHeight), contentAlignment = Alignment.Center) {
                Image(bitmap.asImageBitmap(), title,
                    Modifier.fillMaxWidth().aspectRatio(bitmapAr, matchHeightConstraintsFirst = bitmapAr < 1f)
                        .border(1.dp, AppColors.Border, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp)).background(Color.White),
                    contentScale = ContentScale.FillBounds)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", color = AppColors.Primary) } }
    )
}

/* ════════════════════════════════════════════════════════════
 *  文本发送对话框
 * ════════════════════════════════════════════════════════════ */

@Composable
fun SendDialog(node: MeshNode, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("发送到 0x${h4(node.addr)}", color = AppColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(when (node.hops) { 0 -> "网关 (本机)"; 1 -> "直连节点"; else -> "${node.hops} 跳路由" }, fontSize = 12.sp, color = AppColors.TextSecondary)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("输入数据...", color = AppColors.TextMuted) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = AppColors.Border,
                        focusedTextColor = AppColors.TextPrimary,
                        unfocusedTextColor = AppColors.TextPrimary,
                        cursorColor = MaterialTheme.colorScheme.primary,
                        focusedContainerColor = AppColors.SurfaceMuted,
                        unfocusedContainerColor = AppColors.SurfaceMuted,
                    ),
                )
            }
        },
        confirmButton = { Button(onClick = { if (text.isNotBlank()) onSend(text) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) { Text("发送") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = AppColors.TextSecondary) } })
}

@Composable
fun CenterContent(text: String) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text(text, color = AppColors.TextSecondary, fontSize = 15.sp)
        }
    }
}

/* ════════════════════════════════════════════════════════════
 *  图片处理工具
 * ════════════════════════════════════════════════════════════ */

data class ProcessedImage(
    val previewBitmap: Bitmap,
    val imageData: ByteArray,
    val dataSize: Int,
    val packetCount: Int,
    val imageMode: Int = MeshProtocol.IMG_MODE_H_LSB,
    val jpegQuality: Int = 0,
    /** 写入 IMG_START 的宽高，须与固件 jpeg_decoder / epaper 一致 */
    val transmitWidth: Int = MeshProtocol.EPD_PANEL_WIDTH,
    val transmitHeight: Int = MeshProtocol.EPD_PANEL_HEIGHT,
)

object ImageUtils {

    /**
     * 裁剪图 → RAW 4bpp；完整对齐 ch2/pictures/img_to_imagedata.py 默认路径（见 EpdImagePipeline）。
     */
    fun processFromCropped(cropped: Bitmap, targetW: Int, targetH: Int): ProcessedImage {
        val result = EpdImagePipeline.processFromCropped(cropped, targetW, targetH)
        val frame = result.frame
        val pktCount = (frame.size + MeshProtocol.IMG_PKT_PAYLOAD - 1) / MeshProtocol.IMG_PKT_PAYLOAD
        return ProcessedImage(
            result.preview, frame, frame.size, pktCount,
            MeshProtocol.IMG_MODE_H_LSB, 0, targetW, targetH)
    }

    fun buildColorBarTest(): ByteArray = EpdImagePipeline.buildColorBarTest()

    private data class EpdColor(val r: Int, val g: Int, val b: Int, val epdCode: Int)
    private val EPD_PALETTE = arrayOf(
        EpdColor(  0,   0,   0, 0),
        EpdColor(255, 255, 255, 1),
        EpdColor(255, 255,   0, 2),
        EpdColor(255,   0,   0, 3),
        EpdColor(  0,   0, 255, 5),
        EpdColor(  0, 255,   0, 6),
    )

    private fun findNearestPaletteIndex(r: Int, g: Int, b: Int): Int {
        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (i in EPD_PALETTE.indices) {
            val dr = r - EPD_PALETTE[i].r
            val dg = g - EPD_PALETTE[i].g
            val db = b - EPD_PALETTE[i].b
            val dist = dr * dr + dg * dg + db * db
            if (dist < bestDist) { bestDist = dist; bestIdx = i }
        }
        return bestIdx
    }

    private fun clamp255(v: Int): Int = v.coerceIn(0, 255)

    /**
     * JPEG 编码：输出尺寸必须为 400×600（EPD_4IN0e 原生竖屏），与固件 jpeg_decoder 校验一致。
     */
    private fun processJpeg(scaled: Bitmap, w: Int, h: Int, quality: Int): ProcessedImage {
        val encodeBmp: Bitmap
        val outW: Int
        val outH: Int
        when {
            w == MeshProtocol.EPD_PANEL_WIDTH && h == MeshProtocol.EPD_PANEL_HEIGHT -> {
                encodeBmp = scaled
                outW = w
                outH = h
            }
            w == MeshProtocol.EPD_PANEL_HEIGHT && h == MeshProtocol.EPD_PANEL_WIDTH -> {
                val matrix = Matrix()
                matrix.postRotate(-90f)
                encodeBmp = Bitmap.createBitmap(scaled, 0, 0, w, h, matrix, true)
                outW = MeshProtocol.EPD_PANEL_WIDTH
                outH = MeshProtocol.EPD_PANEL_HEIGHT
            }
            else -> {
                encodeBmp = Bitmap.createScaledBitmap(
                    scaled, MeshProtocol.EPD_PANEL_WIDTH, MeshProtocol.EPD_PANEL_HEIGHT, true)
                outW = MeshProtocol.EPD_PANEL_WIDTH
                outH = MeshProtocol.EPD_PANEL_HEIGHT
            }
        }

        val maxBytes = when {
            quality >= 55 -> 43000
            quality >= 40 -> 35000
            else          -> 25000
        }
        var q = quality
        var jpegData: ByteArray
        do {
            val baos = java.io.ByteArrayOutputStream()
            encodeBmp.compress(Bitmap.CompressFormat.JPEG, q, baos)
            jpegData = baos.toByteArray()
            q -= 5
        } while (jpegData.size > maxBytes && q >= 5)
        val actualQ = q + 5

        val jpegDecoded = BitmapFactory.decodeByteArray(jpegData, 0, jpegData.size)
        val previewBmp = dither6ColorPreview(jpegDecoded, outW, outH)

        val pktCount = (jpegData.size + MeshProtocol.IMG_PKT_PAYLOAD - 1) / MeshProtocol.IMG_PKT_PAYLOAD
        return ProcessedImage(previewBmp, jpegData, jpegData.size, pktCount,
            MeshProtocol.IMG_MODE_JPEG, actualQ, outW, outH)
    }

    /** Floyd-Steinberg 抖动到 6 色 EPD 调色板 (仅生成预览图) */
    private fun dither6ColorPreview(src: Bitmap, w: Int, h: Int): Bitmap {
        val errR = IntArray(w * h); val errG = IntArray(w * h); val errB = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = src.getPixel(x, y)
                val i = y * w + x
                errR[i] = android.graphics.Color.red(px)
                errG[i] = android.graphics.Color.green(px)
                errB[i] = android.graphics.Color.blue(px)
            }
        }
        val preview = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val oldR = clamp255(errR[i]); val oldG = clamp255(errG[i]); val oldB = clamp255(errB[i])
                val pi = findNearestPaletteIndex(oldR, oldG, oldB)
                val newR = EPD_PALETTE[pi].r; val newG = EPD_PALETTE[pi].g; val newB = EPD_PALETTE[pi].b
                preview.setPixel(x, y, android.graphics.Color.rgb(newR, newG, newB))
                val eR = oldR - newR; val eG = oldG - newG; val eB = oldB - newB
                if (x + 1 < w) { errR[i+1] += eR*7/16; errG[i+1] += eG*7/16; errB[i+1] += eB*7/16 }
                if (y + 1 < h) {
                    if (x > 0) { errR[i+w-1] += eR*3/16; errG[i+w-1] += eG*3/16; errB[i+w-1] += eB*3/16 }
                    errR[i+w] += eR*5/16; errG[i+w] += eG*5/16; errB[i+w] += eB*5/16
                    if (x + 1 < w) { errR[i+w+1] += eR/16; errG[i+w+1] += eG/16; errB[i+w+1] += eB/16 }
                }
            }
        }
        return preview
    }
}

/* ════════════════════════════════════════════════════════════
 *  工具函数
 * ════════════════════════════════════════════════════════════ */

fun h4(addr: Int): String = String.format("%04X", addr)

fun isImageBusy(state: BleManager.ImageSendState): Boolean =
    state is BleManager.ImageSendState.Sending || state is BleManager.ImageSendState.WaitingAck
            || state is BleManager.ImageSendState.Finishing || state is BleManager.ImageSendState.MeshTransfer
            || state is BleManager.ImageSendState.MulticastTransfer
fun ByteArray.decodeToStringOrHex(): String = try {
    val s = toString(Charsets.UTF_8)
    if (s.all { it.code >= 0x20 && it != '\uFFFD' }) s else toHexString()
} catch (_: Exception) { toHexString() }
