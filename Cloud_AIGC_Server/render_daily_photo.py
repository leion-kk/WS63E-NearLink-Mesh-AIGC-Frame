#!/usr/bin/env python3
# -*- coding: utf-8 -*-

"""
每日相册渲染脚本（WS63E + 微雪 7.3寸 E6 全彩墨水屏 800×480 适配版）：
- 从 photos.db / photo_scores 中选出"历史上的今天"照片
- 以横屏 800×480 渲染（上方照片 800×390 + 下方文案 800×90）
- 直接输出 800×480 横屏，和 E6 驱动一致
- 用 LXGWHeartSerifMN.ttf 手写字体绘制文字
- 转成 6 色墨水屏（黑/白/绿/蓝/红/黄）图像，4-bit 打包 BIN
- 同时导出 .h 头文件数组，供 WS63E 端 include
"""

from __future__ import annotations

from pathlib import Path
import sqlite3
import json
import datetime as dt
import os
from typing import List, Dict, Any, Tuple, Optional
from PIL import Image, ImageDraw, ImageFont, ImageOps
import config as cfg


TODAY = dt.date.today()

# === 路径配置（来自 config.py） ===
ROOT_DIR = Path(__file__).resolve().parent

DB_PATH = Path(str(getattr(cfg, "DB_PATH", "photos.db") or "photos.db")).expanduser()
if not DB_PATH.is_absolute():
    DB_PATH = (ROOT_DIR / DB_PATH).resolve()

BIN_OUTPUT_DIR = Path(str(getattr(cfg, "BIN_OUTPUT_DIR", "output/inktime") or "output/inktime")).expanduser()
if not BIN_OUTPUT_DIR.is_absolute():
    BIN_OUTPUT_DIR = (ROOT_DIR / BIN_OUTPUT_DIR).resolve()
BIN_OUTPUT_DIR.mkdir(parents=True, exist_ok=True)

FONT_PATH = Path(str(getattr(cfg, "FONT_PATH", "") or "")).expanduser()
if str(FONT_PATH) and not FONT_PATH.is_absolute():
    FONT_PATH = (ROOT_DIR / FONT_PATH).resolve()

MEMORY_THRESHOLD = float(getattr(cfg, "MEMORY_THRESHOLD", 70.0) or 70.0)
DAILY_PHOTO_QUANTITY = int(getattr(cfg, "DAILY_PHOTO_QUANTITY", 5) or 5)

# 墨水屏尺寸（横屏 800×480，和 E6 驱动保持一致）
EPD_WIDTH  = 800
EPD_HEIGHT = 480

# 底部文字区域高度（横屏下照片占 390px，文案占 90px）
TEXT_AREA_HEIGHT = 90


# ========== DB 与 EXIF 处理 ==========

def extract_date_from_exif(exif_json: Optional[str]) -> str:
    """
    从 EXIF JSON 中提取拍摄日期，返回 YYYY-MM-DD 格式，失败则返回空字符串。
    逻辑与 review_web.py 中保持一致。
    """
    if not exif_json:
        return ""
    try:
        data = json.loads(exif_json)
    except Exception:
        return ""
    # 兼容两种字段名：cloud_analyze.py 写 "date"，部分旧数据用 "datetime"
    dt_str = data.get("datetime") or data.get("date")
    if not dt_str:
        return ""
    try:
        date_part = str(dt_str).split()[0]
        parts = date_part.replace(":", "-").split("-")
        if len(parts) >= 3:
            return f"{parts[0]}-{parts[1]}-{parts[2]}"
    except Exception:
        return ""
    return ""


