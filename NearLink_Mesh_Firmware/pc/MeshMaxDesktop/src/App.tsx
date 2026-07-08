import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  Bluetooth,
  ImageIcon,
  LayoutGrid,
  MessageSquare,
  MonitorDot,
  Radio,
  RefreshCw,
  Send,
  Unplug,
  X,
} from 'lucide-react'
import GatewayMonitorPanel from '@/components/GatewayMonitorPanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Checkbox } from '@/components/ui/checkbox'
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Progress } from '@/components/ui/progress'
import { ScrollArea } from '@/components/ui/scroll-area'
import { Separator } from '@/components/ui/separator'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { Textarea } from '@/components/ui/textarea'
import {
  createInitialSnapshot,
  pushEvent,
  type ConnState,
  type GatewaySnapshot,
} from '@/lib/gatewayMonitor'
import CropDialog from '@/components/CropDialog'
import {
  IMAGE_FILE_ACCEPT,
  imageDataToPreviewUrl,
  loadImageFile,
  processFromCropped,
  buildColorBarTest,
  type ResOption,
} from '@/lib/epdPipeline'
import {
  buildUnicast,
  h4,
  IMG_PKT_PAYLOAD,
  IMG_XFER_ACK,
  IMG_XFER_FAST,
  meshResultTimeoutMs,
  nodeSummary,
  panelHeight,
  panelWidth,
  parseNotification,
  PANEL_4IN0E,
  PANEL_7IN3E,
  ROLE_GATEWAY,
  resultLabel,
  type MeshNode,
  type UpstreamMessage,
} from '@/lib/meshProtocol'
import { cn, nowTime } from '@/lib/utils'

type BleDevice = { id: string; name: string; rssi: number; address: string }
type LogEntry = { time: string; msg: string; dir: 'in' | 'out' | 'sys' }
type SendMode = 'fast' | 'ack'
type ImageFlow = 'unicast' | 'multicast' | null

const RES_4IN: ResOption[] = [
  { w: 400, h: 600, label: '400×600' },
  { w: 600, h: 400, label: '600×400 横' },
]
const RES_7IN3: ResOption[] = [
  { w: 800, h: 480, label: '800×480' },
  { w: 480, h: 800, label: '480×800 横' },
]

function defaultRes(node: MeshNode, landscape: boolean): ResOption {
  if (node.panelId === PANEL_7IN3E) return landscape ? RES_7IN3[0] : RES_7IN3[1]
  if (node.panelId === PANEL_4IN0E) return landscape ? RES_4IN[1] : RES_4IN[0]
  return landscape ? RES_4IN[1] : RES_4IN[0]
}

function pickAutoRes(node: MeshNode | null, flow: ImageFlow, imgW: number, imgH: number): ResOption {
  const landscape = imgW >= imgH
  if (flow === 'multicast') return landscape ? RES_7IN3[0] : RES_7IN3[1]
  if (node) return defaultRes(node, landscape)
  return landscape ? RES_4IN[1] : RES_4IN[0]
}

function resOptionsFor(node: MeshNode | null, flow: ImageFlow): ResOption[] {
  if (flow === 'multicast') return [...RES_7IN3, ...RES_4IN]
  if (node?.panelId === PANEL_7IN3E) return RES_7IN3
  if (node?.panelId === PANEL_4IN0E) return RES_4IN
  return [...RES_4IN, ...RES_7IN3]
}

function nodeColor(n: MeshNode): string {
  if (n.role === ROLE_GATEWAY || n.hops === 0) return 'border-primary/40 bg-primary/5'
  if (n.panelId === PANEL_7IN3E) return 'border-sky-300 bg-sky-50'
  if (n.panelId === PANEL_4IN0E) return 'border-amber-300 bg-amber-50'
  return 'border-border bg-card'
}

