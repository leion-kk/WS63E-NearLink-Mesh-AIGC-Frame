import { app, BrowserWindow, ipcMain, Menu } from 'electron'
import path from 'path'
import fs from 'fs'
import { spawn, type ChildProcess } from 'child_process'
import noble from '@abandonware/noble'
import { decodeImageBuffer, prepareEpdFitBuffer } from './imageDecode'
import { sendImageInMain, sendMulticastInMain, BLE_INTER_PACKET_MS } from './bleImageSend'
import { buildTopoQuery, buildImageCancel } from '../src/lib/meshProtocol'

function ipcToBuffer(frame: Uint8Array | number[] | ArrayBuffer): Buffer {
  if (frame instanceof ArrayBuffer) return Buffer.from(frame)
  if (ArrayBuffer.isView(frame)) {
    return Buffer.from(frame.buffer, frame.byteOffset, frame.byteLength)
  }
  return Buffer.from(frame)
}

const SERVICE_UUID = 'ffe0'
const TX_CHAR_UUID = 'ffe1'
const RX_CHAR_UUID = 'ffe2'
const BT_BASE_SUFFIX = '805f9b34fb'
const SERVICE_UUID_FULL = '0000ffe0-0000-1000-8000-00805f9b34fb'
const TX_CHAR_UUID_FULL = '0000ffe1-0000-1000-8000-00805f9b34fb'
const RX_CHAR_UUID_FULL = '0000ffe2-0000-1000-8000-00805f9b34fb'
const CONNECT_SCAN_TIMEOUT_MS = 5000
const CONNECT_ATTEMPTS = 2
const SCAN_PASS_TIMEOUT_MS = 5000
const SCAN_PASS_MAX = 1

let win: BrowserWindow | null = null
let peripheral: noble.Peripheral | null = null
let rxChar: noble.Characteristic | null = null
let txChar: noble.Characteristic | null = null
const CMD_IMG_DATA = 0x05
const MIN_IMG_MTU = 247
/** IMG_DATA 无应答并行在途数 — Windows WinRT 带应答 ~30ms/包，并行+无应答接近手机 */
const BLE_MAX_IN_FLIGHT = 6
const BLE_WRITE_TIMEOUT_MS = 20000
const BLE_DATA_WRITE_TIMEOUT_MS = 8000
const IS_WIN_BLE = process.platform === 'win32'
const WIN_ASSUMED_MTU = 247
let writeChain: Promise<void> = Promise.resolve()
let imageInFlight = 0
const imageInFlightWaiters: Array<() => void> = []
let rxSupportsWriteNoResp = false
let negotiatedMtu = 23
let mtuReady = false

function effectiveMtu(): number {
  if (negotiatedMtu >= MIN_IMG_MTU) return negotiatedMtu
  if (mtuReady && IS_WIN_BLE) return WIN_ASSUMED_MTU
  return negotiatedMtu
}

function isImageWriteReady(): boolean {
  return effectiveMtu() >= MIN_IMG_MTU
}

function isImageDataPacket(buf: Buffer): boolean {
  return buf.length >= 2 && buf[0] === 0xaa && buf[1] === CMD_IMG_DATA
}

function writeCharacteristic(buf: Buffer): Promise<void> {
  // 网关 FFE2 支持 WriteNoRsp；IMG_DATA 走无应答，控制帧带应答
  const withoutResponse = isImageDataPacket(buf) && isImageWriteReady()
  const body = new Promise<void>((resolve, reject) => {
    if (!rxChar) {
      reject(new Error('BLE 未连接'))
      return
    }
    if (!peripheral || peripheral.state !== 'connected') {
      reject(new Error('BLE 链路已断开'))
      return
    }
    rxChar.write(buf, withoutResponse, (err) => {
      if (err) reject(err)
      else resolve()
    })
  })
  const timeoutMs = withoutResponse ? BLE_DATA_WRITE_TIMEOUT_MS : BLE_WRITE_TIMEOUT_MS
  const label = withoutResponse ? 'BLE DATA 写入超时' : 'BLE 写入超时'
  return withTimeout(body, timeoutMs, label)
}

function waitImageWriteSlot(): Promise<void> {
  if (imageInFlight < BLE_MAX_IN_FLIGHT) return Promise.resolve()
  return new Promise((resolve) => {
    imageInFlightWaiters.push(resolve)
  })
}

