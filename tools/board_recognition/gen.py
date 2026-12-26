"""盤のマスの画像を合成して学習データを作る。

いろいろなフォント・駒の形 (字だけ / 五角形の駒)・盤の色・罫線・ハイライト・ぼけ・圧縮ノイズで、
1マスずつ描く。隣のマスの駒も描いてから少しずらして切り出し、盤から切り出したときのずれにも強くする。

使い方: python gen.py --count 200000 --out data/train.npz
"""
import argparse
import io
import math
import os
import random
from multiprocessing import Pool

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

from common import CELL, CLASSES, KINDS, LABELS, FULL_LABELS, NUM_CLASSES, class_index, rgb_to_input, OTHER, DIGIT0

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
WIN_FONTS = "C:/Windows/Fonts"

# (ファイル, ttc の番号)。アプリの字体 (notoserif) と、明朝・ゴシック・筆文字
FONT_FILES = [
    (os.path.join(REPO, "app/src/main/res/font/notoserif.ttf"), 0),
    (f"{WIN_FONTS}/NotoSerifJP-VF.ttf", 0),
    (f"{WIN_FONTS}/NotoSansJP-VF.ttf", 0),
    (f"{WIN_FONTS}/yumin.ttf", 0),
    (f"{WIN_FONTS}/yumindb.ttf", 0),
    (f"{WIN_FONTS}/YuGothB.ttc", 0),
    (f"{WIN_FONTS}/YuGothM.ttc", 0),
    (f"{WIN_FONTS}/msmincho.ttc", 0),
    (f"{WIN_FONTS}/msgothic.ttc", 0),
    (f"{WIN_FONTS}/meiryob.ttc", 0),
    (f"{WIN_FONTS}/BIZ-UDMinchoM.ttc", 0),
    (f"{WIN_FONTS}/BIZ-UDGothicB.ttc", 0),
    (f"{WIN_FONTS}/aoyagireisyosimo_ttf_2_01.ttf", 0),
    # 筆文字・教科書体 (将棋ウォーズや実物の駒の字に近い)。筆文字は見分けにくいので多めに出す
    (f"{WIN_FONTS}/HGRGY.TTC", 0),    # HG行書体
    (f"{WIN_FONTS}/HGRGY.TTC", 0),
    (f"{WIN_FONTS}/HGRPRE.TTC", 0),   # HG正楷書体
    (f"{WIN_FONTS}/HGRPRE.TTC", 0),
    (f"{WIN_FONTS}/HGRKK.TTC", 0),    # HG教科書体
    (f"{WIN_FONTS}/UDDigiKyokashoN-B.ttc", 0),
    (f"{WIN_FONTS}/UDDigiKyokashoN-R.ttc", 0),
    (f"{WIN_FONTS}/HGRME.TTC", 0),    # HG明朝E
    (f"{WIN_FONTS}/HGRGE.TTC", 0),    # HGゴシックE
    (f"{WIN_FONTS}/HGRSGU.TTC", 0),   # HG創英角ゴシックUB
]
ALL_CHARS = sorted({c for d in (LABELS, FULL_LABELS) for v in d.values() for s in v for c in s} | {"成"})

S = 96  # 描くときの1マスの大きさ (あとで CELL に縮める)


def usable_fonts():
    """駒の字をすべて持っているフォントだけを使う"""
    ok = []
    for path, idx in FONT_FILES:
        if not os.path.exists(path):
            continue
        try:
            f = ImageFont.truetype(path, 64, index=idx)
        except OSError:
            continue
        def mask(ch):
            m = f.getmask(ch)
            return m.size, bytes(m)
        tofu = mask("\U0010FFFD")
        if all(f.getmask(c).getbbox() and mask(c) != tofu for c in ALL_CHARS):
            ok.append((path, idx))
    return ok


FONTS = None


def font(path_idx, size):
    return ImageFont.truetype(path_idx[0], max(6, int(size)), index=path_idx[1])