def load_sim_rows() -> List[Dict[str, Any]]:
    """
    加载 InkTime 用的核心字段：
    - path: 照片路径
    - exif_json: 用于解析日期 / GPS
    - side_caption: 文案
    - memory_score: 回忆度
    - exif_gps_lat / exif_gps_lon / exif_city: 地点信息（纯本地，不上网）
    """
    if not DB_PATH.exists():
        raise SystemExit(f"找不到数据库文件: {DB_PATH}")

    conn = sqlite3.connect(DB_PATH)
    c = conn.cursor()

    rows = c.execute(
        """
        SELECT path,
               exif_json,
               side_caption,
               memory_score,
               exif_gps_lat,
               exif_gps_lon,
               exif_city
        FROM photo_scores
        WHERE exif_json IS NOT NULL
        """
    ).fetchall()
    conn.close()

    items: List[Dict[str, Any]] = []
    for path, exif_json, side_caption, memory_score, gps_lat, gps_lon, exif_city in rows:
        date_str = extract_date_from_exif(exif_json)
        if not date_str:
            continue
        # 再次兜底过滤 Screenshot 等
        if "screenshot" in str(path).lower():
            continue

        try:
            y, m, d = map(int, date_str.split("-"))
        except Exception:
            continue
        md = f"{m:02d}-{d:02d}"

        item = {
            "path": str(path),
            "date": date_str,  # YYYY-MM-DD
            "md": md,          # MM-DD
            "side": side_caption or "",
            "memory": float(memory_score) if memory_score is not None else -1.0,
            "lat": gps_lat,
            "lon": gps_lon,
            "city": exif_city or "",
        }
        items.append(item)

    return items


# ========== "历史上的今天"选片 ==========

def md_to_day_of_year(md: str) -> Optional[int]:
    """把 'MM-DD' 转成非闰年的第几天（1~365）。"""
    try:
        m, d = map(int, md.split("-"))
        days_before = [0, 0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334]
        if m < 1 or m > 12:
            return None
        return days_before[m] + d
    except Exception:
        return None


def day_of_year_to_md(day: int) -> str:
    # 选一个非闰年（2001/2005 随便），只依赖 day-of-year。
    base = dt.date(2001, 1, 1) + dt.timedelta(days=day - 1)
    return f"{base.month:02d}-{base.day:02d}"


def choose_photo_for_today(items: List[Dict[str, Any]], today: dt.date) -> Tuple[Dict[str, Any], Dict[str, Any]]:
    """
    选片规则（按月日）：
    - 以 today 的月日为目标，例如 12 月 2 日 -> "12-02"
    - 在所有年份该月日的照片中，找 memory > MEMORY_THRESHOLD 的候选，随机选一张
    - 如果该月日没有任何 > 阈值的，则往前一天（月日）继续找（12-01, 11-30, ...），最多回溯 365 天
    - 如果整个 365 天都没有任何 > 阈值的照片，则在全局中选 memory 最大的一张作为兜底
    """

    if not items:
        raise RuntimeError("没有任何可用照片")

    # 按 md 分组
    by_md: Dict[str, List[Dict[str, Any]]] = {}
    for it in items:
        md = it["md"]
        by_md.setdefault(md, []).append(it)

    # 每组内按 memory 从高到低排序
    for arr in by_md.values():
        arr.sort(key=lambda x: x.get("memory", -1.0), reverse=True)

    target_md = f"{today.month:02d}-{today.day:02d}"
    target_doy = md_to_day_of_year(target_md)
    if target_doy is None:
        raise RuntimeError(f"无法解析今天的月日: {target_md}")

    import random

    for offset in range(0, 365):
        doy = target_doy - offset
        if doy <= 0:
            doy += 365
        md = day_of_year_to_md(doy)

        arr = by_md.get(md, [])
        if not arr:
            continue
        candidates = [p for p in arr if p.get("memory", -1.0) > MEMORY_THRESHOLD]
        if not candidates:
            continue

        chosen = random.choice(candidates)
        info = {
            "target_md": target_md,
            "used_md": md,
            "day_offset": -offset,
            "candidate_count": len(candidates),
            "total_count_md": len(arr),
            "threshold": MEMORY_THRESHOLD,
            "fallback_global_max": False,
        }
        return chosen, info

    global_best = max(items, key=lambda x: x.get("memory", -1.0))
    info = {
        "target_md": target_md,
        "used_md": global_best["md"],
        "day_offset": None,
        "candidate_count": 1,
        "total_count_md": len(by_md.get(global_best["md"], [])),
        "threshold": MEMORY_THRESHOLD,
        "fallback_global_max": True,
    }
    return global_best, info

