/// <reference types="vite/client" />

export {}

declare global {
  interface Window {
    meshBle: {
      startScan: () => Promise<{ ok: boolean; error?: string }>
      stopScan: () => Promise<{ ok: boolean }>
      connect: (id: string) => Promise<{ ok: boolean; error?: string }>
      disconnect: () => Promise<{ ok: boolean }>
      write: (data: Uint8Array | number[]) => Promise<boolean>
      flushWrites: () => Promise<{ ok: boolean; error?: string }>
      getMtu: () => Promise<{ mtu: number; ok: boolean }>
      getConnectionInfo: () => Promise<{
        mtu: number
        mtuReady: boolean
        rssi: number | null
        name: string
        id: string
        connected: boolean
      }>
      queryTopo: () => Promise<{ ok: boolean; error?: string }>
      sendImage: (payload: {
        dstAddr: number
        frame: Uint8Array
        width: number
        height: number
        xfer?: number
      }) => Promise<{ ok: boolean; error?: string }>
      sendMulticast: (payload: {
        targets: number[]
        frame: Uint8Array
        width: number
        height: number
      }) => Promise<{ ok: boolean; error?: string }>
      cancelSend: (dstAddr?: number) => Promise<{ ok: boolean }>
      onSendProgress: (cb: (p: { phase: string; sent?: number; total?: number }) => void) => () => void
      onState: (cb: (state: string) => void) => () => void
      onScanning: (cb: (v: boolean) => void) => () => void
      onDevice: (cb: (d: { id: string; name: string; rssi: number; address: string }) => void) => () => void
      onConnected: (cb: (info: { name: string; id: string }) => void) => () => void
      onDisconnected: (cb: () => void) => () => void
      onNotify: (cb: (data: Uint8Array) => void) => () => void
      onDebug: (cb: (msg: string) => void) => () => void
    }
    imageTools?: {
      decodeFile: (
        data: ArrayBuffer,
        name?: string,
      ) => Promise<{ ok: boolean; dataUrl?: string; width?: number; height?: number; error?: string }>
    }
  }
}
