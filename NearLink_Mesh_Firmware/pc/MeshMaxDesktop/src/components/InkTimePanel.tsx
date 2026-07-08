import { useCallback, useEffect, useRef, useState } from 'react'
import type { MeshNode } from '../lib/meshProtocol'
import { h4, nodeSummary } from '../lib/meshProtocol'
import {
  cropImage,
  imageDataToCanvas,
  loadImageFile,
  processFromCropped,
} from '../lib/epdPipeline'
import {
  checkInkTimeHealth,
  fetchInkTimeImageBlob,
  inkTimeBaseUrl,
  startInkTimeGenerate,
  waitInkTimeTask,
  type InkTimeMode,
} from '../lib/inkTimeApi'
import type { SendProgress } from '../lib/imageSender'

type ResOption = { w: number; h: number; label: string }

type Props = {
  connState: 'disconnected' | 'scanning' | 'connecting' | 'connected'
  selectedNode: MeshNode | null
  targetRes: ResOption
  setTargetRes: (r: ResOption) => void
  res4in: ResOption[]
  res7in3: ResOption[]
  defaultResForNode: (node: MeshNode, landscape: boolean) => ResOption
  imageBusy: boolean
  sendProgress: SendProgress
  setSendProgress: (p: SendProgress) => void
  addLog: (msg: string) => void
}

const MODES: { id: InkTimeMode; label: string; hint: string }[] = [
  { id: 'paint', label: '文字作画', hint: '描述想要的画面，例如：雨后的城市夜景' },
  { id: 'emotion', label: '情绪陪伴', hint: '说说你的心情，AI 会生成治愈系画面' },
  { id: 'wallpaper', label: '环境壁纸', hint: '根据当前时间与天气生成氛围壁纸' },
]

const STYLES = [
  { value: '<photography>', label: '摄影' },
  { value: '<watercolor>', label: '水彩' },
  { value: '<chinese painting>', label: '国画' },
  { value: '<auto>', label: '自动' },
]

function computeCenterCrop(sw: number, sh: number, tw: number, th: number) {
  const targetAR = tw / th
  const srcAR = sw / sh
  let cw: number, ch: number
  if (srcAR > targetAR) {
    ch = sh
    cw = Math.floor(sh * targetAR)
  } else {
    cw = sw
    ch = Math.floor(sw / targetAR)
  }
  return { x: Math.floor((sw - cw) / 2), y: Math.floor((sh - ch) / 2), w: cw, h: ch }
}