def choose_photos_for_today(items: List[Dict[str, Any]], today: dt.date, count: int = 5) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
    """
    选片规则（多张版，按月日）：
    - 以 today 的月日为目标，例如 12 月 2 日 -> "12-02"
    - 在所有年份该月日的照片中，找 memory > MEMORY_THRESHOLD 的候选，尽量随机选 count 张
    - 如果该月日没有任何 > 阈值的，则往前一天（月日）继续找（12-01, 11-30, ...），最多回溯 365 天
    - 如果整个 365 天都没有任何 > 阈值的照片，则在全局中选回忆度最高的若干张作为兜底
    """
    if not items:
        raise RuntimeError("没有任何可用照片")

    # 按 md 分组
    by_md: Dict[str, List[Dict[str, Any]]] = {}
    for it in items:
        md = it["md"]
        by_md.setdefault(md, []).append(it)

    # 每组内按 memory 从高到低排序
    for arr in by_md.values():
        arr.sort(key=lambda x: x.get("memory", -1.0), reverse=True)

    target_md = f"{today.month:02d}-{today.day:02d}"
    target_doy = md_to_day_of_year(target_md)
    if target_doy is None:
        raise RuntimeError(f"无法解析今天的月日: {target_md}")

    import random

    for offset in range(0, 365):
        doy = target_doy - offset
        if doy <= 0:
            doy += 365
        md = day_of_year_to_md(doy)

        arr = by_md.get(md, [])
        if not arr:
            continue
        candidates = [p for p in arr if p.get("memory", -1.0) > MEMORY_THRESHOLD]
        if not candidates:
            continue

        # 随机选不重复的多张
        if len(candidates) >= count:
            chosen_list = random.sample(candidates, count)
        else:
            # 候选不足 count 张，用该日剩余的高分照片补齐
            chosen_list = list(candidates)
            for extra in arr:
                if extra in chosen_list:
                    continue
                chosen_list.append(extra)
                if len(chosen_list) >= count:
                    break

        info = {
            "target_md": target_md,
            "used_md": md,
            "day_offset": -offset,
            "candidate_count": len(candidates),
            "total_count_md": len(arr),
            "threshold": MEMORY_THRESHOLD,
            "fallback_global_max": False,
        }
        return chosen_list, info

    # 兜底：全局回忆度最高的若干张
    sorted_all = sorted(items, key=lambda x: x.get("memory", -1.0), reverse=True)
    chosen_list = sorted_all[:count]
    info = {
        "target_md": target_md,
        "used_md": chosen_list[0]["md"] if chosen_list else "",
        "day_offset": None,
        "candidate_count": len(chosen_list),
        "total_count_md": len(items),
        "threshold": MEMORY_THRESHOLD,
        "fallback_global_max": True,
    }
    return chosen_list, info
# ========== 绘制 + 抖动 ==========

# 四色墨水屏调色板（RGB）
PALETTE = [
    (0, 0, 0),         # 0 = 黑
    (255, 255, 255),   # 1 = 白
    (200, 0, 0),       # 2 = 红
    (220, 180, 0),     # 3 = 黄
]


def nearest_palette_color(r: float, g: float, b: float) -> Tuple[int, int, int, int]:
    """
    返回 (idx, pr, pg, pb)，idx 为 PALETTE 中最近颜色的索引。
    """
    best_idx = 0
    best_dist = float("inf")
    for i, (pr, pg, pb) in enumerate(PALETTE):
        dr = r - pr
        dg = g - pg
        db = b - pb
        dist = dr * dr + dg * dg + db * db
        if dist < best_dist:
            best_dist = dist
            best_idx = i
    pr, pg, pb = PALETTE[best_idx]
    return best_idx, pr, pg, pb


def wrap_text_chinese(draw: ImageDraw.ImageDraw,
                      text: str,
                      font: ImageFont.FreeTypeFont,
                      max_width: int,
                      max_lines: int) -> List[str]:
    """
    简单中文按字符宽度折行。
    """
    if not text:
        return []
    lines: List[str] = []
    line = ""
    for ch in text:
        test = line + ch
        w = draw.textlength(test, font=font)
        if w <= max_width:
            line = test
        else:
            if line:
                lines.append(line)
            line = ch
            if len(lines) >= max_lines:
                break
    if line and len(lines) < max_lines:
        lines.append(line)
    return lines


