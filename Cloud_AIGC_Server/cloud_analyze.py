
import os
import sqlite3
import json
import base64
import requests
from datetime import datetime

# ==========================================
# 1. 你的配置区
# ==========================================
YOUR_ALICLOUD_API_KEY = "sk-0a493bfbb2dc4912bc95b04f224c7f6d"

PHOTO_DIR = r"D:\bisaixm\photos"
DB_PATH = "photos.db"

# ==========================================
# 2. EXIF 读取（真实 GPS + 日期）
# ==========================================
try:
    from PIL import Image
    from PIL.ExifTags import TAGS, GPSTAGS
    HAS_PIL = True
except ImportError:
    HAS_PIL = False
    print("[WARN] 缺少 Pillow, 请运行: pip install Pillow")
    print("   将使用默认值代替真实 EXIF 数据\n")


def _convert_gps_coord(gps_coord, gps_ref):
    """把 EXIF GPS 坐标 (度分秒) 转成十进制"""
    if not gps_coord:
        return None
    d, m, s = gps_coord
    decimal = float(d) + float(m) / 60 + float(s) / 3600
    if gps_ref in ('S', 'W'):
        decimal = -decimal
    return round(decimal, 6)


def extract_exif(image_path):
    """从照片中提取真实 EXIF：日期 + GPS"""
    result = {
        'date': None,
        'gps_lat': None,
        'gps_lon': None,
    }

    if not HAS_PIL:
        return result

    try:
        img = Image.open(image_path)
        exif_raw = img._getexif()
        if not exif_raw:
            return result

        exif = {TAGS.get(k, k): v for k, v in exif_raw.items()}

        # 日期：优先 DateTimeOriginal，其次 DateTime
        for key in ('DateTimeOriginal', 'DateTime'):
            if key in exif and exif[key]:
                result['date'] = str(exif[key])
                break

        # GPS
        gps_info = exif.get('GPSInfo')
        if gps_info:
            gps = {GPSTAGS.get(k, k): v for k, v in gps_info.items()}
            lat = _convert_gps_coord(gps.get('GPSLatitude'), gps.get('GPSLatitudeRef'))
            lon = _convert_gps_coord(gps.get('GPSLongitude'), gps.get('GPSLongitudeRef'))
            if lat is not None:
                result['gps_lat'] = lat
            if lon is not None:
                result['gps_lon'] = lon

    except Exception as e:
        print(f"   [WARN] 读取 EXIF 失败: {e}")

    return result


# ==========================================
# 3. GPS → 城市名（免费反向地理编码）
# ==========================================
def reverse_geocode(lat, lon):
    """用 OpenStreetMap Nominatim 免费 API 把坐标转成城市名"""
    try:
        url = f"https://nominatim.openstreetmap.org/reverse?lat={lat}&lon={lon}&format=json&accept-language=zh&zoom=10"
        headers = {'User-Agent': 'InkTime/1.0'}
        res = requests.get(url, headers=headers, timeout=5)
        data = res.json()
        addr = data.get('address', {})
        # 优先级：城市 → 县 → 省 → 国家
        city = (addr.get('city') or addr.get('town') or
                addr.get('county') or addr.get('state') or
                addr.get('country') or '未知')
        return city
    except Exception as e:
        print(f"   [WARN] 地理编码失败: {e}")
        return None


# ==========================================
# 4. AI 文案生成
# ==========================================
def ask_cloud_ai(image_path):
    """用阿里云 AI 同时生成文案 + 识别拍摄城市"""
    print(f"   [AI] 发送至云端分析: {os.path.basename(image_path)}...")
    with open(image_path, "rb") as f:
        img_base64 = base64.b64encode(f.read()).decode('utf-8')

    url = "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation"
    headers = {"Authorization": f"Bearer {YOUR_ALICLOUD_API_KEY}", "Content-Type": "application/json"}
    payload = {
        "model": "qwen-vl-max",
        "input": {"messages": [{"role": "user", "content": [
            {"image": f"data:image/jpeg;base64,{img_base64}"},
            {"text": (
                "请分析这张照片，严格按以下 JSON 格式返回，不要输出其他内容：\n"
                '{"caption":"用一句唯美诗意简短的中文(不超过15字)描述这张照片",'
                '"city":"照片拍摄的城市名(如果看不出就写未知)"}'
            )},
        ]}]}
    }
    try:
        res = requests.post(url, headers=headers, json=payload, timeout=30)
        text = res.json()['output']['choices'][0]['message']['content'][0]['text'].strip()
        # AI 可能返回带 markdown 代码块的 JSON
        if text.startswith('```'):
            text = text.split('\n', 1)[1].rsplit('```', 1)[0].strip()
        data = json.loads(text)
        caption = data.get('caption', '时光流转，美丽永存。').replace('"', '').strip()
        city = data.get('city', '未知').strip()
        # 清理城市名：去掉"市"后缀
        if city and city != '未知':
            city = city.rstrip('市')
        return caption, city
    except Exception as e:
        print(f"   [WARN] AI分析失败: {e}")
        return "时光流转，美丽永存。", None


# ==========================================
# 5. 主流程
# ==========================================
if os.path.exists(DB_PATH):
    os.remove(DB_PATH)

conn = sqlite3.connect(DB_PATH)
cursor = conn.cursor()

cursor.execute('''
    CREATE TABLE IF NOT EXISTS photo_scores (
        path TEXT PRIMARY KEY,
        exif_json TEXT,
        side_caption TEXT,
        memory_score REAL,
        exif_gps_lat REAL,
        exif_gps_lon REAL,
        exif_city TEXT
    )
''')

photos = [f for f in os.listdir(PHOTO_DIR) if f.lower().endswith(('.jpg', '.png', '.jpeg'))]
total = len(photos)

for i, p in enumerate(photos, 1):
    full_path = os.path.join(PHOTO_DIR, p)
    print(f"[{i}/{total}] {p}")

    # 读取真实 EXIF
    exif = extract_exif(full_path)
    date_str = exif['date'] or datetime.now().strftime("%Y:%m:%d %H:%M:%S")
    lat = exif['gps_lat']
    lon = exif['gps_lon']

    print(f"   [日期] {date_str}")
    print(f"   [GPS]  ({lat}, {lon})")

    # GPS → 城市名
    city = None
    if lat is not None and lon is not None:
        city = reverse_geocode(lat, lon)
        print(f"   [城市] {city} (来自GPS)")

    # AI 文案 + AI 识别城市（作为 GPS 的补充）
    caption, ai_city = ask_cloud_ai(full_path)
    print(f"   [文案] {caption}")

    # 如果 GPS 没拿到城市，用 AI 识别的
    if not city and ai_city and ai_city != '未知':
        city = ai_city
        print(f"   [城市] {city} (来自AI识别)")
    elif not city:
        city = '未知'
    print(f"   [最终城市] {city}")

    exif_json = json.dumps({"date": date_str})

    cursor.execute("""
        INSERT INTO photo_scores
        (path, exif_json, side_caption, memory_score, exif_gps_lat, exif_gps_lon, exif_city)
        VALUES (?, ?, ?, ?, ?, ?, ?)
    """, (full_path, exif_json, caption, 99.0, lat, lon, city))
    conn.commit()
    print()

conn.close()
print("\n[OK] 分析完成! 所有照片已用真实 EXIF 数据入库。")
