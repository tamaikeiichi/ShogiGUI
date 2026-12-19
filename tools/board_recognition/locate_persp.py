"""斜めから撮った写真でも盤の四隅を見つける (アプリの BoardLocator.findTilted と同じ方法)。

1. 罫線らしい画素を、横向きの線用と縦向きの線用に分けて拾う (上下 / 左右の画素より暗いか明るい)
2. ハフ変換で、横に近い直線と縦に近い直線の候補を出す (傾きは ±30° まで)
3. 横・縦それぞれで、遠近で間隔が少しずつ変わる 10 本の並びを探す
4. 外側の 4 本の交点を盤の四隅にする

使い方: python locate_persp.py 画像...  (見つけた四隅を描いた画像を *_grid.png に書き出す)
"""
import math
import sys

import numpy as np
from PIL import Image, ImageDraw

MAX_SIDE = 640
TILT = 30          # 線の傾きの上限 (度)
ANGLE_STEP = 0.5   # 角度の刻み (度)


def ridge_maps(g):
    """横の線らしさ (上下 2 画素より暗い・明るい) と縦の線らしさ"""
    h_map = np.zeros_like(g)
    v_map = np.zeros_like(g)
    up, dn = g[:-4, 2:-2], g[4:, 2:-2]
    lf, rt = g[2:-2, :-4], g[2:-2, 4:]
    c = g[2:-2, 2:-2]
    h_map[2:-2, 2:-2] = np.maximum(np.minimum(up, dn) - c, c - np.maximum(up, dn))
    v_map[2:-2, 2:-2] = np.maximum(np.minimum(lf, rt) - c, c - np.maximum(lf, rt))
    return h_map, v_map


def hough(mask, thetas_deg):
    """mask の画素で直線 x cosθ + y sinθ = ρ に投票する。返り値: (票, ρ の最小値)"""
    ys, xs = np.nonzero(mask)
    th = np.deg2rad(thetas_deg)
    rho = np.outer(xs, np.cos(th)) + np.outer(ys, np.sin(th))
    rmin = int(math.floor(rho.min())) if len(xs) else 0
    nr = int(math.ceil(rho.max())) - rmin + 2 if len(xs) else 1
    acc = np.zeros((len(th), nr), dtype=np.int32)
    ri = np.round(rho - rmin).astype(np.int64)
    for j in range(len(th)):
        acc[j] += np.bincount(ri[:, j], minlength=nr)
    return acc, rmin


def peaks(acc, rmin, thetas_deg, min_votes, max_n=40):
    """票の多い直線を、近いもの (角度 ±3°・ρ ±4) を除きながら選ぶ"""
    a = acc.astype(np.float32).copy()
    # 少し太い線や、わずかに曲がった線の票を寄せる
    a = a + np.roll(a, 1, 1) * 0.5 + np.roll(a, -1, 1) * 0.5
    out = []
    da = int(round(3 / ANGLE_STEP))
    for _ in range(max_n):
        j, i = np.unravel_index(np.argmax(a), a.shape)
        if a[j, i] < min_votes:
            break
        out.append((thetas_deg[j], i + rmin, float(a[j, i])))
        a[max(0, j - da):j + da + 1, max(0, i - 4):i + 5] = 0
    return out


def line_pos(line, along):
    """直線と、もう一方の向きの中央線との交わる位置 (横の線なら中央の x での y)"""
    th, rho, _ = line
    t = math.radians(th)
    if abs(math.sin(t)) > abs(math.cos(t)):  # 横に近い線: y = (ρ - x cosθ) / sinθ
        return (rho - along * math.cos(t)) / math.sin(t)
    return (rho - along * math.sin(t)) / math.cos(t)


def line_through(p1, p2):
    """2 点を通る直線を (θ, ρ, 票) で表す"""
    dx, dy = p2[0] - p1[0], p2[1] - p1[1]
    nx, ny = -dy, dx
    norm = math.hypot(nx, ny)
    nx, ny = nx / norm, ny / norm
    return (math.degrees(math.atan2(ny, nx)), nx * p1[0] + ny * p1[1], 0.0)