def format_date_display(date_str: str) -> str:
    """
    "YYYY-MM-DD" -> "YYYY.M.D"
    """
    if not date_str:
        return ""
    parts = date_str.split("-")
    if len(parts) < 3:
        return date_str
    y = parts[0]
    try:
        m = str(int(parts[1]))
        d = str(int(parts[2]))
    except Exception:
        return date_str
    return f"{y}.{m}.{d}"


def format_location(lat, lon, city: str) -> str:
    """
    地点字符串：
    - 有 city 用 city
    - 否则如果有 lat/lon，用 "lat, lon"（5 位小数）
    - 否则空字符串（不写"未知地点"）
    """
    if city and str(city).strip():
        return str(city).strip()
    if lat is None or lon is None:
        return ""
    try:
        return f"{float(lat):.5f}, {float(lon):.5f}"
    except Exception:
        return ""


def render_image(item: Dict[str, Any]) -> Image.Image:
    """
    根据选中的 item 渲染一张 800×480 横屏 RGB 图像：
    - 上方照片区域：800 × 390，contain 模式居中
    - 下方文案区域：800 × 90，文案（最多两行）+ 日期 + 地点
    直接输出 800×480 横屏，和 E6 驱动一致。
    """
    canvas = Image.new("RGB", (EPD_WIDTH, EPD_HEIGHT), (255, 255, 255))
    draw = ImageDraw.Draw(canvas)

    # ---------- 加载原图并按 EXIF 方向纠正 ----------
    img_path = Path(item["path"])
    if not img_path.exists():
        raise RuntimeError(f"图片不存在: {img_path}")
    img = Image.open(img_path)
    img = ImageOps.exif_transpose(img).convert("RGB")

    img_w, img_h = img.size
    if img_w == 0 or img_h == 0:
        raise RuntimeError(f"图片尺寸非法: {img.size}")

    # ---------- 照片区域（智能填充 + 完整显示） ----------
    img_area_w = EPD_WIDTH                          # 400
    img_area_h = EPD_HEIGHT - TEXT_AREA_HEIGHT      # 500

    # 照片区域统一填纯白背景，避免 contain 留白经抖动后产生纹理
    ImageDraw.Draw(canvas).rectangle([0, 0, img_area_w, img_area_h], fill=(255, 255, 255))

    # "contain"：缩放到完全放入区域内，长边占满，短边居中
    scale = min(img_area_w / img_w, img_area_h / img_h)
    draw_w = int(img_w * scale)
    draw_h = int(img_h * scale)

    img_resized = img.resize((draw_w, draw_h), Image.LANCZOS)

    # 居中放置
    paste_x = (img_area_w - draw_w) // 2
    paste_y = (img_area_h - draw_h) // 2
    canvas.paste(img_resized, (paste_x, paste_y))

    # ---------- 底部文字区域 ----------
    padding_x = 24
    text_area_top = EPD_HEIGHT - TEXT_AREA_HEIGHT + 10  # 510
    text_width = EPD_WIDTH - 2 * padding_x              # 352

    try:
        font_big = ImageFont.truetype(str(FONT_PATH), 24)   # 文案（加大到24px）
        font_small = ImageFont.truetype(str(FONT_PATH), 18)  # 日期/地点（缩小留更多空间）
    except Exception:
        font_big = ImageFont.load_default()
        font_small = ImageFont.load_default()

    side_text = item.get("side") or ""

    # 文案：最多两行，从 text_area_top 开始
    y = text_area_top
    if side_text:
        lines = wrap_text_chinese(draw, side_text, font_big, text_width, max_lines=2)
        for line in lines:
            # 关键：用 mode="1" 无抗锯齿渲染到临时图像，再转RGB粘贴回主画布
            # 这样文字笔画完整，不会被阈值量化打断
            line_img = Image.new("1", (text_width, 30), 1)  # 白底1bit
            line_draw = ImageDraw.Draw(line_img)
            line_draw.text((0, 0), line, font=font_big, fill=0)  # 黑色文字
            line_rgb = line_img.convert("RGB")  # 转为RGB
            canvas.paste(line_rgb, (padding_x, y))
            y += 28  # 行高加大

    # 日期 + 地点：固定在底部区域内的第二行（用1bit渲染避免缺口）
    date_display = format_date_display(item["date"])
    loc_display = format_location(item.get("lat"), item.get("lon"), item.get("city") or "")

    second_line_y = text_area_top + 56

    # 日期+地点一起渲染到1bit图，再转RGB粘贴
    bottom_img = Image.new("1", (text_width, 24), 1)
    bottom_draw = ImageDraw.Draw(bottom_img)
    bottom_draw.text((0, 0), date_display, font=font_small, fill=0)
    loc_w = bottom_draw.textlength(loc_display, font=font_small)
    loc_x = int(text_width - loc_w)
    if loc_x < 0:
        loc_x = 0
    bottom_draw.text((loc_x, 0), loc_display, font=font_small, fill=0)
    canvas.paste(bottom_img.convert("RGB"), (padding_x, second_line_y))

    return canvas

