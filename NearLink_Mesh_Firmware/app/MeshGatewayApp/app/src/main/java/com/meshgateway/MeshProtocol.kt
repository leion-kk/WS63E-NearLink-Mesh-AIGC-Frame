package com.meshgateway

/**
 * BLE-Mesh 网关通信协议
 *
 * v2 新增:
 *   AA 08 DST(2) SEG_ID                              — 检查点 (网关→目标)
 *   AA 87 SRC(2) TOTAL_HI TOTAL_LO BITMAP[变长]       — 缺包位图 (目标→网关→APP，长度随固件 IMG_BITMAP_BYTES)
 *   AA 88 SRC(2) SEG_ID RX_COUNT(2)                   — 检查点应答 (目标→网关, 不转发APP)
 *   AA 89 SRC(2) PHASE(1) RX_COUNT(2) TOTAL(2)       — 流控进度 (网关→APP)
 *
 * v2.1 修复:
 *   IMG_START 新增 XFER(1) 字段: 0=FAST(网关流控), 1=ACK(逐包确认立即注入)
 *   IMG_START 16 字节: AA 04 DST(2) TOTAL(4) PKT(2) W(2) H(2) MODE(1) XFER(1)
 *   4" 面板 JPEG/RAW 宽高须为 400×600（或 RAW 600×400 由固件旋转）
 */
object MeshProtocol {

    const val MAGIC = 0xAA

    /* ── 下行命令码 ── */
    const val CMD_UNICAST       = 0x01
    const val CMD_BROADCAST     = 0x02
    const val CMD_TOPO_QUERY    = 0x03
    const val CMD_IMG_START     = 0x04
    const val CMD_IMG_DATA      = 0x05
    const val CMD_IMG_END       = 0x06
    const val CMD_IMG_CANCEL    = 0x07
    const val CMD_IMG_CHECKPOINT = 0x08  // v2: 检查点

    // === v3: 组播命令 ===
    const val CMD_IMG_MCAST_START    = 0x0A  // 组播图片传输开始
    const val CMD_IMG_MCAST_PROGRESS = 0x8A  // 组播进度通知 (网关→APP)

    /* ── 上行命令码 ── */
    const val CMD_DATA_UP       = 0x81
    const val CMD_TOPO_RESP     = 0x83
    const val CMD_TOPO_PANEL    = 0x8E  // v4: 节点角色+屏型
    const val CMD_IMG_ACK       = 0x85
    const val CMD_IMG_RESULT    = 0x86
    const val CMD_IMG_MISSING   = 0x87  // v2: 位图格式
    const val CMD_IMG_CHKPT_ACK = 0x88  // v2: 检查点应答 (网关内部处理, 不转发)
    const val CMD_IMG_PROGRESS  = 0x89  // v2: 流控进度

    /* ── 图片 ACK 状态 ── */
    const val IMG_ACK_OK        = 0x00
    const val IMG_ACK_RESEND    = 0x01
    const val IMG_ACK_DONE      = 0xFF

    /* ── 图片传输结果 ── */
    const val IMG_RESULT_OK     = 0x00
    const val IMG_RESULT_OOM    = 0x01
    const val IMG_RESULT_TIMEOUT= 0x02
    const val IMG_RESULT_CANCEL = 0x03
    const val IMG_RESULT_CRC_ERR= 0x04

    /* ── 取模模式 ── */
    const val IMG_MODE_H_LSB    = 0x00
    const val IMG_MODE_RLE      = 0x01   // RLE 游程编码压缩
    const val IMG_MODE_JPEG     = 0x02   // JPEG 有损压缩

    /**
     * 与固件 `epaper.h` 中 `EPD_WIDTH` / `EPD_HEIGHT` 保持一致。
     * **4 寸六色墨水屏 400×600**（与 ch2/epd_test EPD_4IN0e 一致）。
     */
    const val EPD_PANEL_WIDTH = 400
    const val EPD_PANEL_HEIGHT = 600
    const val EPD_PANEL_PIXELS = EPD_PANEL_WIDTH * EPD_PANEL_HEIGHT

