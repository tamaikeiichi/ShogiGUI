"""盤全体の画像を合成して、盤の検出 (アプリの BoardLocator と同じ方法) と駒の読み取りをまとめて確かめる。

いろいろな見た目 (木目・五角形の駒・ダークモードなど) で、ランダムな局面の盤を周りの余白ごと描き、
盤の四隅を探してから 81 マスを読み取って、正解と比べる。

使い方: python eval_boards.py --count 50 [--save 失敗した盤を書き出すフォルダ]
"""
import argparse
import os
import random

import numpy as np
import torch
from PIL import Image, ImageDraw

import gen
from common import CELL, CLASSES, KINDS, class_index, cell_array, rgb_to_input
from train import Net, normalize


def render_board(seed):
    """ランダムな局面の盤を、周りに余白や文字を付けて描く。返り値は画像・正解のクラス (9x9)・盤の外枠"""
    random.seed(seed)
    st = gen.board_style()
    cw = random.randint(34, 90)
    chh = int(cw * random.choice([1.0, 1.09]))
    margin_l, margin_t = random.randint(10, 120), random.randint(60, 400)
    W = margin_l * 2 + cw * 9 + random.randint(0, 60)
    H = margin_t + chh * 9 + random.randint(60, 400)
    page = random.choice([(255, 255, 255), (250, 246, 238), (30, 30, 30), (240, 240, 240)])
    img = Image.new("RGBA", (W, H), page + (255,))
    d = ImageDraw.Draw(img)
    pad = random.randint(0, 20)
    d.rectangle([margin_l - pad, margin_t - pad, margin_l + 9 * cw + pad, margin_t + 9 * chh + pad], fill=st["bg"])
    lw = st["line_w"]

    def lines():
        for i in range(10):
            w = lw + (1 if i in (0, 9) else 0)
            d.line([(margin_l + i * cw, margin_t), (margin_l + i * cw, margin_t + 9 * chh)], fill=st["line"], width=w)
            d.line([(margin_l, margin_t + i * chh), (margin_l + 9 * cw, margin_t + i * chh)], fill=st["line"], width=w)
    # 駒が罫線の上に重なる描き方 (実物の盤や多くのアプリ) と、罫線が上の描き方の両方を試す
    under = random.random() < 0.5
    if under:
        lines()
    truth = np.zeros((9, 9), dtype=np.int64)
    gen.S = max(cw, chh)
    for r in range(9):
        for c in range(9):
            if random.random() < 0.6:
                continue
            kind, gote = random.choice(KINDS), random.random() < 0.5
            truth[r, c] = class_index(kind, gote)
            gen.draw_piece(img, margin_l + c * cw + cw / 2, margin_t + r * chh + chh / 2, kind, gote, st)
    if not under:
        lines()
    return img.convert("RGB"), truth, (margin_l, margin_t, margin_l + 9 * cw, margin_t + 9 * chh)


def line_scores(g):
    """行ごとの罫線らしさ: 上下 3 画素より暗い (明るい) 画素の数。駒が線を隠して途切れても数えられる"""
    n, ln = g.shape
    out = np.zeros(n)
    for i in range(3, n - 3):
        a, b, v = g[i - 3], g[i + 3], g[i]
        out[i] = max(((np.minimum(a, b) - v) > 18).sum(), ((v - np.maximum(a, b)) > 18).sum())
    # 少し傾いた線は隣の行に分かれるので、探すときは ±1 行の和、端を合わせるときは元の値を使う
    return np.array([out[max(0, i - 1):i + 2].sum() for i in range(n)]), out


def best_grid(scores, short):
    score, exact = scores
    n = len(score)
    near = np.array([score[max(0, i - 2):i + 3].max() for i in range(n)])
    best, bo, bs = 0, 0, 0
    s = short / 30
    peak = near.max()
    while s <= n / 9:
        # 盤の幅の半分以上が線の行で、しかも画像で一番はっきりした線の 1/4 以上のものだけを数える
        # (駒の縁などの弱い線で、半分の間隔の偽の格子ができないように)
        need = max(s * 9 * 0.5, peak * 0.25)
        idx = (np.arange(0, n - 9 * s)[:, None] + np.arange(10)[None, :] * s).astype(int)
        v = near[np.clip(idx, 0, n - 1)]
        ok = v >= need
        # 内側の 8 本を優先する: 外枠は線ではなく盤の縁 (色の変わり目) のことがあり、欠けるならたいてい両端
        val = ok[:, 1:9].sum(1) * 2e6 + ok.sum(1) * 1e6 + np.where(ok, np.minimum(v, s * 9), 0).sum(1)
        val[ok.sum(1) < 8] = 0
        if len(val) and val.max() > best:
            best, bo, bs = val.max(), int(val.argmax()), s
            ends = (ok[bo, 0], ok[bo, 9])
        s += 0.25
    if best <= 0:
        return None

    def refine(p, found):
        # 線が見つかった端だけ、近くで一番はっきりした線に合わせる。見つからなかった端は内側の線の間隔から決める
        if not found:
            return p
        r = int(bs * 0.3)
        c = int(p)
        lo, hi = max(0, c - r), min(n - 1, c + r)
        return lo + int(exact[lo:hi + 1].argmax())
    return refine(bo, ends[0]), refine(bo + 9 * bs, ends[1])


def locate(img):
    """アプリの BoardLocator と同じ方法で盤の外枠 (左, 上, 右, 下) を探す"""
    sc = min(1.0, 900 / max(img.size))
    w, h = int(img.width * sc), int(img.height * sc)
    g = np.asarray(img.resize((w, h), Image.BILINEAR).convert("L"), dtype=np.float32)
    ys = best_grid(line_scores(g), min(w, h))
    xs = best_grid(line_scores(g.T), min(w, h))
    if ys is None or xs is None:
        return None
    return xs[0] / sc, ys[0] / sc, xs[1] / sc, ys[1] / sc


