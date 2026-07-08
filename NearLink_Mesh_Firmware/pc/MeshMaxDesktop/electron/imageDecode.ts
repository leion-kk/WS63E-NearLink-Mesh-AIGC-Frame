import sharp from 'sharp'

export type DecodeImageResponse =
  | { ok: true; dataUrl: string; width: number; height: number }
  | { ok: false; error: string }

/** 主进程 Lanczos 适配到 EPD 分辨率（letterbox 白底，保细节） */
export async function prepareEpdFitBuffer(
  input: Buffer,
  targetW: number,
  targetH: number,
  filename?: string,
): Promise<DecodeImageResponse> {
  try {
    const { data, info } = await sharp(input, { animated: true, failOn: 'none' })
      .rotate()
      .resize(targetW, targetH, {
        fit: 'contain',
        background: { r: 255, g: 255, b: 255, alpha: 1 },
        kernel: sharp.kernel.lanczos3,
      })
      .ensureAlpha()
      .png({ compressionLevel: 3 })
      .toBuffer({ resolveWithObject: true })
    if (info.width <= 0 || info.height <= 0) {
      return { ok: false, error: '图片尺寸无效' }
    }
    const dataUrl = `data:image/png;base64,${data.toString('base64')}`
    return { ok: true, dataUrl, width: info.width, height: info.height }
  } catch (err) {
    const detail = err instanceof Error ? err.message : String(err)
    const label = filename ? `「${filename}」` : '图片'
    return { ok: false, error: `${label}适配失败: ${detail}` }
  }
}

/** 主进程解码：TIFF/HEIC/BMP/WebP/AVIF 等 Chromium 不支持的格式 */
export async function decodeImageBuffer(input: Buffer, filename?: string): Promise<DecodeImageResponse> {
  try {
    const pipeline = sharp(input, { animated: true, failOn: 'none' })
    const { data, info } = await pipeline.rotate().ensureAlpha().png({ compressionLevel: 6 }).toBuffer({
      resolveWithObject: true,
    })
    if (info.width <= 0 || info.height <= 0) {
      return { ok: false, error: '图片尺寸无效' }
    }
    const dataUrl = `data:image/png;base64,${data.toString('base64')}`
    return { ok: true, dataUrl, width: info.width, height: info.height }
  } catch (err) {
    const detail = err instanceof Error ? err.message : String(err)
    const label = filename ? `「${filename}」` : '图片'
    return { ok: false, error: `${label}解码失败: ${detail}` }
  }
}