export default function App() {
  const [tab, setTab] = useState('connect')
  const [connState, setConnState] = useState<ConnState>('disconnected')
  const [devices, setDevices] = useState<BleDevice[]>([])
  const [logs, setLogs] = useState<LogEntry[]>([])
  const [monitor, setMonitor] = useState<GatewaySnapshot>(createInitialSnapshot())
  const [topoQuerying, setTopoQuerying] = useState(false)

  const [mcastMode, setMcastMode] = useState(false)
  const [mcastSelected, setMcastSelected] = useState<number[]>([])

  const [actionNode, setActionNode] = useState<MeshNode | null>(null)
  const [textOpen, setTextOpen] = useState(false)
  const [textBody, setTextBody] = useState('')

  const [previewOpen, setPreviewOpen] = useState(false)
  const [targetRes, setTargetRes] = useState<ResOption>(RES_4IN[0])
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const [previewOrigSize, setPreviewOrigSize] = useState<{ w: number; h: number } | null>(null)
  const previewRevokeRef = useRef<(() => void) | null>(null)
  const [previewEpdUrl, setPreviewEpdUrl] = useState<string | null>(null)
  const [processedFrame, setProcessedFrame] = useState<Uint8Array | null>(null)
  const [cropOpen, setCropOpen] = useState(false)
  const [cropImage, setCropImage] = useState<HTMLImageElement | null>(null)
  const [cropOptions, setCropOptions] = useState<ResOption[]>(RES_4IN)
  const [cropInitial, setCropInitial] = useState<ResOption>(RES_4IN[0])
  const [sendMode, setSendMode] = useState<SendMode>('fast')
  const [imageFlow, setImageFlow] = useState<ImageFlow>(null)
  const [uploadPct, setUploadPct] = useState(0)
  const [statusMsg, setStatusMsg] = useState('')

  const connRef = useRef(connState)
  const meshTimeout = useRef<ReturnType<typeof setTimeout> | null>(null)
  const topoTimer = useRef<ReturnType<typeof setInterval> | null>(null)
  const monitorTimer = useRef<ReturnType<typeof setInterval> | null>(null)
  const topoRetryTimers = useRef<ReturnType<typeof setTimeout>[]>([])
  const imageBusy = monitor.transferPhase !== 'idle' && monitor.transferPhase !== 'done'

  const clearTopoRetries = useCallback(() => {
    topoRetryTimers.current.forEach(clearTimeout)
    topoRetryTimers.current = []
  }, [])

  const addLog = useCallback((msg: string, dir: LogEntry['dir'] = 'sys') => {
    setLogs((p) => [...p.slice(-99), { time: nowTime(), msg, dir }])
  }, [])

  const monEvent = useCallback((level: 'info' | 'warn' | 'success' | 'error', message: string) => {
    setMonitor((s) => pushEvent(s, level, message, nowTime()))
  }, [])

  const queryTopo = useCallback(async () => {
    if (!window.meshBle || imageBusy) return
    setTopoQuerying(true)
    const r = await window.meshBle.queryTopo()
    if (!r.ok) {
      addLog(`拓扑查询失败: ${r.error}`, 'sys')
      monEvent('warn', `拓扑查询失败: ${r.error}`)
      setTopoQuerying(false)
    } else {
      setMonitor((s) => ({ ...s, topoQueryCount: s.topoQueryCount + 1 }))
    }
  }, [addLog, imageBusy, monEvent])

  const scheduleTopoAfterConnect = useCallback(() => {
    clearTopoRetries()
    setTopoQuerying(true)
    const delays = [200, 800, 2000, 5000, 10000]
    delays.forEach((ms) => {
      const t = setTimeout(() => {
        if (connRef.current === 'connected') void queryTopo()
      }, ms)
      topoRetryTimers.current.push(t)
    })
  }, [clearTopoRetries, queryTopo])

  const handleMessage = useCallback((msg: UpstreamMessage) => {
    switch (msg.type) {
      case 'topology': {
        const all: MeshNode[] = [
          { addr: msg.gatewayAddr, hops: 0, role: ROLE_GATEWAY, panelId: 0 },
          ...msg.nodes,
        ]
        setMonitor((s) => ({
          ...s,
          gatewayAddr: msg.gatewayAddr,
          nodes: all,
          lastTopoAt: Date.now(),
          deviceName: `sle_gw_${h4(msg.gatewayAddr)}`,
        }))
        addLog(`拓扑: 网关 0x${h4(msg.gatewayAddr)}, ${all.length} 节点`, 'in')
        monEvent('info', `拓扑更新: ${all.length} 节点`)
        setTopoQuerying(false)
        break
      }
      case 'panelCaps':
        setMonitor((s) => {
          const map = new Map(s.nodes.map((n) => [n.addr, n]))
          for (const e of msg.entries) {
            const prev = map.get(e.addr)
            map.set(e.addr, {
              addr: e.addr,
              hops: e.hops || prev?.hops || 1,
              role: e.role,
              panelId: e.panelId,
            })
          }
          return {
            ...s,
            nodes: [...map.values()].sort((a, b) => a.hops - b.hops || a.addr - b.addr),
            lastTopoAt: Date.now(),
          }
        })
        addLog(`屏型标注: ${msg.entries.length} 节点`, 'in')
        setTopoQuerying(false)
        break
      case 'imageProgress':
        setMonitor((s) => ({
          ...s,
          transferPhase: msg.phase === 0 ? 'mesh_forward' : 'mesh_repair',
          transferDetail: msg.phase === 0 ? 'Mesh 转发' : 'Mesh 补包',
          meshRx: msg.rxCount,
          meshTotal: msg.total,
          transferProgress: msg.total > 0 ? (msg.rxCount / msg.total) * 100 : 0,
        }))
        addLog(`← Mesh ${msg.phase === 0 ? '传输' : '补包'} ${msg.rxCount}/${msg.total}`, 'in')
        break
      case 'multicastProgress':
        setMonitor((s) => ({
          ...s,
          transferPhase: 'multicast',
          transferDetail: '组播分发',
          multicastDone: msg.completedCount,
          multicastTotal: msg.totalTargets,
          transferProgress: msg.totalTargets > 0 ? (msg.completedCount / msg.totalTargets) * 100 : 0,
        }))
        addLog(`← 组播 ${msg.completedCount}/${msg.totalTargets} 0x${h4(msg.latestAddr)} ${resultLabel(msg.latestStatus)}`, 'in')
        if (msg.completedCount >= msg.totalTargets) {
          setMonitor((s) => ({
            ...s,
            transferPhase: 'done',
            imagesOk: s.imagesOk + msg.totalTargets,
            imagesSent: s.imagesSent + msg.totalTargets,
          }))
          setStatusMsg('组播完成')
          monEvent('success', '组播传输完成')
          void queryTopo()
        }
        break
      case 'imageResult':
        if (meshTimeout.current) clearTimeout(meshTimeout.current)
        setMonitor((s) => ({
          ...s,
          transferPhase: 'done',
          imagesSent: s.imagesSent + 1,
          imagesOk: msg.status === 0 ? s.imagesOk + 1 : s.imagesOk,
          imagesFail: msg.status === 0 ? s.imagesFail : s.imagesFail + 1,
        }))
        setStatusMsg(resultLabel(msg.status))
        addLog(`← [0x${h4(msg.srcAddr)}] ${resultLabel(msg.status)}`, 'in')
        monEvent(msg.status === 0 ? 'success' : 'error', `图片结果 0x${h4(msg.srcAddr)}: ${resultLabel(msg.status)}`)
        void queryTopo()
        break
      case 'dataFromNode':
        addLog(`← [0x${h4(msg.srcAddr)}] ${new TextDecoder().decode(msg.payload)}`, 'in')
        break
      case 'imageMissing':
        addLog(`← [0x${h4(msg.srcAddr)}] 缺包 ${msg.totalMissing}`, 'in')
        break
      default:
        break
    }
  }, [addLog, monEvent, queryTopo])

  useEffect(() => {
    connRef.current = connState
    setMonitor((s) => ({ ...s, connState }))
  }, [connState])

  useEffect(() => {
    if (!window.meshBle) return

    const unsubs = [
      window.meshBle.onState((state) => {
        setMonitor((s) => ({ ...s, btState: state }))
        if (state === 'poweredOn' && connRef.current === 'disconnected') {
          void window.meshBle.startScan()
        }
      }),
      window.meshBle.onScanning((v) => {
        setConnState((prev) => {
          if (v) return 'scanning'
          if (prev === 'connected' || prev === 'connecting') return prev
          return 'disconnected'
        })
      }),
      window.meshBle.onDevice((d) => {
        setDevices((prev) => {
          const i = prev.findIndex((x) => x.id === d.id)
          if (i >= 0) {
            const next = [...prev]
            next[i] = d
            return next
          }
          return [...prev, d].sort((a, b) => b.rssi - a.rssi)
        })
      }),
      window.meshBle.onConnected((info) => {
        setConnState('connected')
        setTab('nodes')
        setMonitor((s) => ({
          ...s,
          deviceName: info.name,
          deviceId: info.id,
          connectedAt: Date.now(),
        }))
        addLog(`已连接 ${info.name}`, 'sys')
        monEvent('success', `BLE 已连接: ${info.name}`)
        scheduleTopoAfterConnect()
      }),
      window.meshBle.onDisconnected(() => {
        clearTopoRetries()
        setConnState('disconnected')
        setTab('connect')
        setTopoQuerying(false)
        setActionNode(null)
        setMcastMode(false)
        setMcastSelected([])
        setMonitor((s) => ({
          ...createInitialSnapshot(),
          btState: s.btState,
          events: pushEvent(s, 'warn', 'BLE 已断开', nowTime()).events,
        }))
        addLog('BLE 已断开', 'sys')
      }),
      window.meshBle.onNotify((data) => {
        const msg = parseNotification(data)
        if (msg) handleMessage(msg)
      }),
      window.meshBle.onDebug((msg) => addLog(msg, 'sys')),
      window.meshBle.onSendProgress((p) => {
        if (p.phase === 'upload' && p.sent && p.total) {
          setUploadPct((p.sent / p.total) * 100)
          setMonitor((s) => ({
            ...s,
            transferPhase: 'ble_upload',
            transferDetail: `BLE 上传 ${p.sent}/${p.total}`,
            transferProgress: (p.sent / p.total) * 100,
          }))
        }
      }),
    ]

    monitorTimer.current = setInterval(async () => {
      if (connRef.current !== 'connected' || !window.meshBle) return
      const info = await window.meshBle.getConnectionInfo()
      setMonitor((s) => ({
        ...s,
        mtu: info.mtu,
        mtuReady: info.mtuReady,
        rssi: info.rssi,
        deviceName: info.name || s.deviceName,
      }))
    }, 2000)

    return () => {
      unsubs.forEach((u) => u())
      clearTopoRetries()
      if (monitorTimer.current) clearInterval(monitorTimer.current)
    }
  }, [addLog, clearTopoRetries, handleMessage, monEvent, queryTopo, scheduleTopoAfterConnect])

  useEffect(() => {
    if (connState !== 'connected' || imageBusy) {
      if (topoTimer.current) clearInterval(topoTimer.current)
      return
    }
    topoTimer.current = setInterval(() => {
      if (!previewOpen && !textOpen) void queryTopo()
    }, 30_000)
    return () => {
      if (topoTimer.current) clearInterval(topoTimer.current)
    }
  }, [connState, imageBusy, previewOpen, textOpen, queryTopo])

  const connect = async (id: string) => {
    setConnState('connecting')
    const r = await window.meshBle.connect(id)
    if (!r.ok) {
      setConnState('disconnected')
      addLog(`连接失败: ${r.error}`, 'sys')
      return
    }
    setTab('nodes')
    setTopoQuerying(true)
  }

  const isGatewayNode = useCallback(
    (n: MeshNode) =>
      n.hops === 0 || n.role === ROLE_GATEWAY || (monitor.gatewayAddr !== 0 && n.addr === monitor.gatewayAddr),
    [monitor.gatewayAddr],
  )

  const actionableNodes = useMemo(
    () => monitor.nodes.filter((n) => !isGatewayNode(n)),
    [monitor.nodes, isGatewayNode],
  )

  const gatewayNode = useMemo(
    () => monitor.nodes.find((n) => isGatewayNode(n)) ?? null,
    [monitor.nodes, isGatewayNode],
  )

  const sendText = async () => {
    if (!actionNode || !textBody.trim()) return
    const data = new TextEncoder().encode(textBody)
    await window.meshBle.write(buildUnicast(actionNode.addr, data))
    addLog(`→ [0x${h4(actionNode.addr)}] ${textBody}`, 'out')
    setTextOpen(false)
    setTextBody('')
  }

  const closePreview = useCallback(() => {
    previewRevokeRef.current?.()
    previewRevokeRef.current = null
    setPreviewOpen(false)
    setPreviewUrl(null)
    setPreviewOrigSize(null)
    setPreviewEpdUrl(null)
  }, [])

  const pickImage = (flow: ImageFlow, node?: MeshNode) => {
    const input = document.createElement('input')
    input.type = 'file'
    input.accept = IMAGE_FILE_ACCEPT
    input.onchange = async () => {
      const file = input.files?.[0]
      if (!file) return
      try {
        previewRevokeRef.current?.()
        previewRevokeRef.current = null
        setStatusMsg('正在导入原图…')
        setImageFlow(flow)
        const targetNode = node ?? actionNode
        if (node) setActionNode(node)

        const img = await loadImageFile(file)
        const opts = resOptionsFor(targetNode, flow)
        const initial = pickAutoRes(targetNode, flow, img.naturalWidth || img.width, img.naturalHeight || img.height)
        setCropImage(img)
        setCropOptions(opts)
        setCropInitial(initial)
        setCropOpen(true)
        setStatusMsg('')
      } catch (e) {
        setStatusMsg('')
        addLog(`图片加载失败: ${e instanceof Error ? e.message : String(e)}`, 'sys')
      }
    }
    input.click()
  }

  const onCropConfirm = (
    crop: { x: number; y: number; w: number; h: number },
    res: ResOption,
  ) => {
    if (!cropImage) return
    setCropOpen(false)
    setStatusMsg('正在生成 EPD 帧…')
    try {
      const cropped = document.createElement('canvas')
      cropped.width = crop.w
      cropped.height = crop.h
      cropped.getContext('2d')!.drawImage(cropImage, crop.x, crop.y, crop.w, crop.h, 0, 0, crop.w, crop.h)

      const result = processFromCropped(cropped, crop.w, crop.h, res.w, res.h)
      setTargetRes(res)
      setProcessedFrame(result.frame)
      setPreviewUrl(cropped.toDataURL('image/png'))
      setPreviewOrigSize({ w: crop.w, h: crop.h })
      setPreviewEpdUrl(imageDataToPreviewUrl(result.preview))
      setPreviewOpen(true)
      setStatusMsg('')
      addLog(`裁剪 ${crop.w}×${crop.h} → ${res.label}`, 'sys')
    } catch (e) {
      setStatusMsg('')
      addLog(`EPD 处理失败: ${e instanceof Error ? e.message : String(e)}`, 'sys')
    } finally {
      setCropImage(null)
    }
  }

  const startSend = async () => {
    if (!processedFrame || !window.meshBle) return
    const w = targetRes.w
    const h = targetRes.h
    closePreview()
    setUploadPct(0)
    setStatusMsg('上传中...')
    setMonitor((s) => ({ ...s, transferPhase: 'ble_upload', transferDetail: '准备发送' }))

    const pktCount = Math.ceil(processedFrame.length / IMG_PKT_PAYLOAD)

    if (imageFlow === 'multicast') {
      const targets = mcastSelected
      const r = await window.meshBle.sendMulticast({ targets, frame: processedFrame, width: w, height: h })
      if (!r.ok) {
        setStatusMsg(r.error ?? '发送失败')
        setMonitor((s) => ({ ...s, transferPhase: 'idle' }))
        return
      }
      setMonitor((s) => ({ ...s, transferPhase: 'waiting_result', multicastTotal: targets.length }))
      meshTimeout.current = setTimeout(() => {
        setStatusMsg('组播超时')
        monEvent('error', '组播传输超时')
      }, meshResultTimeoutMs(pktCount, targets.length))
    } else if (actionNode) {
      const xfer = sendMode === 'ack' ? IMG_XFER_ACK : IMG_XFER_FAST
      const r = await window.meshBle.sendImage({
        dstAddr: actionNode.addr,
        frame: processedFrame,
        width: w,
        height: h,
        xfer,
      })
      if (!r.ok) {
        setStatusMsg(r.error ?? '发送失败')
        setMonitor((s) => ({ ...s, transferPhase: 'idle' }))
        return
      }
      setMonitor((s) => ({ ...s, transferPhase: 'waiting_result' }))
      meshTimeout.current = setTimeout(() => {
        setStatusMsg('等待结果超时')
        monEvent('error', '单播传输超时')
      }, meshResultTimeoutMs(pktCount))
    }
    setMcastSelected([])
    setMcastMode(false)
  }

  const sendColorBar = async (node: MeshNode) => {
    const frame = buildColorBarTest()
    setMonitor((s) => ({ ...s, transferPhase: 'ble_upload' }))
    await window.meshBle.sendImage({ dstAddr: node.addr, frame, width: 400, height: 600 })
    setMonitor((s) => ({ ...s, transferPhase: 'waiting_result' }))
  }

  const toggleMcast = (addr: number) => {
    setMcastSelected((prev) => {
      if (prev.includes(addr)) return prev.filter((a) => a !== addr)
      if (prev.length >= 8) return prev
      return [...prev, addr]
    })
  }

  const epdNodes = actionableNodes

  if (!window.meshBle) {
    return (
      <div className="flex h-full items-center justify-center p-8 text-center text-muted-foreground">
        请在 Windows Electron 中运行（浏览器模式无 BLE）
      </div>
    )
  }

  return (
    <div className="flex h-full flex-col bg-background">
      <header className="flex items-center justify-between border-b border-border/80 bg-card px-6 py-4 shadow-sm">
        <div className="flex items-center gap-4">
          <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-primary text-primary-foreground shadow-sm">
            <Radio className="h-5 w-5" />
          </div>
          <div>
            <h1 className="text-xl font-semibold tracking-tight">Mesh MAX Gateway</h1>
            <p className="text-sm text-muted-foreground">NearLink Mesh · Nuxt UI 风格控制台</p>
          </div>
        </div>
        <div className="flex items-center gap-2">
          <Badge variant={connState === 'connected' ? 'success' : 'secondary'}>
            {connState === 'connected' ? '已连接' : connState}
          </Badge>
          {monitor.deviceName && <span className="text-sm text-muted-foreground">{monitor.deviceName}</span>}
          {connState === 'connected' && (
            <Button size="sm" variant="outline" onClick={() => void window.meshBle.disconnect()}>
              <Unplug className="mr-1 h-4 w-4" />断开
            </Button>
          )}
        </div>
      </header>

      <Tabs value={tab} onValueChange={setTab} className="flex flex-1 flex-col overflow-hidden px-6 py-4">
        <TabsList className="h-11 w-fit rounded-xl bg-muted p-1">
          <TabsTrigger value="connect"><Bluetooth className="mr-1 h-4 w-4" />连接</TabsTrigger>
          <TabsTrigger value="nodes" disabled={connState !== 'connected'}><LayoutGrid className="mr-1 h-4 w-4" />节点</TabsTrigger>
          <TabsTrigger value="monitor" disabled={connState !== 'connected'}><MonitorDot className="mr-1 h-4 w-4" />网关监控</TabsTrigger>
          <TabsTrigger value="logs"><MessageSquare className="mr-1 h-4 w-4" />日志</TabsTrigger>
        </TabsList>

        {(imageBusy || uploadPct > 0) && (
          <div className="mt-3 space-y-1 rounded-lg border bg-muted/30 p-3">
            <div className="flex justify-between text-sm">
              <span>{monitor.transferDetail || statusMsg || '传输中'}</span>
              <Button size="sm" variant="ghost" onClick={() => void window.meshBle.cancelSend(actionNode?.addr)}>
                <X className="h-4 w-4" />
              </Button>
            </div>
            <Progress value={monitor.transferProgress || uploadPct} />
          </div>
        )}

        <TabsContent value="connect" className="mt-4 flex-1 overflow-auto">
          <Card>
            <CardHeader>
              <CardTitle>扫描网关</CardTitle>
              <CardDescription>仅显示 SLE_GW_* 设备 · 请先在手机上断开网关</CardDescription>
            </CardHeader>
            <CardContent className="space-y-3">
              <Button onClick={() => void window.meshBle.startScan()} disabled={connState === 'connected'}>
                <RefreshCw className="mr-2 h-4 w-4" />开始扫描
              </Button>
              <div className="space-y-2">
                {devices.map((d) => (
                  <button
                    key={d.id}
                    type="button"
                    className="flex w-full items-center justify-between rounded-lg border p-3 text-left hover:bg-accent"
                    onClick={() => void connect(d.id)}
                    disabled={connState === 'connecting'}
                  >
                    <div>
                      <p className="font-medium">{d.name || d.id}</p>
                      <p className="text-xs text-muted-foreground">{d.address}</p>
                    </div>
                    <Badge variant={d.rssi > -65 ? 'success' : 'outline'}>{d.rssi} dBm</Badge>
                  </button>
                ))}
              </div>
            </CardContent>
          </Card>
        </TabsContent>

        <TabsContent value="nodes" className="mt-4 flex-1 overflow-auto">
          {gatewayNode && (
            <Card className="mb-4 border-primary/30 bg-primary/5">
              <CardContent className="flex items-center justify-between p-4">
                <div>
                  <p className="text-sm text-muted-foreground">已连接网关</p>
                  <p className="font-mono text-xl">0x{h4(gatewayNode.addr)}</p>
                  <p className="text-sm">{monitor.deviceName || nodeSummary(gatewayNode.role, gatewayNode.panelId)}</p>
                </div>
                <Badge variant="success">在线</Badge>
              </CardContent>
            </Card>
          )}

          <div className="mb-3 flex flex-wrap gap-2">
            <Button size="sm" onClick={() => void queryTopo()} disabled={topoQuerying || imageBusy}>
              <RefreshCw className={cn('mr-1 h-4 w-4', topoQuerying && 'animate-spin')} />查询节点
            </Button>
            <Button
              size="sm"
              variant={mcastMode ? 'default' : 'outline'}
              onClick={() => { setMcastMode(!mcastMode); setMcastSelected([]) }}
            >
              组播模式
            </Button>
            {mcastMode && mcastSelected.length > 0 && (
              <Button size="sm" onClick={() => pickImage('multicast')} disabled={imageBusy}>
                <Send className="mr-1 h-4 w-4" />组播发送 ({mcastSelected.length})
              </Button>
            )}
          </div>

          {topoQuerying && epdNodes.length === 0 && (
            <Card className="mb-4">
              <CardContent className="flex items-center gap-3 p-6 text-muted-foreground">
                <RefreshCw className="h-5 w-5 animate-spin" />
                正在查询 Mesh 拓扑，请稍候…
              </CardContent>
            </Card>
          )}

          {!topoQuerying && epdNodes.length === 0 && (
            <Card className="mb-4">
              <CardContent className="p-6 text-center text-muted-foreground">
                <p>暂未发现 EPD 节点</p>
                <p className="mt-1 text-sm">请确认节点已开机并与网关组网，然后点击「查询节点」</p>
              </CardContent>
            </Card>
          )}

          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {epdNodes.map((n) => (
              <Card
                key={n.addr}
                className={cn('cursor-pointer transition hover:shadow-md', nodeColor(n), mcastSelected.includes(n.addr) && 'ring-2 ring-primary')}
                onClick={() => {
                  if (mcastMode) { toggleMcast(n.addr); return }
                  if (imageBusy) return
                  setActionNode(n)
                }}
              >
                <CardContent className="p-4">
                  <div className="flex items-start justify-between">
                    <div>
                      <p className="font-mono text-lg">0x{h4(n.addr)}</p>
                      <p className="text-sm text-muted-foreground">{nodeSummary(n.role, n.panelId)}</p>
                      <p className="text-xs text-muted-foreground">{n.hops === 1 ? '直连' : `${n.hops} 跳`}</p>
                    </div>
                    {mcastMode && <Checkbox checked={mcastSelected.includes(n.addr)} />}
                  </div>
                  {!mcastMode && actionNode?.addr === n.addr && (
                    <div className="mt-3 flex flex-wrap gap-2" onClick={(e) => e.stopPropagation()}>
                      <Button size="sm" variant="secondary" onClick={() => setTextOpen(true)}><MessageSquare className="mr-1 h-3 w-3" />文本</Button>
                      <Button size="sm" onClick={() => pickImage('unicast', n)}><ImageIcon className="mr-1 h-3 w-3" />图片</Button>
                      <Button size="sm" variant="outline" onClick={() => void sendColorBar(n)}>色条</Button>
                    </div>
                  )}
                </CardContent>
              </Card>
            ))}
          </div>
        </TabsContent>

        <TabsContent value="monitor" className="mt-4 flex-1 overflow-auto">
          <GatewayMonitorPanel snap={monitor} />
        </TabsContent>

        <TabsContent value="logs" className="mt-4 flex-1 overflow-hidden">
          <Card className="h-full">
            <CardContent className="p-4">
              <ScrollArea className="h-[calc(100vh-220px)]">
                <div className="space-y-1 font-mono text-xs">
                  {logs.map((l, i) => (
                    <div key={i} className={cn(
                      l.dir === 'out' && 'text-blue-600',
                      l.dir === 'in' && 'text-emerald-700',
                    )}>
                      [{l.time}] {l.msg}
                    </div>
                  ))}
                </div>
              </ScrollArea>
            </CardContent>
          </Card>
        </TabsContent>
      </Tabs>

      <Dialog open={textOpen} onOpenChange={setTextOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>发送文本 → 0x{h4(actionNode?.addr)}</DialogTitle>
          </DialogHeader>
          <Textarea value={textBody} onChange={(e) => setTextBody(e.target.value)} placeholder="UTF-8 文本" />
          <DialogFooter>
            <Button variant="outline" onClick={() => setTextOpen(false)}>取消</Button>
            <Button onClick={() => void sendText()}>发送</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog open={previewOpen} onOpenChange={(open) => { if (!open) closePreview() }}>
        <DialogContent className="max-w-5xl gap-6">
          <DialogHeader>
            <DialogTitle>墨水屏预览</DialogTitle>
            <p className="text-sm text-muted-foreground">
              裁剪区域
              {previewOrigSize ? ` (${previewOrigSize.w}×${previewOrigSize.h})` : ''}
              {' · '}目标 {targetRes.label}
            </p>
          </DialogHeader>
          <div className="grid gap-6 md:grid-cols-2">
            <div className="space-y-2">
              <Label className="text-muted-foreground">裁剪后原图</Label>
              <div className="flex min-h-[320px] items-center justify-center rounded-xl border bg-neutral-950/5 p-2 ring-1 ring-border/60">
                {previewUrl && (
                  <img
                    src={previewUrl}
                    alt="original"
                    className="max-h-[420px] max-w-full rounded-lg object-contain"
                  />
                )}
              </div>
            </div>
            <div className="space-y-2">
              <Label className="text-muted-foreground">EPD 六色效果（上屏近似）</Label>
              <div className="flex min-h-[280px] items-center justify-center rounded-xl border bg-white p-3 ring-1 ring-border/60">
                {previewEpdUrl && (
                  <img
                    src={previewEpdUrl}
                    alt="epd"
                    className="max-h-[360px] max-w-full rounded-lg object-contain shadow-sm"
                  />
                )}
              </div>
            </div>
          </div>
          {imageFlow === 'unicast' && (
            <div className="flex gap-2">
              <Button size="sm" variant={sendMode === 'fast' ? 'default' : 'outline'} onClick={() => setSendMode('fast')}>快速传输</Button>
              <Button size="sm" variant={sendMode === 'ack' ? 'default' : 'outline'} onClick={() => setSendMode('ack')}>逐包确认</Button>
            </div>
          )}
          <DialogFooter>
            <Button variant="outline" onClick={closePreview}>取消</Button>
            <Button onClick={() => void startSend()} disabled={imageBusy}>
              <Send className="mr-1 h-4 w-4" />发送到网关
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <CropDialog
        open={cropOpen}
        image={cropImage}
        options={cropOptions}
        initial={cropInitial}
        title="裁剪图片 · 选择分辨率"
        onClose={() => { setCropOpen(false); setCropImage(null) }}
        onConfirm={onCropConfirm}
      />
    </div>
  )
}