def rand_wood():
    base = random.choice([(232, 190, 120), (240, 210, 150), (225, 180, 105), (245, 222, 170), (214, 170, 100)])
    return tuple(int(c + random.uniform(-12, 12)) for c in base)


def board_style():
    """盤全体の見た目を1つ決める"""
    kind = random.choices(["wood", "flat", "app", "dark"], [0.45, 0.2, 0.25, 0.1])[0]
    if kind == "wood":
        bg = rand_wood()
    elif kind == "app":
        bg = (247, 240, 228)
    elif kind == "dark":
        bg = tuple(random.randint(25, 70) for _ in range(3))
    else:
        g = random.randint(200, 255)
        bg = tuple(min(255, g + random.randint(-15, 15)) for _ in range(3))
    dark = kind == "dark"
    line = tuple(random.randint(150, 230) for _ in range(3)) if dark else \
        tuple(random.randint(0, 120) for _ in range(3))
    return {
        "kind": kind, "bg": bg, "dark": dark,
        "line": line, "line_w": random.choice([1, 1, 2, 2, 3, 4]),
        "grain": kind == "wood" and random.random() < 0.8,
        # 木目の向き: 横・縦 (将棋ウォーズなどは縦)
        "grain_vertical": random.random() < 0.5,
        "shadow": random.random() < 0.4,
        # 駒の描き方: 字だけ / 五角形の駒の上に字
        "piece": random.choices(["text", "koma"], [0.5, 0.5])[0],
        "font": random.choice(FONTS),
        "scale": random.uniform(0.5, 0.82),
        # 駒の色: 木・白っぽい・大盤の黄緑
        "koma_fill": random.choice([rand_wood(), rand_wood(), (250, 240, 215), (245, 235, 220), (238, 232, 222),
                                    (random.randint(205, 235), random.randint(225, 245), random.randint(130, 180))]),
        "text": tuple(random.randint(210, 255) for _ in range(3)) if dark else tuple(random.randint(0, 50) for _ in range(3)),
        "red_promoted": random.random() < 0.55,
        "bold": random.random() < 0.3,
        # 駒の名前を 2 字で書く盤 (本物の駒・大盤)
        "full_names": random.random() < 0.3,
        # 盤上の駒の傾き (度)。中継の盤には、駒をわざと少し傾けて描くものがある
        "tilt": 12 if random.random() < 0.25 else 4,
    }


def draw_label(layer, cx, cy, size, label, st, promoted):
    d = ImageDraw.Draw(layer)
    color = st["text"]
    if promoted and st["red_promoted"]:
        color = (random.randint(170, 230), random.randint(0, 50), random.randint(0, 50))
    stroke = 1 if st["bold"] else 0
    if len(label) == 1:
        f = font(st["font"], size)
        d.text((cx, cy), label, font=f, fill=color, anchor="mm", stroke_width=stroke, stroke_fill=color)
    else:  # 「成銀」などは縦に2字
        f = font(st["font"], size * 0.55)
        h = size * 0.5
        d.text((cx, cy - h / 2), label[0], font=f, fill=color, anchor="mm", stroke_width=stroke, stroke_fill=color)
        d.text((cx, cy + h / 2), label[1], font=f, fill=color, anchor="mm", stroke_width=stroke, stroke_fill=color)


