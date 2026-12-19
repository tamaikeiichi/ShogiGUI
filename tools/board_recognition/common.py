# 盤面認識の学習とアプリで共有する定義。クラスの並びはアプリの BoardRecognizer.kt と同じにする
CELL = 48  # モデルに入れる1マスの画像の大きさ (CELL x CELL)
# 入力は 2 枚: 明るさと赤さ (R - G)。成駒は赤い字のことが多く (将棋ウォーズ・実物の駒)、金と全 (成銀) のように
# 形がほとんど同じ駒を色で見分けられる。アプリの BoardRecognizer.kt でも同じ計算をする
IN_CH = 2

# 駒の種類 (アプリの PieceType と同じ並び) と、成っているかどうか
BASE = ["K", "R", "B", "G", "S", "N", "L", "P"]
PROMOTABLE = ["R", "B", "S", "N", "L", "P"]
KINDS = BASE + ["+" + p for p in PROMOTABLE]  # 14 種類

# 0 = 空きマス、1..14 = 先手の駒、15..28 = 後手の駒
# 29 = 駒ではないもの (名前などの字・記号・駒の一部)、30..37 = 持ち駒の数 2..9 (「2」「二」など)。
# 盤の外の持ち駒を探すときに、駒と数と、それ以外を見分けるのに使う
OTHER = 29
DIGIT0 = 30  # DIGIT0 + (n - 2) が数 n
CLASSES = ["empty"] + ["b" + k for k in KINDS] + ["w" + k for k in KINDS] + ["other"] + [f"n{n}" for n in range(2, 10)]
NUM_CLASSES = len(CLASSES)  # 38

# 駒の字の書き方。アプリやサイトによって違う字を使うので、どれでも同じクラスになるよう学習する
LABELS = {
    "K": ["玉", "王"],
    "R": ["飛"], "+R": ["龍", "竜"],
    "B": ["角"], "+B": ["馬"],
    "G": ["金"],
    "S": ["銀"], "+S": ["全", "成銀"],
    "N": ["桂"], "+N": ["圭", "成桂"],
    "L": ["香"], "+L": ["杏", "成香"],
    "P": ["歩"], "+P": ["と"],
}
# 本物の駒や大盤の駒に書かれた 2 字の名前 (縦に 2 字)
FULL_LABELS = {
    "K": ["玉将", "王将"], "R": ["飛車"], "+R": ["龍王", "竜王"], "B": ["角行"], "+B": ["龍馬", "竜馬"],
    "G": ["金将"], "S": ["銀将"], "N": ["桂馬"], "L": ["香車"], "P": ["歩兵"],
}


def class_index(kind: str, gote: bool) -> int:
    return 1 + KINDS.index(kind) + (14 if gote else 0)


def cell_array(img):
    """PIL の画像 (1 マス分、大きさは何でもよい) をモデルの入力 (IN_CH, CELL, CELL) の uint8 にする"""
    import numpy as np
    from PIL import Image
    a = np.asarray(img.convert("RGB").resize((CELL, CELL), Image.BILINEAR), dtype=np.float32)
    return rgb_to_input(a)


def rgb_to_input(a):
    """(H, W, 3) の float の RGB から、明るさと赤さの 2 枚 (uint8) を作る"""
    import numpy as np
    g = a[..., 0] * 0.299 + a[..., 1] * 0.587 + a[..., 2] * 0.114
    r = np.clip(a[..., 0] - a[..., 1], 0, 255)
    return np.stack([g, r]).clip(0, 255).astype(np.uint8)