    const val PANEL_NONE = 0
    const val PANEL_4IN0E = 1
    const val PANEL_7IN3E = 2

    const val ROLE_NONE = 0
    const val ROLE_GATEWAY = 1
    const val ROLE_RELAY = 2
    const val ROLE_EPD = 3

    /** 与 build_firmware.sh 默认 Mesh 地址一致 */
    const val ADDR_GATEWAY = 0x0001
    const val ADDR_RELAY = 0x0002
    const val ADDR_EPD_4IN = 0x0003
    const val ADDR_EPD_7IN3 = 0x0004

    /** BLE 广播 Manufacturer Company ID 0xFFE0，后接 role + panel */
    const val BLE_MFG_COMPANY_ID = 0xFFE0

    fun parseBleDeviceCap(mfgData: ByteArray?): Pair<Int, Int>? {
        if (mfgData == null || mfgData.size < 2) return null
        return (mfgData[0].toInt() and 0xFF) to (mfgData[1].toInt() and 0xFF)
    }

    /** 从广播名末尾解析 Mesh 地址，如 sle_epd_0004 → 0x0004 */
    fun meshAddrFromBleName(name: String): Int {
        val hex = name.substringAfterLast('_', "")
        return hex.toIntOrNull(16) ?: 0
    }

    /** 无 Manufacturer 数据时，从广播名前缀 + 地址推断角色/屏型 */
    fun inferDeviceCapFromBleName(name: String): Pair<Int, Int> {
        val upper = name.uppercase()
        val addr = meshAddrFromBleName(name)
        return when {
            upper.startsWith("SLE_EPD_") -> {
                ROLE_EPD to (inferPanelFromAddr(addr).let { if (it != PANEL_NONE) it else PANEL_4IN0E })
            }
            upper.startsWith("SLE_RLY_") -> ROLE_RELAY to PANEL_NONE
            upper.startsWith("SLE_GW_") -> ROLE_GATEWAY to inferPanelFromAddr(addr)
            else -> inferRoleFromAddr(addr) to inferPanelFromAddr(addr)
        }
    }

    /** Manufacturer 优先；缺失或 role=0 时回退到广播名推断 */
    fun resolveBleDeviceCap(name: String, mfgData: ByteArray?): Pair<Int, Int> {
        parseBleDeviceCap(mfgData)?.let { (role, panel) ->
            if (role != ROLE_NONE) {
                val resolvedPanel = if (panel != PANEL_NONE) {
                    panel
                } else {
                    inferPanelFromAddr(meshAddrFromBleName(name))
                }
                return role to resolvedPanel
            }
        }
        return inferDeviceCapFromBleName(name)
    }

    fun isMeshBleDeviceName(name: String): Boolean {
        val upper = name.uppercase()
        return upper.startsWith("SLE_GW_") || upper.startsWith("SLE_EPD_") || upper.startsWith("SLE_RLY_")
    }

    fun isGatewayBleName(name: String): Boolean = name.uppercase().startsWith("SLE_GW_")

    fun inferRoleFromAddr(addr: Int): Int = when (addr and 0xFFFF) {
        ADDR_GATEWAY -> ROLE_GATEWAY
        ADDR_RELAY -> ROLE_RELAY
        ADDR_EPD_4IN, ADDR_EPD_7IN3 -> ROLE_EPD
        else -> ROLE_NONE
    }

    fun inferPanelFromAddr(addr: Int): Int = when (addr and 0xFFFF) {
        ADDR_EPD_4IN -> PANEL_4IN0E
        ADDR_EPD_7IN3 -> PANEL_7IN3E
        else -> PANEL_NONE
    }

    fun enrichNode(node: MeshNode): MeshNode = MeshNode(
        node.addr,
        node.hops,
        if (node.role != ROLE_NONE) node.role else inferRoleFromAddr(node.addr),
        if (node.panelId != PANEL_NONE) node.panelId else inferPanelFromAddr(node.addr),
    )

