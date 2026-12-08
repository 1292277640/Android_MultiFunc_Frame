#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""更新 frame.html 里的兜底天气数据（SEED 段）。

重要：frame.html 是**手写主文件** —— 布局、样式、城市配置都在里面手改，
本脚本**不会**重新生成 frame.html，只替换 SEED 那一段（用标记定位）。

用法：
    python3 update_seed.py              # 用已有的 weather_raw.json 更新
    python3 update_seed.py --fetch      # 先联网抓一次 open-meteo 再更新

改完把 frame.html 拷回平板：
    adb push frame.html /sdcard/frame/frame.html
然后在平板画框上**双击右上角标题**即可重载生效（不用重启 App）。
"""
import json
import os
import sys
import datetime
import urllib.request

BASE = os.path.dirname(os.path.abspath(__file__))
FRAME = os.path.join(BASE, 'frame.html')
RAW = os.path.join(BASE, 'weather_raw.json')

START = '/*__SEED_START__*/'
END = '/*__SEED_END__*/'

WEEK_CN = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
API = ('http://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}'
       '&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m'
       '&hourly=temperature_2m,precipitation_probability,weather_code'
       '&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max'
       '&timezone=Asia%2FShanghai&forecast_days=8')


def read_config():
    """从 frame.html 的配置区读 CITY/LAT/LON。"""
    s = open(FRAME, encoding='utf-8').read()
    import re
    city = re.search(r"var CITY\s*=\s*'([^']*)'", s)
    lat = re.search(r"var LAT\s*=\s*([-\d.]+)", s)
    lon = re.search(r"var LON\s*=\s*([-\d.]+)", s)
    if not (city and lat and lon):
        sys.exit('读不到配置区（CITY/LAT/LON），请检查 frame.html')
    return city.group(1), float(lat.group(1)), float(lon.group(1))


def fetch(city, lat, lon):
    url = API.format(lat=lat, lon=lon)
    print('抓取', url)
    req = urllib.request.Request(url, headers={'User-Agent': 'curl/7'})
    data = urllib.request.urlopen(req, timeout=20).read()
    open(RAW, 'wb').write(data)
    print('已保存', RAW, len(data), 'bytes')


def build_seed(d, city):
    cur = d['current']
    hourly = d['hourly']
    daily = d['daily']

    now_hour = cur['time'][:13]
    times = hourly['time']
    try:
        start = times.index(now_hour)
    except ValueError:
        start = 0
    hs = []
    for i in range(start, min(start + 24, len(times))):
        hs.append({
            'h': times[i][11:13],
            't': round(hourly['temperature_2m'][i]),
            'p': hourly['precipitation_probability'][i] or 0,
        })

    ds = []
    for i in range(1, min(8, len(daily['time']))):
        dt = datetime.date.fromisoformat(daily['time'][i])
        ds.append({
            'd': WEEK_CN[dt.weekday()],
            'c': daily['weather_code'][i],
            'h': round(daily['temperature_2m_max'][i]),
            'l': round(daily['temperature_2m_min'][i]),
        })

    feels = round(cur['apparent_temperature'])
    hum = cur['relative_humidity_2m']
    wind = round(cur['wind_speed_10m'])
    meta = '<span>体感 %d°</span><span>湿度 %d%%</span><span>风速 %d km/h</span>' % (feels, hum, wind)

    return {
        'city': city,
        'updated': cur['time'][5:16].replace('T', ' '),
        'temp': round(cur['temperature_2m']),
        'code': cur['weather_code'],
        'desc': desc(cur['weather_code']),
        'meta': meta,
        'hourly': hs,
        'daily': ds,
    }


def desc(c):
    if c == 0: return '晴'
    if c == 1: return '晴间多云'
    if c == 2: return '多云'
    if c == 3: return '阴'
    if c in (45, 48): return '雾'
    if 51 <= c <= 57: return '毛毛雨'
    if 61 <= c <= 67: return '雨'
    if 71 <= c <= 77: return '雪'
    if 80 <= c <= 82: return '阵雨'
    if 85 <= c <= 86: return '阵雪'
    if c >= 95: return '雷阵雨'
    return '云'


def write_seed(seed):
    s = open(FRAME, encoding='utf-8').read()
    i = s.find(START)
    j = s.find(END)
    if i < 0 or j < 0:
        sys.exit('frame.html 里找不到 SEED 标记（%s / %s）' % (START, END))
    body = START + '\nvar SEED = ' + json.dumps(seed, ensure_ascii=False, separators=(',', ':')) + ';\n' + END
    s = s[:i] + body + s[j + len(END):]
    open(FRAME, 'w', encoding='utf-8').write(s)
    print('SEED 已更新：%d° %s' % (seed['temp'], seed['desc']))


def main():
    city, lat, lon = read_config()
    print('配置区：%s (%.3f, %.3f)' % (city, lat, lon))
    if '--fetch' in sys.argv:
        fetch(city, lat, lon)
    if not os.path.exists(RAW):
        sys.exit('没有 %s，加 --fetch 参数可联网抓取' % RAW)
    d = json.load(open(RAW, encoding='utf-8'))
    write_seed(build_seed(d, city))


if __name__ == '__main__':
    main()