# def apply_four_color_dither(img: Image.Image) -> Image.Image:
#     """
#     对图像做 Floyd–Steinberg 抖动，量化到四种颜色（黑/白/红/黄）。
#     """
#     img = img.convert("RGB")
#     w, h = img.size
#     pixels = img.load()

#     err_r = [0.0] * w
#     err_g = [0.0] * w
#     err_b = [0.0] * w
#     next_err_r = [0.0] * w
#     next_err_g = [0.0] * w
#     next_err_b = [0.0] * w

#     for y in range(h):
#         for x in range(w):
#             r, g, b = pixels[x, y]
#             r = max(0.0, min(255.0, r + err_r[x]))
#             g = max(0.0, min(255.0, g + err_g[x]))
#             b = max(0.0, min(255.0, b + err_b[x]))

#             idx, pr, pg, pb = nearest_palette_color(r, g, b)

#             # 写回量化后的颜色
#             pixels[x, y] = (pr, pg, pb)

#             # 误差
#             er = r - pr
#             eg = g - pg
#             eb = b - pb

#             # Floyd–Steinberg:
#             #        *   7/16
#             #   3/16 5/16 1/16
#             if x + 1 < w:
#                 err_r[x + 1] += er * (7.0 / 16.0)
#                 err_g[x + 1] += eg * (7.0 / 16.0)
#                 err_b[x + 1] += eb * (7.0 / 16.0)
#             if y + 1 < h:
#                 if x > 0:
#                     next_err_r[x - 1] += er * (3.0 / 16.0)
#                     next_err_g[x - 1] += eg * (3.0 / 16.0)
#                     next_err_b[x - 1] += eb * (3.0 / 16.0)
#                 next_err_r[x] += er * (5.0 / 16.0)
#                 next_err_g[x] += eg * (5.0 / 16.0)
#                 next_err_b[x] += eb * (5.0 / 16.0)
#                 if x + 1 < w:
#                     next_err_r[x + 1] += er * (1.0 / 16.0)
#                     next_err_g[x + 1] += eg * (1.0 / 16.0)
#                     next_err_b[x + 1] += eb * (1.0 / 16.0)

#         if y + 1 < h:
#             # 把 next_err_* 移到当前行，并清零 next_err_*
#             for i in range(w):
#                 err_r[i] = next_err_r[i]
#                 err_g[i] = next_err_g[i]
#                 err_b[i] = next_err_b[i]
#                 next_err_r[i] = 0.0
#                 next_err_g[i] = 0.0
#                 next_err_b[i] = 0.0

