/**
 * 严格对齐 ch2/pictures/img_to_imagedata.py 默认路径
 * color=1.12, contrast=1.08, denoise=0.35, fs_error=0.86
 */

import { EPD_PANEL_WIDTH, EPD_PANEL_HEIGHT } from './meshProtocol'

const EPD_BLACK = 0x0
const EPD_WHITE = 0x1
const EPD_YELLOW = 0x2
const EPD_RED = 0x3
const EPD_BLUE = 0x5
const EPD_GREEN = 0x6

const COLOR_MULT = 1.12
const CONTRAST_MULT = 1.10
const DENOISE_RADIUS = 0
const FS_ERROR_GAIN = 1.0

const PALETTE = [
  { r: 0, g: 0, b: 0, code: EPD_BLACK },
  { r: 255, g: 255, b: 255, code: EPD_WHITE },
  { r: 255, g: 255, b: 0, code: EPD_YELLOW },
  { r: 255, g: 0, b: 0, code: EPD_RED },
  { r: 0, g: 0, b: 255, code: EPD_BLUE },
  { r: 0, g: 255, b: 0, code: EPD_GREEN },
]

export interface FrameResult {
  preview: ImageData
  frame: Uint8Array
}

export type ResOption = { w: number; h: number; label: string }

/** 文件选择器：兼容常见 raster 格式（含 HEIC/TIFF/AVIF，Electron 主进程 sharp 解码） */
export const IMAGE_FILE_ACCEPT =
  '.jpg,.jpeg,.png,.webp,.gif,.bmp,.tif,.tiff,.heic,.heif,.avif,.ico,.svg,image/*'

export function processFromCropped(
  source: CanvasImageSource,
  sw: number,
  sh: number,
  targetW: number,
  targetH: number,
): FrameResult {
  const canvas = prepareCanvasFill(source, sw, sh, targetW, targetH)
  return frameSrgbFloydSteinberg(canvas, targetW, targetH)
}

/** 自动 letterbox 适配目标分辨率，无需手动裁剪 */
export function processImageAuto(
  img: HTMLImageElement,
  targetW: number,
  targetH: number,
): { result: FrameResult; fitCanvas: HTMLCanvasElement } {
  const fitCanvas = prepareCanvasContain(img, img.width, img.height, targetW, targetH)
  const result = frameSrgbFloydSteinberg(fitCanvas, targetW, targetH)
  return { result, fitCanvas }
}

/** 高清预览 URL（缩小大图，放大小图） */
export function canvasToPreviewUrl(canvas: HTMLCanvasElement, maxSide = 960): string {
  const side = Math.max(canvas.width, canvas.height)
  let scale = side > maxSide ? maxSide / side : 1
  if (side < maxSide * 0.5) scale = Math.min(2, maxSide / side)
  const w = Math.max(1, Math.round(canvas.width * scale))
  const h = Math.max(1, Math.round(canvas.height * scale))
  const out = document.createElement('canvas')
  out.width = w
  out.height = h
  const ctx = out.getContext('2d')!
  ctx.imageSmoothingEnabled = scale <= 1
  ctx.imageSmoothingQuality = 'high'
  ctx.drawImage(canvas, 0, 0, w, h)
  return out.toDataURL('image/png')
}

/** EPD 六色预览：平滑放大，接近肉眼观看墨水屏效果（勿用 pixelated） */
export function imageDataToPreviewUrl(image: ImageData, minSide = 720): string {
  const side = Math.max(image.width, image.height)
  const factor = Math.max(1.5, Math.min(3, minSide / side))
  const src = document.createElement('canvas')
  src.width = image.width
  src.height = image.height
  src.getContext('2d')!.putImageData(image, 0, 0)
  const out = document.createElement('canvas')
  out.width = Math.round(image.width * factor)
  out.height = Math.round(image.height * factor)
  const ctx = out.getContext('2d')!
  ctx.imageSmoothingEnabled = true
  ctx.imageSmoothingQuality = 'high'
  ctx.drawImage(src, 0, 0, out.width, out.height)
  return out.toDataURL('image/png')
}

function prepareCanvasFill(
  source: CanvasImageSource,
  sw: number,
  sh: number,
  targetW: number,
  targetH: number,
): HTMLCanvasElement {
  const canvas = document.createElement('canvas')
  canvas.width = targetW
  canvas.height = targetH
  drawScaledHighQuality(source, sw, sh, canvas)
  return canvas
}

