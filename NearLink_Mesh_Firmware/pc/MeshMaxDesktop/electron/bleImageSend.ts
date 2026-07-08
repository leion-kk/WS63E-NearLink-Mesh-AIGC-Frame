/**
 * 主进程 BLE 发图 — 对齐 Android 分包协议
 * • START/END 带应答串行；IMG_DATA 无应答 + 多路并行（见 main.ts BLE_MAX_IN_FLIGHT）
 */
import {
  IMG_PKT_PAYLOAD,
  IMG_XFER_FAST,
  IMG_MODE_H_LSB,
  MAGIC,
  CMD_IMG_START,
  CMD_IMG_DATA,
  buildImageEnd,
  buildImageMulticastStart,
  crc16,
} from '../src/lib/meshProtocol'

export const BLE_INTER_PACKET_MS = 0
/** 与 main.ts BLE_MAX_IN_FLIGHT 一致，每批并行上传包数 */
export const BLE_UPLOAD_PARALLEL = 6

export type MainSendProgress =
  | { phase: 'upload'; sent: number; total: number }
  | { phase: 'done'; success: boolean; message: string }

export type BleEnqueue = (buf: Buffer) => Promise<void>
export type BleFlush = () => Promise<void>

function buildStartBuffer(
  dstAddr: number,
  totalBytes: number,
  pktCount: number,
  width: number,
  height: number,
  xfer = IMG_XFER_FAST,
): Buffer {
  const frame = Buffer.alloc(16)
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
  frame[14] = IMG_MODE_H_LSB
  frame[15] = xfer & 0xff
  return frame
}

function buildDataBuffer(dstAddr: number, seq: number, chunk: Buffer): Buffer {
  const frame = Buffer.alloc(7 + chunk.length)
  frame[0] = MAGIC
  frame[1] = CMD_IMG_DATA
  frame[2] = (dstAddr >> 8) & 0xff
  frame[3] = dstAddr & 0xff
  frame[4] = (seq >> 8) & 0xff
  frame[5] = seq & 0xff
  frame[6] = chunk.length
  chunk.copy(frame, 7)
  return frame
}


export async function sendImageInMain(
  enqueue: BleEnqueue,
  flush: BleFlush,
  dstAddr: number,
  frame: Buffer,
  width: number,
  height: number,
  onProgress: (p: MainSendProgress) => void,
  isAborted: () => boolean,
  paceMs = BLE_INTER_PACKET_MS,
  xfer = IMG_XFER_FAST,
): Promise<boolean> {
  const chunks: Buffer[] = []
  for (let i = 0; i < frame.length; i += IMG_PKT_PAYLOAD) {
    chunks.push(frame.subarray(i, i + IMG_PKT_PAYLOAD))
  }
  const total = chunks.length
  const dataFrames = chunks.map((chunk, seq) => buildDataBuffer(dstAddr, seq, chunk))

  await enqueue(buildStartBuffer(dstAddr, frame.length, total, width, height, xfer))

  for (let base = 0; base < total; base += BLE_UPLOAD_PARALLEL) {
    if (isAborted()) {
      onProgress({ phase: 'done', success: false, message: '已取消' })
      return false
    }
    const end = Math.min(base + BLE_UPLOAD_PARALLEL, total)
    const batch: Promise<void>[] = []
    for (let seq = base; seq < end; seq++) {
      batch.push(enqueue(dataFrames[seq]))
    }
    await Promise.all(batch)
    if (paceMs > 0 && end < total) {
      await new Promise((r) => setTimeout(r, paceMs))
    }
    onProgress({ phase: 'upload', sent: end, total })
  }

  await flush()
  await enqueue(Buffer.from(buildImageEnd(dstAddr, crc16(new Uint8Array(frame)))))
  await flush()

  return true
}

/** 组播发图 — 对齐 Android sendImageMulticast，DATA 使用 0xFFFF */
export async function sendMulticastInMain(
  enqueue: BleEnqueue,
  flush: BleFlush,
  targets: number[],
  frame: Buffer,
  width: number,
  height: number,
  onProgress: (p: MainSendProgress) => void,
  isAborted: () => boolean,
): Promise<boolean> {
  const MCAST_ADDR = 0xffff
  const chunks: Buffer[] = []
  for (let i = 0; i < frame.length; i += IMG_PKT_PAYLOAD) {
    chunks.push(frame.subarray(i, i + IMG_PKT_PAYLOAD))
  }
  const total = chunks.length

  await enqueue(Buffer.from(buildImageMulticastStart(targets, frame.length, total, width, height)))

  for (let base = 0; base < total; base += BLE_UPLOAD_PARALLEL) {
    if (isAborted()) return false
    const end = Math.min(base + BLE_UPLOAD_PARALLEL, total)
    const batch: Promise<void>[] = []
    for (let seq = base; seq < end; seq++) {
      batch.push(enqueue(buildDataBuffer(MCAST_ADDR, seq, chunks[seq])))
    }
    await Promise.all(batch)
    onProgress({ phase: 'upload', sent: end, total })
  }

  await flush()
  await enqueue(Buffer.from(buildImageEnd(MCAST_ADDR, crc16(new Uint8Array(frame)))))
  await flush()
  return true
}