function releaseImageWriteSlot(): void {
  imageInFlight = Math.max(0, imageInFlight - 1)
  const next = imageInFlightWaiters.shift()
  if (next) next()
}

async function enqueueBleWrite(buf: Buffer): Promise<void> {
  const fastData = isImageDataPacket(buf) && isImageWriteReady()
  if (fastData) {
    await waitImageWriteSlot()
    imageInFlight++
    try {
      await writeCharacteristic(buf)
    } finally {
      releaseImageWriteSlot()
    }
    return
  }
  const job = writeChain.then(async () => {
    await writeCharacteristic(buf)
  })
  writeChain = job.catch(() => {})
  await job
}

async function flushBleWrites(timeoutMs = 120_000): Promise<void> {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    await withTimeout(writeChain, timeoutMs, 'BLE 控制写入刷新超时').catch(() => {})
    if (imageInFlight === 0) return
    await sleep(2)
  }
  throw new Error('BLE 写入队列刷新超时')
}
let listScanActive = false
let listScanPass = 0
let scanFallbackTimer: ReturnType<typeof setTimeout> | null = null
const peripherals = new Map<string, noble.Peripheral>()
let bleAdvSeen = 0
let bleAdvSeenPass = 0

type GatewayWaiter = {
  targetId?: string
  resolve: (p: noble.Peripheral | null) => void
  timer: ReturnType<typeof setTimeout>
}
const gatewayWaiters: GatewayWaiter[] = []
let inktimeProc: ChildProcess | null = null
let imageSendAbort = false
let imageBusy = false

function findInkTimeRoot(): string | null {
  const execDir = path.dirname(process.execPath)
  const candidates = [
    process.env.INKTIME_ROOT?.trim(),
    path.join(process.cwd(), 'InkTime AI', 'InkTime-main'),
    path.join(process.cwd(), '../../InkTime AI/InkTime-main'),
    path.join(execDir, '..', '..', 'InkTime AI', 'InkTime-main'),
    path.join(execDir, 'InkTime AI', 'InkTime-main'),
    path.join(app.getAppPath(), '../../InkTime AI/InkTime-main'),
    path.join(execDir, '..', 'InkTime AI', 'InkTime-main'),
  ].filter((p): p is string => Boolean(p))

  for (const c of candidates) {
    const resolved = path.resolve(c)
    if (fs.existsSync(path.join(resolved, 'server.py'))) return resolved
  }
  return null
}

function inkTimePythonBin(root: string): string {
  const winPy = path.join(root, 'venv', 'Scripts', 'python.exe')
  const unixPy = path.join(root, 'venv', 'bin', 'python')
  if (process.platform === 'win32' && fs.existsSync(winPy)) return winPy
  if (fs.existsSync(unixPy)) return unixPy
  return process.platform === 'win32' ? 'python' : 'python3'
}

function stopInkTimeServer() {
  if (!inktimeProc) return
  const proc = inktimeProc
  inktimeProc = null
  proc.stdout?.removeAllListeners()
  proc.stderr?.removeAllListeners()
  proc.removeAllListeners()
  try {
    proc.kill()
  } catch {
    /* ignore */
  }
}

function emit(channel: string, payload: unknown) {
  if (!win || win.isDestroyed()) return
  try {
    win.webContents.send(channel, payload)
  } catch {
    /* window destroyed mid-flight */
  }
}

function sleep(ms: number) {
  return new Promise<void>((resolve) => setTimeout(resolve, ms))
}

function waitWhileConnected(p: noble.Peripheral, ms: number, label: string): Promise<void> {
  return new Promise((resolve, reject) => {
    if (p.state !== 'connected') {
      reject(new Error(`${label}: BLE 已断开`))
      return
    }
    const timer = setTimeout(() => {
      p.removeListener('disconnect', onDisconnect)
      resolve()
    }, ms)
    const onDisconnect = () => {
      clearTimeout(timer)
      reject(new Error(`${label}期间 BLE 意外断开 (0x3E/超时)`))
    }
    p.once('disconnect', onDisconnect)
  })
}