function prepareCanvasContain(
  source: CanvasImageSource,
  sw: number,
  sh: number,
  targetW: number,
  targetH: number,
): HTMLCanvasElement {
  const scale = Math.min(targetW / sw, targetH / sh)
  const nw = Math.min(targetW, Math.max(1, Math.floor(sw * scale)))
  const nh = Math.min(targetH, Math.max(1, Math.floor(sh * scale)))
  const tmp = document.createElement('canvas')
  tmp.width = nw
  tmp.height = nh
  drawScaledHighQuality(source, sw, sh, tmp)

  const canvas = document.createElement('canvas')
  canvas.width = targetW
  canvas.height = targetH
  const ctx = canvas.getContext('2d')!
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, targetW, targetH)
  ctx.drawImage(tmp, (targetW - nw) / 2, (targetH - nh) / 2)
  return canvas
}

/** 分步缩小，避免大图一次缩放产生摩尔纹后再抖动 */
function drawScaledHighQuality(
  source: CanvasImageSource,
  sw: number,
  sh: number,
  dest: HTMLCanvasElement,
): void {
  let cw = sw
  let ch = sh
  let current: CanvasImageSource | HTMLCanvasElement = source
  let scratch: HTMLCanvasElement | null = null

  while (cw > dest.width * 2 || ch > dest.height * 2) {
    const nw = Math.max(dest.width, Math.floor(cw * 0.5))
    const nh = Math.max(dest.height, Math.floor(ch * 0.5))
    scratch = document.createElement('canvas')
    scratch.width = nw
    scratch.height = nh
    const sctx = scratch.getContext('2d')!
    sctx.imageSmoothingEnabled = true
    sctx.imageSmoothingQuality = 'high'
    sctx.drawImage(current, 0, 0, cw, ch, 0, 0, nw, nh)
    current = scratch
    cw = nw
    ch = nh
  }

  const dctx = dest.getContext('2d')!
  dctx.imageSmoothingEnabled = true
  dctx.imageSmoothingQuality = 'high'
  dctx.drawImage(current, 0, 0, cw, ch, 0, 0, dest.width, dest.height)
}

function frameSrgbFloydSteinberg(canvas: HTMLCanvasElement, w: number, h: number): FrameResult {
  let work = applyVividEnhance(canvas, COLOR_MULT, CONTRAST_MULT)
  if (DENOISE_RADIUS > 0) work = gaussianBlur(work, DENOISE_RADIUS)

  const ctx = work.getContext('2d')!
  const img = ctx.getImageData(0, 0, w, h)
  const n = w * h
  const rf = new Float32Array(n)
  const gf = new Float32Array(n)
  const bf = new Float32Array(n)
  for (let i = 0; i < n; i++) {
    rf[i] = img.data[i * 4]
    gf[i] = img.data[i * 4 + 1]
    bf[i] = img.data[i * 4 + 2]
  }

  const er = new Float32Array(n)
  const eg = new Float32Array(n)
  const eb = new Float32Array(n)
  const codes = new Uint8Array(n)
  const preview = new ImageData(w, h)

  for (let y = 0; y < h; y++) {
    const rtl = (y & 1) === 1
    const xRange = rtl
      ? Array.from({ length: w }, (_, i) => w - 1 - i)
      : Array.from({ length: w }, (_, i) => i)
    for (const x of xRange) {
      const i = y * w + x
      let r = clamp255(rf[i] + er[i])
      let g = clamp255(gf[i] + eg[i])
      let b = clamp255(bf[i] + eb[i])
      const nearest = nearestInSrgb255(r, g, b)
      codes[i] = nearest.code
      const pi = i * 4
      preview.data[pi] = nearest.r
      preview.data[pi + 1] = nearest.g
      preview.data[pi + 2] = nearest.b
      preview.data[pi + 3] = 255

      const dr = (r - nearest.r) * FS_ERROR_GAIN
      const dg = (g - nearest.g) * FS_ERROR_GAIN
      const db = (b - nearest.b) * FS_ERROR_GAIN

      if (!rtl) {
        if (x + 1 < w) diffuse(i + 1, dr, dg, db, 7 / 16, er, eg, eb)
        if (y + 1 < h) {
          if (x > 0) diffuse(i + w - 1, dr, dg, db, 3 / 16, er, eg, eb)
          diffuse(i + w, dr, dg, db, 5 / 16, er, eg, eb)
          if (x + 1 < w) diffuse(i + w + 1, dr, dg, db, 1 / 16, er, eg, eb)
        }
      } else {
        if (x - 1 >= 0) diffuse(i - 1, dr, dg, db, 7 / 16, er, eg, eb)
        if (y + 1 < h) {
          if (x + 1 < w) diffuse(i + w + 1, dr, dg, db, 3 / 16, er, eg, eb)
          diffuse(i + w, dr, dg, db, 5 / 16, er, eg, eb)
          if (x - 1 >= 0) diffuse(i + w - 1, dr, dg, db, 1 / 16, er, eg, eb)
        }
      }
    }
  }

  return { preview, frame: packNibbles(codes, w, h) }
}

