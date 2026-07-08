#!/usr/bin/env python3
# -*- coding: utf-8 -*-

"""
AI 图片生成 + 墨水屏渲染模块

功能：
- 调用阿里云通义万相 (wanx-v1) 生成图片
- 复用 render_daily_photo.py 的抖动 + BIN 流程
- 输出可直接烧录到 WS63 的 .bin / .h 文件

支持三种模式：
1. 语音作画：用户输入文字描述 → AI 生成图片 → 墨水屏显示
2. 情绪陪伴：AI 分析情绪 → 生成治愈系图片 + 安慰文案 → 墨水屏显示
3. 环境壁纸：根据时间/天气 → 生成氛围壁纸 → 墨水屏显示
"""

from __future__ import annotations

import os
import sys
import json
import time
import base64
import requests
from pathlib import Path
from typing import Optional, Dict, Any, Tuple
from http import HTTPStatus

# === 路径配置 ===
ROOT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT_DIR))

import config as cfg

# === API 配置 ===
# 复用 cloud_analyze.py 的 API Key
API_KEY = getattr(cfg, "YOUR_ALICLOUD_API_KEY", None) or "sk-0a493bfbb2dc4912bc95b04f224c7f6d"

# 通义万相 API
IMAGE_API_URL = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text2image/image-synthesis"
TASK_QUERY_URL = "https://dashscope.aliyuncs.com/api/v1/tasks/{task_id}"

# LLM API（用于情绪分析、故事生成、提示词优化）
# 纯文本对话用 text-generation endpoint，比 multimodal-generation 更适合纯文本推理
LLM_API_URL = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation"
LLM_MODEL = "qwen-max"

# 天气 API（环境壁纸用）
WEATHER_API_URL = "https://restapi.amap.com/v3/weather/weatherInfo"

# 输出目录
BIN_OUTPUT_DIR = Path(str(getattr(cfg, "BIN_OUTPUT_DIR", "output/inktime") or "output/inktime")).expanduser()
if not BIN_OUTPUT_DIR.is_absolute():
    BIN_OUTPUT_DIR = (ROOT_DIR / BIN_OUTPUT_DIR).resolve()

# 墨水屏尺寸（7.3寸 E6 横屏 800×480）
EPD_WIDTH = 800
EPD_HEIGHT = 480
TEXT_AREA_HEIGHT = 90


# ========== 1. 图片生成（通义万相） ==========

def generate_image(
    prompt: str,
    negative_prompt: str = "",
    style: str = "<auto>",
    size: str = "1280*720",  # 接近横屏 16:9 比例，适合 800×480 墨水屏裁剪
    n: int = 1,
    seed: Optional[int] = None,
    timeout: int = 300,  # 图片生成可能需要排队，默认等 5 分钟
) -> list:
    """
    调用阿里云通义万相生成图片。

    Args:
        prompt: 正向提示词（≤800字符）
        negative_prompt: 反向提示词（≤500字符）
        style: 风格，如 <photography>, <watercolor>, <chinese painting>, <auto>
        size: 分辨率，如 1024*1024, 720*1280, 768*1152, 1280*720
        n: 生成数量 1-4
        seed: 随机种子（可选，用于复现）
        timeout: 最长等待时间（秒）

    Returns:
        list[dict]: [{"url": "https://...", "local_path": "/path/to/save"}]
    """
    headers = {
        "Authorization": f"Bearer {API_KEY}",
        "Content-Type": "application/json",
        "X-DashScope-Async": "enable",  # HTTP 调用必须异步
    }

    payload: Dict[str, Any] = {
        "model": "wanx-v1",
        "input": {
            "prompt": prompt,
        },
        "parameters": {
            "style": style,
            "size": size,
            "n": n,
        },
    }

    if negative_prompt:
        payload["input"]["negative_prompt"] = negative_prompt
    if seed is not None:
        payload["parameters"]["seed"] = seed

    print(f"[AI] 提交图片生成任务...")
    print(f"[AI] 提示词: {prompt[:100]}{'...' if len(prompt) > 100 else ''}")
    print(f"[AI] 风格: {style}, 尺寸: {size}")

    # Step 1: 创建异步任务
    try:
        res = requests.post(IMAGE_API_URL, headers=headers, json=payload, timeout=30)
        res.raise_for_status()
        result = res.json()

        if result.get("output", {}).get("task_id"):
            task_id = result["output"]["task_id"]
        elif result.get("output", {}).get("task_status") == "FAILED":
            raise RuntimeError(f"任务创建失败: {result.get('message', '未知错误')}")
        else:
            # 有些情况直接返回结果（不太常见）
            task_id = result.get("output", {}).get("task_id")
            if not task_id:
                raise RuntimeError(f"未获取到 task_id: {json.dumps(result, ensure_ascii=False)[:200]}")

    except requests.exceptions.RequestException as e:
        raise RuntimeError(f"API 请求失败: {e}")

    print(f"[AI] 任务 ID: {task_id}，等待生成...")

    # Step 2: 轮询查询结果
    start_time = time.time()
    poll_interval = 3  # 每 3 秒查一次

    while time.time() - start_time < timeout:
        try:
            query_res = requests.get(
                TASK_QUERY_URL.format(task_id=task_id),
                headers={"Authorization": f"Bearer {API_KEY}"},
                timeout=10,
            )
            query_res.raise_for_status()
            task_result = query_res.json()
            status = task_result.get("output", {}).get("task_status", "UNKNOWN")

            if status == "SUCCEEDED":
                results = task_result["output"]["results"]
                print(f"[AI] 图片生成成功！共 {len(results)} 张")
                return results
            elif status == "FAILED":
                code = task_result.get("output", {}).get("code", "")
                msg = task_result.get("output", {}).get("message", "")
                raise RuntimeError(f"图片生成失败: {code} - {msg}")
            elif status in ("PENDING", "RUNNING"):
                elapsed = int(time.time() - start_time)
                print(f"[AI] 生成中... ({elapsed}s, 状态: {status})")
                time.sleep(poll_interval)
            else:
                print(f"[AI] 未知状态: {status}")
                time.sleep(poll_interval)

        except requests.exceptions.RequestException as e:
            print(f"[AI] 查询失败: {e}, 重试中...")
            time.sleep(poll_interval)

    raise TimeoutError(f"图片生成超时（{timeout}秒）")