function waitForMtu(p: noble.Peripheral, minMtu: number, timeoutMs: number): Promise<number> {
  if (IS_WIN_BLE) {
    return Promise.resolve(effectiveMtu())
  }
  return new Promise((resolve, reject) => {
    const start = Date.now()
    const tick = () => {
      const mtu = p.mtu ?? negotiatedMtu
      if (mtu >= minMtu) {
        negotiatedMtu = mtu
        resolve(mtu)
        return
      }
      if (Date.now() - start > timeoutMs) {
        reject(new Error(`MTU 协商失败 (当前 ${mtu}，发图需要 ≥${minMtu})。请断开后重连网关。`))
        return
      }
      setTimeout(tick, 80)
    }
    tick()
  })
}
function attachSetupDisconnectGuard(p: noble.Peripheral): () => void {
  const onDisconnect = () => {
    emit('ble:debug', 'GATT 初始化中 BLE 断开')
  }
  p.on('disconnect', onDisconnect)
  return () => p.removeListener('disconnect', onDisconnect)
}

function normalizeUuid(uuid: string): string {
  const hex = uuid.replace(/-/g, '').toLowerCase()
  if (hex.length <= 4) return hex
  if (hex.length === 32 && hex.endsWith(BT_BASE_SUFFIX)) {
    return hex.substring(4, 8)
  }
  return hex.slice(-4)
}

function uuidMatches(uuid: string, shortId: string): boolean {
  return normalizeUuid(uuid) === shortId
    || uuid.replace(/-/g, '').toLowerCase().includes(shortId)
}

function peripheralName(p: noble.Peripheral): string {
  return (p.advertisement.localName ?? '').trim()
}

/** 与 Android BleManager / NearLink 固件一致：sle_gw_XXXX（大小写不敏感）或 FFE0 服务 */
function isGatewayDevice(p: noble.Peripheral): boolean {
  const name = peripheralName(p).toUpperCase()
  if (name.startsWith('SLE_GW_') || name.startsWith('SLE_GW')) return true
  if (name.startsWith('SLE_MESH_')) return true
  const uuids = p.advertisement.serviceUuids ?? []
  if (uuids.some((u) => uuidMatches(u, SERVICE_UUID))) return true
  const svcData = p.advertisement.serviceData ?? []
  return svcData.some((s) => uuidMatches(s.uuid, SERVICE_UUID))
}

function scanPassLabel(): string {
  if (!IS_WIN_BLE) return '全设备'
  if (listScanPass === 0) return `服务 ${SERVICE_UUID_FULL}`
  if (listScanPass === 1) return `服务 ${SERVICE_UUID}`
  return '全设备'
}

function scanServiceFilter(): string[] {
  // 与 Android startScan 一致：无服务过滤，靠名称 SLE_GW_ 识别
  return []
}

function restartListScan(): boolean {
  if (noble.state !== 'poweredOn') return false
  if (listScanActive) {
    noble.stopScanning()
    listScanActive = false
  }
  listScanActive = true
  bleAdvSeenPass = 0
  emit('ble:scanning', true)
  const filter = scanServiceFilter()
  const mode = scanPassLabel()
  emit('ble:debug', `BLE 扫描 (${mode})，请先在手机 App 中断开网关`)
  noble.startScanning(filter, true, (err) => {
    if (err) {
      emit('ble:debug', `扫描启动失败: ${err.message}`)
      listScanActive = false
    }
  })
  return true
}

function scheduleScanFallback() {
  if (scanFallbackTimer) clearTimeout(scanFallbackTimer)
  scanFallbackTimer = setTimeout(() => {
    scanFallbackTimer = null
    if (peripheral || !listScanActive) return
    let foundGw = false
    for (const p of peripherals.values()) {
      if (isGatewayDevice(p)) {
        foundGw = true
        break
      }
    }
    if (!foundGw && IS_WIN_BLE && listScanPass + 1 < SCAN_PASS_MAX) {
      listScanPass++
      emit('ble:debug', `未识别到网关 (本轮 ${bleAdvSeenPass} / 累计 ${bleAdvSeen} 条)，切换 ${scanPassLabel()}...`)
      restartListScan()
      scheduleScanFallback()
      return
    }
    if (!foundGw && bleAdvSeen === 0) {
      emit('ble:debug', '未收到任何 BLE 广播：请确认 Windows 蓝牙已开、网关在广播（手机需先断开）')
    } else if (!foundGw) {
      emit('ble:debug', `已收 ${bleAdvSeen} 条广播但未匹配 SLE_GW_/FFE0，请确认网关串口有 "BLE advertising started"`)
    }
  }, SCAN_PASS_TIMEOUT_MS)
}

