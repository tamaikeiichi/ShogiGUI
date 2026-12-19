"""スマホで撮って直した局面 (data/real/*.json と写真) から、マスの画像と正解を作る。

  python real.py                 # data/real.npz を作る (学習に混ぜる: train.py --extra data/real.npz)
  python real.py --eval          # 今のモデル (data/model.pt) で、見本ごとに何マス正しく読めるかを出す

写真は盤の四隅から 9x9 に切り分ける。四隅を少しずつずらしたものも作る (切り出すときのずれに強くするため)。
持ち駒は写真のどこにあるか分からないので、今は盤のマスだけを使う。
"""
import argparse
import glob
import json
import os
import random

import numpy as np
from PIL import Image

from common import CELL, CLASSES, rgb_to_input
from eval_screen import parse_sfen_board
import gen

HERE = os.path.dirname(os.path.abspath(__file__))


def board_cells(img, corners, jitter=0.0, rng=None):
    """四隅 (左上・右上・右下・左下) で盤を 9x9 に切り分けた (81, IN_CH, CELL, CELL)"""
    pts = [(corners[2 * i], corners[2 * i + 1]) for i in range(4)]
    if jitter:
        cw = abs(pts[1][0] - pts[0][0]) / 9
        pts = [(x + rng.uniform(-jitter, jitter) * cw, y + rng.uniform(-jitter, jitter) * cw) for x, y in pts]
    size = CELL * 9
    inv = gen.perspective_coeffs([(0, 0), (size, 0), (size, size), (0, size)], pts)
    flat = img.transform((size, size), Image.PERSPECTIVE, inv, Image.BILINEAR)
    a = rgb_to_input(np.asarray(flat, dtype=np.float32))
    return np.stack([a[:, r * CELL:(r + 1) * CELL, c * CELL:(c + 1) * CELL] for r in range(9) for c in range(9)])


def labels(sample):
    """写真の 9x9 の並び (左上から) の正解。後手から見た盤なら 180° 回し、先手・後手も入れ替える"""
    rows = parse_sfen_board(sample["corrected"].split()[0])
    names = [n for row in rows for n in row]
    if sample.get("fromGote"):
        names = [("w" + n[1:] if n[0] == "b" else "b" + n[1:]) if n != "empty" else n for n in reversed(names)]
    return np.array([CLASSES.index(n) for n in names], dtype=np.int64)


def load_samples(folder):
    for path in sorted(glob.glob(os.path.join(folder, "*.json"))):
        s = json.load(open(path, encoding="utf-8"))
        img_path = os.path.join(folder, s["image"])
        if os.path.exists(img_path):
            yield os.path.basename(path), s, Image.open(img_path).convert("RGB")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default=os.path.join(HERE, "data/real"))
    ap.add_argument("--out", default=os.path.join(HERE, "data/real.npz"))
    ap.add_argument("--copies", type=int, default=8, help="四隅をずらして作る枚数 (ずらさないもの 1 枚を含む)")
    ap.add_argument("--eval", action="store_true")
    a = ap.parse_args()
    rng = random.Random(0)
    if a.eval:
        import torch
        from train import Net, normalize
        model = Net()
        model.load_state_dict(torch.load(os.environ.get("MODEL", os.path.join(HERE, "data/model.pt")), map_location="cpu"))
        model.eval()
        ok = tot = 0
        for name, s, img in load_samples(a.dir):
            x = board_cells(img, s["corners"])
            with torch.no_grad():
                p = torch.softmax(model(normalize(torch.from_numpy(x))), 1).numpy()
            pred = p[:, :29].argmax(1)
            pred[p.argmax(1) > 28] = 0
            y = labels(s)
            good = int((pred == y).sum())
            ok += good; tot += 81
            print(name, f"{good}/81", "recognized-in-app:", (s.get("recognized") or "")[:40])
        print("total", ok, "/", tot)
        return
    xs, ys = [], []
    for name, s, img in load_samples(a.dir):
        y = labels(s)
        for k in range(a.copies):
            xs.append(board_cells(img, s["corners"], jitter=0.0 if k == 0 else 0.08, rng=rng))
            ys.append(y)
    if not xs:
        print("no samples in", a.dir)
        return
    x, y = np.concatenate(xs), np.concatenate(ys)
    np.savez_compressed(a.out, x=x, y=y)
    print("saved", a.out, x.shape, np.bincount(y, minlength=len(CLASSES)))


if __name__ == "__main__":
    main()