def draw_piece(img, cx, cy, kind, gote, st, tilt=4):
    """マスの中心 (cx, cy) に駒を1枚描く。後手は 180° 回す。tilt は傾きの最大 (度)"""
    # 本物の駒や大盤では 2 字の名前 (歩兵・香車など) が多い。盤ごとにどちらかに決める
    label = random.choice(FULL_LABELS[kind] if st.get("full_names") and kind in FULL_LABELS else LABELS[kind])
    promoted = kind.startswith("+")
    layer = Image.new("RGBA", (S * 2, S * 2), (0, 0, 0, 0))
    c = S  # layer の中心
    if st["piece"] == "koma":
        w = S * random.uniform(0.72, 0.9) * (0.92 if kind in ("P", "+P") else 1.0)
        h = S * random.uniform(0.82, 0.95) * (0.92 if kind in ("P", "+P") else 1.0)
        top = c - h / 2
        pts = [(c, top), (c + w * 0.4, top + h * 0.18), (c + w / 2, c + h / 2), (c - w / 2, c + h / 2), (c - w * 0.4, top + h * 0.18)]
        fill = tuple(int(v + random.uniform(-8, 8)) for v in st["koma_fill"])
        if st["shadow"]:  # 駒の右下に落ちる影
            dx, dy = S * random.uniform(0.02, 0.06), S * random.uniform(0.03, 0.08)
            ImageDraw.Draw(layer).polygon([(x + dx, y + dy) for x, y in pts], fill=(60, 40, 20, random.randint(60, 140)))
        ImageDraw.Draw(layer).polygon(pts, fill=fill, outline=tuple(max(0, v - random.randint(40, 120)) for v in fill),
                                      width=random.choice([1, 1, 2, 3]))
        size = h * random.uniform(0.5, 0.62)
        draw_label(layer, c, c + h * 0.06, size, label, dict(st, text=(20, 20, 20), dark=False), promoted)
    else:
        draw_label(layer, c, c, S * st["scale"] * random.uniform(0.92, 1.08), label, st, promoted)
    angle = (180 if gote else 0) + random.uniform(-tilt, tilt)
    layer = layer.rotate(angle, resample=Image.BICUBIC, center=(c, c))
    img.alpha_composite(layer, (int(cx - c + random.uniform(-2, 2)), int(cy - c + random.uniform(-2, 2))))