#     return img
def _nearest_epd_color(r, g, b):
    """返回最近的 EPD E6 6色调色板索引及其 RGB（校准后颜色）"""
    EPD_PALETTE = [
        (0,     0,     0,     0),   # 0: Black（实际偏深灰）
        (245,   245,   245,   1),   # 1: White（实际偏暖白）
        (255,   230,   0,     2),   # 2: Yellow（实际偏金黄）
        (220,   30,    30,    3),   # 3: Red（实际偏暗红）
        (30,    60,    200,   4),   # 4: Blue（实际偏蓝紫）
        (20,    150,   40,    5),   # 5: Green（实际偏草绿）
    ]
    best_idx, best_pr, best_pg, best_pb = 0, 0, 0, 0
    best_dist = float('inf')
    for pr, pg, pb, idx in EPD_PALETTE:
        dist = (r - pr) ** 2 + (g - pg) ** 2 + (b - pb) ** 2
        if dist < best_dist:
            best_dist = dist
            best_idx, best_pr, best_pg, best_pb = idx, pr, pg, pb
    return best_idx, best_pr, best_pg, best_pb


def apply_seven_color_dither(img, text_area_top: int = 390):
    """
    针对 E6 6 色彩色墨水屏优化的 Floyd-Steinberg 抖动算法。

    优化点：
    - 更强的图像增强（对比度1.4、饱和度1.5、锐化），补偿墨水屏颜色范围窄
    - Floyd-Steinberg 误差扩散，过渡更自然
    - 校准后的调色板，匹配 E6 实际墨水颜色

    text_area_top: 文字区域起始 y 坐标，直接量化为纯黑白。
    """
    from PIL import ImageEnhance, ImageFilter
    import numpy as np

    img = img.convert('RGB')
    w, h = img.size

    # --- 图像增强（仅对照片区域）---
    if text_area_top > 0 and text_area_top < h:
        photo_region = img.crop((0, 0, w, text_area_top))
        # 更强的增强：对比度1.4、饱和度1.5、锐化
        photo_region = ImageEnhance.Contrast(photo_region).enhance(1.4)
        photo_region = ImageEnhance.Brightness(photo_region).enhance(1.05)
        photo_region = ImageEnhance.Color(photo_region).enhance(1.5)
        photo_region = photo_region.filter(ImageFilter.UnsharpMask(radius=2, percent=80, threshold=2))
        img.paste(photo_region, (0, 0))

    # --- Floyd-Steinberg 抖动 + 文字区域纯黑白量化 ---
    pixels = np.array(img, dtype=np.float32)
    out_idx = np.zeros((h, w), dtype=np.uint8)

    # 误差缓冲
    err_r = np.zeros((w,), dtype=np.float32)
    err_g = np.zeros((w,), dtype=np.float32)
    err_b = np.zeros((w,), dtype=np.float32)

    for y in range(h):
        next_err_r = np.zeros((w,), dtype=np.float32)
        next_err_g = np.zeros((w,), dtype=np.float32)
        next_err_b = np.zeros((w,), dtype=np.float32)

        for x in range(w):
            r = max(0.0, min(255.0, pixels[y, x, 0] + err_r[x]))
            g = max(0.0, min(255.0, pixels[y, x, 1] + err_g[x]))
            b = max(0.0, min(255.0, pixels[y, x, 2] + err_b[x]))

            # 文字区域：直接量化为纯黑白
            if y >= text_area_top:
                brightness = 0.299 * r + 0.587 * g + 0.114 * b
                out_idx[y, x] = 1 if brightness >= 128 else 0
                continue

            # 照片区域：Floyd-Steinberg 抖动
            idx, pr, pg, pb = _nearest_epd_color(r, g, b)
            out_idx[y, x] = idx

            # 量化误差
            er = r - pr
            eg = g - pg
            eb = b - pb

            # Floyd-Steinberg:     *   7/16
            #                3/16 5/16 1/16
            if x + 1 < w:
                err_r[x + 1] += er * (7.0 / 16.0)
                err_g[x + 1] += eg * (7.0 / 16.0)
                err_b[x + 1] += eb * (7.0 / 16.0)
            if y + 1 < h:
                if x > 0:
                    next_err_r[x - 1] += er * (3.0 / 16.0)
                    next_err_g[x - 1] += eg * (3.0 / 16.0)
                    next_err_b[x - 1] += eb * (3.0 / 16.0)
                next_err_r[x] += er * (5.0 / 16.0)
                next_err_g[x] += eg * (5.0 / 16.0)
                next_err_b[x] += eb * (5.0 / 16.0)
                if x + 1 < w:
                    next_err_r[x + 1] += er * (1.0 / 16.0)
                    next_err_g[x + 1] += eg * (1.0 / 16.0)
                    next_err_b[x + 1] += eb * (1.0 / 16.0)

        err_r = next_err_r
        err_g = next_err_g
        err_b = next_err_b

    # 把索引图包装成 Pillow P 模式图
    palette_data = [
        0, 0, 0,        # 0: Black
        255, 255, 255,  # 1: White
        255, 255, 0,    # 2: Yellow
        255, 0, 0,      # 3: Red
        0, 0, 255,      # 4: Blue
        0, 128, 0,      # 5: Green
    ]
    palette_data.extend([0] * (768 - len(palette_data)))
    result = Image.fromarray(out_idx, mode='P')
    result.putpalette(palette_data)
    return result