function ensureListScan(): boolean {
  if (noble.state !== 'poweredOn') return false
  if (listScanActive) return true
  return restartListScan()
}

function stopListScan() {
  if (scanFallbackTimer) {
    clearTimeout(scanFallbackTimer)
    scanFallbackTimer = null
  }
  if (!listScanActive) return
  listScanActive = false
  noble.stopScanning()
  emit('ble:scanning', false)
  emit('ble:debug', `扫描结束: 共 ${bleAdvSeen} 条广播`)
}

function resolveGatewayWaiters(p: noble.Peripheral) {
  for (let i = gatewayWaiters.length - 1; i >= 0; i--) {
    const w = gatewayWaiters[i]
    if (w.targetId && w.targetId !== p.id) continue
    clearTimeout(w.timer)
    w.resolve(p)
    gatewayWaiters.splice(i, 1)
  }
}

function onBleDiscover(p: noble.Peripheral) {
  const prev = peripherals.get(p.id)
  peripherals.set(p.id, p)
  bleAdvSeen++
  bleAdvSeenPass++

  const gw = isGatewayDevice(p)
  const prevGw = prev ? isGatewayDevice(prev) : false
  if (gw) {
    if (listScanActive) emitGatewayDevice(p)
    if (!prevGw) {
      const name = peripheralName(p) || p.id
      emit('ble:debug', `发现网关: ${name} rssi=${p.rssi}`)
    }
    resolveGatewayWaiters(p)
  } else if (listScanActive && bleAdvSeen <= 3) {
    const name = peripheralName(p)
    if (name) {
      emit('ble:debug', `旁路设备: ${name} uuids=${JSON.stringify(p.advertisement.serviceUuids ?? [])}`)
    }
  }
}

function waitForGateway(options: {
  timeoutMs: number
  targetId?: string
}): Promise<noble.Peripheral | null> {
  if (options.targetId) {
    const cached = peripherals.get(options.targetId)
    if (cached && isGatewayDevice(cached)) return Promise.resolve(cached)
  } else {
    for (const p of peripherals.values()) {
      if (isGatewayDevice(p)) return Promise.resolve(p)
    }
  }
  if (noble.state !== 'poweredOn') return Promise.resolve(null)

  ensureListScan()
  return new Promise((resolve) => {
    const timer = setTimeout(() => {
      const idx = gatewayWaiters.findIndex((w) => w.resolve === resolve)
      if (idx >= 0) gatewayWaiters.splice(idx, 1)
      if (options.targetId) {
        const cached = peripherals.get(options.targetId)
        resolve(cached && isGatewayDevice(cached) ? cached : null)
      } else {
        resolve(null)
      }
    }, options.timeoutMs)
    gatewayWaiters.push({ targetId: options.targetId, resolve, timer })
  })
}

function emitGatewayDevice(p: noble.Peripheral) {
  emit('ble:device', {
    id: p.id,
    name: peripheralName(p) || 'sle_gw',
    rssi: p.rssi,
    address: p.address || p.id,
  })
}

function withTimeout<T>(promise: Promise<T>, ms: number, message: string): Promise<T> {
  return Promise.race([
    promise,
    new Promise<T>((_, reject) => {
      setTimeout(() => reject(new Error(message)), ms)
    }),
  ])
}

function connectPeripheral(p: noble.Peripheral): Promise<void> {
  return new Promise((resolve, reject) => {
    let settled = false
    const finish = (err?: Error) => {
      if (settled) return
      settled = true
      p.removeListener('disconnect', onDisconnect)
      if (err) reject(err)
      else resolve()
    }
    const onDisconnect = () => {
      finish(new Error('连接意外断开'))
    }
    p.once('disconnect', onDisconnect)
    p.connect((err) => {
      if (err) finish(err)
      else finish()
    })
  })
}

function assertConnected(p: noble.Peripheral, stage: string) {
  if (p.state !== 'connected') {
    throw new Error(`${stage}: 链路已断开 (state=${p.state})`)
  }
}

