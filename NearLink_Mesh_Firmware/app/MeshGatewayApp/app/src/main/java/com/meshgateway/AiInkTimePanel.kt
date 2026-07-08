package com.meshgateway

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private data class AiStyle(val value: String, val label: String)

private val AI_STYLES = listOf(
    AiStyle("<photography>", "摄影"),
    AiStyle("<watercolor>", "水彩"),
    AiStyle("<chinese painting>", "国画"),
    AiStyle("<auto>", "自动"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiInkTimePanel(
    connected: Boolean,
    nodes: List<MeshNode>,
    imageBusy: Boolean,
    onLog: (String) -> Unit,
    onImageReady: (Bitmap, MeshNode) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val client = remember { DashScopeClient() }

    var mode by remember { mutableStateOf(AiGenerateMode.PAINT) }
    var prompt by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("深圳") }
    var styleIndex by remember { mutableIntStateOf(0) }
    var selectedNodeAddr by remember { mutableIntStateOf(-1) }
    var generating by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var styleExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(nodes) {
        if (nodes.isNotEmpty() && nodes.none { it.addr == selectedNodeAddr }) {
            selectedNodeAddr = (nodes.firstOrNull { it.hops > 0 } ?: nodes.first()).addr
        }
    }

    val selectedNode = nodes.find { it.addr == selectedNodeAddr }
    val style = AI_STYLES[styleIndex]

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = AppColors.PrimaryLight),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, AppColors.Primary.copy(alpha = 0.12f)),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("InkTime AI 作画", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "直连通义万相生成图片，经 BLE 发送到墨水屏节点",
                    fontSize = 12.sp,
                    color = AppColors.TextSecondary,
                )
            }
        }

        if (!connected) {
            Card(
                colors = CardDefaults.cardColors(containerColor = AppColors.SurfaceMuted),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    "请先在「发图」页连接 Mesh 网关",
                    Modifier.padding(14.dp),
                    color = AppColors.TextSecondary,
                )
            }
            return@Column
        }

        if (nodes.isEmpty()) {
            Text("连接成功，请先查询节点", color = AppColors.TextSecondary, fontSize = 13.sp)
            return@Column
        }

        Text("目标节点", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextSecondary)
        var nodeExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = nodeExpanded, onExpandedChange = { nodeExpanded = it }) {
            OutlinedTextField(
                value = selectedNode?.let { "0x${h4(it.addr)} · ${it.summaryLabel()}" } ?: "选择节点",
                onValueChange = {},
                readOnly = true,
                modifier = Modifier.fillMaxWidth().menuAnchor(),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = nodeExpanded) },
                shape = RoundedCornerShape(12.dp),
            )
            ExposedDropdownMenu(expanded = nodeExpanded, onDismissRequest = { nodeExpanded = false }) {
                nodes.filter { it.hops > 0 }.ifEmpty { nodes }.forEach { node ->
                    DropdownMenuItem(
                        text = { Text("0x${h4(node.addr)} · ${node.summaryLabel()}") },
                        onClick = {
                            selectedNodeAddr = node.addr
                            nodeExpanded = false
                        },
                    )
                }
            }
        }

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = mode == AiGenerateMode.PAINT,
                onClick = { mode = AiGenerateMode.PAINT },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
            ) { Text("文字作画", fontSize = 12.sp) }
            SegmentedButton(
                selected = mode == AiGenerateMode.EMOTION,
                onClick = { mode = AiGenerateMode.EMOTION },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
            ) { Text("情绪陪伴", fontSize = 12.sp) }
            SegmentedButton(
                selected = mode == AiGenerateMode.WALLPAPER,
                onClick = { mode = AiGenerateMode.WALLPAPER },
                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
            ) { Text("环境壁纸", fontSize = 12.sp) }
        }

        when (mode) {
            AiGenerateMode.PAINT, AiGenerateMode.EMOTION -> {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                    label = {
                        Text(
                            if (mode == AiGenerateMode.PAINT) "描述想要的画面"
                            else "说说你的心情",
                        )
                    },
                    placeholder = {
                        Text(
                            if (mode == AiGenerateMode.PAINT) "例如：画一片星空下的灯塔，梵高风格"
                            else "例如：今天加班很累，想看点治愈的东西",
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                )
            }
            AiGenerateMode.WALLPAPER -> {
                OutlinedTextField(
                    value = city,
                    onValueChange = { city = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("城市") },
                    placeholder = { Text("深圳") },
                    shape = RoundedCornerShape(12.dp),
                )
            }
        }

        ExposedDropdownMenuBox(expanded = styleExpanded, onExpandedChange = { styleExpanded = it }) {
            OutlinedTextField(
                value = style.label,
                onValueChange = {},
                readOnly = true,
                label = { Text("风格") },
                modifier = Modifier.fillMaxWidth().menuAnchor(),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = styleExpanded) },
                shape = RoundedCornerShape(12.dp),
            )
            ExposedDropdownMenu(expanded = styleExpanded, onDismissRequest = { styleExpanded = false }) {
                AI_STYLES.forEachIndexed { idx, s ->
                    DropdownMenuItem(
                        text = { Text(s.label) },
                        onClick = {
                            styleIndex = idx
                            styleExpanded = false
                        },
                    )
                }
            }
        }

        if (statusText.isNotBlank()) {
            Text(statusText, color = AppColors.Primary, fontSize = 13.sp)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    val node = selectedNode ?: return@Button
                    if (mode != AiGenerateMode.WALLPAPER && prompt.isBlank()) {
                        statusText = "请输入描述"
                        return@Button
                    }
                    scope.launch {
                        generating = true
                        statusText = "准备生成…"
                        try {
                            onLog("→ AI 生成 (${mode.name.lowercase()})")
                            val bmp = client.generateBitmap(
                                mode = mode,
                                prompt = prompt,
                                style = style.value,
                                city = city,
                            ) { statusText = it }
                            onLog("← AI 生成完成")
                            statusText = "生成完成，进入裁剪…"
                            onImageReady(bmp, node)
                        } catch (e: Exception) {
                            val msg = e.message ?: "未知错误"
                            statusText = "失败: $msg"
                            onLog("AI 失败: $msg")
                        } finally {
                            generating = false
                        }
                    }
                },
                enabled = !generating && !imageBusy && selectedNode != null,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (generating) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("生成中…")
                } else {
                    Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("AI 生成")
                }
            }
        }

        Text(
            "生成完成后将自动进入裁剪与发送流程",
            fontSize = 11.sp,
            color = AppColors.TextMuted,
        )
        Spacer(Modifier.height(8.dp))
    }
}