    /** 发图时有效屏型：节点上报 > 地址推断 > 默认 4″ */
    fun effectivePanelId(node: MeshNode): Int {
        if (node.panelId != PANEL_NONE) return node.panelId
        val inferred = inferPanelFromAddr(node.addr)
        return if (inferred != PANEL_NONE) inferred else PANEL_4IN0E
    }

    fun panelWidth(panelId: Int): Int = when (panelId) {
        PANEL_7IN3E -> 800
        PANEL_4IN0E -> 400
        else -> EPD_PANEL_WIDTH
    }

    fun panelHeight(panelId: Int): Int = when (panelId) {
        PANEL_7IN3E -> 480
        PANEL_4IN0E -> 600
        else -> EPD_PANEL_HEIGHT
    }

    fun roleLabel(role: Int): String = when (role) {
        ROLE_GATEWAY -> "网关"
        ROLE_RELAY -> "中继"
        ROLE_EPD -> "EPD"
        else -> "节点"
    }

    fun panelLabel(panelId: Int): String = when (panelId) {
        PANEL_4IN0E -> "4寸 400×600"
        PANEL_7IN3E -> "7.3寸 800×480"
        else -> "无屏"
    }

    fun nodeSummary(role: Int, panelId: Int): String {
        return when {
            role == ROLE_GATEWAY -> "网关"
            role == ROLE_RELAY -> "中继"
            panelId != PANEL_NONE -> panelLabel(panelId)
            role == ROLE_EPD -> "EPD"
            else -> "节点"
        }
    }

    /* ── 传输模式 ── */
    const val IMG_XFER_FAST     = 0x00   // 网关流控 (v2 默认)
    const val IMG_XFER_ACK      = 0x01   // 逐包确认 (立即注入 mesh)

    /* ── 分包参数 ── */
    const val IMG_PKT_PAYLOAD   = 237   // 与固件 IMG_GW_PKT_PAYLOAD / Qt IMG_PKT_PAYLOAD 保持一致

    /** 构造单播帧 */
    fun buildUnicast(dstAddr: Int, data: ByteArray): ByteArray {
        val frame = ByteArray(5 + data.size)
        frame[0] = MAGIC.toByte()
        frame[1] = CMD_UNICAST.toByte()
        frame[2] = (dstAddr shr 8 and 0xFF).toByte()
        frame[3] = (dstAddr and 0xFF).toByte()
        frame[4] = data.size.toByte()
        data.copyInto(frame, 5)
        return frame
    }

    /** 构造广播帧 */
    fun buildBroadcast(data: ByteArray): ByteArray {
        val frame = ByteArray(5 + data.size)
        frame[0] = MAGIC.toByte()
        frame[1] = CMD_BROADCAST.toByte()
        frame[2] = 0xFF.toByte()
        frame[3] = 0xFF.toByte()
        frame[4] = data.size.toByte()
        data.copyInto(frame, 5)
        return frame
    }

    /** 构造拓扑查询帧: AA 03 */
    fun buildTopoQuery(): ByteArray = byteArrayOf(MAGIC.toByte(), CMD_TOPO_QUERY.toByte())

    /* ════════════════ 图片传输 — 下行帧 ════════════════ */

    /**
     * 构造图片 START 帧 (16 字节)
     * AA 04 DST(2) TOTAL(4) PKT(2) W(2) H(2) MODE(1) XFER(1)
     *
     * @param xfer 传输模式: 0=FAST(网关流控), 1=ACK(逐包确认)
     */
    fun buildImageStart(dstAddr: Int, totalBytes: Int, pktCount: Int,
                        width: Int, height: Int, mode: Int = IMG_MODE_H_LSB,
                        xfer: Int = IMG_XFER_FAST): ByteArray {
        val frame = ByteArray(16)
        frame[0]  = MAGIC.toByte()
        frame[1]  = CMD_IMG_START.toByte()
        frame[2]  = (dstAddr shr 8 and 0xFF).toByte()
        frame[3]  = (dstAddr and 0xFF).toByte()
        frame[4]  = (totalBytes shr 24 and 0xFF).toByte()
        frame[5]  = (totalBytes shr 16 and 0xFF).toByte()
        frame[6]  = (totalBytes shr 8 and 0xFF).toByte()
        frame[7]  = (totalBytes and 0xFF).toByte()
        frame[8]  = (pktCount shr 8 and 0xFF).toByte()
        frame[9]  = (pktCount and 0xFF).toByte()
        frame[10] = (width shr 8 and 0xFF).toByte()
        frame[11] = (width and 0xFF).toByte()
        frame[12] = (height shr 8 and 0xFF).toByte()
        frame[13] = (height and 0xFF).toByte()
        frame[14] = mode.toByte()
        frame[15] = xfer.toByte()
        return frame
    }