function discoverGatt(p: noble.Peripheral): Promise<{ rx: noble.Characteristic; tx: noble.Characteristic }> {
  return new Promise((resolve, reject) => {
    assertConnected(p, 'GATT发现前')
    emit('ble:debug', '发现 FFE0/FFE1/FFE2 (精简 GATT)...')
    const onDisconnect = () => reject(new Error('GATT 发现中 BLE 断开'))
    p.once('disconnect', onDisconnect)
    const svcIds = IS_WIN_BLE ? [SERVICE_UUID_FULL] : [SERVICE_UUID]
    const charIds = IS_WIN_BLE ? [TX_CHAR_UUID_FULL, RX_CHAR_UUID_FULL] : [TX_CHAR_UUID, RX_CHAR_UUID]
    p.discoverSomeServicesAndCharacteristics(
      svcIds,
      charIds,
      (err, _services, characteristics) => {
        p.removeListener('disconnect', onDisconnect)
        if (err) {
          reject(err instanceof Error ? err : new Error(String(err)))
          return
        }
        try {
          assertConnected(p, 'GATT发现后')
        } catch (e) {
          reject(e instanceof Error ? e : new Error(String(e)))
          return
        }
        const rx = characteristics?.find((c) => uuidMatches(c.uuid, RX_CHAR_UUID)) ?? null
        const tx = characteristics?.find((c) => uuidMatches(c.uuid, TX_CHAR_UUID)) ?? null
        if (rx && tx) {
          resolve({ rx, tx })
          return
        }
        reject(new Error('未找到 FFE0/FFE1/FFE2 服务'))
      },
    )
  })
}

function subscribeNotify(tx: noble.Characteristic, p: noble.Peripheral): Promise<void> {
  return new Promise((resolve, reject) => {
    const onDisconnect = () => reject(new Error('CCCD 订阅中 BLE 断开'))
    p.once('disconnect', onDisconnect)
    tx.subscribe((err) => {
      p.removeListener('disconnect', onDisconnect)
      if (err) reject(err)
      else resolve()
    })
  })
}

function tryWaitMtu(p: noble.Peripheral, timeoutMs: number): Promise<boolean> {
  if (IS_WIN_BLE && mtuReady) {
    return Promise.resolve(isImageWriteReady())
  }
  return waitForMtu(p, MIN_IMG_MTU, timeoutMs)
    .then((mtu) => {
      negotiatedMtu = mtu
      return true
    })
    .catch(() => {
      if (p.mtu && p.mtu > negotiatedMtu) negotiatedMtu = p.mtu
      return negotiatedMtu >= MIN_IMG_MTU
    })
}

/** Windows WinRT 不上报 MTU，CCCD 后直接假定 247 */
function markWindowsMtuReady(): number {
  negotiatedMtu = WIN_ASSUMED_MTU
  mtuReady = true
  emit('ble:debug', `MTU=${WIN_ASSUMED_MTU} (Windows WinRT，发图就绪)`)
  return WIN_ASSUMED_MTU
}

async function setupGatt(p: noble.Peripheral) {
  emit('ble:debug', '正在连接 BLE...')
  stopListScan()
  await withTimeout(connectPeripheral(p), 20000, 'BLE 连接超时')
  negotiatedMtu = p.mtu ?? 23
  mtuReady = false

  const detachGuard = attachSetupDisconnectGuard(p)
  try {
    emit('ble:debug', '已连接, 发现 GATT...')
    await waitWhileConnected(p, 200, '栈就绪')

    assertConnected(p, 'GATT')
    const found = await withTimeout(discoverGatt(p), 25000, 'GATT 发现超时')
        rxChar = found.rx
        txChar = found.tx
        rxSupportsWriteNoResp = found.rx.properties?.includes('writeWithoutResponse') ?? false
        emit('ble:debug', `GATT OK: RX=${normalizeUuid(found.rx.uuid)} TX=${normalizeUuid(found.tx.uuid)} noResp=${rxSupportsWriteNoResp ? 'Y' : 'N'}`)

    emit('ble:debug', '订阅 Notify (CCCD)...')
    await withTimeout(subscribeNotify(txChar, p), 20000, 'Notify 订阅超时')
    txChar.on('data', (data: Buffer) => {
      emit('ble:notify', data)
    })

    if (IS_WIN_BLE) {
      markWindowsMtuReady()
    } else {
      const mtuOk = await tryWaitMtu(p, 15000)
      emit('ble:debug', mtuOk
        ? `MTU=${negotiatedMtu} (发图就绪)`
        : `MTU=${negotiatedMtu} 不足，请重连`)
    }

    emit('ble:connected', { name: p.advertisement.localName ?? p.id, id: p.id })
    emit('ble:debug', '连接就绪')
  } finally {
    detachGuard()
  }
}

