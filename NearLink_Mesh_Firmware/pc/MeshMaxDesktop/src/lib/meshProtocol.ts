/** BLE-Mesh 网关协议 — 与 Android MeshProtocol.kt / 固件一致 */

export const MAGIC = 0xaa

export const CMD_UNICAST = 0x01
export const CMD_BROADCAST = 0x02
export const CMD_TOPO_QUERY = 0x03
export const CMD_IMG_START = 0x04
export const CMD_IMG_DATA = 0x05
export const CMD_IMG_END = 0x06
export const CMD_IMG_CANCEL = 0x07
export const CMD_IMG_MCAST_START = 0x0a

export const CMD_DATA_UP = 0x81
export const CMD_TOPO_RESP = 0x83
export const CMD_TOPO_COMPLETE = 0x84
export const CMD_TOPO_PANEL = 0x8e
export const CMD_IMG_ACK = 0x85
export const CMD_IMG_RESULT = 0x86
export const CMD_IMG_MISSING = 0x87
export const CMD_IMG_PROGRESS = 0x89
export const CMD_IMG_MCAST_PROGRESS = 0x8a

export const IMG_ACK_OK = 0x00
export const IMG_ACK_RESEND = 0x01
export const IMG_ACK_DONE = 0xff

export const IMG_RESULT_OK = 0x00
export const IMG_RESULT_OOM = 0x01
export const IMG_RESULT_TIMEOUT = 0x02
export const IMG_RESULT_CANCEL = 0x03
export const IMG_RESULT_CRC_ERR = 0x04

export const IMG_MODE_H_LSB = 0x00
export const IMG_MODE_RLE = 0x01
export const IMG_MODE_JPEG = 0x02

export const IMG_XFER_FAST = 0x00
export const IMG_XFER_ACK = 0x01

export const EPD_PANEL_WIDTH = 400
export const EPD_PANEL_HEIGHT = 600

export const PANEL_NONE = 0
export const PANEL_4IN0E = 1
export const PANEL_7IN3E = 2

export const ROLE_NONE = 0
export const ROLE_GATEWAY = 1
export const ROLE_RELAY = 2
export const ROLE_EPD = 3

export const IMG_PKT_PAYLOAD = 237

/** 等待网关 Mesh 流控结果超时（与 Android BleManager 一致） */
export function meshResultTimeoutMs(pktCount: number, multicastTargets = 0): number {
  return 30_000 + pktCount * 500 + multicastTargets * 10_000
}

export interface MeshNode {
  addr: number
  hops: number
  role: number
  panelId: number
}

export type UpstreamMessage =
  | { type: 'topology'; gatewayAddr: number; nodes: MeshNode[] }
  | { type: 'topologyComplete'; total: number }
  | { type: 'panelCaps'; gatewayAddr: number; entries: MeshNode[] }
  | { type: 'dataFromNode'; srcAddr: number; payload: Uint8Array }
  | { type: 'imageAck'; srcAddr: number; status: number; seq: number }
  | { type: 'imageResult'; srcAddr: number; status: number }
  | { type: 'imageMissing'; srcAddr: number; totalMissing: number }
  | { type: 'imageProgress'; srcAddr: number; phase: number; rxCount: number; total: number }
  | { type: 'multicastProgress'; completedCount: number; totalTargets: number; latestAddr: number; latestStatus: number }

export function panelWidth(panelId: number): number {
  if (panelId === PANEL_7IN3E) return 800
  if (panelId === PANEL_4IN0E) return 400
  return EPD_PANEL_WIDTH
}

export function panelHeight(panelId: number): number {
  if (panelId === PANEL_7IN3E) return 480
  if (panelId === PANEL_4IN0E) return 600
  return EPD_PANEL_HEIGHT
}

export function nodeSummary(role: number, panelId: number): string {
  if (role === ROLE_GATEWAY) return '网关'
  if (role === ROLE_RELAY) return '中继'
  if (panelId === PANEL_4IN0E) return '4寸 400×600'
  if (panelId === PANEL_7IN3E) return '7.3寸 800×480'
  if (role === ROLE_EPD) return 'EPD'
  return '节点'
}

export function buildTopoQuery(): Uint8Array {
  return new Uint8Array([MAGIC, CMD_TOPO_QUERY])
}

export function buildUnicast(dstAddr: number, data: Uint8Array): Uint8Array {
  const frame = new Uint8Array(5 + data.length)
  frame[0] = MAGIC
  frame[1] = CMD_UNICAST
  frame[2] = (dstAddr >> 8) & 0xff
  frame[3] = dstAddr & 0xff
  frame[4] = data.length & 0xff
  frame.set(data, 5)
  return frame
}

