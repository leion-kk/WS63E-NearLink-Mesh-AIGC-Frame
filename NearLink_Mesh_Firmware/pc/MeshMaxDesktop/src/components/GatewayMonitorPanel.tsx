import { Activity, Bluetooth, Clock, Cpu, Radio, Wifi } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Progress } from '@/components/ui/progress'
import { ScrollArea } from '@/components/ui/scroll-area'
import { Separator } from '@/components/ui/separator'
import {
  computeNodeStats,
  healthLabel,
  type GatewaySnapshot,
} from '@/lib/gatewayMonitor'
import { h4 } from '@/lib/meshProtocol'
import { cn, formatUptime } from '@/lib/utils'

interface Props {
  snap: GatewaySnapshot
}

export default function GatewayMonitorPanel({ snap }: Props) {
  const stats = computeNodeStats(snap.nodes)
  const health = healthLabel(snap)
  const uptime = snap.connectedAt ? Date.now() - snap.connectedAt : 0
  const topoAge = snap.lastTopoAt ? Date.now() - snap.lastTopoAt : null

  return (
    <div className="grid gap-4 lg:grid-cols-2">
      <Card>
        <CardHeader className="pb-3">
          <div className="flex items-center justify-between">
            <CardTitle className="flex items-center gap-2 text-base">
              <Activity className="h-4 w-4" />
              网关健康
            </CardTitle>
            <Badge variant={health.variant}>{health.label}</Badge>
          </div>
          <CardDescription>实时 BLE 链路与 Mesh 拓扑状态</CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="grid grid-cols-2 gap-3 text-sm">
            <Stat icon={Bluetooth} label="BLE 状态" value={snap.connState === 'connected' ? '已连接' : snap.connState} />
            <Stat icon={Radio} label="蓝牙栈" value={snap.btState} />
            <Stat icon={Wifi} label="设备名" value={snap.deviceName || '—'} />
            <Stat icon={Cpu} label="网关地址" value={snap.gatewayAddr ? `0x${h4(snap.gatewayAddr)}` : '—'} />
            <Stat icon={Radio} label="RSSI" value={snap.rssi !== null ? `${snap.rssi} dBm` : '—'} />
            <Stat icon={Cpu} label="MTU" value={`${snap.mtu}${snap.mtuReady ? ' ✓' : ' (未就绪)'}`} />
            <Stat icon={Clock} label="连接时长" value={uptime > 0 ? formatUptime(uptime) : '—'} />
            <Stat icon={Clock} label="拓扑刷新" value={topoAge !== null ? `${Math.round(topoAge / 1000)}s 前` : '—'} />
          </div>
          {snap.transferPhase !== 'idle' && (
            <div className="space-y-2 rounded-lg border bg-muted/40 p-3">
              <div className="flex justify-between text-sm">
                <span>传图: {snap.transferDetail || snap.transferPhase}</span>
                <span>{Math.round(snap.transferProgress)}%</span>
              </div>
              <Progress value={snap.transferProgress} />
              {snap.meshTotal > 0 && (
                <p className="text-xs text-muted-foreground">
                  Mesh {snap.meshRx}/{snap.meshTotal}
                  {snap.multicastTotal > 0 && ` · 组播 ${snap.multicastDone}/${snap.multicastTotal}`}
                </p>
              )}
            </div>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="pb-3">
          <CardTitle className="text-base">Mesh 拓扑统计</CardTitle>
          <CardDescription>已查询 {snap.topoQueryCount} 次 · 共 {stats.total} 节点</CardDescription>
        </CardHeader>
        <CardContent>
          <div className="grid grid-cols-3 gap-2 text-center">
            <MiniStat label="EPD" value={stats.epd} />
            <MiniStat label="直连" value={stats.direct} />
            <MiniStat label="中继" value={stats.relay} />
            <MiniStat label="4″" value={stats.panel4} />
            <MiniStat label="7.3″" value={stats.panel73} />
            <MiniStat label="最大跳" value={stats.maxHops} />
          </div>
          <Separator className="my-4" />
          <div className="grid grid-cols-3 gap-2 text-center text-sm">
            <div>
              <p className="text-2xl font-semibold text-emerald-600">{snap.imagesOk}</p>
              <p className="text-muted-foreground">成功</p>
            </div>
            <div>
              <p className="text-2xl font-semibold text-red-600">{snap.imagesFail}</p>
              <p className="text-muted-foreground">失败</p>
            </div>
            <div>
              <p className="text-2xl font-semibold">{snap.imagesSent}</p>
              <p className="text-muted-foreground">总计</p>
            </div>
          </div>
        </CardContent>
      </Card>

      <Card className="lg:col-span-2">
        <CardHeader className="pb-3">
          <CardTitle className="text-base">节点在线列表</CardTitle>
        </CardHeader>
        <CardContent>
          <ScrollArea className="h-40">
            <div className="space-y-1 pr-3">
              {snap.nodes.length === 0 ? (
                <p className="text-sm text-muted-foreground">暂无拓扑，请先连接并查询节点</p>
              ) : (
                snap.nodes.map((n) => (
                  <div key={n.addr} className="flex items-center justify-between rounded-md border px-3 py-2 text-sm">
                    <span className="font-mono">0x{h4(n.addr)}</span>
                    <span className="text-muted-foreground">{n.hops} 跳</span>
                    <Badge variant="outline">{n.panelId === 1 ? '4″' : n.panelId === 2 ? '7.3″' : n.role === 1 ? '网关' : '节点'}</Badge>
                  </div>
                ))
              )}
            </div>
          </ScrollArea>
        </CardContent>
      </Card>

      <Card className="lg:col-span-2">
        <CardHeader className="pb-3">
          <CardTitle className="text-base">事件时间线</CardTitle>
        </CardHeader>
        <CardContent>
          <ScrollArea className="h-48">
            <div className="space-y-1 pr-3 font-mono text-xs">
              {snap.events.length === 0 ? (
                <p className="text-muted-foreground">等待事件...</p>
              ) : (
                [...snap.events].reverse().map((e, i) => (
                  <div key={i} className="flex gap-2">
                    <span className="text-muted-foreground shrink-0">{e.time}</span>
                    <span
                      className={cn(
                        e.level === 'success' && 'text-emerald-600',
                        e.level === 'error' && 'text-red-600',
                        e.level === 'warn' && 'text-amber-600',
                      )}
                    >
                      {e.message}
                    </span>
                  </div>
                ))
              )}
            </div>
          </ScrollArea>
        </CardContent>
      </Card>
    </div>
  )
}

function Stat({ icon: Icon, label, value }: { icon: typeof Bluetooth; label: string; value: string }) {
  return (
    <div className="flex gap-2 rounded-lg border p-2">
      <Icon className="mt-0.5 h-4 w-4 shrink-0 text-muted-foreground" />
      <div>
        <p className="text-xs text-muted-foreground">{label}</p>
        <p className="font-medium">{value}</p>
      </div>
    </div>
  )
}

function MiniStat({ label, value }: { label: string; value: number }) {
  return (
    <div className="rounded-lg border bg-muted/30 p-2">
      <p className="text-lg font-semibold">{value}</p>
      <p className="text-xs text-muted-foreground">{label}</p>
    </div>
  )
}