def download_image(url: str, save_path: Path) -> Path:
    """下载生成的图片到本地"""
    print(f"[AI] 下载图片: {url[:60]}...")
    res = requests.get(url, timeout=30)
    res.raise_for_status()
    save_path.write_bytes(res.content)
    print(f"[AI] 已保存: {save_path} ({len(res.content)//1024}KB)")
    return save_path


# ========== 2. LLM 推理（情绪分析 / 提示词优化 / 故事生成） ==========

def call_llm(prompt: str, system_prompt: str = "") -> str:
    """
    调用阿里云 qwen-max 进行文本推理。

    Args:
        prompt: 用户提示词
        system_prompt: 系统提示词（可选）

    Returns:
        str: LLM 返回的文本
    """
    headers = {
        "Authorization": f"Bearer {API_KEY}",
        "Content-Type": "application/json",
    }

    messages = []
    if system_prompt:
        messages.append({"role": "system", "content": system_prompt})
    messages.append({"role": "user", "content": prompt})

    payload = {
        "model": LLM_MODEL,
        "input": {"messages": messages},
        "parameters": {
            "result_format": "message",
        },
    }

    try:
        res = requests.post(LLM_API_URL, headers=headers, json=payload, timeout=30)
        res.raise_for_status()
        result = res.json()
        text = result["output"]["choices"][0]["message"]["content"]
        # 清理可能的 markdown 代码块
        if text.startswith("```"):
            text = text.split("\n", 1)[1].rsplit("```", 1)[0].strip()
        return text.strip()
    except KeyError as e:
        raise RuntimeError(f"LLM 响应格式异常: {e}, body={res.text[:300]}")
    except Exception as e:
        raise RuntimeError(f"LLM 调用失败: {e}")


# ========== 3. 三种功能模式 ==========