export function buildImageStart(
  dstAddr: number,
  totalBytes: number,
  pktCount: number,
  width: number,
  height: number,
  mode = IMG_MODE_H_LSB,
  xfer = IMG_XFER_FAST,
): Uint8Array {
  const frame = new Uint8Array(16)
  frame[0] = MAGIC
  frame[1] = CMD_IMG_START
  frame[2] = (dstAddr >> 8) & 0xff
  frame[3] = dstAddr & 0xff
  frame[4] = (totalBytes >> 24) & 0xff
  frame[5] = (totalBytes >> 16) & 0xff
  frame[6] = (totalBytes >> 8) & 0xff
  frame[7] = totalBytes & 0xff
  frame[8] = (pktCount >> 8) & 0xff
  frame[9] = pktCount & 0xff
  frame[10] = (width >> 8) & 0xff
  frame[11] = width & 0xff
  frame[12] = (height >> 8) & 0xff
  frame[13] = height & 0xff
  frame[14] = mode & 0xff
  frame[15] = xfer & 0xff
  return frame
}

export function buildImageData(dstAddr: number, seq: number, data: Uint8Array): Uint8Array {
  const frame = new Uint8Array(7 + data.length)
  frame[0] = MAGIC
  frame[1] = CMD_IMG_DATA
  frame[2] = (dstAddr >> 8) & 0xff
  frame[3] = dstAddr & 0xff
  frame[4] = (seq >> 8) & 0xff
  frame[5] = seq & 0xff
  frame[6] = data.length & 0xff
  frame.set(data, 7)
  return frame
}

export function buildImageEnd(dstAddr: number, crc16: number): Uint8Array {
  return new Uint8Array([
    MAGIC, CMD_IMG_END,
    (dstAddr >> 8) & 0xff, dstAddr & 0xff,
    (crc16 >> 8) & 0xff, crc16 & 0xff,
  ])
}

export function buildImageCancel(dstAddr: number): Uint8Array {
  return new Uint8Array([MAGIC, CMD_IMG_CANCEL, (dstAddr >> 8) & 0xff, dstAddr & 0xff])
}

export function buildImageMulticastStart(
  targets: number[],
  totalBytes: number,
  pktCount: number,
  width: number,
  height: number,
  mode = IMG_MODE_H_LSB,
  xfer = IMG_XFER_FAST,
): Uint8Array {
  const n = Math.min(targets.length, 8)
  const frame = new Uint8Array(2 + 1 + n * 2 + 12)
  let pos = 0
  frame[pos++] = MAGIC
  frame[pos++] = CMD_IMG_MCAST_START
  frame[pos++] = n
  for (let i = 0; i < n; i++) {
    frame[pos++] = (targets[i] >> 8) & 0xff
    frame[pos++] = targets[i] & 0xff
  }
  frame[pos++] = (totalBytes >> 24) & 0xff
  frame[pos++] = (totalBytes >> 16) & 0xff
  frame[pos++] = (totalBytes >> 8) & 0xff
  frame[pos++] = totalBytes & 0xff
  frame[pos++] = (pktCount >> 8) & 0xff
  frame[pos++] = (pktCount & 0xff)
  frame[pos++] = (width >> 8) & 0xff
  frame[pos++] = (width & 0xff)
  frame[pos++] = (height >> 8) & 0xff
  frame[pos++] = (height & 0xff)
  frame[pos++] = mode & 0xff
  frame[pos++] = xfer & 0xff
  return frame
}

export function buildBroadcast(data: Uint8Array): Uint8Array {
  const frame = new Uint8Array(5 + data.length)
  frame[0] = MAGIC
  frame[1] = CMD_BROADCAST
  frame[2] = 0xff
  frame[3] = 0xff
  frame[4] = data.length & 0xff
  frame.set(data, 5)
  return frame
}

export function crc16(data: Uint8Array): number {
  let crc = 0
  for (const b of data) {
    crc ^= (b & 0xff) << 8
    for (let i = 0; i < 8; i++) {
      crc = crc & 0x8000 ? ((crc << 1) ^ 0x1021) & 0xffff : (crc << 1) & 0xffff
    }
  }
  return crc
}

export function parseNotification(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 2 || (data[0] & 0xff) !== MAGIC) return null
  const cmd = data[1] & 0xff
  switch (cmd) {
    case CMD_DATA_UP:
      return parseDataMessage(data)
    case CMD_TOPO_RESP:
      return parseTopoResponse(data)
    case CMD_TOPO_COMPLETE:
      if (data.length < 3) return null
      return { type: 'topologyComplete', total: data[2] & 0xff }
    case CMD_TOPO_PANEL:
      return parseTopoPanel(data)
    case CMD_IMG_ACK:
      return parseImageAck(data)
    case CMD_IMG_RESULT:
      return parseImageResult(data)
    case CMD_IMG_MISSING:
      return parseImageMissing(data)
    case CMD_IMG_PROGRESS:
      return parseImageProgress(data)
    case CMD_IMG_MCAST_PROGRESS:
      return parseMulticastProgress(data)
    default:
      return null
  }
}