function cleanupBleConnection() {
  writeChain = Promise.resolve()
  imageInFlight = 0
  imageInFlightWaiters.length = 0
  rxSupportsWriteNoResp = false
  negotiatedMtu = 23
  mtuReady = false
  rxChar = null
  txChar = null
  if (peripheral) {
    try { peripheral.disconnect() } catch { /* ignore */ }
  }
  peripheral = null
  if (noble.state === 'poweredOn') {
    ensureListScan()
    scheduleScanFallback()
  }
}

function appIconPath() {
  const appRoot = app.isPackaged
    ? path.join(process.resourcesPath, 'app')
    : path.join(__dirname, '..')
  const candidates = [
    path.join(appRoot, 'build', 'icon.ico'),
    path.join(appRoot, 'build', 'icon.png'),
    path.join(__dirname, '../build/icon.ico'),
    path.join(__dirname, '../build/icon.png'),
    path.join(__dirname, '../public/nearlink-icon.png'),
  ]
  for (const p of candidates) {
    if (fs.existsSync(p)) return p
  }
  return undefined
}

function createWindow() {
  win = new BrowserWindow({
    width: 1080,
    height: 760,
    minWidth: 900,
    minHeight: 640,
    title: 'Mesh MAX',
    icon: appIconPath(),
    backgroundColor: '#f5f7fa',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  })

  if (process.env.VITE_DEV_SERVER_URL) {
    win.loadURL(process.env.VITE_DEV_SERVER_URL)
    win.webContents.openDevTools({ mode: 'detach' })
  } else {
    win.loadFile(path.join(__dirname, '../dist/index.html'))
  }

  win.on('closed', () => {
    win = null
  })

  win.webContents.on('render-process-gone', (_e, details) => {
    emit('ble:debug', `渲染进程异常: ${details.reason}`)
  })

  win.webContents.on('console-message', (_e, _level, message) => {
    if (message.includes('[Mesh MAX]') || message.includes('render error')) {
      emit('ble:debug', message.slice(0, 240))
    }
  })
}

