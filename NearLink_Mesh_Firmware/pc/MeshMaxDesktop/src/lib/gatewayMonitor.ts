/** 网关状态监控 — 聚合 BLE 链路与 Mesh 拓扑/传图事件 */

import type { MeshNode } from './meshProtocol'
import { ROLE_EPD, ROLE_GATEWAY, ROLE_RELAY, PANEL_4IN0E, PANEL_7IN3E } from './meshProtocol'

export type ConnState = 'disconnected' | 'scanning' | 'connecting' | 'connected'

export type TransferPhase =
  | 'idle'
  | 'ble_upload'
  | 'mesh_forward'
  | 'mesh_repair'
  | 'multicast'
  | 'waiting_result'
  | 'done'

export interface MonitorEvent {
  time: string
  level: 'info' | 'warn' | 'success' | 'error'
  message: string
}

export interface GatewaySnapshot {
  connState: ConnState
  deviceName: string
  deviceId: string
  rssi: number | null
  mtu: number
  mtuReady: boolean
  btState: string
  gatewayAddr: number
  connectedAt: number | null
  lastTopoAt: number | null
  topoQueryCount: number
  nodes: MeshNode[]
  transferPhase: TransferPhase
  transferDetail: string
  transferProgress: number
  meshRx: number
  meshTotal: number
  multicastDone: number
  multicastTotal: number
  imagesSent: number
  imagesOk: number
  imagesFail: number
  events: MonitorEvent[]
}

export function createInitialSnapshot(): GatewaySnapshot {
  return {
    connState: 'disconnected',
    deviceName: '',
    deviceId: '',
    rssi: null,
    mtu: 23,
    mtuReady: false,
    btState: 'unknown',
    gatewayAddr: 0,
    connectedAt: null,
    lastTopoAt: null,
    topoQueryCount: 0,
    nodes: [],
    transferPhase: 'idle',
    transferDetail: '',
    transferProgress: 0,
    meshRx: 0,
    meshTotal: 0,
    multicastDone: 0,
    multicastTotal: 0,
    imagesSent: 0,
    imagesOk: 0,
    imagesFail: 0,
    events: [],
  }
}

export function pushEvent(
  snap: GatewaySnapshot,
  level: MonitorEvent['level'],
  message: string,
  time: string,
): GatewaySnapshot {
  const events = [...snap.events, { time, level, message }].slice(-80)
  return { ...snap, events }
}

export function computeNodeStats(nodes: MeshNode[]) {
  const epd = nodes.filter((n) => n.role === ROLE_EPD || n.panelId === PANEL_4IN0E || n.panelId === PANEL_7IN3E)
  const relay = nodes.filter((n) => n.role === ROLE_RELAY)
  const gateway = nodes.filter((n) => n.role === ROLE_GATEWAY || n.hops === 0)
  const direct = nodes.filter((n) => n.hops === 1)
  const panel4 = nodes.filter((n) => n.panelId === PANEL_4IN0E)
  const panel73 = nodes.filter((n) => n.panelId === PANEL_7IN3E)
  return {
    total: nodes.length,
    epd: epd.length,
    relay: relay.length,
    gateway: gateway.length,
    direct: direct.length,
    panel4: panel4.length,
    panel73: panel73.length,
    maxHops: nodes.reduce((m, n) => Math.max(m, n.hops), 0),
  }
}

export function healthLabel(snap: GatewaySnapshot): { label: string; variant: 'success' | 'warning' | 'destructive' | 'secondary' } {
  if (snap.connState !== 'connected') {
    return { label: '未连接', variant: 'secondary' }
  }
  if (!snap.mtuReady) {
    return { label: 'MTU 未就绪', variant: 'warning' }
  }
  if (snap.transferPhase !== 'idle' && snap.transferPhase !== 'done') {
    return { label: '传图中', variant: 'warning' }
  }
  const stats = computeNodeStats(snap.nodes)
  if (stats.total <= 1) {
    return { label: '仅网关在线', variant: 'warning' }
  }
  if (snap.rssi !== null && snap.rssi < -80) {
    return { label: '信号偏弱', variant: 'warning' }
  }
  return { label: '运行正常', variant: 'success' }
}
