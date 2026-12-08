#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""检查 frame.html 是否被改坏（推回平板之前先跑一遍）。

用法：
    python3 check_frame.py                # 检查 frame.html
    python3 check_frame.py 某个文件.html     # 检查指定文件

检查项：
    1. 文件是否被截断（末尾缺 </html> 等）
    2. 标签配对（<script>/</script>、<style>/</style> 等）
    3. 括号/引号是否平衡（JS 大括号 { } 、圆括号 ( ) 、方括号 [ ]）
    4. 字符串里的括号干扰（简易处理：跳过 // 注释、/* */ 注释、单双引号字符串）
    5. 关键锚点是否存在（配置区、onload、主函数等）
    6. 编码是否为 UTF-8、有无 BOM、CRLF/LF 混用

退出码：0 = 通过，1 = 有问题
"""
import io
import re
import sys

ANCHORS = [
    ('配置区 var CITY',   r"var\s+CITY\s*="),
    ('配置区 var LAT',    r"var\s+LAT\s*="),
    ('配置区 var LON',    r"var\s+LON\s*="),
    ('兜底数据 SEED',     r"var\s+SEED\s*="),
    ('兜底数据标记',      r"/\*__SEED_START__\*/"),
    ('窗口加载 onload',   r"window\.onload\s*="),
    ('音乐桥 AndroidMusic', r"AndroidMusic"),
    ('错误提示 onerror',  r"window\.onerror"),
]

TAGS = ['script', 'style', 'html', 'head', 'body']


def strip_js_noise(src):
    """去掉注释和字符串，避免括号/引号误判。"""
    out = []
    i = 0
    n = len(src)
    while i < n:
        c = src[i]
        two = src[i:i + 2]
        if two == '//':
            j = src.find('\n', i)
            i = n if j < 0 else j
            continue
        if two == '/*':
            j = src.find('*/', i + 2)
            i = n if j < 0 else j + 2
            continue
        if c in '"\'':
            q = c
            i += 1
            while i < n:
                if src[i] == '\\':
                    i += 2
                    continue
                if src[i] == q:
                    i += 1
                    break
                if src[i] == '\n':      # 单引号未闭合（常见手改错误）
                    break
                i += 1
            out.append('""')
            continue
        out.append(c)
        i += 1
    return ''.join(out)


def unclosed_quote(line):
    """判断一行里字符串是否未闭合（跳过注释与已闭合的字符串）。"""
    i = 0
    n = len(line)
    while i < n:
        c = line[i]
        if c == '/' and i + 1 < n and line[i + 1] == '/':
            return False
        if c == '"' or c == "'":
            q = c
            i += 1
            closed = False
            while i < n:
                if line[i] == '\\':
                    i += 2
                    continue
                if line[i] == q:
                    i += 1
                    closed = True
                    break
                i += 1
            if not closed:
                return True
            continue
        i += 1
    return False


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else 'frame.html'
    raw = open(path, 'rb').read()
    errs = []
    warns = []

    # --- 编码 ---
    if raw[:3] == b'\xef\xbb\xbf':
        warns.append('文件带 UTF-8 BOM（部分老编辑器会加，建议去掉）')
    try:
        src = raw.decode('utf-8')
    except UnicodeDecodeError as e:
        errs.append('不是合法 UTF-8：%s（若编辑器存成 GBK 了，请改存 UTF-8）' % e)
        src = raw.decode('utf-8', 'replace')

    # --- 截断检查 ---
    tail = src.rstrip()[-20:]
    if '</html>' not in tail:
        errs.append('文件末尾没有 </html> —— **文件很可能被截断了**（保存没写完）')
    for must in ['</script>', '</body>']:
        if must not in src[-200:]:
            errs.append('文件末尾缺少 %s —— 疑似截断' % must)

    # --- 标签配对 ---
    for tag in TAGS:
        op = len(re.findall(r'<%s[\s>]' % tag, src, re.I))
        cl = len(re.findall(r'</%s>' % tag, src, re.I))
        if op != cl:
            errs.append('<%s> 开 %d 个 / 闭 %d 个，不配对' % (tag, op, cl))

    # --- 括号平衡（去注释和字符串后） ---
    clean = strip_js_noise(src)
    for op, cl, name in [('{', '}', '大括号'), ('(', ')', '小括号'), ('[', ']', '方括号')]:
        a = clean.count(op)
        b = clean.count(cl)
        if a != b:
            errs.append('%s不平衡：%s %d 个 / %s %d 个（多半是少了个括号）'
                        % (name, op, a, cl, b))

    # --- 引号（逐行独立扫描：字符串不该跨行） ---
    for ln, line in enumerate(src.splitlines(), 1):
        if unclosed_quote(line):
            errs.append('第 %d 行引号未闭合（多半手改时漏了一个引号）：%s'
                        % (ln, line.strip()[:70]))

    # --- 关键锚点 ---
    for name, pat in ANCHORS:
        if not re.search(pat, src):
            errs.append('缺少关键内容：%s' % name)

    # --- 行尾混用 ---
    if b'\r\n' in raw and re.search(rb'(?<!\r)\n', raw):
        warns.append('CRLF / LF 混用（不影响运行，但会让 diff 很难看）')

    # --- 报告 ---
    print('检查 %s （%d 字节，%d 行）' % (path, len(raw), src.count('\n') + 1))
    if errs:
        print('\n❌ 发现 %d 个问题：' % len(errs))
        for e in errs:
            print('   • %s' % e)
    if warns:
        print('\n⚠️  %d 个提醒：' % len(warns))
        for w in warns:
            print('   • %s' % w)
    if not errs:
        print('\n✅ 通过，可以推回平板')
    else:
        print('\n👉 先别推！按上面的提示改好，或用完整版覆盖：')
        print('   adb push frame.html /sdcard/frame/frame.html')
    return 1 if errs else 0


if __name__ == '__main__':
    sys.exit(main())