app.whenReady().then(() => {
  Menu.setApplicationMenu(null)

  noble.on('stateChange', (state) => {
    emit('ble:state', state)
    emit('ble:debug', `蓝牙状态: ${state}`)
    if (state === 'poweredOn' && !peripheral) {
      ensureListScan()
      scheduleScanFallback()
    }
  })

  noble.on('discover', onBleDiscover)

  ipcMain.handle('ble:startScan', async () => {
    if (noble.state !== 'poweredOn') {
      return { ok: false, error: `蓝牙未就绪: ${noble.state}` }
    }
    peripherals.clear()
    listScanPass = 0
    bleAdvSeen = 0
    bleAdvSeenPass = 0
    stopListScan()
    await sleep(100)
    restartListScan()
    scheduleScanFallback()
    return { ok: true }
  })

  ipcMain.handle('ble:stopScan', async () => {
    stopListScan()
    return { ok: true }
  })

  ipcMain.handle('ble:connect', async (_e, id: string) => {
    let lastErr: Error | null = null

    const tryConnect = async (p: noble.Peripheral) => {
      peripheral = p
      await setupGatt(p)
    }

    const cached = peripherals.get(id)
    if (cached && isGatewayDevice(cached)) {
      try {
        emit('ble:debug', `直连缓存设备 ${peripheralName(cached) || id}`)
        await tryConnect(cached)
        return { ok: true }
      } catch (err) {
        lastErr = err instanceof Error ? err : new Error(String(err))
        emit('ble:debug', `缓存直连失败: ${lastErr.message}`)
        cleanupBleConnection()
      }
    }

    for (let attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
      try {
        emit('ble:debug', `连接尝试 ${attempt}/${CONNECT_ATTEMPTS}...`)
        const found = await waitForGateway({
          timeoutMs: attempt === 1 ? 3000 : CONNECT_SCAN_TIMEOUT_MS,
          targetId: id,
        })
        if (!found) {
          throw new Error('设备未找到，请确认手机已断开网关并重新扫描')
        }
        await tryConnect(found)
        return { ok: true }
      } catch (err) {
        lastErr = err instanceof Error ? err : new Error(String(err))
        emit('ble:debug', `第 ${attempt} 次连接失败: ${lastErr.message}`)
        cleanupBleConnection()
        if (attempt < CONNECT_ATTEMPTS) await sleep(800)
      }
    }
    emit('ble:disconnected', {})
    return { ok: false, error: lastErr?.message ?? '连接失败' }
  })

  ipcMain.handle('ble:disconnect', async () => {
    cleanupBleConnection()
    emit('ble:disconnected', {})
    return { ok: true }
  })

  ipcMain.handle('ble:getMtu', async () => ({
    mtu: effectiveMtu(),
    ok: isImageWriteReady(),
  }))

  ipcMain.handle('ble:getConnectionInfo', async () => ({
    mtu: effectiveMtu(),
    mtuReady: isImageWriteReady(),
    rssi: peripheral?.rssi ?? null,
    name: peripheral ? peripheralName(peripheral) : '',
    id: peripheral?.id ?? '',
    connected: peripheral?.state === 'connected',
  }))

  ipcMain.handle('ble:write', async (_e, data: number[] | Uint8Array) => {
    if (imageBusy) {
      emit('ble:debug', '传图进行中，忽略 BLE write')
      return false
    }
    if (!rxChar) return false
    try {
      const buf = data instanceof Uint8Array ? Buffer.from(data) : Buffer.from(data)
      if (buf.length >= 2 && buf[0] === 0xaa && buf[1] !== 0x05) {
        emit('ble:debug', `→ BLE write cmd=0x${buf[1].toString(16).padStart(2, '0')} len=${buf.length}`)
      }
      await enqueueBleWrite(buf)
      return true
    } catch (err) {
      emit('ble:debug', `写入失败: ${err instanceof Error ? err.message : String(err)}`)
      return false
    }
  })

  ipcMain.handle('ble:flushWrites', async () => {
    try {
      await flushBleWrites()
      return { ok: true }
    } catch (err) {
      return { ok: false, error: err instanceof Error ? err.message : String(err) }
    }
  })

  ipcMain.handle('ble:queryTopo', async () => {
    if (imageBusy) {
      return { ok: false, error: '传图进行中' }
    }
    if (!rxChar) {
      return { ok: false, error: 'BLE 未连接' }
    }
    try {
      await enqueueBleWrite(Buffer.from(buildTopoQuery()))
      emit('ble:debug', '→ 查询拓扑')
      return { ok: true }
    } catch (err) {
      return { ok: false, error: err instanceof Error ? err.message : String(err) }
    }
  })

  ipcMain.handle('ble:sendImage', async (_e, payload: {
    dstAddr: number
    frame: Uint8Array | number[] | ArrayBuffer
    width: number
    height: number
    xfer?: number
  }) => {
    if (imageBusy) {
      return { ok: false, error: '已有传图任务进行中' }
    }
    if (!rxChar || !isImageWriteReady()) {
      return { ok: false, error: `MTU 不足 (${effectiveMtu()})，请断开后重连网关` }
    }
    imageSendAbort = false
    imageBusy = true
    const frame = ipcToBuffer(payload.frame)
    const t0 = Date.now()
    emit('ble:debug', `主进程发图: ${frame.length}B → 0x${payload.dstAddr.toString(16).padStart(4, '0')} ${payload.width}x${payload.height} fast=×${BLE_MAX_IN_FLIGHT}`)
    try {
      const ok = await sendImageInMain(
        enqueueBleWrite,
        () => flushBleWrites(),
        payload.dstAddr,
        frame,
        payload.width,
        payload.height,
        (p) => {
          if (p.phase === 'upload') emit('ble:sendProgress', p)
        },
        () => imageSendAbort,
        BLE_INTER_PACKET_MS,
        payload.xfer,
      )
      emit('ble:debug', ok ? `BLE 上传完成 ${Date.now() - t0}ms，等待网关 Mesh 结果…` : '发图已取消')
      return { ok }
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err)
      emit('ble:debug', `发图失败: ${msg}`)
      return { ok: false, error: msg }
    } finally {
      imageBusy = false
    }
  })

  ipcMain.handle('ble:sendMulticast', async (_e, payload: {
    targets: number[]
    frame: Uint8Array | number[] | ArrayBuffer
    width: number
    height: number
  }) => {
    if (imageBusy) return { ok: false, error: '已有传图任务进行中' }
    if (!rxChar || !isImageWriteReady()) {
      return { ok: false, error: `MTU 不足 (${effectiveMtu()})` }
    }
    imageSendAbort = false
    imageBusy = true
    const frame = ipcToBuffer(payload.frame)
    emit('ble:debug', `组播发图: ${payload.targets.length} 目标 ${frame.length}B`)
    try {
      const ok = await sendMulticastInMain(
        enqueueBleWrite,
        () => flushBleWrites(),
        payload.targets,
        frame,
        payload.width,
        payload.height,
        (p) => { if (p.phase === 'upload') emit('ble:sendProgress', p) },
        () => imageSendAbort,
      )
      return { ok }
    } catch (err) {
      return { ok: false, error: err instanceof Error ? err.message : String(err) }
    } finally {
      imageBusy = false
    }
  })

  ipcMain.handle('ble:cancelSend', async (_e, dstAddr?: number) => {
    imageSendAbort = true
    if (rxChar && typeof dstAddr === 'number') {
      try {
        await enqueueBleWrite(Buffer.from(buildImageCancel(dstAddr)))
        await flushBleWrites(5000)
        emit('ble:debug', '已发送 IMG_CANCEL')
      } catch {
        /* ignore */
      }
    }
    imageBusy = false
    return { ok: true }
  })

  ipcMain.handle('image:decodeFile', async (_e, payload: { data: ArrayBuffer; name?: string }) => {
    const buf = Buffer.from(payload.data)
    return decodeImageBuffer(buf, payload.name)
  })

  ipcMain.handle(
    'image:prepareEpdFit',
    async (_e, payload: { data: ArrayBuffer; width: number; height: number; name?: string }) => {
      const buf = Buffer.from(payload.data)
      return prepareEpdFitBuffer(buf, payload.width, payload.height, payload.name)
    },
  )

  ipcMain.handle('inktime:getRoot', async () => {
    const root = findInkTimeRoot()
    return { ok: Boolean(root), root }
  })

  ipcMain.handle('inktime:startServer', async () => {
    if (inktimeProc && !inktimeProc.killed) {
      return { ok: true, root: findInkTimeRoot(), alreadyRunning: true }
    }
    const root = findInkTimeRoot()
    if (!root) {
      return { ok: false, error: '未找到 InkTime AI/InkTime-main/server.py' }
    }
    const py = inkTimePythonBin(root)
    const serverPy = path.join(root, 'server.py')
    try {
      inktimeProc = spawn(py, [serverPy], {
        cwd: root,
        env: { ...process.env },
        stdio: ['ignore', 'pipe', 'pipe'],
      })
      inktimeProc.stdout?.on('data', (buf) => {
        const msg = String(buf).trim()
        if (msg) emit('inktime:log', msg)
      })
      inktimeProc.stderr?.on('data', (buf) => {
        const msg = String(buf).trim()
        if (msg) emit('inktime:log', msg)
      })
      inktimeProc.on('exit', () => {
        inktimeProc = null
        emit('inktime:stopped', {})
      })
      emit('inktime:debug', `已启动 InkTime: ${py} ${serverPy}`)
      return { ok: true, root }
    } catch (err) {
      return { ok: false, error: err instanceof Error ? err.message : String(err) }
    }
  })

  ipcMain.handle('inktime:stopServer', async () => {
    stopInkTimeServer()
    return { ok: true }
  })

  createWindow()
})

app.on('before-quit', () => {
  stopInkTimeServer()
})

app.on('window-all-closed', () => {
  noble.stopScanning()
  stopInkTimeServer()
  if (process.platform !== 'darwin') app.quit()
})