# def image_to_palette_bin(img: Image.Image) -> bytes:
#     """
#     把已经量化到 PALETTE 的图像转换成 BIN：
#     - 行优先，从上到下，从左到右
#     - 每像素 1 字节：0=黑,1=白,2=红,3=黄
#     """
#     img = img.convert("RGB")
#     if img.size != (CANVAS_WIDTH, CANVAS_HEIGHT):
#         raise RuntimeError(f"图像尺寸错误：{img.size}，应为 {(CANVAS_WIDTH, CANVAS_HEIGHT)}")

#     data = bytearray(CANVAS_WIDTH * CANVAS_HEIGHT)
#     idx_map = {c: i for i, c in enumerate(PALETTE)}  # (r,g,b) -> index

#     for y in range(CANVAS_HEIGHT):
#         for x in range(CANVAS_WIDTH):
#             r, g, b = img.getpixel((x, y))
#             key = (int(r), int(g), int(b))
#             idx = idx_map.get(key)
#             if idx is None:
#                 idx, _, _, _ = nearest_palette_color(r, g, b)
#             data[y * CANVAS_WIDTH + x] = idx

#     return bytes(data)
def image_to_palette_bin(img):
    """
    将量化后的图像转换为 4-bit 打包的 BIN 格式。
    Python 调色板索引 → C 驱动期望的色值 remap：
      Python: 0=黑 1=白 2=黄 3=红 4=蓝 5=绿
      C驱动: 0=黑 1=白 2=黄 3=红 5=蓝 6=绿
    输出 BIN 大小 = 800×480÷2 = 192000 字节。
    """
    pixels = list(img.tobytes())

    # Python 调色板索引 → C 驱动色值
    # 位置:    0  1  2  3  4  5
    # Python:  黑 白 黄 红 蓝 绿
    # C期望:   0  1  2  3  5  6
    remap = [0, 1, 2, 3, 5, 6]

    packed_bytes = []
    for i in range(0, len(pixels), 2):
        p1 = remap[pixels[i] & 0x0F]
        p2 = remap[pixels[i + 1] & 0x0F] if (i + 1) < len(pixels) else 0x01

        combined_byte = (p1 << 4) | p2  # 低4位=第一像素，高4位=第二像素（E6驱动要求）
               #p1
        packed_bytes.append(combined_byte)

    return bytes(packed_bytes)

def write_h_array(bin_path: Path, h_path: Path, array_name: str = "daily_bin"):
    """
    把 BIN 转成 C 数组头文件 latest.h：
    const unsigned int daily_bin_size = ...;
    const uint8_t daily_bin[] = { 0x00, 0x01, ... };
    """
    data = bin_path.read_bytes()
    with open(h_path, "w", encoding="utf-8") as f:
        f.write("// Auto-generated from render_daily_photo.py\n")
        f.write(f"// Size = {len(data)} bytes (800x480, 4-bit packed)\n\n")
        f.write(f"const unsigned int {array_name}_size = {len(data)};\n")
        f.write(f"const uint8_t {array_name}[] = {{\n    ")

        for i, b in enumerate(data):
            f.write(f"0x{b:02X}, ")
            if (i + 1) % 16 == 0:
                f.write("\n    ")

        f.write("\n};\n")