def mode_voice_painting(
    user_prompt: str,
    style: str = "<photography>",
    caption: str = "",
    location: str = "",
) -> Tuple[Path, Dict[str, Any]]:
    """
    模式 1：语音作画

    用户输入文字描述 → 生成图片 → 渲染到墨水屏。
    可选：附带文案和地点，渲染在底部文字区域。

    Args:
        user_prompt: 用户的文字描述（如"画一片星空"）
        style: 图片风格
        caption: 可选文案（如"为你画了一片治愈的星空"）
        location: 可选地点

    Returns:
        (bin_path, info_dict): BIN 文件路径和生成信息
    """
    print(f"\n{'='*50}")
    print(f"[语音作画] 用户描述: {user_prompt}")
    print(f"{'='*50}")  

    # 优化提示词（让 LLM 把口语化描述转成高质量英文 prompt）
    try:
        optimize_prompt = f"""用户想要生成一张图片，请把以下描述优化为高质量的英文图片生成提示词。
要求：
1. 保留用户的核心意图
2. 添加构图、光影、细节描述
3. 适合竖屏 2:3 比例
4. 只输出优化后的英文提示词，不要输出其他内容

用户描述：{user_prompt}"""

        enhanced_prompt = call_llm(optimize_prompt)
        print(f"[AI] 优化后提示词: {enhanced_prompt[:200]}")
    except Exception as e:
        print(f"[WARN] 提示词优化失败，使用原文: {e}")
        enhanced_prompt = user_prompt

    # 生成图片
    results = generate_image(
        prompt=enhanced_prompt,
        style=style,
        size="1280*720",
        n=1,
    )

    # 自动生成文案（如果用户没传 --caption）
    if not caption:
        try:
            caption_prompt = f"""你是一个普通人，看到这张图片后随口说的一句话。
不要写文案，不要写诗，就像发朋友圈时随手打的那句感叹。
要求：
1. 像人说话，不要像AI写文章
2. 可以是感叹、吐槽、回忆、联想，什么都行
3. 口语化，像跟朋友聊天，可以加逗号
4. 禁止出现：仿佛、宛如、治愈、温暖、美好、时光、岁月、世界、整个、悄悄、静静、淡淡
5. 禁止用比喻句（"像...一样"）

用户描述：{user_prompt}"""
            caption = call_llm(caption_prompt)
            print(f"[AI] 自动文案: {caption}")
        except Exception as e:
            print(f"[WARN] 文案生成失败: {e}")
            caption = user_prompt  # 用用户原文作为兜底

    # 下载图片
    BIN_OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    img_path = BIN_OUTPUT_DIR / f"aigc_{int(time.time())}.png"
    download_image(results[0]["url"], img_path)

    # 渲染到墨水屏
    bin_path = render_aigc_to_epd(
        img_path=img_path,
        caption=caption,
        location=location,
    )

    info = {
        "mode": "voice_painting",
        "user_prompt": user_prompt,
        "enhanced_prompt": enhanced_prompt,
        "image_url": results[0].get("url", ""),
        "image_path": str(img_path),
        "bin_path": str(bin_path),
    }
    return bin_path, info


def mode_emotion_companion(
    user_text: str,
    style: str = "<watercolor>",
    location: str = "",
) -> Tuple[Path, Dict[str, Any]]:
    """
    模式 2：情绪共鸣画师

    分析用户情绪 → 生成安慰文案 + 治愈系图片 → 渲染到墨水屏。

    Args:
        user_text: 用户说的话（如"今天被老板骂了，心里很烦"）
        style: 图片风格（默认水彩治愈系）
        location: 可选地点

    Returns:
        (bin_path, info_dict): BIN 文件路径和生成信息
    """
    print(f"\n{'='*50}")
    print(f"[情绪共鸣] 用户输入: {user_text}")
    print(f"{'='*50}")

    # LLM 分析情绪 + 生成安慰文案 + 图片提示词
    emotion_prompt = f"""请分析以下用户输入的情绪，并生成安慰文案和治愈系图片提示词。

用户输入：{user_text}

严格按以下 JSON 格式返回，不要输出其他内容：
{{
  "emotion": "情绪标签（sad/happy/anxious/lonely/tired等）",
  "comfort_text": "用一句温暖的话安慰用户（不超过20字）",
  "image_prompt": "对应的英文图片生成提示词，要求：治愈系、温暖、有安全感、竖屏构图"
}}"""

    try:
        response = call_llm(emotion_prompt)
        data = json.loads(response)
        emotion = data.get("emotion", "neutral")
        comfort_text = data.get("comfort_text", "")
        image_prompt = data.get("image_prompt", "a peaceful healing scene, warm light, gentle colors")
        print(f"[AI] 情绪分析: {emotion}")
        print(f"[AI] 安慰文案: {comfort_text}")
    except Exception as e:
        print(f"[WARN] 情绪分析失败: {e}")
        comfort_text = "没关系，一切都会好起来的。"
        image_prompt = "a peaceful starry night with warm glowing stars, healing watercolor style"

    # 生成治愈系图片
    results = generate_image(
        prompt=image_prompt,
        style=style,
        size="1280*720",
        n=1,
    )

    # 下载图片
    BIN_OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    img_path = BIN_OUTPUT_DIR / f"aigc_{int(time.time())}.png"
    download_image(results[0]["url"], img_path)

    # 渲染到墨水屏
    bin_path = render_aigc_to_epd(
        img_path=img_path,
        caption=comfort_text,
        location=location,
    )

    info = {
        "mode": "emotion_companion",
        "emotion": emotion,
        "comfort_text": comfort_text,
        "image_prompt": image_prompt,
        "image_url": results[0].get("url", ""),
        "image_path": str(img_path),
        "bin_path": str(bin_path),
    }
    return bin_path, info


