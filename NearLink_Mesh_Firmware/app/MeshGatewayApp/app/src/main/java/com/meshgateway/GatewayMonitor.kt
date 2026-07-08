package com.meshgateway

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class MonitorConnState { DISCONNECTED, SCANNING, CONNECTING, CONNECTED }

enum class TransferPhase {
    IDLE, BLE_UPLOAD, MESH_FORWARD, MESH_REPAIR, MULTICAST, WAITING_RESULT, DONE
}

enum class MonitorEventLevel { INFO, WARN, SUCCESS, ERROR }

data class MonitorEvent(val time: String, val level: MonitorEventLevel, val message: String)

data class NodeStats(
    val total: Int,
    val epd: Int,
    val relay: Int,
    val gateway: Int,
    val direct: Int,
    val panel4: Int,
    val panel73: Int,
    val maxHops: Int,
)

data class HealthInfo(val label: String, val ok: Boolean, val warn: Boolean)

data class GatewaySnapshot(
    val connState: MonitorConnState = MonitorConnState.DISCONNECTED,
    val deviceName: String = "",
    val rssi: Int? = null,
    val mtu: Int = 23,
    val mtuReady: Boolean = false,
    val debugInfo: String = "",
    val gatewayAddr: Int = 0,
    val connectedAt: Long? = null,
    val lastTopoAt: Long? = null,
    val topoQueryCount: Int = 0,
    val nodes: List<MeshNode> = emptyList(),
    val transferPhase: TransferPhase = TransferPhase.IDLE,
    val transferDetail: String = "",
    val transferProgress: Float = 0f,
    val meshRx: Int = 0,
    val meshTotal: Int = 0,
    val multicastDone: Int = 0,
    val multicastTotal: Int = 0,
    val imagesSent: Int = 0,
    val imagesOk: Int = 0,
    val imagesFail: Int = 0,
    val events: List<MonitorEvent> = emptyList(),
) {
    fun pushEvent(level: MonitorEventLevel, message: String): GatewaySnapshot {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val next = (events + MonitorEvent(time, level, message)).takeLast(80)
        return copy(events = next)
    }
}

fun computeNodeStats(nodes: List<MeshNode>): NodeStats {
    val epd = nodes.count { it.role == MeshProtocol.ROLE_EPD || it.panelId == MeshProtocol.PANEL_4IN0E || it.panelId == MeshProtocol.PANEL_7IN3E }
    val relay = nodes.count { it.role == MeshProtocol.ROLE_RELAY }
    val gateway = nodes.count { it.role == MeshProtocol.ROLE_GATEWAY || it.hops == 0 }
    val direct = nodes.count { it.hops == 1 }
    val panel4 = nodes.count { it.panelId == MeshProtocol.PANEL_4IN0E }
    val panel73 = nodes.count { it.panelId == MeshProtocol.PANEL_7IN3E }
    val maxHops = nodes.maxOfOrNull { it.hops } ?: 0
    return NodeStats(nodes.size, epd, relay, gateway, direct, panel4, panel73, maxHops)
}

fun healthLabel(snap: GatewaySnapshot): HealthInfo {
    if (snap.connState != MonitorConnState.CONNECTED) {
        return HealthInfo("未连接", ok = false, warn = false)
    }
    if (!snap.mtuReady) return HealthInfo("MTU 未就绪", ok = false, warn = true)
    if (snap.transferPhase != TransferPhase.IDLE && snap.transferPhase != TransferPhase.DONE) {
        return HealthInfo("传图中", ok = false, warn = true)
    }
    val stats = computeNodeStats(snap.nodes)
    if (stats.total <= 1) return HealthInfo("仅网关在线", ok = false, warn = true)
    if (snap.rssi != null && snap.rssi < -80) return HealthInfo("信号偏弱", ok = false, warn = true)
    return HealthInfo("运行正常", ok = true, warn = false)
}

fun formatUptime(ms: Long): String {
    if (ms <= 0) return "—"
    val h = TimeUnit.MILLISECONDS.toHours(ms)
    val m = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
    val s = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
    return when {
        h > 0 -> "${h}h ${m}m"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}

fun mapConnState(s: BleManager.ConnState): MonitorConnState = when (s) {
    BleManager.ConnState.DISCONNECTED -> MonitorConnState.DISCONNECTED
    BleManager.ConnState.SCANNING -> MonitorConnState.SCANNING
    BleManager.ConnState.CONNECTING -> MonitorConnState.CONNECTING
    BleManager.ConnState.CONNECTED -> MonitorConnState.CONNECTED
}

fun mapImageSendState(state: BleManager.ImageSendState): Triple<TransferPhase, String, Float> = when (state) {
    is BleManager.ImageSendState.Idle -> Triple(TransferPhase.IDLE, "", 0f)
    is BleManager.ImageSendState.Sending -> Triple(
        TransferPhase.BLE_UPLOAD,
        "BLE 上传 ${state.seq}/${state.total}",
        state.progress * 100f,
    )
    is BleManager.ImageSendState.WaitingAck -> Triple(
        TransferPhase.BLE_UPLOAD,
        "等待 ACK ${state.seq + 1}/${state.total}",
        if (state.total > 0) (state.seq + 1) * 100f / state.total else 0f,
    )
    is BleManager.ImageSendState.MeshTransfer -> Triple(
        if (state.phase == 0) TransferPhase.MESH_FORWARD else TransferPhase.MESH_REPAIR,
        if (state.total > 0) "Mesh ${state.phaseText} ${state.rxCount}/${state.total}" else "等待网关通知…",
        if (state.total > 0) state.progress * 100f else 0f,
    )
    is BleManager.ImageSendState.MulticastTransfer -> Triple(
        TransferPhase.MULTICAST,
        "组播 ${state.completedCount}/${state.totalTargets}",
        if (state.totalTargets > 0) state.completedCount * 100f / state.totalTargets else 0f,
    )
    is BleManager.ImageSendState.Finishing -> Triple(TransferPhase.WAITING_RESULT, "等待确认…", 100f)
    is BleManager.ImageSendState.Done -> Triple(TransferPhase.DONE, state.msg, 100f)
    is BleManager.ImageSendState.Cancelled -> Triple(TransferPhase.IDLE, state.msg, 0f)
    is BleManager.ImageSendState.MulticastDone -> Triple(TransferPhase.DONE, "组播完成", 100f)
}