    fun buildImageData(dstAddr: Int, seq: Int, data: ByteArray): ByteArray {
        val frame = ByteArray(7 + data.size)
        frame[0] = MAGIC.toByte()
        frame[1] = CMD_IMG_DATA.toByte()
        frame[2] = (dstAddr shr 8 and 0xFF).toByte()
        frame[3] = (dstAddr and 0xFF).toByte()
        frame[4] = (seq shr 8 and 0xFF).toByte()
        frame[5] = (seq and 0xFF).toByte()
        frame[6] = data.size.toByte()
        data.copyInto(frame, 7)
        return frame
    }

    fun buildImageEnd(dstAddr: Int, crc16: Int): ByteArray {
        val frame = ByteArray(6)
        frame[0] = MAGIC.toByte()
        frame[1] = CMD_IMG_END.toByte()
        frame[2] = (dstAddr shr 8 and 0xFF).toByte()
        frame[3] = (dstAddr and 0xFF).toByte()
        frame[4] = (crc16 shr 8 and 0xFF).toByte()
        frame[5] = (crc16 and 0xFF).toByte()
        return frame
    }

    fun buildImageCancel(dstAddr: Int): ByteArray {
        val frame = ByteArray(4)
        frame[0] = MAGIC.toByte()
        frame[1] = CMD_IMG_CANCEL.toByte()
        frame[2] = (dstAddr shr 8 and 0xFF).toByte()
        frame[3] = (dstAddr and 0xFF).toByte()
        return frame
    }

    /**
     * 构建组播图片传输 START 帧
     *
     * 帧格式: AA 0A N(1) ADDR*(2) TOTAL(4) PKT(2) W(2) H(2) MODE(1) XFER(1)
     */
    fun buildImageMulticastStart(
        targets: List<Int>,
        totalBytes: Int,
        pktCount: Int,
        width: Int,
        height: Int,
        mode: Int = 0
    ): ByteArray {
        val n = targets.size.coerceAtMost(8)
        val buf = ByteArray(2 + 1 + n * 2 + 12)
        var pos = 0
        buf[pos++] = MAGIC.toByte()
        buf[pos++] = CMD_IMG_MCAST_START.toByte()
        buf[pos++] = n.toByte()
        for (i in 0 until n) {
            buf[pos++] = (targets[i] shr 8).toByte()
            buf[pos++] = (targets[i] and 0xFF).toByte()
        }
        buf[pos++] = (totalBytes shr 24).toByte()
        buf[pos++] = (totalBytes shr 16).toByte()
        buf[pos++] = (totalBytes shr 8).toByte()
        buf[pos++] = (totalBytes and 0xFF).toByte()
        buf[pos++] = (pktCount shr 8).toByte()
        buf[pos++] = (pktCount and 0xFF).toByte()
        buf[pos++] = (width shr 8).toByte()
        buf[pos++] = (width and 0xFF).toByte()
        buf[pos++] = (height shr 8).toByte()
        buf[pos++] = (height and 0xFF).toByte()
        buf[pos++] = mode.toByte()
        buf[pos++] = IMG_XFER_FAST.toByte()
        return buf
    }

    /* ════════════════ 上行解析 ════════════════ */