def mode_env_wallpaper(
    city: str = "深圳",
    amap_key: str = "",
    style: str = "<chinese painting>",
) -> Tuple[Path, Dict[str, Any]]:
    """
    模式 3：环境感知壁纸

    根据当前时间和天气 → 生成匹配氛围的壁纸 → 渲染到墨水屏。

    Args:
        city: 城市名（默认深圳）
        amap_key: 高德天气 API Key（可选，没有则不查天气）
        style: 图片风格（默认中国画）

    Returns:
        (bin_path, info_dict): BIN 文件路径和生成信息
    """
    print(f"\n{'='*50}")
    print(f"[环境壁纸] 城市: {city}")
    print(f"{'='*50}")

    # 获取时间段
    from datetime import datetime
    hour = datetime.now().hour
    if 6 <= hour < 9:
        time_slot = "清晨"
    elif 9 <= hour < 12:
        time_slot = "上午"
    elif 12 <= hour < 14:
        time_slot = "正午"
    elif 14 <= hour < 17:
        time_slot = "下午"
    elif 17 <= hour < 19:
        time_slot = "傍晚"
    elif 19 <= hour < 22:
        time_slot = "夜晚"
    else:
        time_slot = "深夜"

    # 获取天气（如果有 API Key）
    weather = ""
    weather_suggestion = ""
    if amap_key:
        try:
            weather_data = get_weather(city, amap_key)
            weather = weather_data.get("weather", "")
            temp = weather_data.get("temperature", "")
            weather_suggestion = generate_weather_suggestion(weather, temp)
        except Exception as e:
            print(f"[WARN] 天气获取失败: {e}")

    # LLM 生成场景描述 + 图片提示词
    wallpaper_prompt = f"""请根据以下环境信息，生成一张壁纸的英文提示词。

当前时间段：{time_slot}
城市：{city}
天气：{weather or '未知'}

要求：
1. 画面要有氛围感，匹配时间段和天气
2. 适合竖屏 2:3 比例
3. 风格偏治愈、诗意、有中国美学元素
4. 生成一句对应的中文文案（不超过15字）

严格按以下 JSON 格式返回：
{{
  "image_prompt": "英文图片生成提示词",
  "caption": "中文壁纸文案"
}}"""

    try:
        response = call_llm(wallpaper_prompt)
        data = json.loads(response)
        image_prompt = data.get("image_prompt", f"a beautiful {time_slot} scene in {city}")
        caption = data.get("caption", f"{time_slot} · {city}")
    except Exception as e:
        print(f"[WARN] 提示词生成失败: {e}")
        image_prompt = f"a serene {time_slot} scene, beautiful atmosphere, watercolor style"
        caption = f"{time_slot} · {city}"

    print(f"[AI] 时间段: {time_slot}, 天气: {weather or '未知'}")
    print(f"[AI] 提示词: {image_prompt[:100]}")
    print(f"[AI] 文案: {caption}")

    # 生成图片
    results = generate_image(
        prompt=image_prompt,
        style=style,
        size="1280*720",
        n=1,
    )

    # 下载图片
    BIN_OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    img_path = BIN_OUTPUT_DIR / f"aigc_{int(time.time())}.png"
    download_image(results[0]["url"], img_path)

    # 渲染到墨水屏
    bin_path = render_aigc_to_epd(
        img_path=img_path,
        caption=caption,
        location=city,
    )

    info = {
        "mode": "env_wallpaper",
        "time_slot": time_slot,
        "city": city,
        "weather": weather,
        "weather_suggestion": weather_suggestion,
        "image_prompt": image_prompt,
        "caption": caption,
        "image_url": results[0].get("url", ""),
        "image_path": str(img_path),
        "bin_path": str(bin_path),
    }
    return bin_path, info


# ========== 4. 墨水屏渲染（复用现有管线） ==========

