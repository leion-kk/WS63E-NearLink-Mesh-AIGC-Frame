package com.meshgateway

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * 严格对齐 ch2/pictures/img_to_imagedata.py 默认路径（--epd-7in3e / frame_epd_7in3e_ch2_pack）：
 *   PALETTE + apply_vivid_enhance(color=1.12, contrast=1.08)
 *   + GaussianBlur(denoise=0.35) + frame_srgb_floyd_steinberg(fs_error=0.86, serpentine=true)
 *
 * 分辨率由调用方传入（7.3″ 为 800×480）；色彩/抖动/打包逻辑与 Python 一致。
 */
object EpdImagePipeline {

  private const val EPD_BLACK = 0x0
  private const val EPD_WHITE = 0x1
  private const val EPD_YELLOW = 0x2
  private const val EPD_RED = 0x3
  private const val EPD_BLUE = 0x5
  private const val EPD_GREEN = 0x6

  /** img_to_imagedata.py --color 默认 1.12 */
  private const val COLOR_MULT = 1.12f
  /** img_to_imagedata.py --contrast 默认 1.08，略提高锐度 */
  private const val CONTRAST_MULT = 1.10f
  /** 关闭高斯模糊，避免上屏发糊 */
  private const val DENOISE_RADIUS = 0f
  /** 完整 Floyd-Steinberg 误差扩散 */
  private const val FS_ERROR_GAIN = 1.0f

  private data class PaletteEntry(val r: Int, val g: Int, val b: Int, val code: Int)

  /** 与 img_to_imagedata.py PALETTE / EPD_4in0e.h / EPD_7IN3E 六色索引一致 */
  private val PALETTE = arrayOf(
    PaletteEntry(0, 0, 0, EPD_BLACK),
    PaletteEntry(255, 255, 255, EPD_WHITE),
    PaletteEntry(255, 255, 0, EPD_YELLOW),
    PaletteEntry(255, 0, 0, EPD_RED),
    PaletteEntry(0, 0, 255, EPD_BLUE),
    PaletteEntry(0, 255, 0, EPD_GREEN),
  )

  data class FrameResult(
    val preview: Bitmap,
    val frame: ByteArray,
  )

  /**
   * 等价于 image_to_frame(..., waveshare_7in3e=true) → frame_epd_7in3e_ch2_pack → frame_srgb_floyd_steinberg。
   * cropped 经 _prepare_canvas(contain, pad=white) 后再量化。
   */
  fun processFromCropped(cropped: Bitmap, targetW: Int, targetH: Int): FrameResult {
    val canvas = prepareCanvasFill(cropped, targetW, targetH)
    return frameSrgbFloydSteinberg(canvas, targetW, targetH)
  }

