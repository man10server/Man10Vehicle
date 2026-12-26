"""車種を「アイテム + 番号」でリソースパックに登録する、アイテムモデル定義を作る。

Man10 のリソースパックと同じ方式で、置き場所もそれに合わせる。プラグインは、車を金のシャベルのアイテムモデルで
表示し、どの車種かを custom_model_data の最初の数で伝える。ゲームに元からあるアイテムモデルなので、
リソースパックを入れていない人には、車が金のシャベルに見える。

ワールドでは、プラグインは窓を車体とは別に表示する。ゲームは、車体（ブロックのアイテムに持たせてある）を
半透明の窓より必ず先に描くので、窓越しの車体が消えずに見える。そのために、車体の登録は
「窓を外した車体」と「窓だけ」のどちらも描けるようにしておく（body）。
前輪と一緒に回すハンドルと、転がるタイヤも、同じように車体とは別に表示する。
"""

# モデルとテクスチャの置き場所。assets/minecraft/models と assets/minecraft/textures の下で、この後ろに車種の名前が続く。
CATEGORY = "man10/vehicle"

# 車を登録するアイテム。
ITEM = "golden_shovel"
# 見本の車（../sample）を登録する番号。Man10 のリソースパックでは、金のシャベルの 1〜16 番がほかの乗り物に使われている。
SAMPLE_NUMBER = 17

# プラグインが立てるフラグ（custom_model_data の flags の番号）。
BRAKING = 0
HEADLIGHTS = 1
# 立っていると、車体のモデルからタイヤ・窓を外す。プラグインが、それを別に表示している。
WHEELS_APART = 2
GLASS_APART = 3
# 立っていると、窓だけを描く。
GLASS_ONLY = 4
# ハンドルも、窓と同じ。立っていると車体のモデルからハンドルを外すフラグと、ハンドルだけを描くフラグ。
STEERING_APART = 5
STEERING_ONLY = 6
# 立っていると、タイヤ 1 本だけを描く。車体のモデルからタイヤを外すフラグは、上の WHEELS_APART。
WHEEL_ONLY = 7

EMPTY = {"type": "minecraft:empty"}


def flagged(index, on, off=EMPTY):
    """custom_model_data.flags の [index] 番目が立っていれば [on]、立っていなければ [off] を表示する。"""
    return {"type": "minecraft:condition", "property": "minecraft:custom_model_data", "index": index, "on_true": on, "on_false": off}


def car(parts, glass=None, steering=None, wheel=None):
    """車 1 台の登録。[parts] は窓とハンドル以外の部品、[glass] は窓（なければ None）。

    [steering] は、回るハンドルの (車体の中の位置に置いたモデル, ハンドルの中心を基準にしたモデル)。なければ None。
    プラグインは、後のほうを車体とは別に表示して回す。
    [wheel] は、タイヤ 1 本だけのモデル（なければ None）。プラグインは、それを車体とは別に表示して転がす。
    車体に付いたままのタイヤは、[parts] の中に、WHEELS_APART が立っていないときだけ描くものとして入れておく。

    フラグのないアイテム（画面のスロットに表示するもの）は、窓とハンドルまで含めた車全体を描く。
    窓は、向こうに見える部品が先に描かれるよう、最後に置く。
    """
    parts = list(parts)
    if steering is not None:
        parts.append(flagged(STEERING_APART, EMPTY, steering[0]))
    if glass is not None:
        parts.append(flagged(GLASS_APART, EMPTY, glass))
    whole = {"type": "minecraft:composite", "models": parts}
    if steering is not None:
        whole = flagged(STEERING_ONLY, steering[1], whole)
    if glass is not None:
        whole = flagged(GLASS_ONLY, glass, whole)
    if wheel is not None:
        whole = flagged(WHEEL_ONLY, wheel, whole)
    return whole


def display(width, length, height):
    """幅 [width]・長さ [length]・高さ [height]（モデルの単位）の車の表示設定（display）。

    画面のスロットでは、斜めから見た姿が、スロットに収まる最大の大きさになるようにする。
    それ以外では、車の長いほうの辺が決まった大きさになるように縮める。手に持ったときは、ミニカーの大きさになる。
    左手は、ゲームが右手の設定を左右反対にして使う。額縁では、車を真上から見た向きで飾る。
    """
    icon = 19.0 / (0.72 * (width + length))

    def sized(size):
        return [round(size / max(width, length), 4)] * 3

    return {
        "gui": {"rotation": [24, 135, 0], "translation": [0, (8 - height / 2) * icon, 0], "scale": [icon] * 3},
        "ground": {"scale": sized(DROPPED_SIZE)},
        "fixed": {"rotation": [-90, 45, 0], "translation": [0, 0, -4], "scale": sized(FRAMED_SIZE)},
        "thirdperson_righthand": {"rotation": [12, 33, 34], "scale": sized(HELD_SIZE)},
        "firstperson_righthand": {"rotation": [15, 118, 0], "translation": [5.25, 2.5, 0], "scale": sized(SEEN_SIZE)},
        "head": {"translation": [0, 8.5, 0], "scale": sized(WORN_SIZE)},
    }


# 画面のスロット以外で表示するときの、車の長いほうの辺の大きさ（モデルの単位。16 で 1 ブロック）。
# 順に、手に持った姿をほかの人から見たとき、自分の視点で見たとき、地面に落ちたとき、頭に載せたとき、額縁に入れたとき。
HELD_SIZE = 10
SEEN_SIZE = 20
DROPPED_SIZE = 10
WORN_SIZE = 10
FRAMED_SIZE = 31.2

# 登録のない番号で表示するもの。ゲームの元の見た目と同じにする。
UNREGISTERED = {"type": "minecraft:model", "model": "minecraft:item/golden_shovel"}

# テクスチャを textures/man10 から読むための設定（atlases/blocks.json）。ゲームは、すべてのリソースパックのこの設定を
# 足し合わせて使う。Man10 のリソースパックには同じものがすでに入っている。
ATLAS = {"sources": [{"type": "minecraft:directory", "source": "man10", "prefix": "man10/"}]}


def definition(registered):
    """番号から車への対応 [registered] を、アイテムモデル定義（items/golden_shovel.json）にする。"""
    entries = []
    for number in sorted(registered):
        entries.append({"threshold": number, "model": registered[number]})
        # range_dispatch は「渡された数以下で、最も大きい番号」を選ぶ。登録のない次の番号で、元の見た目に戻す。
        if number + 1 not in registered:
            entries.append({"threshold": number + 1, "model": UNREGISTERED})
    return {
        "model": {
            "type": "minecraft:range_dispatch",
            "property": "minecraft:custom_model_data",
            "entries": entries,
            "fallback": UNREGISTERED,
        }
    }