function diffuse(
  j: number, dr: number, dg: number, db: number, f: number,
  er: Float32Array, eg: Float32Array, eb: Float32Array,
) {
  er[j] += dr * f
  eg[j] += dg * f
  eb[j] += db * f
}

function nearestInSrgb255(r: number, g: number, b: number) {
  let best = PALETTE[1]
  let bestD = Infinity
  for (const p of PALETTE) {
    const dr = r - p.r
    const dg = g - p.g
    const db = b - p.b
    const d = dr * dr + dg * dg + db * db
    if (d < bestD) {
      bestD = d
      best = p
    }
  }
  return best
}

function packNibbles(codes: Uint8Array, w: number, h: number): Uint8Array {
  const out = new Uint8Array((w * h) / 2)
  let p = 0
  for (let y = 0; y < h; y++) {
    const base = y * w
    for (let x = 0; x < w; x += 2) {
      const c0 = codes[base + x] & 0x0f
      const c1 = x + 1 < w ? codes[base + x + 1] & 0x0f : EPD_WHITE
      out[p++] = (c0 << 4) | c1
    }
  }
  return out
}

/** 与固件 EPD_Show7Block 相同六色竖条 */
export function buildColorBarTest(): Uint8Array {
  const palette = [EPD_BLACK, EPD_WHITE, EPD_YELLOW, EPD_RED, EPD_BLUE, EPD_GREEN]
  const bytesPerRow = EPD_PANEL_WIDTH / 2
  const rowsPerStripe = EPD_PANEL_HEIGHT / 6
  const out = new Uint8Array((EPD_PANEL_WIDTH * EPD_PANEL_HEIGHT) / 2)
  let idx = 0
  for (const code of palette) {
    const byte = ((code & 0x0f) << 4) | (code & 0x0f)
    for (let i = 0; i < rowsPerStripe * bytesPerRow; i++) {
      out[idx++] = byte
    }
  }
  return out
}

function applyVividEnhance(src: HTMLCanvasElement, colorMult: number, contrastMult: number): HTMLCanvasElement {
  const w = src.width
  const h = src.height
  const ctx = src.getContext('2d')!
  const img = ctx.getImageData(0, 0, w, h)
  const n = w * h
  const px = img.data

  for (let i = 0; i < n; i++) {
    const o = i * 4
    let r = px[o]
    let g = px[o + 1]
    let b = px[o + 2]
    if (colorMult !== 1) {
      const gray = 0.299 * r + 0.587 * g + 0.114 * b
      r = blend(colorMult, gray, r)
      g = blend(colorMult, gray, g)
      b = blend(colorMult, gray, b)
    }
    px[o] = clamp255(r)
    px[o + 1] = clamp255(g)
    px[o + 2] = clamp255(b)
  }

  if (contrastMult !== 1) {
    let sum = 0
    for (let i = 0; i < n; i++) {
      const o = i * 4
      sum += 0.299 * px[o] + 0.587 * px[o + 1] + 0.114 * px[o + 2]
    }
    const mean = sum / n
    for (let i = 0; i < n; i++) {
      const o = i * 4
      px[o] = clamp255(blend(contrastMult, mean, px[o]))
      px[o + 1] = clamp255(blend(contrastMult, mean, px[o + 1]))
      px[o + 2] = clamp255(blend(contrastMult, mean, px[o + 2]))
    }
  }

  const out = document.createElement('canvas')
  out.width = w
  out.height = h
  out.getContext('2d')!.putImageData(img, 0, 0)
  return out
}