def best_ten(lines, along, short, size, horizontal):
    """遠近で間隔が等比に近く変わる 10 本を選ぶ。返り値は (最初の線, 最後の線) か None。
    外枠は線ではなく盤の縁のことがあるので、両端の線がなければ内側の線の間隔から延ばして作る"""
    if len(lines) < 6:
        return None
    pos = sorted(((line_pos(l, along), l) for l in lines), key=lambda p: p[0])
    ps = np.array([p for p, _ in pos])
    votes = np.array([l[2] for _, l in pos])
    cands = []
    n = len(ps)
    for a in range(n):
        for b in range(a + 1, n):
            span = ps[b] - ps[a]
            if span < short * 0.2:
                continue
            for ka, kb in ((0, 9), (1, 9), (0, 8), (1, 8)):
                for r in (0.7, 0.8, 0.9, 1.0, 1.1, 1.25, 1.4):
                    q = r ** (1 / 8)
                    f = np.concatenate([[0], np.cumsum([q ** k for k in range(9)])])
                    pred = ps[a] + (f - f[ka]) / (f[kb] - f[ka]) * span
                    sp = np.diff(pred)
                    tol = sp.min() * 0.18
                    d = np.abs(ps[None, :] - pred[:, None])
                    hit = d.min(1) <= tol
                    inner = hit[1:9].sum()
                    if hit.sum() < 8 or inner < 7:
                        continue
                    score = inner * 2e7 + hit.sum() * 1e7 + votes[d.argmin(1)][hit].sum()
                    cands.append((score, a, b, ka, kb, f, hit[0], hit[9], d.argmin(1), round(pred[0]), round(pred[9])))
    if not cands:
        return []
    # 両端の位置が違う候補を、良い順にいくつか返す (どれが本当の盤かは、あとで格子全体の線で確かめる)
    cands.sort(key=lambda c: -c[0])
    out, seen = [], []
    for c in cands:
        if any(abs(c[9] - p0) < 3 and abs(c[10] - p9) < 3 for p0, p9 in seen):
            continue
        seen.append((c[9], c[10]))
        out.append(ends_of(c, pos, size, horizontal))
        if len(out) >= 6:
            break
    return out


def ends_of(cfg, pos, size, horizontal):
    _, a, b, ka, kb, f, has0, has9, nearest, _, _ = cfg
    la, lb = pos[a][1], pos[b][1]

    def end(k):
        # 両端の線: 見つかっていればその線、なければ 2 か所で位置を延ばして線を作る
        if (k == 0 and has0) or (k == 9 and has9):
            return pos[nearest[k]][1]
        pts = []
        for t in (size * 0.25, size * 0.75):
            pa, pb = line_pos(la, t), line_pos(lb, t)
            v = pa + (f[k] - f[ka]) / (f[kb] - f[ka]) * (pb - pa)
            pts.append((t, v) if horizontal else (v, t))
        return line_through(pts[0], pts[1])
    return end(0), end(9)


def homography(corners):
    """単位正方形 (0,0)(1,0)(1,1)(0,1) を四隅へ写す射影変換"""
    src = [(0, 0), (1, 0), (1, 1), (0, 1)]
    m, rhs = [], []
    for (u, v), (x, y) in zip(src, corners):
        m.append([u, v, 1, 0, 0, 0, -u * x, -v * x]); rhs.append(x)
        m.append([0, 0, 0, u, v, 1, -u * y, -v * y]); rhs.append(y)
    a, b, c, d, e, f_, g, h = np.linalg.solve(np.array(m, float), np.array(rhs, float))
    return lambda u, v: ((a * u + b * v + c) / (g * u + h * v + 1), (d * u + e * v + f_) / (g * u + h * v + 1))


def grid_support(corners, h_map, v_map):
    """四隅から引いた 9x9 の格子が、どれだけ本当の線の上にあるか (0..1)。
    段ごと・筋ごとに、内側の線が乗っている割合を出し、全体の平均と一番悪い段・筋の両方で見る。
    盤の外の帯を 1 段取り込んだ格子は、その段に縦の線がまったくないので、一番悪い段の値がとても低くなる"""
    H = homography(corners)
    hh, ww = h_map.shape

    def on_line(u, v, m):
        x, y = H(u, v)
        xi, yi = int(round(x)), int(round(y))
        return 1 <= xi < ww - 1 and 1 <= yi < hh - 1 and m[yi - 1:yi + 2, xi - 1:xi + 2].max() > 14

    bands = []
    for i in range(9):
        ts = [(i + f) / 9 for f in (0.15, 0.35, 0.5, 0.65, 0.85)]
        # i 段目の中を通る縦の線 (内側 8 本) と、i 筋目の中を通る横の線
        bands.append(np.mean([on_line(k / 9, t, v_map) for k in range(1, 9) for t in ts]))
        bands.append(np.mean([on_line(t, k / 9, h_map) for k in range(1, 9) for t in ts]))
    return 0.5 * float(np.mean(bands)) + 0.5 * float(min(bands))


