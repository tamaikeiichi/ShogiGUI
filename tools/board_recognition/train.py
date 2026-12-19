"""マスの画像を 29 クラス (空き・先手14種・後手14種) に分ける小さな CNN を学習し、アプリ用の重みを書き出す。

使い方: python train.py --train data/train.npz --val data/val.npz
書き出し先: app/src/main/assets/board_cnn.weights (アプリの BoardRecognizer.kt が読む)
"""
import argparse
import os
import struct

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

from common import CELL, CLASSES, IN_CH, NUM_CLASSES

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
CHANNELS = [16, 32, 64, 64]  # 畳み込み 4 段 (それぞれ 2x2 の最大値プーリングで半分にする)
HIDDEN = 128


class Net(nn.Module):
    def __init__(self):
        super().__init__()
        convs, bns = [], []
        cin = IN_CH
        for c in CHANNELS:
            convs.append(nn.Conv2d(cin, c, 3, padding=1, bias=False))
            bns.append(nn.BatchNorm2d(c))
            cin = c
        self.convs = nn.ModuleList(convs)
        self.bns = nn.ModuleList(bns)
        side = CELL // (2 ** len(CHANNELS))
        self.fc1 = nn.Linear(cin * side * side, HIDDEN)
        self.fc2 = nn.Linear(HIDDEN, NUM_CLASSES)
        self.drop = nn.Dropout(0.3)

    def forward(self, x):
        for conv, bn in zip(self.convs, self.bns):
            x = F.max_pool2d(F.relu(bn(conv(x))), 2)
        x = torch.flatten(x, 1)
        return self.fc2(self.drop(F.relu(self.fc1(x))))


def as_batch(x) -> torch.Tensor:
    """numpy の (n, IN_CH, CELL, CELL) を torch に"""
    return torch.from_numpy(x) if not isinstance(x, torch.Tensor) else x


def normalize(x_uint8: torch.Tensor) -> torch.Tensor:
    """明るさは 1 枚ごとに平均 0・標準偏差 1 に、赤さは平均を引いて 32 で割る (アプリでも同じことをする)。
    赤さを標準偏差で割らないのは、赤い字がないマスの小さなむらを大きくしないため"""
    x = x_uint8.float()
    g = x[:, :1]
    m = g.mean(dim=(1, 2, 3), keepdim=True)
    s = g.std(dim=(1, 2, 3), keepdim=True).clamp_min(8.0)
    r = x[:, 1:2]
    return torch.cat([(g - m) / s, (r - r.mean(dim=(1, 2, 3), keepdim=True)) / 32.0], 1)


def export(model: Net, path: str):
    """BatchNorm を畳み込みに畳み込んで、float32 の little endian で書き出す。
    形式: "SGCN" / 版 / クラス数 / 畳み込みの段数 / 各段 [出力ch, 入力ch, 重み(out,in,3,3), バイアス(out)] /
    全結合 2 層 [出力, 入力, 重み(out,in), バイアス(out)]"""
    model.eval()
    with open(path, "wb") as f:
        f.write(b"SGCN")
        f.write(struct.pack("<iiii", 1, NUM_CLASSES, CELL, len(CHANNELS)))
        for conv, bn in zip(model.convs, model.bns):
            scale = bn.weight / torch.sqrt(bn.running_var + bn.eps)
            w = conv.weight * scale[:, None, None, None]
            b = bn.bias - bn.running_mean * scale
            f.write(struct.pack("<ii", w.shape[0], w.shape[1]))
            f.write(w.detach().cpu().numpy().astype("<f4").tobytes())
            f.write(b.detach().cpu().numpy().astype("<f4").tobytes())
        for fc in (model.fc1, model.fc2):
            f.write(struct.pack("<ii", fc.weight.shape[0], fc.weight.shape[1]))
            f.write(fc.weight.detach().cpu().numpy().astype("<f4").tobytes())
            f.write(fc.bias.detach().cpu().numpy().astype("<f4").tobytes())
    print("exported", path, os.path.getsize(path), "bytes")