  /** frame_srgb_floyd_steinberg */
  private fun frameSrgbFloydSteinberg(src: Bitmap, w: Int, h: Int): FrameResult {
    var canvas = applyVividEnhance(src, COLOR_MULT, CONTRAST_MULT)
    if (DENOISE_RADIUS > 0f) {
      canvas = gaussianBlur(canvas, DENOISE_RADIUS)
    }

    val n = w * h
    val pixels = IntArray(n)
    canvas.getPixels(pixels, 0, w, 0, 0, w, h)

    val rf = FloatArray(n)
    val gf = FloatArray(n)
    val bf = FloatArray(n)
    for (i in 0 until n) {
      val p = pixels[i]
      rf[i] = android.graphics.Color.red(p).toFloat()
      gf[i] = android.graphics.Color.green(p).toFloat()
      bf[i] = android.graphics.Color.blue(p).toFloat()
    }

    val er = FloatArray(n)
    val eg = FloatArray(n)
    val eb = FloatArray(n)
    val codes = IntArray(n) { EPD_WHITE }
    val previewPx = IntArray(n)
    val gain = max(0f, FS_ERROR_GAIN)

    for (y in 0 until h) {
      val rtl = (y and 1) == 1
      val xRange = if (rtl) (w - 1 downTo 0) else (0 until w)
      for (x in xRange) {
        val i = y * w + x
        var r = clamp255f(rf[i] + er[i])
        var g = clamp255f(gf[i] + eg[i])
        var b = clamp255f(bf[i] + eb[i])

        val (code, pr, pg, pb) = nearestInSrgb255(r, g, b)
        codes[i] = code
        previewPx[i] = android.graphics.Color.rgb(
          pr.toInt(), pg.toInt(), pb.toInt())

        val dr = (r - pr) * gain
        val dg = (g - pg) * gain
        val db = (b - pb) * gain

        if (!rtl) {
          if (x + 1 < w) {
            val j = i + 1
            er[j] += dr * (7f / 16f); eg[j] += dg * (7f / 16f); eb[j] += db * (7f / 16f)
          }
          if (y + 1 < h) {
            if (x > 0) {
              val j = i + w - 1
              er[j] += dr * (3f / 16f); eg[j] += dg * (3f / 16f); eb[j] += db * (3f / 16f)
            }
            val j = i + w
            er[j] += dr * (5f / 16f); eg[j] += dg * (5f / 16f); eb[j] += db * (5f / 16f)
            if (x + 1 < w) {
              val j2 = i + w + 1
              er[j2] += dr * (1f / 16f); eg[j2] += dg * (1f / 16f); eb[j2] += db * (1f / 16f)
            }
          }
        } else {
          if (x - 1 >= 0) {
            val j = i - 1
            er[j] += dr * (7f / 16f); eg[j] += dg * (7f / 16f); eb[j] += db * (7f / 16f)
          }
          if (y + 1 < h) {
            if (x + 1 < w) {
              val j = i + w + 1
              er[j] += dr * (3f / 16f); eg[j] += dg * (3f / 16f); eb[j] += db * (3f / 16f)
            }
            val j = i + w
            er[j] += dr * (5f / 16f); eg[j] += dg * (5f / 16f); eb[j] += db * (5f / 16f)
            if (x - 1 >= 0) {
              val j2 = i + w - 1
              er[j2] += dr * (1f / 16f); eg[j2] += dg * (1f / 16f); eb[j2] += db * (1f / 16f)
            }
          }
        }
      }
    }

    val preview = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    preview.setPixels(previewPx, 0, w, 0, 0, w, h)
    return FrameResult(preview, packNibbles(codes, w, h))
  }

  /** 裁剪区已匹配比例，直接缩放填满目标分辨率 */
  private fun prepareCanvasFill(im: Bitmap, targetW: Int, targetH: Int): Bitmap {
    if (im.width == targetW && im.height == targetH) return im
    val resized = resizeLanczosLike(im, targetW, targetH)
    if (resized === im) return im
    return resized
  }

  /** _prepare_canvas(fit_mode=contain, pad=white) */
  private fun prepareCanvasContain(im: Bitmap, targetW: Int, targetH: Int): Bitmap {
    val sw = im.width.toFloat()
    val sh = im.height.toFloat()
    if (sw <= 0f || sh <= 0f) return im

    val scale = min(targetW / sw, targetH / sh)
    val nw = min(targetW, max(1, (sw * scale).toInt()))
    val nh = min(targetH, max(1, (sh * scale).toInt()))
    val resized = resizeLanczosLike(im, nw, nh)

    val canvas = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    val c = Canvas(canvas)
    c.drawColor(android.graphics.Color.WHITE)
    c.drawBitmap(resized, ((targetW - nw) / 2).toFloat(), ((targetH - nh) / 2).toFloat(), null)
    if (resized !== im) resized.recycle()
    return canvas
  }

  /** PIL Image.Resampling.LANCZOS：大步长时先逐步折半再双线性 */
  private fun resizeLanczosLike(src: Bitmap, nw: Int, nh: Int): Bitmap {
    if (nw == src.width && nh == src.height) return src
    var cur = src
    var cw = src.width
    var ch = src.height
    while (cw > nw * 2 || ch > nh * 2) {
      val hw = max(nw, cw / 2)
      val hh = max(nh, ch / 2)
      val next = scaleBilinear(cur, hw, hh)
      if (cur !== src) cur.recycle()
      cur = next
      cw = hw
      ch = hh
    }
    val out = scaleBilinear(cur, nw, nh)
    if (cur !== src) cur.recycle()
    return out
  }