    fun parseNotification(data: ByteArray): UpstreamMessage? {
        if (data.size < 2 || (data[0].toInt() and 0xFF) != MAGIC) return null
        val cmd = data[1].toInt() and 0xFF
        return when (cmd) {
            CMD_DATA_UP      -> parseDataMessage(data)
            CMD_TOPO_RESP    -> parseTopoResponse(data)
            CMD_TOPO_PANEL   -> parseTopoPanel(data)
            CMD_IMG_ACK      -> parseImageAck(data)
            CMD_IMG_RESULT   -> parseImageResult(data)
            CMD_IMG_MISSING  -> parseImageMissing(data)
            CMD_IMG_PROGRESS -> parseImageProgress(data)
            CMD_IMG_MCAST_PROGRESS -> parseMulticastProgress(data)
            else -> null
        }
    }

    private fun parseDataMessage(data: ByteArray): UpstreamMessage? {
        if (data.size < 5) return null
        val srcAddr = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val payloadLen = data[4].toInt() and 0xFF
        if (data.size < 5 + payloadLen) return null
        val payload = data.copyOfRange(5, 5 + payloadLen)

        if (payload.isNotEmpty()) {
            when (payload[0].toInt() and 0xFF) {
                CMD_IMG_RESULT -> {
                    if (payload.size >= 2) {
                        val status = payload[1].toInt() and 0xFF
                        return UpstreamMessage.ImageResult(srcAddr, status)
                    }
                }
                CMD_IMG_ACK -> {
                    if (payload.size >= 4) {
                        val status = payload[1].toInt() and 0xFF
                        val seq = (payload[2].toInt() and 0xFF shl 8) or (payload[3].toInt() and 0xFF)
                        return UpstreamMessage.ImageAck(srcAddr, status, seq)
                    }
                }
            }
        }

        return UpstreamMessage.DataFromNode(srcAddr, payload)
    }

    private fun parseTopoResponse(data: ByteArray): UpstreamMessage.Topology? {
        if (data.size < 5) return null
        val gwAddr = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val count = data[4].toInt() and 0xFF
        if (data.size < 5 + count * 3) return null

        val nodes = mutableListOf<MeshNode>()
        for (i in 0 until count) {
            val offset = 5 + i * 3
            val addr = (data[offset].toInt() and 0xFF shl 8) or (data[offset + 1].toInt() and 0xFF)
            val hops = data[offset + 2].toInt() and 0xFF
            nodes.add(MeshNode(addr, hops))
        }
        return UpstreamMessage.Topology(gwAddr, nodes)
    }

    private fun parseTopoPanel(data: ByteArray): UpstreamMessage.PanelCaps? {
        if (data.size < 5) return null
        val gwAddr = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val count = data[4].toInt() and 0xFF
        if (data.size < 5 + count * 5) return null
        val entries = mutableListOf<PanelCap>()
        for (i in 0 until count) {
            val offset = 5 + i * 5
            val addr = (data[offset].toInt() and 0xFF shl 8) or (data[offset + 1].toInt() and 0xFF)
            val hops = data[offset + 2].toInt() and 0xFF
            val role = data[offset + 3].toInt() and 0xFF
            val panel = data[offset + 4].toInt() and 0xFF
            entries.add(PanelCap(addr, hops, role, panel))
        }
        return UpstreamMessage.PanelCaps(gwAddr, entries)
    }

    private fun parseImageAck(data: ByteArray): UpstreamMessage.ImageAck? {
        if (data.size < 7) return null
        val srcAddr = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val status = data[4].toInt() and 0xFF
        val seq = (data[5].toInt() and 0xFF shl 8) or (data[6].toInt() and 0xFF)
        return UpstreamMessage.ImageAck(srcAddr, status, seq)
    }

    private fun parseImageResult(data: ByteArray): UpstreamMessage.ImageResult? {
        if (data.size < 5) return null
        val srcAddr = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val status = data[4].toInt() and 0xFF
        return UpstreamMessage.ImageResult(srcAddr, status)
    }