def intersect(l1, l2):
    t1, r1, _ = l1
    t2, r2, _ = l2
    a = np.array([[math.cos(math.radians(t1)), math.sin(math.radians(t1))],
                  [math.cos(math.radians(t2)), math.sin(math.radians(t2))]])
    x, y = np.linalg.solve(a, [r1, r2])
    return float(x), float(y)


def locate_tilted(img):
    """盤の四隅 (左上・右上・右下・左下、画像の座標) か None"""
    sc = min(1.0, MAX_SIDE / max(img.size))
    w, h = int(img.width * sc), int(img.height * sc)
    g = np.asarray(img.convert("L").resize((w, h), Image.BILINEAR), dtype=np.float32)
    h_map, v_map = ridge_maps(g)
    short = min(w, h)
    th_h = np.arange(90 - TILT, 90 + TILT + 1e-6, ANGLE_STEP)   # 横に近い線 (法線が縦)
    th_v = np.arange(-TILT, TILT + 1e-6, ANGLE_STEP)            # 縦に近い線
    acc_h, rh = hough((h_map > 14) & (h_map > v_map), th_h)
    acc_v, rv = hough((v_map > 14) & (v_map > h_map), th_v)
    min_votes = short * 0.12
    hl = peaks(acc_h, rh, th_h, min_votes)
    vl = peaks(acc_v, rv, th_v, min_votes)
    hs = best_ten(hl, w / 2, short, w, True)
    vs = best_ten(vl, h / 2, short, h, False)
    if not hs or not vs:
        return None
    # 縦の線が決まったら、その真ん中で横の線を選び直す (中央からずれた盤でも間隔を正しく見る)
    cx = (line_pos(vs[0][0], h / 2) + line_pos(vs[0][1], h / 2)) / 2
    cy = (line_pos(hs[0][0], w / 2) + line_pos(hs[0][1], w / 2)) / 2
    hs = best_ten(hl, cx, short, w, True) or hs
    vs = best_ten(vl, cy, short, h, False) or vs
    # 横と縦の候補を組み合わせ、格子の内側の線が一番よく本当の線に乗るものを選ぶ
    # (盤の外の帯の縁を盤の線と取り違えると、その帯の中には縦の線がないので点が下がる)
    best, best_c = -1.0, None
    for top, bottom in hs:
        for left, right in vs:
            try:
                c = [intersect(top, left), intersect(top, right), intersect(bottom, right), intersect(bottom, left)]
                sup = grid_support(c, h_map, v_map)
            except np.linalg.LinAlgError:
                continue
            if sup > best:
                best, best_c = sup, c
    if best_c is None:
        return None
    best_c = refine_corners(best_c, h_map, v_map, short)
    return [(x / sc, y / sc) for x, y in best_c]


def refine_corners(c, h_map, v_map, short):
    """四隅を少しずつ動かして、格子がより線に乗る位置を探す (延ばして作った外枠のずれを直す)"""
    c = [list(p) for p in c]
    cur = grid_support(c, h_map, v_map)
    step = short * 0.01
    for _ in range(3):
        moved = False
        for i in range(4):
            for dx, dy in ((step, 0), (-step, 0), (0, step), (0, -step)):
                c[i][0] += dx; c[i][1] += dy
                v = grid_support(c, h_map, v_map)
                if v > cur + 1e-4:
                    cur, moved = v, True
                else:
                    c[i][0] -= dx; c[i][1] -= dy
        if not moved:
            step /= 2
    return [tuple(p) for p in c]


def main():
    for path in sys.argv[1:]:
        img = Image.open(path).convert("RGB")
        c = locate_tilted(img)
        print(path, None if c is None else [(int(x), int(y)) for x, y in c])
        if c:
            d = ImageDraw.Draw(img)
            for i in range(10):
                t = i / 9
                p = lambda a, b: (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
                d.line([p(c[0], c[1]), p(c[3], c[2])], fill=(255, 0, 0), width=3)
                d.line([p(c[0], c[3]), p(c[1], c[2])], fill=(255, 0, 0), width=3)
            img.thumbnail((800, 800))
            img.save(path.rsplit(".", 1)[0] + "_grid.png")


if __name__ == "__main__":
    main()