def render_aigc_to_epd(
    img_path: Path,
    caption: str = "",
    location: str = "",
    date_str: str = "",
    preview_only: bool = False,
) -> Path:
    """
    将 AI 生成的图片渲染为墨水屏 BIN 文件。

    复用 render_daily_photo.py 的核心管线：
    - AI 图片 → contain 裁剪到 800×390
    - 底部 90px 绘制文案/日期/地点
    - Atkinson 抖动为 7 色
    - 4-bit packed BIN

    Args:
        img_path: AI 生成的图片路径
        caption: 底部文案
        location: 底部地点
        date_str: 底部日期（可选，默认今天）
        preview_only: 是否只生成预览不生成 BIN

    Returns:
        bin_path: 生成的 BIN 文件路径
    """
    from PIL import Image, ImageDraw, ImageFont, ImageOps
    import datetime as dt

    # 导入渲染引擎
    from render_daily_photo import (
        apply_seven_color_dither,
        image_to_palette_bin,
        wrap_text_chinese,
        write_h_array,
        format_date_display,
    )

    # 加载字体
    FONT_PATH = Path(str(getattr(cfg, "FONT_PATH", "") or "")).expanduser()
    if not FONT_PATH.is_absolute() and str(FONT_PATH):
        FONT_PATH = (ROOT_DIR / FONT_PATH).resolve()

    try:
        font_big = ImageFont.truetype(str(FONT_PATH), 22) if FONT_PATH.exists() else ImageFont.load_default()
        font_small = ImageFont.truetype(str(FONT_PATH), 20) if FONT_PATH.exists() else ImageFont.load_default()
    except Exception:
        font_big = ImageFont.load_default()
        font_small = ImageFont.load_default()

    # 创建 400×600 白底画布
    canvas = Image.new("RGB", (EPD_WIDTH, EPD_HEIGHT), (255, 255, 255))
    draw = ImageDraw.Draw(canvas)

    # === 照片区域（400 × 500） ===
    img_area_w = EPD_WIDTH
    img_area_h = EPD_HEIGHT - TEXT_AREA_HEIGHT  # 500

    # 白底背景
    draw.rectangle([0, 0, img_area_w, img_area_h], fill=(255, 255, 255))

    # 加载并缩放 AI 生成的图片
    img = Image.open(img_path).convert("RGB")
    img_w, img_h = img.size

    # contain 模式：完全放入 400×500 区域
    scale = min(img_area_w / img_w, img_area_h / img_h)
    draw_w = int(img_w * scale)
    draw_h = int(img_h * scale)
    img_resized = img.resize((draw_w, draw_h), Image.LANCZOS)

    # 居中放置
    paste_x = (img_area_w - draw_w) // 2
    paste_y = (img_area_h - draw_h) // 2
    canvas.paste(img_resized, (paste_x, paste_y))

    # === 底部文字区域（400 × 100） ===
    padding_x = 24
    text_area_top = EPD_HEIGHT - TEXT_AREA_HEIGHT + 10  # 510
    text_width = EPD_WIDTH - 2 * padding_x              # 352

    # 文案（用1bit渲染避免缺口）
    y = text_area_top
    if caption:
        lines = wrap_text_chinese(draw, caption, font_big, text_width, max_lines=2)
        for line in lines:
            line_img = Image.new("1", (text_width, 30), 1)
            line_draw = ImageDraw.Draw(line_img)
            line_draw.text((0, 0), line, font=font_big, fill=0)
            canvas.paste(line_img.convert("RGB"), (padding_x, y))
            y += 28

    # 日期 + 地点
    if not date_str:
        date_str = dt.date.today().strftime("%Y-%m-%d")
    date_display = format_date_display(date_str)

    second_line_y = text_area_top + 54
    # 日期+地点用1bit渲染
    bottom_img = Image.new("1", (text_width, 24), 1)
    bottom_draw = ImageDraw.Draw(bottom_img)
    bottom_draw.text((0, 0), date_display, font=font_small, fill=0)
    if location:
        loc_w = bottom_draw.textlength(location, font=font_small)
        loc_x = int(text_width - loc_w)
        if loc_x < 0:
            loc_x = 0
        bottom_draw.text((loc_x, 0), location, font=font_small, fill=0)
    canvas.paste(bottom_img.convert("RGB"), (padding_x, second_line_y))

    # === 抖动为 7 色 ===
    print("[渲染] Atkinson 抖动中...")
    img_dithered = apply_seven_color_dither(canvas, text_area_top=text_area_top)

    # 保存预览 PNG
    timestamp = int(time.time())
    preview_path = BIN_OUTPUT_DIR / f"aigc_preview_{timestamp}.png"
    BIN_OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    img_dithered.save(preview_path)
    print(f"[OK] 预览 PNG: {preview_path}")

    if preview_only:
        return preview_path

    # 转 BIN
    print("[渲染] 转换 BIN...")
    bin_data = image_to_palette_bin(img_dithered)
    bin_path = BIN_OUTPUT_DIR / f"aigc_{timestamp}.bin"
    with open(bin_path, "wb") as f:
        f.write(bin_data)
    print(f"[OK] BIN: {bin_path}（{len(bin_data)} 字节）")

    # 生成 C 头文件
    h_path = BIN_OUTPUT_DIR / f"aigc_{timestamp}.h"
    write_h_array(bin_path, h_path, array_name="aigc_bin")
    print(f"[OK] 头文件: {h_path}")

    return bin_path