def evaluate(model, x, y, dev, bs=2048):
    model.eval()
    correct = 0
    confusion = np.zeros((NUM_CLASSES, NUM_CLASSES), dtype=np.int64)
    with torch.no_grad():
        for i in range(0, len(x), bs):
            xb = normalize(as_batch(x[i:i + bs]).to(dev))
            p = model(xb).argmax(1).cpu().numpy()
            for t, q in zip(y[i:i + bs], p):
                confusion[t, q] += 1
            correct += (p == y[i:i + bs]).sum()
    return correct / len(x), confusion


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--train", default=os.path.join(HERE, "data/train.npz"))
    ap.add_argument("--val", default=os.path.join(HERE, "data/val.npz"))
    ap.add_argument("--epochs", type=int, default=20)
    # スマホで撮って直した写真のマス (real.py で作る)。数が少ないので何倍かに増やして混ぜる
    ap.add_argument("--extra", default=None)
    ap.add_argument("--extra-repeat", type=int, default=5)
    ap.add_argument("--out", default=os.path.join(REPO, "app/src/main/assets/board_cnn.weights"))
    ap.add_argument("--checkpoint", default=os.path.join(HERE, "data/model.pt"))
    a = ap.parse_args()
    dev = "cuda" if torch.cuda.is_available() else "cpu"
    tr, va = np.load(a.train), np.load(a.val)
    x_all, y_all = tr["x"], tr["y"]
    if a.extra and os.path.exists(a.extra):
        ex = np.load(a.extra)
        x_all = np.concatenate([x_all] + [ex["x"]] * a.extra_repeat)
        y_all = np.concatenate([y_all] + [ex["y"]] * a.extra_repeat)
        print("extra", a.extra, len(ex["y"]), "x", a.extra_repeat, flush=True)
    xt = torch.from_numpy(x_all).to(dev)
    yt = torch.from_numpy(y_all).to(dev)
    model = Net().to(dev)
    opt = torch.optim.AdamW(model.parameters(), lr=2e-3, weight_decay=1e-4)
    steps = a.epochs * ((len(xt) + 255) // 256)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=3e-3, total_steps=steps)
    for ep in range(a.epochs):
        model.train()
        perm = torch.randperm(len(xt), device=dev)
        total = 0.0
        for i in range(0, len(xt), 256):
            idx = perm[i:i + 256]
            xb = normalize(xt[idx])
            # 明暗の反転 (ダークモードの盤) もときどき混ぜる
            flip = torch.rand(len(idx), 1, 1, 1, device=dev) < 0.1
            xb = torch.cat([torch.where(flip, -xb[:, :1], xb[:, :1]), xb[:, 1:]], 1)
            loss = F.cross_entropy(model(xb), yt[idx], label_smoothing=0.05)
            opt.zero_grad()
            loss.backward()
            opt.step()
            sched.step()
            total += loss.item() * len(idx)
        acc, _ = evaluate(model, va["x"], va["y"], dev)
        print(f"epoch {ep + 1}: loss {total / len(xt):.4f}  val acc {acc:.4f}", flush=True)
    acc, conf = evaluate(model, va["x"], va["y"], dev)
    worst = sorted(((conf[t, q], CLASSES[t], CLASSES[q]) for t in range(NUM_CLASSES) for q in range(NUM_CLASSES) if t != q), reverse=True)[:10]
    print("most confused:", worst)
    torch.save(model.state_dict(), a.checkpoint)
    export(model.cpu(), a.out)
    export_parity(model.cpu(), va["x"][:8], os.path.join(REPO, "app/src/test/resources/board_cnn_parity.dat"))


def export_parity(model, x, path):
    """アプリの CNN の計算が PyTorch と同じになるかを確かめるテスト用に、入力画像と出力 (logits) を書き出す。
    形式: 枚数 n / 画像 (n, IN_CH, CELL, CELL) の uint8 / logits (n, クラス数) の float32"""
    model.eval()
    with torch.no_grad():
        logits = model(normalize(as_batch(x))).numpy()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(struct.pack("<i", len(x)))
        f.write(x.astype(np.uint8).tobytes())
        f.write(logits.astype("<f4").tobytes())
    print("parity", path)


if __name__ == "__main__":
    main()