  private fun scaleBilinear(src: Bitmap, nw: Int, nh: Int): Bitmap {
    val out = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val matrix = Matrix()
    matrix.setScale(nw / src.width.toFloat(), nh / src.height.toFloat())
    canvas.drawBitmap(src, matrix, paint)
    return out
  }

  /** apply_vivid_enhance → ImageEnhance.Color + ImageEnhance.Contrast */
  private fun applyVividEnhance(src: Bitmap, colorMult: Float, contrastMult: Float): Bitmap {
    val w = src.width
    val h = src.height
    val n = w * h
    val inPx = IntArray(n)
    src.getPixels(inPx, 0, w, 0, 0, w, h)

    val outPx = IntArray(n)
    for (i in 0 until n) {
      val p = inPx[i]
      var r = android.graphics.Color.red(p).toFloat()
      var g = android.graphics.Color.green(p).toFloat()
      var b = android.graphics.Color.blue(p).toFloat()

      if (colorMult != 1.0f) {
        val gray = pilLumaF(r, g, b)
        r = blend(colorMult, gray, r)
        g = blend(colorMult, gray, g)
        b = blend(colorMult, gray, b)
      }

      outPx[i] = android.graphics.Color.rgb(clamp255f(r).toInt(), clamp255f(g).toInt(), clamp255f(b).toInt())
    }

    if (contrastMult != 1.0f) {
      var sumL = 0L
      for (i in 0 until n) {
        val p = outPx[i]
        sumL += pilLuma(android.graphics.Color.red(p), android.graphics.Color.green(p), android.graphics.Color.blue(p))
      }
      val mean = ((sumL.toDouble() / n) + 0.5).toInt().toFloat()
      for (i in 0 until n) {
        val p = outPx[i]
        val r = blend(contrastMult, mean, android.graphics.Color.red(p).toFloat())
        val g = blend(contrastMult, mean, android.graphics.Color.green(p).toFloat())
        val b = blend(contrastMult, mean, android.graphics.Color.blue(p).toFloat())
        outPx[i] = android.graphics.Color.rgb(clamp255f(r).toInt(), clamp255f(g).toInt(), clamp255f(b).toInt())
      }
    }

    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(outPx, 0, w, 0, 0, w, h)
    return out
  }

  /** PIL Image.blend(degenerate, image, alpha): (1-a)*deg + a*img */
  private fun blend(alpha: Float, degenerate: Float, channel: Float): Float =
    (1f - alpha) * degenerate + alpha * channel

  /** PIL convert('L'): 299/1000, 587/1000, 114/1000 */
  private fun pilLuma(r: Int, g: Int, b: Int): Int = (299 * r + 587 * g + 114 * b) / 1000

  private fun pilLumaF(r: Float, g: Float, b: Float): Float =
    0.299f * r + 0.587f * g + 0.114f * b

