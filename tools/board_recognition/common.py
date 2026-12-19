# 盤面認識の学習とアプリで共有する定義。クラスの並びはアプリの BoardRecognizer.kt と同じにする
CELL = 48  # モデルに入れる1マスの画像の大きさ (グレースケール CELL x CELL)

# 駒の種類 (アプリの PieceType と同じ並び) と、成っているかどうか
BASE = ["K", "R", "B", "G", "S", "N", "L", "P"]
PROMOTABLE = ["R", "B", "S", "N", "L", "P"]
KINDS = BASE + ["+" + p for p in PROMOTABLE]  # 14 種類

# 0 = 空きマス、1..14 = 先手の駒、15..28 = 後手の駒
CLASSES = ["empty"] + ["b" + k for k in KINDS] + ["w" + k for k in KINDS]
NUM_CLASSES = len(CLASSES)  # 29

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


def class_index(kind: str, gote: bool) -> int:
    return 1 + KINDS.index(kind) + (14 if gote else 0)