def photo_effects(img):
    """写真らしさ: 斜めから撮ったゆがみ・明るさのむら・影・色かぶり"""
    w, h = img.size
    # 四隅を少しずつ動かす射影変換 (盤を斜めから撮ったときのゆがみ。マスごとに見ると小さな台形)
    k = 0.06 * w
    src = [(random.uniform(-k, k), random.uniform(-k, k)), (w + random.uniform(-k, k), random.uniform(-k, k)),
           (w + random.uniform(-k, k), h + random.uniform(-k, k)), (random.uniform(-k, k), h + random.uniform(-k, k))]
    coeffs = perspective_coeffs([(0, 0), (w, 0), (w, h), (0, h)], src)
    img = img.transform((w, h), Image.PERSPECTIVE, coeffs, Image.BICUBIC, fillcolor=tuple(img.getpixel((w // 2, 2))))
    a = np.asarray(img, dtype=np.float32)
    # 明るさのむら (片側が暗い)
    ang = random.uniform(0, 2 * math.pi)
    yy, xx = np.mgrid[0:h, 0:w] / max(w, h)
    grad = 1 + random.uniform(-0.35, 0.15) * ((xx - 0.5) * math.cos(ang) + (yy - 0.5) * math.sin(ang)) * 2
    a = a * grad[..., None]
    # 手やスマホの影
    if random.random() < 0.3:
        cx, cy, r = random.uniform(0, w), random.uniform(0, h), random.uniform(0.2, 0.8) * w
        d = np.sqrt((xx * max(w, h) - cx) ** 2 + (yy * max(w, h) - cy) ** 2)
        a = a * (1 - random.uniform(0.15, 0.45) * np.clip(1 - d / r, 0, 1))[..., None]
    # 画面を撮ったときのモアレ (細かい縞) と画素の格子
    if random.random() < 0.5:
        f1, f2 = random.uniform(0.15, 0.6), random.uniform(0.15, 0.6)
        ph = random.uniform(0, 6.3)
        X, Y = np.mgrid[0:h, 0:w][1], np.mgrid[0:h, 0:w][0]
        a1 = random.uniform(0, math.pi)
        wave = np.sin((X * math.cos(a1) + Y * math.sin(a1)) * f1 + ph) * np.sin(X * f2 * 0.3 + Y * f2)
        a = a * (1 + random.uniform(0.02, 0.08) * wave)[..., None]
    # 色かぶり (電球色・蛍光灯)
    a = a * np.array([random.uniform(0.9, 1.1), 1.0, random.uniform(0.85, 1.1)])
    return Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))


def perspective_coeffs(dst, src):
    """PIL の PERSPECTIVE 変換の係数 (出力の dst の点が、入力の src の点から来る)"""
    m = []
    for (x, y), (u, v) in zip(dst, src):
        m.append([x, y, 1, 0, 0, 0, -u * x, -u * y])
        m.append([0, 0, 0, x, y, 1, -v * x, -v * y])
    b = np.array([c for p in src for c in p], dtype=np.float64)
    return np.linalg.solve(np.array(m, dtype=np.float64), b).tolist()


# 駒ではない字 (対局者名・段位・ボタンの字など)。駒の字と数字 2..9 は入れない
PIECE_CHARS = "歩香桂銀金角飛玉王と龍竜馬全圭杏"
OTHER_TEXT = list("あいうえおかきくけこさしすせそたちつてなにぬねのはひふへほまみむめもやゆよらりるれろわをん"
                  "アイウエオカキクケコサシスセソタチツテナニヌネノハヒフヘホマミムメモヤユヨラリルレロワン"
                  "田中山川藤原佐木村井上小林高橋伊渡辺加斎吉松清水森池谷石内段級名人竜王位聖棋将手番先後勝負時間持残分秒"
                  "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz01@#%&?!▲△▼▽●○■□☗☖・…：")


def draw_other(img, st):
    """真ん中のマスに、駒ではないもの (字・記号・駒の一部) を描く"""
    d = ImageDraw.Draw(img)
    r = random.random()
    if 0.12 <= r < 0.3:
        # 対局者名の横の肩書き (「竜王」「名人」「王将」…)。竜・王・将など駒の字を含むが駒ではない。
        # 縦書きの名札も多い。駒の字が真ん中に来るように描く
        title = random.choice(["竜王", "龍王", "名人", "王将", "王位", "王座", "棋王", "棋聖", "叡王", "王将戦", "竜王戦",
                               "名人戦", "九段", "八段", "七段", "女王", "女流王将", "永世竜王", "十七世名人"])
        name = random.choice(["", "藤井", "渡辺", "羽生", "豊島", "永瀬", "佐藤", "(聡)", "(明)"])
        txt = name + title
        k = random.choice([i for i, c in enumerate(txt) if c in PIECE_CHARS] or [len(txt) - 1])
        size = S * random.uniform(0.25, 0.5)
        f = font(st["font"], size)
        if random.random() < 0.6:  # 縦書き
            x = S * 1.5 + random.uniform(-S * 0.08, S * 0.08)
            y0 = S * 1.5 + random.uniform(-S * 0.08, S * 0.08) - k * size * 1.05
            for i, c in enumerate(txt):
                d.text((x, y0 + i * size * 1.05), c, font=f, fill=st["text"], anchor="mm")
        else:
            x0 = S * 1.5 - d.textlength(txt[:k], font=f) - d.textlength(txt[k], font=f) / 2 + random.uniform(-S * 0.08, S * 0.08)
            d.text((x0, S * 1.5 + random.uniform(-S * 0.08, S * 0.08)), txt, font=f, fill=st["text"], anchor="lm")
    elif r < 0.12:
        # 指し手の文字列 (「△6二飛」「▲7六歩」「同　歩(77)」など、中継の候補手や棋譜の欄)。
        # 駒の字が真ん中に来ても、字が横に詰まって並んでいるので駒ではない
        def move():
            head = random.choice(["▲", "△", "☗", "☖", "", ""])
            if random.random() < 0.2:
                sq = "同　" if random.random() < 0.5 else "同"
            else:
                sq = random.choice("123456789１２３４５６７８９") + random.choice("一二三四五六七八九")
            tail = random.choice(["", "", "成", "打", "不成"]) + (f"({random.randint(1, 9)}{random.randint(1, 9)})" if random.random() < 0.4 else "")
            return head, sq, random.choice(PIECE_CHARS), tail
        size = S * random.uniform(0.22, 0.5)
        f = font(st["font"], size)
        head, sq, pc, tail = move()
        before = random.choice(["", move()[0] + "5" + "五" + "歩 ", "BEST ", str(random.randint(1, 5)) + " "]) + head + sq
        x0 = S * 1.5 - d.textlength(before, font=f) - d.textlength(pc, font=f) / 2 + random.uniform(-S * 0.08, S * 0.08)
        y = S * 1.5 + random.uniform(-S * 0.1, S * 0.1)
        after = tail + "  " + "".join(move())
        d.text((x0, y), before + pc + after, font=f, fill=st["text"], anchor="lm")
        # 上下の行にも指し手が並ぶことが多い
        for dy in (-1, 1):
            if random.random() < 0.6:
                d.text((x0 + random.uniform(-S * 0.3, S * 0.3), y + dy * size * random.uniform(1.3, 1.8)), "".join(move()) + "  " + "".join(move()),
                       font=f, fill=st["text"], anchor="lm")
    elif r < 0.55:  # 1..4 字の文字列
        txt = "".join(random.choice(OTHER_TEXT) for _ in range(random.randint(1, 4)))
        f = font(st["font"], S * random.uniform(0.2, 0.7))
        d.text((S * 1.5 + random.uniform(-S * 0.3, S * 0.3), S * 1.5 + random.uniform(-S * 0.2, S * 0.2)), txt,
               font=f, fill=st["text"], anchor="mm")
    elif r < 0.8:  # 駒が半分ほどずれて写る (持ち駒を探す窓が駒の間に来たとき)
        dx, dy = random.choice([-1, 1]) * S * random.uniform(0.4, 0.65), random.uniform(-0.3, 0.3) * S
        if random.random() < 0.5:
            dx, dy = dy, dx
        draw_piece(img, S * 1.5 + dx, S * 1.5 + dy, random_kind(), random.random() < 0.5, st)
    else:  # 丸や四角などの図形 (アイコン・時計など)
        c = st["text"]
        x0, y0 = S * random.uniform(1.1, 1.4), S * random.uniform(1.1, 1.4)
        x1, y1 = x0 + S * random.uniform(0.2, 0.5), y0 + S * random.uniform(0.2, 0.5)
        if random.random() < 0.5:
            d.ellipse([x0, y0, x1, y1], outline=c, width=random.randint(1, 4))
        else:
            d.rectangle([x0, y0, x1, y1], fill=c if random.random() < 0.5 else None, outline=c, width=2)


KANJI_DIGITS = "二三四五六七八九"


def draw_digit(img, cx, cy, n, st):
    """持ち駒の数を描く (「2」「二」、丸の中の数など)。後手の駒台では逆さまのこともある"""
    layer = Image.new("RGBA", (S * 2, S * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    txt = str(n) if random.random() < 0.65 else KANJI_DIGITS[n - 2]
    size = S * random.uniform(0.25, 0.6)
    color = st["text"]
    if random.random() < 0.25:  # 丸の中に白い字
        r = size * 0.75
        d.ellipse([S - r, S - r, S + r, S + r], fill=color)
        color = st["bg"]
    d.text((S, S), txt, font=font(st["font"], size), fill=color, anchor="mm")
    # 逆さまの 6 と 9 は見分けられないので、その 2 つは回さない
    flip = random.random() < 0.3 and txt not in ("6", "9")
    angle = (180 if flip else 0) + random.uniform(-5, 5)
    layer = layer.rotate(angle, resample=Image.BICUBIC, center=(S, S))
    img.alpha_composite(layer, (int(cx - S + random.uniform(-S * 0.15, S * 0.15)), int(cy - S + random.uniform(-S * 0.15, S * 0.15))))


def random_kind():
    # 盤上に多い駒ほど出やすくする (歩・と)。空きマスは別に出す
    return random.choices(KINDS, [2, 3, 3, 4, 4, 4, 4, 8, 3, 3, 2, 2, 2, 4])[0]


def sample(seed):
    random.seed(seed)
    np.random.seed(seed % (2 ** 32))
    st = board_style()
    # 3x3 マスを描いて、真ん中のマスを切り出す
    img = Image.new("RGBA", (S * 3, S * 3), st["bg"] + (255,))
    d = ImageDraw.Draw(img)
    if st["grain"]:
        for _ in range(random.randint(15, 90)):
            t = random.uniform(0, S * 3)
            col = tuple(max(0, v - random.randint(5, 30)) for v in st["bg"])
            if random.random() < 0.3:  # 明るい筋もある
                col = tuple(min(255, v + random.randint(5, 20)) for v in st["bg"])
            w = random.choice([1, 1, 1, 2, 3])
            if st["grain_vertical"]:
                d.line([(t, 0), (t + random.uniform(-10, 10), S * 3)], fill=col, width=w)
            else:
                d.line([(0, t), (S * 3, t + random.uniform(-10, 10))], fill=col, width=w)
    # 最終手やタップしたマスのハイライト
    if random.random() < 0.15:
        hl = random.choice([(150, 200, 255), (255, 230, 120), (255, 180, 160), (200, 230, 170), (230, 200, 150)])
        d.rectangle([S, S, 2 * S, 2 * S], fill=hl)
    label = 0
    mode = random.choices(["piece", "hand", "other", "digit"], [0.6, 0.15, 0.15, 0.1])[0]
    # 盤の外 (駒台・持ち駒の欄) のように罫線のない所も学ぶ。駒台には罫線がない
    grid = mode != "hand" and random.random() >= 0.25
    for i in range(4) if grid else []:
        p = i * S
        d.line([(p, 0), (p, 3 * S)], fill=st["line"], width=st["line_w"])
        d.line([(0, p), (3 * S, p)], fill=st["line"], width=st["line_w"])
    # 星 (4つ角の点) をときどき
    if grid and random.random() < 0.3:
        for x, y in [(S, S), (2 * S, S), (S, 2 * S), (2 * S, 2 * S)]:
            r = random.randint(2, 5)
            d.ellipse([x - r, y - r, x + r, y + r], fill=st["line"])

    if mode == "hand":
        # 駒台: 同じ種類の駒が傾いて重なり合っている (テレビ中継の駒台など)。真ん中の駒の種類を学ぶ
        kind, gote = random_kind(), random.random() < 0.5
        label = class_index(kind, gote)
        others = []
        for _ in range(random.randint(0, 7)):
            ang = random.uniform(0, 2 * math.pi); dist = S * random.uniform(0.4, 1.1)
            k2 = kind if random.random() < 0.6 else random_kind()
            others.append((1.5 * S + dist * math.cos(ang), 1.5 * S + dist * math.sin(ang), k2, dist))
        # 真ん中の駒より奥にある駒を先に描き、手前の駒 (真ん中から離れたものだけ) を後で描く
        front = [o for o in others if o[3] > 0.65 * S and random.random() < 0.4]
        for x, y, k2, _ in [o for o in others if o not in front]:
            draw_piece(img, x, y, k2, gote, st, tilt=40)
        draw_piece(img, 1.5 * S, 1.5 * S, kind, gote, st, tilt=40)
        for x, y, k2, _ in front:
            draw_piece(img, x, y, k2, gote, st, tilt=40)
    for gy in range(3) if mode != "hand" else []:
        for gx in range(3):
            center = gx == 1 and gy == 1
            if center and mode == "other":
                draw_other(img, st)
                label = OTHER
                continue
            if center and mode == "digit":
                n = random.randint(2, 9)
                draw_digit(img, S * 1.5, S * 1.5, n, st)
                label = DIGIT0 + n - 2
                continue
            if center:
                if random.random() < 0.35:
                    continue
                kind, gote = random_kind(), random.random() < 0.5
                label = class_index(kind, gote)
            else:
                if random.random() < 0.55:
                    continue
                kind, gote = random_kind(), random.random() < 0.5
            draw_piece(img, gx * S + S / 2, gy * S + S / 2, kind, gote, st, tilt=st["tilt"])

    # 少しずらし・拡大縮小して真ん中のマスを切り出す (盤から切り出すときのずれ)
    j = S * 0.08
    cw = S * random.uniform(0.92, 1.1)
    ch = cw * random.uniform(0.9, 1.12)
    x0 = 1.5 * S - cw / 2 + random.uniform(-j, j)
    y0 = 1.5 * S - ch / 2 + random.uniform(-j, j)
    rgb = img.convert("RGB")
    if random.random() < 0.4:
        rgb = photo_effects(rgb)
    crop = rgb.crop((int(x0), int(y0), int(x0 + cw), int(y0 + ch)))

    # 画質を落とす: 低い解像度・ぼけ・JPEG・明るさ
    small = random.choice([18, 24, 32, 40, 48, 64, 64, 96])
    crop = crop.resize((small, small), Image.BILINEAR)
    if random.random() < 0.3:
        crop = crop.filter(ImageFilter.GaussianBlur(random.uniform(0.3, 1.2)))
    if random.random() < 0.5:
        buf = io.BytesIO()
        crop.save(buf, "JPEG", quality=random.randint(30, 90))
        crop = Image.open(io.BytesIO(buf.getvalue())).convert("RGB")
    a = np.asarray(crop.resize((CELL, CELL), Image.BILINEAR), dtype=np.float32)
    x = rgb_to_input(a).astype(np.float32)
    x[0] = x[0] * random.uniform(0.8, 1.2) + random.uniform(-25, 25) + np.random.normal(0, random.uniform(0, 6), x[0].shape)
    x[1] = x[1] * random.uniform(0.7, 1.3) + np.random.normal(0, random.uniform(0, 4), x[1].shape)
    return np.clip(x, 0, 255).astype(np.uint8), label


def init_worker():
    global FONTS
    FONTS = usable_fonts()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--count", type=int, default=200000)
    ap.add_argument("--out", default=os.path.join(HERE, "data/train.npz"))
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--preview", help="最初の64枚を並べた画像を書き出す")
    a = ap.parse_args()
    init_worker()
    print("fonts:", [os.path.basename(p) for p, _ in FONTS])
    os.makedirs(os.path.dirname(a.out), exist_ok=True)
    seeds = [a.seed * 10_000_000 + i for i in range(a.count)]
    with Pool(max(1, os.cpu_count() - 1), initializer=init_worker) as pool:
        res = pool.map(sample, seeds, chunksize=500)
    x = np.stack([r[0] for r in res])
    y = np.array([r[1] for r in res], dtype=np.int64)
    np.savez_compressed(a.out, x=x, y=y)
    print("saved", a.out, x.shape, np.bincount(y, minlength=NUM_CLASSES))
    if a.preview:
        n = min(64, len(x))
        sheet = Image.new("L", (8 * CELL, (n + 7) // 8 * CELL))
        for i in range(n):
            sheet.paste(Image.fromarray(x[i][0]), ((i % 8) * CELL, (i // 8) * CELL))
        sheet.save(a.preview)
        print([CLASSES[v] for v in y[:n]])


if __name__ == "__main__":
    main()