    /** v2: 解析缺包位图头部: AA 87 SRC(2) TOTAL_HI TOTAL_LO …（位图变长，此处仅解析缺包计数） */
    private fun parseImageMissing(data: ByteArray): UpstreamMessage.ImageMissing? {
        if (data.size < 6) return null
        val srcAddr = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val totalMissing = (data[4].toInt() and 0xFF shl 8) or (data[5].toInt() and 0xFF)
        return UpstreamMessage.ImageMissing(srcAddr, totalMissing)
    }

    /** v2: 解析流控进度: AA 89 SRC(2) PHASE(1) RX_COUNT(2) TOTAL(2) */
    private fun parseImageProgress(data: ByteArray): UpstreamMessage.ImageProgress? {
        if (data.size < 9) return null
        val srcAddr  = (data[2].toInt() and 0xFF shl 8) or (data[3].toInt() and 0xFF)
        val phase    = data[4].toInt() and 0xFF
        val rxCount  = (data[5].toInt() and 0xFF shl 8) or (data[6].toInt() and 0xFF)
        val total    = (data[7].toInt() and 0xFF shl 8) or (data[8].toInt() and 0xFF)
        return UpstreamMessage.ImageProgress(srcAddr, phase, rxCount, total)
    }

    /** v3: 解析组播进度: AA 8A COMPLETED(1) TOTAL(1) ADDR(2) STATUS(1) */
    private fun parseMulticastProgress(data: ByteArray): UpstreamMessage.MulticastProgress? {
        if (data.size < 7) return null
        val completed = data[2].toInt() and 0xFF
        val total     = data[3].toInt() and 0xFF
        val addr      = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
        val status    = data[6].toInt() and 0xFF
        return UpstreamMessage.MulticastProgress(completed, total, addr, status)
    }

    /* ════════════════ CRC16 ════════════════ */

    fun crc16(data: ByteArray): Int {
        var crc = 0x0000
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            for (i in 0 until 8) {
                crc = if (crc and 0x8000 != 0) {
                    (crc shl 1) xor 0x1021
                } else {
                    crc shl 1
                }
                crc = crc and 0xFFFF
            }
        }
        return crc
    }
}

data class MeshNode(
    val addr: Int,
    val hops: Int,
    val role: Int = MeshProtocol.ROLE_NONE,
    val panelId: Int = MeshProtocol.PANEL_NONE,
) {
    fun panelWidth(): Int = MeshProtocol.panelWidth(panelId)
    fun panelHeight(): Int = MeshProtocol.panelHeight(panelId)
    fun summaryLabel(): String = MeshProtocol.nodeSummary(role, panelId)
}

data class PanelCap(val addr: Int, val hops: Int, val role: Int, val panelId: Int)

sealed class UpstreamMessage {
    data class DataFromNode(val srcAddr: Int, val payload: ByteArray) : UpstreamMessage() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DataFromNode) return false
            return srcAddr == other.srcAddr && payload.contentEquals(other.payload)
        }
        override fun hashCode() = 31 * srcAddr + payload.contentHashCode()
    }

    data class Topology(val gatewayAddr: Int, val nodes: List<MeshNode>) : UpstreamMessage()

    data class PanelCaps(val gatewayAddr: Int, val entries: List<PanelCap>) : UpstreamMessage()

    data class ImageAck(val srcAddr: Int, val status: Int, val seq: Int) : UpstreamMessage()

    data class ImageResult(val srcAddr: Int, val status: Int) : UpstreamMessage()

    /** v2: 缺包位图 (网关自主处理, APP 只看总数) */
    data class ImageMissing(val srcAddr: Int, val totalMissing: Int) : UpstreamMessage()

    /** v2: 网关流控进度 (phase: 0=首轮, 1=补包) */
    data class ImageProgress(val srcAddr: Int, val phase: Int,
                             val rxCount: Int, val total: Int) : UpstreamMessage()

    /** v3: 组播进度通知 */
    data class MulticastProgress(
        val completedCount: Int,
        val totalTargets: Int,
        val latestAddr: Int,
        val latestStatus: Int
    ) : UpstreamMessage()
}

fun ByteArray.toHexString(): String =
    joinToString("-") { String.format("%02X", it) }
