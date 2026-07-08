package com.meshgateway

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun GatewayMonitorPanel(
    snap: GatewaySnapshot,
    topoQuerying: Boolean,
    cccdReady: Boolean,
    imageBusy: Boolean,
    onQueryTopo: () -> Unit,
) {
    val stats = remember(snap.nodes) { computeNodeStats(snap.nodes) }
    val health = remember(snap) { healthLabel(snap) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snap.connectedAt) {
        while (snap.connectedAt != null) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val uptime = snap.connectedAt?.let { now - it } ?: 0L
    val topoAge = snap.lastTopoAt?.let { now - it }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MonitorCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("网关健康", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                HealthBadge(health)
            }
            Spacer(Modifier.height(4.dp))
            Text("实时 BLE 链路与 Mesh 拓扑", fontSize = 12.sp, color = AppColors.TextSecondary)
            Spacer(Modifier.height(12.dp))
            StatGrid {
                StatCell(Icons.Default.Bluetooth, "BLE", connLabel(snap.connState))
                StatCell(Icons.Default.SignalCellularAlt, "RSSI", snap.rssi?.let { "$it dBm" } ?: "—")
                StatCell(Icons.Default.Router, "网关", if (snap.gatewayAddr != 0) "0x${h4(snap.gatewayAddr)}" else "—")
                StatCell(Icons.Default.Bluetooth, "MTU", "${snap.mtu}${if (snap.mtuReady) " ✓" else ""}")
                StatCell(Icons.Default.Router, "设备", snap.deviceName.ifBlank { "—" })
                StatCell(Icons.Default.AccountTree, "连接", formatUptime(uptime))
                StatCell(Icons.Default.Refresh, "拓扑", topoAge?.let { "${it / 1000}s 前" } ?: "—")
                StatCell(Icons.Default.AccountTree, "查询", "${snap.topoQueryCount} 次")
            }
            if (snap.debugInfo.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(snap.debugInfo, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = AppColors.TextMuted)
            }
        }

        if (snap.transferPhase != TransferPhase.IDLE && snap.transferPhase != TransferPhase.DONE) {
            MonitorCard(bg = AppColors.PrimaryLight, border = AppColors.Primary.copy(alpha = 0.15f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(snap.transferDetail.ifBlank { snap.transferPhase.name }, fontSize = 13.sp)
                    Text("${snap.transferProgress.toInt()}%", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (snap.transferProgress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = AppColors.Primary,
                    trackColor = AppColors.Border,
                )
                if (snap.meshTotal > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Mesh ${snap.meshRx}/${snap.meshTotal}" +
                            if (snap.multicastTotal > 0) " · 组播 ${snap.multicastDone}/${snap.multicastTotal}" else "",
                        fontSize = 11.sp,
                        color = AppColors.TextSecondary,
                    )
                }
            }
        }

        MonitorCard {
            Text("Mesh 拓扑统计", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("共 ${stats.total} 节点", fontSize = 12.sp, color = AppColors.TextSecondary)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                MiniStat("EPD", stats.epd)
                MiniStat("直连", stats.direct)
                MiniStat("中继", stats.relay)
                MiniStat("4″", stats.panel4)
                MiniStat("7.3″", stats.panel73)
                MiniStat("跳数", stats.maxHops)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                MiniStatLarge("成功", snap.imagesOk, AppColors.Success)
                MiniStatLarge("失败", snap.imagesFail, AppColors.Error)
                MiniStatLarge("总计", snap.imagesSent, AppColors.Primary)
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onQueryTopo,
                modifier = Modifier.fillMaxWidth(),
                enabled = cccdReady && !topoQuerying && !imageBusy && snap.connState == MonitorConnState.CONNECTED,
                shape = RoundedCornerShape(12.dp),
            ) {
                if (topoQuerying) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                }
                Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (topoQuerying) "查询中…" else "刷新拓扑")
            }
        }

        MonitorCard {
            Text("节点在线", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            if (snap.nodes.isEmpty()) {
                Text("暂无拓扑，请连接后查询", fontSize = 13.sp, color = AppColors.TextSecondary)
            } else {
                snap.nodes.forEach { n ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("0x${h4(n.addr)}", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        Text("${n.hops} 跳", fontSize = 12.sp, color = AppColors.TextSecondary)
                        Text(
                            when {
                                n.hops == 0 -> "网关"
                                n.panelId == MeshProtocol.PANEL_4IN0E -> "4″"
                                n.panelId == MeshProtocol.PANEL_7IN3E -> "7.3″"
                                else -> n.summaryLabel()
                            },
                            fontSize = 11.sp,
                            color = AppColors.Primary,
                        )
                    }
                    HorizontalDivider(color = AppColors.Border.copy(alpha = 0.6f))
                }
            }
        }

        MonitorCard {
            Text("事件日志", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            if (snap.events.isEmpty()) {
                Text("暂无事件", fontSize = 13.sp, color = AppColors.TextSecondary)
            } else {
                LazyColumn(Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(snap.events.reversed()) { ev ->
                        Row(verticalAlignment = Alignment.Top) {
                            Text(ev.time, fontSize = 10.sp, color = AppColors.TextMuted, modifier = Modifier.width(52.dp))
                            Text(
                                ev.message,
                                fontSize = 11.sp,
                                color = when (ev.level) {
                                    MonitorEventLevel.SUCCESS -> AppColors.Success
                                    MonitorEventLevel.ERROR -> AppColors.Error
                                    MonitorEventLevel.WARN -> AppColors.Warning
                                    MonitorEventLevel.INFO -> AppColors.TextSecondary
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun MonitorCard(
    bg: Color = AppColors.Surface,
    border: Color = AppColors.Border,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bg),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, border),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp), content = content)
    }
}

@Composable
private fun HealthBadge(health: HealthInfo) {
    val bg = when {
        health.ok -> AppColors.SuccessLight
        health.warn -> AppColors.WarningLight
        else -> AppColors.SurfaceMuted
    }
    val fg = when {
        health.ok -> AppColors.Success
        health.warn -> AppColors.Warning
        else -> AppColors.TextSecondary
    }
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
        Text(health.label, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 12.sp, color = fg, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StatGrid(content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = { content() })
}

@Composable
private fun StatCell(icon: ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = AppColors.TextMuted)
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 12.sp, color = AppColors.TextSecondary, modifier = Modifier.width(48.dp))
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
    }
}

@Composable
private fun MiniStat(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(label, fontSize = 10.sp, color = AppColors.TextSecondary)
    }
}

@Composable
private fun MiniStatLarge(label: String, value: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", fontWeight = FontWeight.Bold, fontSize = 22.sp, color = color)
        Text(label, fontSize = 11.sp, color = AppColors.TextSecondary)
    }
}

private fun connLabel(s: MonitorConnState): String = when (s) {
    MonitorConnState.CONNECTED -> "已连接"
    MonitorConnState.CONNECTING -> "连接中"
    MonitorConnState.SCANNING -> "扫描中"
    MonitorConnState.DISCONNECTED -> "未连接"
}
