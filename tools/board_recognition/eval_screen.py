"""実際のスクショで読み取りの正しさを確かめる。

使い方: python eval_screen.py 画像 左 上 右 下 "SFEN の盤の部分"
  左上右下は盤の 9x9 のマス目の外枠 (画像の座標)。正解の盤は SFEN の盤の部分 (例: lnsgkgsnl/1r5b1/...)
"""
import sys

import numpy as np
import torch
from PIL import Image

from common import CELL, CLASSES, KINDS
from train import Net, normalize

SFEN = {"k": "K", "r": "R", "b": "B", "g": "G", "s": "S", "n": "N", "l": "L", "p": "P"}


def parse_sfen_board(sfen):
    rows = []
    for part in sfen.split("/"):
        row, promo = [], False
        for ch in part:
            if ch.isdigit():
                row += ["empty"] * int(ch)
            elif ch == "+":
                promo = True
            else:
                kind = ("+" if promo else "") + SFEN[ch.lower()]
                row.append(("b" if ch.isupper() else "w") + kind)
                promo = False
        rows.append(row)
    return rows


def main():
    path, l, t, r, b, sfen = sys.argv[1], *map(float, sys.argv[2:6]), sys.argv[6]
    img = Image.open(path).convert("RGB")
    truth = parse_sfen_board(sfen)
    model = Net()
    model.load_state_dict(torch.load("data/model.pt", map_location="cpu"))
    model.eval()
    cw, ch = (r - l) / 9, (b - t) / 9
    cells = []
    for row in range(9):
        for col in range(9):
            box = (l + col * cw, t + row * ch, l + (col + 1) * cw, t + (row + 1) * ch)
            cells.append(np.asarray(img.crop(tuple(map(int, box))).resize((CELL, CELL), Image.BILINEAR).convert("L")))
    with torch.no_grad():
        probs = torch.softmax(model(normalize(torch.from_numpy(np.stack(cells)).unsqueeze(1))), 1).numpy()
    wrong = 0
    for i, p in enumerate(probs):
        got, want = CLASSES[p.argmax()], truth[i // 9][i % 9]
        if got != want:
            wrong += 1
            print(f"{9 - i % 9}{'一二三四五六七八九'[i // 9]}: want {want} got {got} ({p.max():.2f})")
    print(f"{81 - wrong}/81 correct")


if __name__ == "__main__":
    main()