# ========== 主流程 ==========

def main():
    import shutil

    print("[INFO] 正在从数据库加载照片...")
    items = load_sim_rows()
    print(f"[INFO] 共加载 {len(items)} 张可用照片")

    if not items:
        raise SystemExit("❌ 没有任何可用照片，请先运行一次 cloud_analyze.py")

    # === 正式选片逻辑 ===
    photos, info = choose_photos_for_today(items, TODAY, count=DAILY_PHOTO_QUANTITY)

    print(f"[INFO] 目标日期: {info['target_md']}")
    print(f"[INFO] 实际匹配: {info['used_md']}（偏移 {info['day_offset']} 天）")
    print(f"[INFO] 候选数量: {info['candidate_count']}，该日总数: {info['total_count_md']}")
    if info.get("fallback_global_max"):
        print("[WARN] 未找到符合条件的照片，已使用全局最高回忆度兜底")

    # 对今天选出的多张照片逐一渲染
    for idx, chosen in enumerate(photos):
        print(f"\n[INFO] 第 {idx} 张选中照片:", chosen["path"])
        print("[INFO] 拍摄日期:", chosen["date"])
        print("[INFO] 回忆度:", chosen["memory"])

        # Step 1: 渲染成 800×480 横屏图（上方照片 + 下方文案/日期/地点）
        img_rendered = render_image(chosen)
        print(f"[INFO] 渲染尺寸: {img_rendered.size[0]}×{img_rendered.size[1]}（横屏直接输出）")

        # Step 2: 抖动成 E6 6色墨水屏风格（文字区域跳过抖动，直接纯黑白）
        text_area_top = EPD_HEIGHT - TEXT_AREA_HEIGHT + 10  # 400，与 render_image 一致
        img_dithered = apply_seven_color_dither(img_rendered, text_area_top=text_area_top)

        # Step 3: 保存预览 PNG
        preview_path = BIN_OUTPUT_DIR / f"preview_{idx}.png"
        img_dithered.save(preview_path)
        print(f"[OK] 已保存预览 PNG: {preview_path}")

        # Step 4: 转 BIN（4-bit packed，800×480 = 192,000 字节）
        bin_data = image_to_palette_bin(img_dithered)
        bin_path = BIN_OUTPUT_DIR / f"photo_{idx}.bin"
        with open(bin_path, "wb") as f:
            f.write(bin_data)
        print(f"[OK] 已生成 BIN: {bin_path}（大小 {len(bin_data)} 字节）")

        # Step 5: 生成 C 头文件数组
        h_path = BIN_OUTPUT_DIR / f"photo_{idx}.h"
        array_name = f"daily_bin_{idx}"
        write_h_array(bin_path, h_path, array_name=array_name)
        print(f"[OK] 已生成头文件数组: {h_path}")

    # 为兼容旧流程，额外生成 latest.* 指向第 0 张
    first_bin = BIN_OUTPUT_DIR / "photo_0.bin"
    first_h = BIN_OUTPUT_DIR / "photo_0.h"
    first_preview = BIN_OUTPUT_DIR / "preview_0.png"
    latest_bin = BIN_OUTPUT_DIR / "latest.bin"
    latest_h = BIN_OUTPUT_DIR / "latest.h"
    latest_preview = BIN_OUTPUT_DIR / "preview.png"

    if first_bin.exists():
        shutil.copyfile(first_bin, latest_bin)
        print(f"\n[OK] 已更新 latest.bin -> {first_bin.name}")
    if first_h.exists():
        shutil.copyfile(first_h, latest_h)
        print(f"[OK] 已更新 latest.h -> {first_h.name}")
    if first_preview.exists():
        shutil.copyfile(first_preview, latest_preview)
        print(f"[OK] 已更新 preview.png -> {first_preview.name}")

    print(f"\n[完成] 共渲染 {len(photos)} 张照片，输出目录: {BIN_OUTPUT_DIR}")


if __name__ == "__main__":
    main()