  /** PIL ImageFilter.GaussianBlur(radius=...) */
  private fun gaussianBlur(src: Bitmap, sigma: Float): Bitmap {
    if (sigma <= 0f) return src
    val w = src.width
    val h = src.height
    val n = w * h
    val px = IntArray(n)
    src.getPixels(px, 0, w, 0, 0, w, h)

    val rIn = FloatArray(n)
    val gIn = FloatArray(n)
    val bIn = FloatArray(n)
    for (i in 0 until n) {
      rIn[i] = android.graphics.Color.red(px[i]).toFloat()
      gIn[i] = android.graphics.Color.green(px[i]).toFloat()
      bIn[i] = android.graphics.Color.blue(px[i]).toFloat()
    }

    val radius = ceil(sigma * 3.0).toInt().coerceAtLeast(1)
    val kSize = radius * 2 + 1
    val kernel = FloatArray(kSize)
    var kSum = 0f
    val denom = 2f * sigma * sigma
    for (i in -radius..radius) {
      val wgt = exp(-(i * i) / denom)
      kernel[i + radius] = wgt
      kSum += wgt
    }
    for (i in 0 until kSize) kernel[i] /= kSum

    val rTmp = FloatArray(n)
    val gTmp = FloatArray(n)
    val bTmp = FloatArray(n)
    val rOut = FloatArray(n)
    val gOut = FloatArray(n)
    val bOut = FloatArray(n)

    for (y in 0 until h) {
      val row = y * w
      for (x in 0 until w) {
        var rs = 0f; var gs = 0f; var bs = 0f
        for (k in -radius..radius) {
          val sx = (x + k).coerceIn(0, w - 1)
          val idx = row + sx
          val kw = kernel[k + radius]
          rs += rIn[idx] * kw; gs += gIn[idx] * kw; bs += bIn[idx] * kw
        }
        rTmp[row + x] = rs; gTmp[row + x] = gs; bTmp[row + x] = bs
      }
    }
    for (y in 0 until h) {
      for (x in 0 until w) {
        var rs = 0f; var gs = 0f; var bs = 0f
        for (k in -radius..radius) {
          val sy = (y + k).coerceIn(0, h - 1)
          val idx = sy * w + x
          val kw = kernel[k + radius]
          rs += rTmp[idx] * kw; gs += gTmp[idx] * kw; bs += bTmp[idx] * kw
        }
        val oi = y * w + x
        rOut[oi] = rs; gOut[oi] = gs; bOut[oi] = bs
      }
    }

    val outPx = IntArray(n)
    for (i in 0 until n) {
      outPx[i] = android.graphics.Color.rgb(
        clamp255f(rOut[i]).toInt(), clamp255f(gOut[i]).toInt(), clamp255f(bOut[i]).toInt())
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(outPx, 0, w, 0, 0, w, h)
    return out
  }

  private data class Nearest(val code: Int, val pr: Float, val pg: Float, val pb: Float)

  /** nearest_in_srgb_255 */
  private fun nearestInSrgb255(r: Float, g: Float, b: Float): Nearest {
    var bestCode = EPD_WHITE
    var bestPr = 255f; var bestPg = 255f; var bestPb = 255f
    var bestD = Float.MAX_VALUE
    for (entry in PALETTE) {
      val dr = r - entry.r
      val dg = g - entry.g
      val db = b - entry.b
      val d = dr * dr + dg * dg + db * db
      if (d < bestD) {
        bestD = d
        bestCode = entry.code
        bestPr = entry.r.toFloat(); bestPg = entry.g.toFloat(); bestPb = entry.b.toFloat()
      }
    }
    return Nearest(bestCode, bestPr, bestPg, bestPb)
  }

  /** _pack_nibbles */
  private fun packNibbles(codes: IntArray, w: Int, h: Int): ByteArray {
    val out = ByteArray(w * h / 2)
    var p = 0
    for (y in 0 until h) {
      val base = y * w
      var x = 0
      while (x < w) {
        val c0 = codes[base + x] and 0x0F
        val c1 = if (x + 1 < w) codes[base + x + 1] and 0x0F else EPD_WHITE
        out[p++] = ((c0 shl 4) or c1).toByte()
        x += 2
      }
    }
    return out
  }

  private fun clamp255f(v: Float): Float = v.coerceIn(0f, 255f)

  /** 与固件 EPD_Show7Block 相同六色竖条 */
  fun buildColorBarTest(): ByteArray {
    val palette = intArrayOf(EPD_BLACK, EPD_WHITE, EPD_YELLOW, EPD_RED, EPD_BLUE, EPD_GREEN)
    val bytesPerRow = MeshProtocol.EPD_PANEL_WIDTH / 2
    val rowsPerStripe = MeshProtocol.EPD_PANEL_HEIGHT / 6
    val out = ByteArray(MeshProtocol.EPD_PANEL_WIDTH * MeshProtocol.EPD_PANEL_HEIGHT / 2)
    var idx = 0
    for (code in palette) {
      val byte = ((code and 0x0F) shl 4) or (code and 0x0F)
      repeat(rowsPerStripe * bytesPerRow) { out[idx++] = byte.toByte() }
    }
    return out
  }
}