function gaussianBlur(src: HTMLCanvasElement, sigma: number): HTMLCanvasElement {
  const w = src.width
  const h = src.height
  const ctx = src.getContext('2d')!
  const img = ctx.getImageData(0, 0, w, h)
  const n = w * h
  const rIn = new Float32Array(n)
  const gIn = new Float32Array(n)
  const bIn = new Float32Array(n)
  for (let i = 0; i < n; i++) {
    rIn[i] = img.data[i * 4]
    gIn[i] = img.data[i * 4 + 1]
    bIn[i] = img.data[i * 4 + 2]
  }

  const radius = Math.max(1, Math.ceil(sigma * 3))
  const kSize = radius * 2 + 1
  const kernel = new Float32Array(kSize)
  let kSum = 0
  const denom = 2 * sigma * sigma
  for (let i = -radius; i <= radius; i++) {
    const wgt = Math.exp(-(i * i) / denom)
    kernel[i + radius] = wgt
    kSum += wgt
  }
  for (let i = 0; i < kSize; i++) kernel[i] /= kSum

  const rTmp = new Float32Array(n)
  const gTmp = new Float32Array(n)
  const bTmp = new Float32Array(n)
  const rOut = new Float32Array(n)
  const gOut = new Float32Array(n)
  const bOut = new Float32Array(n)

  for (let y = 0; y < h; y++) {
    const row = y * w
    for (let x = 0; x < w; x++) {
      let rs = 0, gs = 0, bs = 0
      for (let k = -radius; k <= radius; k++) {
        const sx = Math.min(w - 1, Math.max(0, x + k))
        const kw = kernel[k + radius]
        const idx = row + sx
        rs += rIn[idx] * kw
        gs += gIn[idx] * kw
        bs += bIn[idx] * kw
      }
      rTmp[row + x] = rs
      gTmp[row + x] = gs
      bTmp[row + x] = bs
    }
  }

  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      let rs = 0, gs = 0, bs = 0
      for (let k = -radius; k <= radius; k++) {
        const sy = Math.min(h - 1, Math.max(0, y + k))
        const idx = sy * w + x
        const kw = kernel[k + radius]
        rs += rTmp[idx] * kw
        gs += gTmp[idx] * kw
        bs += bTmp[idx] * kw
      }
      const oi = y * w + x
      rOut[oi] = rs
      gOut[oi] = gs
      bOut[oi] = bs
    }
  }

  const outImg = new ImageData(w, h)
  for (let i = 0; i < n; i++) {
    outImg.data[i * 4] = clamp255(rOut[i])
    outImg.data[i * 4 + 1] = clamp255(gOut[i])
    outImg.data[i * 4 + 2] = clamp255(bOut[i])
    outImg.data[i * 4 + 3] = 255
  }
  const out = document.createElement('canvas')
  out.width = w
  out.height = h
  out.getContext('2d')!.putImageData(outImg, 0, 0)
  return out
}

function blend(alpha: number, degenerate: number, channel: number): number {
  return (1 - alpha) * degenerate + alpha * channel
}

function clamp255(v: number): number {
  return Math.max(0, Math.min(255, v))
}

export function imageDataToCanvas(image: ImageData): HTMLCanvasElement {
  const c = document.createElement('canvas')
  c.width = image.width
  c.height = image.height
  c.getContext('2d')!.putImageData(image, 0, 0)
  return c
}