def read_cells(model, img, box):
    l, t, r, b = box
    cw, ch = (r - l) / 9, (b - t) / 9
    cells = [cell_array(img.crop((int(l + c * cw), int(t + rr * ch), int(l + (c + 1) * cw), int(t + (rr + 1) * ch))))
             for rr in range(9) for c in range(9)]
    with torch.no_grad():
        p = torch.softmax(model(normalize(torch.from_numpy(np.stack(cells)))), 1).numpy()
    return p.argmax(1).reshape(9, 9)


def apply_h(c, x, y):
    a, b, cc, d, e, f, g, h = c
    w = g * x + h * y + 1
    return (a * x + b * y + cc) / w, (d * x + e * y + f) / w


def photograph(img, box, rng):
    """盤を斜めから撮った写真のようにする。返り値は画像と、盤の四隅 (左上・右上・右下・左下) の写った位置"""
    W, H = img.size
    k = 0.12
    inp = [(0, 0), (W, 0), (W, H), (0, H)]
    out = [(x + rng.uniform(-k, k) * W, y + rng.uniform(-k, k) * H) for x, y in inp]
    minx, miny = min(p[0] for p in out), min(p[1] for p in out)
    out = [(x - minx, y - miny) for x, y in out]
    OW, OH = int(max(p[0] for p in out)) + 1, int(max(p[1] for p in out)) + 1
    inv = gen.perspective_coeffs(out, inp)   # 出力 -> 入力 (PIL の transform 用)
    fwd = gen.perspective_coeffs(inp, out)   # 入力 -> 出力 (盤の四隅を写す)
    photo = img.transform((OW, OH), Image.PERSPECTIVE, inv, Image.BICUBIC, fillcolor=(120, 110, 100))
    l, t, r, b = box
    corners = [apply_h(fwd, x, y) for x, y in [(l, t), (r, t), (r, b), (l, b)]]
    a = np.asarray(photo, dtype=np.float32)
    yy, xx = np.mgrid[0:OH, 0:OW]
    ang = rng.uniform(0, 6.3)
    grad = 1 + rng.uniform(-0.4, 0.1) * ((xx / OW - 0.5) * np.cos(ang) + (yy / OH - 0.5) * np.sin(ang)) * 2
    a = a * grad[..., None] * np.array([rng.uniform(0.9, 1.1), 1, rng.uniform(0.85, 1.05)])
    photo = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    from PIL import ImageFilter
    photo = photo.filter(ImageFilter.GaussianBlur(rng.uniform(0.3, 1.5)))
    return photo, corners


def read_warped(model, img, corners):
    """アプリと同じく、四隅から盤を真上から見た正方形に直してから 81 マスに切る"""
    size = CELL * 9
    sq = [(0, 0), (size, 0), (size, size), (0, size)]
    inv = gen.perspective_coeffs(sq, corners)
    flat = img.transform((size, size), Image.PERSPECTIVE, inv, Image.BILINEAR, fillcolor=(255, 255, 255))
    a = rgb_to_input(np.asarray(flat.convert("RGB"), dtype=np.float32))
    cells = [a[:, r * CELL:(r + 1) * CELL, c * CELL:(c + 1) * CELL] for r in range(9) for c in range(9)]
    with torch.no_grad():
        p = torch.softmax(model(normalize(torch.from_numpy(np.stack(cells)))), 1).numpy()
    return p.argmax(1).reshape(9, 9)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--count", type=int, default=50)
    ap.add_argument("--seed", type=int, default=777)
    ap.add_argument("--save")
    ap.add_argument("--photo", action="store_true", help="斜めから撮った写真にして、正しい四隅で読み取る")
    ap.add_argument("--model", default=os.path.join(gen.HERE, "data/model.pt"))
    a = ap.parse_args()
    gen.init_worker()
    model = Net()
    model.load_state_dict(torch.load(a.model, map_location="cpu"))
    model.eval()
    located = perfect = 0
    squares = wrong_sq = 0
    for i in range(a.count):
        img, truth, box = render_board(a.seed * 1000 + i)
        if a.photo:
            photo, corners = photograph(img, box, random.Random(i))
            got = read_warped(model, photo, corners)
            wrong = int((got != truth).sum())
            squares += 81; wrong_sq += wrong; perfect += wrong == 0; located += 1
            if a.save and wrong:
                os.makedirs(a.save, exist_ok=True)
                photo.save(os.path.join(a.save, f"photo{i}.png"))
            continue
        found = locate(img)
        cw = (box[2] - box[0]) / 9
        ok = found is not None and max(abs(f - t) for f, t in zip(found, box)) < cw * 0.25
        located += ok
        got = read_cells(model, img, found if ok else box)
        wrong = int((got != truth).sum())
        squares += 81
        wrong_sq += wrong
        perfect += ok and wrong == 0
        if a.save and (not ok or wrong):
            os.makedirs(a.save, exist_ok=True)
            img.save(os.path.join(a.save, f"board{i}.png"))
            print(i, "located" if ok else f"NOT located {found} vs {box}", wrong, "wrong:",
                  [(f"{9 - c}{r + 1}", CLASSES[truth[r, c]], CLASSES[got[r, c]]) for r, c in zip(*np.nonzero(got != truth))][:6])
    print(f"located {located}/{a.count}, square accuracy {1 - wrong_sq / squares:.4f}, perfect boards {perfect}/{a.count}")


if __name__ == "__main__":
    main()