export default function InkTimePanel({
  connState,
  selectedNode,
  targetRes,
  setTargetRes,
  res4in,
  res7in3,
  defaultResForNode,
  imageBusy,
  sendProgress,
  setSendProgress,
  addLog,
}: Props) {
  const [serverOnline, setServerOnline] = useState<boolean | null>(null)
  const [serverStarting, setServerStarting] = useState(false)
  const [mode, setMode] = useState<InkTimeMode>('paint')
  const [prompt, setPrompt] = useState('')
  const [city, setCity] = useState('深圳')
  const [style, setStyle] = useState('<photography>')
  const [genPhase, setGenPhase] = useState<'idle' | 'pending' | 'running' | 'done' | 'error'>('idle')
  const [genError, setGenError] = useState('')
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const [previewEpdUrl, setPreviewEpdUrl] = useState<string | null>(null)
  const [processedFrame, setProcessedFrame] = useState<Uint8Array | null>(null)
  const [processedSize, setProcessedSize] = useState({ w: 400, h: 600 })
  const [genInfo, setGenInfo] = useState<Record<string, unknown> | null>(null)
  const previewUrlRef = useRef<string | null>(null)

  useEffect(() => () => {
    if (previewUrlRef.current) {
      URL.revokeObjectURL(previewUrlRef.current)
      previewUrlRef.current = null
    }
  }, [])

  const setPreviewObjectUrl = (blob: Blob) => {
    if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current)
    const url = URL.createObjectURL(blob)
    previewUrlRef.current = url
    setPreviewUrl(url)
  }

  const refreshServer = useCallback(async () => {
    const ok = await checkInkTimeHealth()
    setServerOnline(ok)
    return ok
  }, [])

  useEffect(() => {
    if (connState === 'connecting' || connState === 'scanning') return

    if (connState !== 'connected') {
      setServerOnline(null)
      return
    }

    refreshServer()
    const t = setInterval(refreshServer, 15000)
    return () => clearInterval(t)
  }, [connState, refreshServer])

  const startServer = async () => {
    if (!window.inkTime) {
      addLog('请在 Electron 中运行以自动启动 InkTime 服务')
      return
    }
    setServerStarting(true)
    const r = await window.inkTime.startServer()
    setServerStarting(false)
    if (!r.ok) {
      addLog(`InkTime 启动失败: ${r.error}`)
      setServerOnline(false)
      return
    }
    addLog('InkTime 服务启动中…')
    for (let i = 0; i < 10; i++) {
      await new Promise((resolve) => setTimeout(resolve, 1000))
      if (await refreshServer()) {
        addLog('InkTime 服务已就绪')
        return
      }
    }
    addLog('InkTime 服务启动超时，请检查 Python 环境与 config.py')
  }

  const processGeneratedImage = async (blob: Blob) => {
    const file = new File([blob], 'inktime-aigc.png', { type: blob.type || 'image/png' })
    const img = await loadImageFile(file)
    let res = targetRes
    if (selectedNode) {
      const landscape = img.width > img.height
      res = defaultResForNode(selectedNode, landscape)
      setTargetRes(res)
    }
    setPreviewObjectUrl(blob)
    const crop = computeCenterCrop(img.width, img.height, res.w, res.h)
    const cropped = cropImage(img, crop)
    const result = processFromCropped(cropped, cropped.width, cropped.height, res.w, res.h)
    const epdCanvas = imageDataToCanvas(result.preview)
    setPreviewEpdUrl(epdCanvas.toDataURL())
    setProcessedFrame(result.frame)
    setProcessedSize({ w: res.w, h: res.h })
  }

  const generateImage = async () => {
    if (!selectedNode) return
    if (mode !== 'wallpaper' && !prompt.trim()) {
      setGenError('请输入描述或心情')
      return
    }

    setGenError('')
    setGenPhase('pending')
    setPreviewUrl(null)
    setPreviewEpdUrl(null)
    setProcessedFrame(null)
    setGenInfo(null)
    if (previewUrlRef.current) {
      URL.revokeObjectURL(previewUrlRef.current)
      previewUrlRef.current = null
    }

    try {
      const body =
        mode === 'wallpaper'
          ? { mode, city: city.trim() || '深圳', style }
          : { mode, prompt: prompt.trim(), style }

      addLog(`→ InkTime 生成 (${mode})`)
      const { task_id } = await startInkTimeGenerate(body)
      setGenPhase('running')

      const result = await waitInkTimeTask(task_id, (status) => {
        setGenPhase(status === 'error' ? 'error' : status === 'done' ? 'done' : 'running')
      })

      if (!result.image_url) throw new Error('服务端未返回图片地址')
      const blob = await fetchInkTimeImageBlob(result.image_url)
      setGenInfo(result.info ?? null)
      await processGeneratedImage(blob)
      setGenPhase('done')
      addLog('← InkTime 生成完成')
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e)
      setGenError(msg)
      setGenPhase('error')
      addLog(`InkTime 失败: ${msg}`)
    }
  }

  const sendImage = async () => {
    if (!selectedNode || !processedFrame) return
    addLog(`→ 发送 AI 图片到 0x${h4(selectedNode.addr)} (${processedSize.w}×${processedSize.h})`)
    const offProgress = window.meshBle.onSendProgress?.((p) => {
      if (p.phase === 'upload' && p.sent != null && p.total != null) {
        setSendProgress({ phase: 'upload', sent: p.sent, total: p.total })
      }
    })
    const result = await window.meshBle.sendImage({
      dstAddr: selectedNode.addr,
      frame: processedFrame,
      width: processedSize.w,
      height: processedSize.h,
    })
    offProgress?.()
    if (result.ok) {
      setSendProgress({ phase: 'mesh', rxCount: 0, total: 0, meshPhase: 0 })
    } else {
      setSendProgress({ phase: 'done', success: false, message: result.error ?? '发送失败' })
    }
  }

  const busy = imageBusy || genPhase === 'pending' || genPhase === 'running'

  return (
    <section className="card p-5">
      <div className="mb-4 flex items-start justify-between gap-3">
        <div>
          <h2 className="font-semibold">InkTime AI 作画</h2>
          <p className="mt-1 text-sm text-text-secondary">
            调用通义万相生成图片，再走 Mesh 发图流程发送到墨水屏
          </p>
        </div>
        <div className="text-right text-xs">
          <div className={`font-medium ${serverOnline ? 'text-success' : 'text-error'}`}>
            {serverOnline === null ? '检测中…' : serverOnline ? 'InkTime 在线' : 'InkTime 离线'}
          </div>
          <div className="mt-1 text-text-muted">{inkTimeBaseUrl()}</div>
        </div>
      </div>

      {!serverOnline && connState === 'connected' && (
        <div className="mb-4 rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900">
          <p className="mb-2">需要先启动 InkTime Python 服务（Flask，默认端口 8765）。</p>
          <div className="flex flex-wrap gap-2">
            <button className="btn-primary" onClick={startServer} disabled={serverStarting}>
              {serverStarting ? '启动中…' : '启动 InkTime 服务'}
            </button>
            <button className="btn-secondary" onClick={refreshServer}>重新检测</button>
          </div>
          <p className="mt-2 text-xs text-amber-800">
            也可手动运行：<code className="rounded bg-white/70 px-1">python server.py</code>
            （目录：<code className="rounded bg-white/70 px-1">InkTime AI/InkTime-main</code>）
          </p>
        </div>
      )}

      {connState !== 'connected' && (
        <p className="mb-4 text-sm text-amber-700">
          请先在左侧连接网关；连接过程中不会检测 InkTime，避免与蓝牙冲突。
        </p>
      )}

      {!selectedNode ? (
        <p className="text-sm text-text-muted">请先在左侧选择一个 Mesh 节点</p>
      ) : (
        <>
          <p className="mb-3 text-sm text-text-secondary">
            目标: 0x{h4(selectedNode.addr)} · {nodeSummary(selectedNode.role, selectedNode.panelId)}
          </p>

          <div className="mb-3 flex flex-wrap gap-2">
            {MODES.map((m) => (
              <button
                key={m.id}
                className={`rounded-lg px-3 py-1.5 text-xs font-medium ${
                  mode === m.id ? 'bg-primary text-white' : 'bg-surface-muted text-text-secondary'
                }`}
                onClick={() => setMode(m.id)}
                disabled={busy}
              >
                {m.label}
              </button>
            ))}
          </div>

          {mode === 'wallpaper' ? (
            <label className="mb-3 block text-sm">
              <span className="mb-1 block text-text-secondary">城市</span>
              <input
                className="w-full rounded-xl border border-border px-3 py-2"
                value={city}
                onChange={(e) => setCity(e.target.value)}
                disabled={busy}
              />
            </label>
          ) : (
            <label className="mb-3 block text-sm">
              <span className="mb-1 block text-text-secondary">
                {MODES.find((m) => m.id === mode)?.hint}
              </span>
              <textarea
                className="min-h-[88px] w-full rounded-xl border border-border px-3 py-2"
                value={prompt}
                onChange={(e) => setPrompt(e.target.value)}
                disabled={busy}
                placeholder={mode === 'paint' ? '画一片星空下的灯塔…' : '今天有点累，想要一张治愈的画面…'}
              />
            </label>
          )}

          <label className="mb-4 block text-sm">
            <span className="mb-1 block text-text-secondary">风格</span>
            <select
              className="w-full rounded-xl border border-border px-3 py-2"
              value={style}
              onChange={(e) => setStyle(e.target.value)}
              disabled={busy}
            >
              {STYLES.map((s) => (
                <option key={s.value} value={s.value}>{s.label}</option>
              ))}
            </select>
          </label>

          <div className="mb-3 flex flex-wrap gap-2">
            <span className="text-xs text-panel-4in">4寸:</span>
            {res4in.map((r) => (
              <button
                key={r.label}
                className={`rounded-lg px-3 py-1 text-xs ${targetRes.label === r.label ? 'bg-amber-100 text-panel-4in' : 'bg-surface-muted'}`}
                onClick={() => setTargetRes(r)}
                disabled={busy}
              >{r.label}</button>
            ))}
            <span className="ml-2 text-xs text-panel-7in3">7.3寸:</span>
            {res7in3.map((r) => (
              <button
                key={r.label}
                className={`rounded-lg px-3 py-1 text-xs ${targetRes.label === r.label ? 'bg-sky-100 text-panel-7in3' : 'bg-surface-muted'}`}
                onClick={() => setTargetRes(r)}
                disabled={busy}
              >{r.label}</button>
            ))}
          </div>

          <div className="mb-4 grid grid-cols-2 gap-3">
            {previewUrl && (
              <div>
                <div className="mb-1 text-xs text-text-muted">AI 原图</div>
                <img src={previewUrl} alt="AI 原图" className="max-h-48 w-full rounded-lg border border-border bg-white object-contain" />
              </div>
            )}
            {previewEpdUrl && (
              <div>
                <div className="mb-1 text-xs text-text-muted">墨水屏效果</div>
                <img src={previewEpdUrl} alt="墨水屏效果" className="max-h-48 w-full rounded-lg border object-contain" />
              </div>
            )}
          </div>

          {genInfo?.caption && (
            <p className="mb-3 text-sm text-text-secondary">文案：{String(genInfo.caption)}</p>
          )}

          {(genPhase === 'pending' || genPhase === 'running') && (
            <p className="mb-3 text-sm text-primary">
              {genPhase === 'pending' ? '任务排队中…' : 'AI 生成中，通常需要 30 秒到 3 分钟…'}
            </p>
          )}
          {genError && <p className="mb-3 text-sm text-error">{genError}</p>}

          <div className="flex gap-2">
            <button
              className="btn-primary"
              onClick={generateImage}
              disabled={!serverOnline || busy}
            >
              {genPhase === 'running' ? '生成中…' : 'AI 生成图片'}
            </button>
            <button
              className="btn-secondary"
              onClick={sendImage}
              disabled={!processedFrame || imageBusy}
            >
              {imageBusy ? '传输中…' : '发送到节点'}
            </button>
          </div>

          {sendProgress.phase === 'upload' && sendProgress.total > 0 && (
            <div className="mt-3 text-sm text-primary">
              上传到网关 {sendProgress.sent}/{sendProgress.total}
            </div>
          )}
          {sendProgress.phase === 'mesh' && (
            <div className="mt-3 text-sm text-panel-7in3">
              Mesh 传输 {sendProgress.rxCount}/{sendProgress.total || '?'}
            </div>
          )}
          {sendProgress.phase === 'done' && (
            <div className={`mt-3 text-sm ${sendProgress.success ? 'text-success' : 'text-error'}`}>
              {sendProgress.message}
            </div>
          )}
        </>
      )}
    </section>
  )
}
