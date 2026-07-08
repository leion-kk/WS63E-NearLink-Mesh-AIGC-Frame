export type InkTimeMode = 'paint' | 'emotion' | 'wallpaper'

export type InkTimeGenerateRequest = {
  mode: InkTimeMode
  prompt?: string
  style?: string
  caption?: string
  location?: string
  city?: string
}

export type InkTimeTaskStatus = 'pending' | 'running' | 'done' | 'error'

export type InkTimeGenerateResponse = {
  task_id: string
  status: InkTimeTaskStatus
}

export type InkTimeStatusResponse = {
  task_id: string
  status: InkTimeTaskStatus
  image_url?: string
  bin_url?: string
  info?: Record<string, unknown>
  error?: string
}

const DEFAULT_BASE = 'http://127.0.0.1:8765'

export function inkTimeBaseUrl() {
  return (import.meta.env.VITE_INKTIME_URL as string | undefined)?.trim() || DEFAULT_BASE
}

export async function checkInkTimeHealth(baseUrl = inkTimeBaseUrl()): Promise<boolean> {
  try {
    const res = await fetch(`${baseUrl}/api/health`, { signal: AbortSignal.timeout(3000) })
    if (!res.ok) return false
    const data = await res.json()
    return Boolean(data?.ok)
  } catch {
    return false
  }
}

export async function startInkTimeGenerate(
  req: InkTimeGenerateRequest,
  baseUrl = inkTimeBaseUrl(),
): Promise<InkTimeGenerateResponse> {
  const res = await fetch(`${baseUrl}/api/generate`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(req),
  })
  if (!res.ok) {
    const text = await res.text().catch(() => '')
    throw new Error(text || `生成请求失败 (${res.status})`)
  }
  return res.json()
}

export async function getInkTimeTaskStatus(
  taskId: string,
  baseUrl = inkTimeBaseUrl(),
): Promise<InkTimeStatusResponse> {
  const res = await fetch(`${baseUrl}/api/generate/status/${encodeURIComponent(taskId)}`)
  if (!res.ok) {
    const text = await res.text().catch(() => '')
    throw new Error(text || `查询任务失败 (${res.status})`)
  }
  return res.json()
}

export async function waitInkTimeTask(
  taskId: string,
  onProgress?: (status: InkTimeTaskStatus) => void,
  baseUrl = inkTimeBaseUrl(),
  intervalMs = 2500,
  timeoutMs = 360_000,
): Promise<InkTimeStatusResponse> {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    const status = await getInkTimeTaskStatus(taskId, baseUrl)
    onProgress?.(status.status)
    if (status.status === 'done') return status
    if (status.status === 'error') {
      throw new Error(status.error || 'AI 图片生成失败')
    }
    await new Promise((r) => setTimeout(r, intervalMs))
  }
  throw new Error('AI 图片生成超时，请稍后重试')
}

export async function fetchInkTimeImageBlob(
  imageUrl: string,
  baseUrl = inkTimeBaseUrl(),
): Promise<Blob> {
  const url = imageUrl.startsWith('http') ? imageUrl : `${baseUrl}${imageUrl}`
  const res = await fetch(url)
  if (!res.ok) throw new Error(`下载生成图片失败 (${res.status})`)
  return res.blob()
}
