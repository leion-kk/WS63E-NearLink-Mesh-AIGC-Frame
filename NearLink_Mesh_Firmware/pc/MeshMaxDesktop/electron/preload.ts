import { contextBridge, ipcRenderer } from 'electron'

export interface BleDevice {
  id: string
  name: string
  rssi: number
  address: string
}

function toUint8Array(data: Uint8Array | ArrayBuffer | number[]): Uint8Array {
  if (data instanceof Uint8Array) return data
  if (data instanceof ArrayBuffer) return new Uint8Array(data)
  return new Uint8Array(data)
}

function frameToArrayBuffer(frame: Uint8Array): ArrayBuffer {
  return frame.buffer.slice(frame.byteOffset, frame.byteOffset + frame.byteLength)
}

contextBridge.exposeInMainWorld('meshBle', {
  startScan: () => ipcRenderer.invoke('ble:startScan'),
  stopScan: () => ipcRenderer.invoke('ble:stopScan'),
  connect: (id: string) => ipcRenderer.invoke('ble:connect', id),
  disconnect: () => ipcRenderer.invoke('ble:disconnect'),
  write: (data: Uint8Array | number[]) => ipcRenderer.invoke('ble:write', data),
  flushWrites: () => ipcRenderer.invoke('ble:flushWrites') as Promise<{ ok: boolean; error?: string }>,
  getMtu: () => ipcRenderer.invoke('ble:getMtu') as Promise<{ mtu: number; ok: boolean }>,
  getConnectionInfo: () => ipcRenderer.invoke('ble:getConnectionInfo') as Promise<{
    mtu: number
    mtuReady: boolean
    rssi: number | null
    name: string
    id: string
    connected: boolean
  }>,
  queryTopo: () => ipcRenderer.invoke('ble:queryTopo') as Promise<{ ok: boolean; error?: string }>,
  sendImage: (payload: {
    dstAddr: number
    frame: Uint8Array
    width: number
    height: number
    xfer?: number
  }) =>
    ipcRenderer.invoke('ble:sendImage', {
      ...payload,
      frame: frameToArrayBuffer(payload.frame),
    }) as Promise<{ ok: boolean; error?: string }>,
  sendMulticast: (payload: {
    targets: number[]
    frame: Uint8Array
    width: number
    height: number
  }) =>
    ipcRenderer.invoke('ble:sendMulticast', {
      ...payload,
      frame: frameToArrayBuffer(payload.frame),
    }) as Promise<{ ok: boolean; error?: string }>,
  cancelSend: (dstAddr?: number) => ipcRenderer.invoke('ble:cancelSend', dstAddr) as Promise<{ ok: boolean }>,
  onSendProgress: (cb: (p: { phase: string; sent?: number; total?: number }) => void) => {
    const fn = (_: unknown, p: { phase: string; sent?: number; total?: number }) => cb(p)
    ipcRenderer.on('ble:sendProgress', fn)
    return () => ipcRenderer.removeListener('ble:sendProgress', fn)
  },
  onState: (cb: (state: string) => void) => {
    const fn = (_: unknown, s: string) => cb(s)
    ipcRenderer.on('ble:state', fn)
    return () => ipcRenderer.removeListener('ble:state', fn)
  },
  onScanning: (cb: (v: boolean) => void) => {
    const fn = (_: unknown, v: boolean) => cb(v)
    ipcRenderer.on('ble:scanning', fn)
    return () => ipcRenderer.removeListener('ble:scanning', fn)
  },
  onDevice: (cb: (d: BleDevice) => void) => {
    const fn = (_: unknown, d: BleDevice) => cb(d)
    ipcRenderer.on('ble:device', fn)
    return () => ipcRenderer.removeListener('ble:device', fn)
  },
  onConnected: (cb: (info: { name: string; id: string }) => void) => {
    const fn = (_: unknown, info: { name: string; id: string }) => cb(info)
    ipcRenderer.on('ble:connected', fn)
    return () => ipcRenderer.removeListener('ble:connected', fn)
  },
  onDisconnected: (cb: () => void) => {
    const fn = () => cb()
    ipcRenderer.on('ble:disconnected', fn)
    return () => ipcRenderer.removeListener('ble:disconnected', fn)
  },
  onNotify: (cb: (data: Uint8Array) => void) => {
    const fn = (_: unknown, data: Uint8Array | ArrayBuffer | number[]) => cb(toUint8Array(data))
    ipcRenderer.on('ble:notify', fn)
    return () => ipcRenderer.removeListener('ble:notify', fn)
  },
  onDebug: (cb: (msg: string) => void) => {
    const fn = (_: unknown, msg: string) => cb(msg)
    ipcRenderer.on('ble:debug', fn)
    return () => ipcRenderer.removeListener('ble:debug', fn)
  },
})

contextBridge.exposeInMainWorld('imageTools', {
  decodeFile: (data: ArrayBuffer, name?: string) =>
    ipcRenderer.invoke('image:decodeFile', { data, name }) as Promise<{
      ok: boolean
      dataUrl?: string
      width?: number
      height?: number
      error?: string
    }>,
  prepareEpdFit: (data: ArrayBuffer, width: number, height: number, name?: string) =>
    ipcRenderer.invoke('image:prepareEpdFit', { data, width, height, name }) as Promise<{
      ok: boolean
      dataUrl?: string
      width?: number
      height?: number
      error?: string
    }>,
})