# ========== 5. 天气工具 ==========

def get_weather(city: str, amap_key: str) -> Dict[str, str]:
    """通过高德天气 API 获取天气信息"""
    import urllib.parse
    encoded_city = urllib.parse.quote(city)
    url = f"{WEATHER_API_URL}?city={encoded_city}&key={amap_key}&extensions=base"
    res = requests.get(url, timeout=5)
    res.raise_for_status()
    data = res.json()

    if data.get("status") == "1" and data.get("lives"):
        live = data["lives"][0]
        return {
            "weather": live.get("weather", ""),
            "temperature": live.get("temperature", ""),
            "wind_direction": live.get("winddirection", ""),
            "wind_power": live.get("windpower", ""),
            "humidity": live.get("humidity", ""),
        }
    raise RuntimeError(f"天气查询失败: {data.get('info', '未知错误')}")


def generate_weather_suggestion(weather: str, temp: str) -> str:
    """根据天气生成简短建议"""
    suggestions = []
    if "雨" in weather:
        suggestions.append("记得带伞")
    elif "雪" in weather:
        suggestions.append("注意保暖防滑")
    if temp and int(temp) > 35:
        suggestions.append("注意防暑")
    elif temp and int(temp) < 5:
        suggestions.append("注意保暖")
    if "晴" in weather and int(temp or "25") > 20:
        suggestions.append("适合出行")
    return "，".join(suggestions) if suggestions else ""


# ========== 6. 命令行入口 ==========

def main():
    """命令行入口，支持三种模式"""
    import argparse

    parser = argparse.ArgumentParser(description="InkTime AI 图片生成 + 墨水屏渲染")
    subparsers = parser.add_subparsers(dest="mode", help="运行模式")

    # 语音作画
    paint_parser = subparsers.add_parser("paint", help="语音作画：文字描述 → 生成图片 → 墨水屏")
    paint_parser.add_argument("prompt", help="图片描述（如：画一片星空）")
    paint_parser.add_argument("--style", default="<photography>", help="图片风格")
    paint_parser.add_argument("--caption", default="", help="底部文案")
    paint_parser.add_argument("--location", default="", help="底部地点")

    # 情绪共鸣
    emotion_parser = subparsers.add_parser("emotion", help="情绪共鸣：分析情绪 → 安慰文案 + 治愈图")
    emotion_parser.add_argument("text", help="用户说的话")
    emotion_parser.add_argument("--style", default="<watercolor>", help="图片风格")
    emotion_parser.add_argument("--location", default="", help="底部地点")

    # 环境壁纸
    env_parser = subparsers.add_parser("wallpaper", help="环境壁纸：根据时间和天气生成壁纸")
    env_parser.add_argument("--city", default="深圳", help="城市名")
    env_parser.add_argument("--amap-key", default="", help="高德天气 API Key")
    env_parser.add_argument("--style", default="<chinese painting>", help="图片风格")

    args = parser.parse_args()

    if args.mode == "paint":
        bin_path, info = mode_voice_painting(
            user_prompt=args.prompt,
            style=args.style,
            caption=args.caption,
            location=args.location,
        )
    elif args.mode == "emotion":
        bin_path, info = mode_emotion_companion(
            user_text=args.text,
            style=args.style,
            location=args.location,
        )
    elif args.mode == "wallpaper":
        bin_path, info = mode_env_wallpaper(
            city=args.city,
            amap_key=args.amap_key,
            style=args.style,
        )
    else:
        parser.print_help()
        return

    print(f"\n{'='*50}")
    print(f"[完成] BIN 文件: {bin_path}")
    print(f"[完成] 生成信息: {json.dumps(info, ensure_ascii=False, indent=2, default=str)}")


if __name__ == "__main__":
    main()