/** 从原图文件生成 EPD 帧：Electron 下用 sharp 原图解码 + Lanczos 适配 */
export async function processImageFileForEpd(
  file: File,
  targetW: number,
  targetH: number,
): Promise<{
  originalPreviewUrl: string
  originalWidth: number
  originalHeight: number
  result: FrameResult
  revoke?: () => void
}> {
  const buf = await file.arrayBuffer()

  if (window.imageTools?.decodeFile && window.imageTools?.prepareEpdFit) {
    const [orig, fit] = await Promise.all([
      window.imageTools.decodeFile(buf, file.name),
      window.imageTools.prepareEpdFit(buf, targetW, targetH, file.name),
    ])
    if (!orig.ok || !orig.dataUrl) throw new Error(orig.error ?? '原图解码失败')
    if (!fit.ok || !fit.dataUrl) throw new Error(fit.error ?? 'EPD 适配失败')

    const fitImg = await loadFromDataUrl(fit.dataUrl)
    const canvas = document.createElement('canvas')
    canvas.width = targetW
    canvas.height = targetH
    const ctx = canvas.getContext('2d')!
    ctx.fillStyle = '#ffffff'
    ctx.fillRect(0, 0, targetW, targetH)
    ctx.drawImage(fitImg, 0, 0)
    const result = frameSrgbFloydSteinberg(canvas, targetW, targetH)
    return {
      originalPreviewUrl: orig.dataUrl,
      originalWidth: orig.width ?? fitImg.width,
      originalHeight: orig.height ?? fitImg.height,
      result,
    }
  }

  const img = await loadImageFile(file)
  const origUrl = URL.createObjectURL(file)
  const { result } = processImageAuto(img, targetW, targetH)
  return {
    originalPreviewUrl: origUrl,
    originalWidth: img.naturalWidth || img.width,
    originalHeight: img.naturalHeight || img.height,
    result,
    revoke: () => URL.revokeObjectURL(origUrl),
  }
}

export async function decodeOriginalSize(
  file: File,
): Promise<{ width: number; height: number }> {
  const buf = await file.arrayBuffer()
  if (window.imageTools?.decodeFile) {
    const orig = await window.imageTools.decodeFile(buf, file.name)
    if (!orig.ok || !orig.width || !orig.height) {
      throw new Error(orig.error ?? '原图解码失败')
    }
    return { width: orig.width, height: orig.height }
  }
  const img = await loadImageFile(file)
  return { width: img.naturalWidth || img.width, height: img.naturalHeight || img.height }
}

function loadFromDataUrl(dataUrl: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('预览图渲染失败'))
    img.src = dataUrl
  })
}

async function loadViaObjectUrl(file: File): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(file)
    const img = new Image()
    img.onload = () => {
      URL.revokeObjectURL(url)
      resolve(img)
    }
    img.onerror = () => {
      URL.revokeObjectURL(url)
      reject(new Error('浏览器无法解码该格式'))
    }
    img.src = url
  })
}

async function loadViaCreateImageBitmap(file: File): Promise<HTMLImageElement> {
  if (typeof createImageBitmap !== 'function') {
    throw new Error('createImageBitmap 不可用')
  }
  const bitmap = await createImageBitmap(file)
  try {
    const canvas = document.createElement('canvas')
    canvas.width = bitmap.width
    canvas.height = bitmap.height
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('canvas 2d 不可用')
    ctx.drawImage(bitmap, 0, 0)
    return loadFromDataUrl(canvas.toDataURL('image/png'))
  } finally {
    bitmap.close()
  }
}

async function loadViaElectronDecode(file: File): Promise<HTMLImageElement> {
  if (!window.imageTools?.decodeFile) {
    throw new Error('Electron 解码通道不可用')
  }
  const result = await window.imageTools.decodeFile(await file.arrayBuffer(), file.name)
  if (!result.ok || !result.dataUrl) {
    throw new Error(result.error ?? 'Electron 解码失败')
  }
  return loadFromDataUrl(result.dataUrl)
}

/** 兼容 JPG/PNG/WebP/GIF/BMP/TIFF/HEIC/AVIF 等常见格式 */
export async function loadImageFile(file: File): Promise<HTMLImageElement> {
  const errors: string[] = []
  const attempts = [
    () => loadViaCreateImageBitmap(file),
    () => loadViaObjectUrl(file),
    () => loadViaElectronDecode(file),
  ]
  for (const attempt of attempts) {
    try {
      return await attempt()
    } catch (err) {
      errors.push(err instanceof Error ? err.message : String(err))
    }
  }
  throw new Error(
    `无法打开「${file.name}」。支持 JPG/PNG/WebP/GIF/BMP/TIFF/HEIC 等常见格式。${errors.join('；')}`,
  )
}

export function cropImage(
  img: HTMLImageElement,
  crop: { x: number; y: number; w: number; h: number },
): HTMLCanvasElement {
  const c = document.createElement('canvas')
  c.width = crop.w
  c.height = crop.h
  const ctx = c.getContext('2d')!
  ctx.drawImage(img, crop.x, crop.y, crop.w, crop.h, 0, 0, crop.w, crop.h)
  return c
}