function parseDataMessage(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 5) return null
  const srcAddr = ((data[2] & 0xff) << 8) | (data[3] & 0xff)
  const payloadLen = data[4] & 0xff
  if (data.length < 5 + payloadLen) return null
  const payload = data.slice(5, 5 + payloadLen)
  if (payload.length >= 2) {
    const inner = payload[0] & 0xff
    if (inner === CMD_IMG_RESULT && payload.length >= 2) {
      return { type: 'imageResult', srcAddr, status: payload[1] & 0xff }
    }
    if (inner === CMD_IMG_ACK && payload.length >= 4) {
      const status = payload[1] & 0xff
      const seq = ((payload[2] & 0xff) << 8) | (payload[3] & 0xff)
      return { type: 'imageAck', srcAddr, status, seq }
    }
  }
  return { type: 'dataFromNode', srcAddr, payload }
}

function parseTopoResponse(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 5) return null
  const gatewayAddr = ((data[2] & 0xff) << 8) | (data[3] & 0xff)
  const count = data[4] & 0xff
  if (data.length < 5 + count * 3) return null
  const nodes: MeshNode[] = []
  for (let i = 0; i < count; i++) {
    const o = 5 + i * 3
    nodes.push({
      addr: ((data[o] & 0xff) << 8) | (data[o + 1] & 0xff),
      hops: data[o + 2] & 0xff,
      role: ROLE_NONE,
      panelId: PANEL_NONE,
    })
  }
  return { type: 'topology', gatewayAddr, nodes }
}

function parseTopoPanel(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 5) return null
  const gatewayAddr = ((data[2] & 0xff) << 8) | (data[3] & 0xff)
  const count = data[4] & 0xff
  if (data.length < 5 + count * 5) return null
  const entries: MeshNode[] = []
  for (let i = 0; i < count; i++) {
    const o = 5 + i * 5
    entries.push({
      addr: ((data[o] & 0xff) << 8) | (data[o + 1] & 0xff),
      hops: data[o + 2] & 0xff,
      role: data[o + 3] & 0xff,
      panelId: data[o + 4] & 0xff,
    })
  }
  return { type: 'panelCaps', gatewayAddr, entries }
}

function parseImageAck(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 7) return null
  return {
    type: 'imageAck',
    srcAddr: ((data[2] & 0xff) << 8) | (data[3] & 0xff),
    status: data[4] & 0xff,
    seq: ((data[5] & 0xff) << 8) | (data[6] & 0xff),
  }
}

function parseImageResult(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 5) return null
  return {
    type: 'imageResult',
    srcAddr: ((data[2] & 0xff) << 8) | (data[3] & 0xff),
    status: data[4] & 0xff,
  }
}

function parseImageMissing(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 6) return null
  return {
    type: 'imageMissing',
    srcAddr: ((data[2] & 0xff) << 8) | (data[3] & 0xff),
    totalMissing: ((data[4] & 0xff) << 8) | (data[5] & 0xff),
  }
}

function parseImageProgress(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 9) return null
  return {
    type: 'imageProgress',
    srcAddr: ((data[2] & 0xff) << 8) | (data[3] & 0xff),
    phase: data[4] & 0xff,
    rxCount: ((data[5] & 0xff) << 8) | (data[6] & 0xff),
    total: ((data[7] & 0xff) << 8) | (data[8] & 0xff),
  }
}

function parseMulticastProgress(data: Uint8Array): UpstreamMessage | null {
  if (data.length < 7) return null
  return {
    type: 'multicastProgress',
    completedCount: data[2] & 0xff,
    totalTargets: data[3] & 0xff,
    latestAddr: ((data[4] & 0xff) << 8) | (data[5] & 0xff),
    latestStatus: data[6] & 0xff,
  }
}

export function h4(addr: number | null | undefined): string {
  const n = Number(addr)
  if (!Number.isFinite(n)) return '????'
  return (n & 0xffff).toString(16).toUpperCase().padStart(4, '0')
}

export function resultLabel(status: number): string {
  switch (status) {
    case IMG_RESULT_OK: return '成功'
    case IMG_RESULT_OOM: return '内存不足'
    case IMG_RESULT_TIMEOUT: return '超时'
    case IMG_RESULT_CANCEL: return '已取消'
    case IMG_RESULT_CRC_ERR: return 'CRC失败'
    default: return `未知(${status})`
  }
}
