"""車種を「アイテム + 番号」でリソースパックに登録する、アイテムモデル定義を作る。

Man10 のリソースパックと同じ方式で、置き場所もそれに合わせる。プラグインは、車体を金のシャベルで、
タイヤを minecraft:air のアイテムモデルで表示し、どの車種かを custom_model_data の最初の数で伝える。
どちらもゲームに元からあるアイテムモデルなので、リソースパックを入れていない人には、車体が金のシャベルに見え、
タイヤは見えない。

ワールドでは、プラグインは窓を車体とは別に表示する。ゲームは、車体（ブロックのアイテムに持たせてある）を
半透明の窓より必ず先に描くので、窓越しの車体が消えずに見える。そのために、車体の登録は
「窓を外した車体」と「窓だけ」のどちらも描けるようにしておく（body）。
前輪と一緒に回すハンドルも、同じように車体とは別に表示する。
"""

# モデルとテクスチャの置き場所。assets/minecraft/models と assets/minecraft/textures の下で、この後ろに車種の名前が続く。
CATEGORY = "man10/vehicle"

BODY = "golden_shovel"
WHEEL = "air"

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

EMPTY = {"type": "minecraft:empty"}


def flagged(index, on, off=EMPTY):
    """custom_model_data.flags の [index] 番目が立っていれば [on]、立っていなければ [off] を表示する。"""
    return {"type": "minecraft:condition", "property": "minecraft:custom_model_data", "index": index, "on_true": on, "on_false": off}


def body(parts, glass=None, steering=None):
    """車体の登録。[parts] は窓とハンドル以外の部品、[glass] は窓（なければ None）。

    [steering] は、回るハンドルの (車体の中の位置に置いたモデル, ハンドルの中心を基準にしたモデル)。なければ None。
    プラグインは、後のほうを車体とは別に表示して回す。

    フラグのないアイテム（画面のスロットに表示するもの）は、窓とハンドルまで含めた車全体を描く。
    窓は、向こうに見える部品が先に描かれるよう、最後に置く。
    """
    parts = list(parts)
    if steering is not None:
        parts.append(flagged(STEERING_APART, EMPTY, steering[0]))
    if glass is not None:
        parts.append(flagged(GLASS_APART, EMPTY, glass))
    car = {"type": "minecraft:composite", "models": parts}
    if steering is not None:
        car = flagged(STEERING_ONLY, steering[1], car)
    if glass is not None:
        car = flagged(GLASS_ONLY, glass, car)
    return car


def in_hand(width, length):
    """幅 [width]・長さ [length]（モデルの単位）の車を、手に持ったときの表示設定（display）。

    ミニカーの大きさに縮める。ほかの人からは、前を向けて水平に持って見える。自分の視点では、画面の右下に、
    後ろ斜め上から見た車が出る。左手は、ゲームが右手の設定を左右反対にして使う。
    """
    held, seen = (round(size / max(width, length), 4) for size in (HELD_SIZE, SEEN_SIZE))
    return {
        "thirdperson_righthand": {"rotation": [90, 0, 0], "translation": [0, 0, round(8 * held, 4)], "scale": [held] * 3},
        "firstperson_righthand": {"rotation": [0, -45, 0], "translation": [0, round(2.7 + 8 * seen, 4), 0], "scale": [seen] * 3},
    }


# 手に持ったときの、車の長いほうの辺の大きさ（モデルの単位。16 で 1 ブロック）。ほかの人から見たときと、自分の視点で見たとき。
HELD_SIZE = 9
SEEN_SIZE = 6.5

# 登録のない番号で表示するもの。ゲームの元の見た目と同じにする。
UNREGISTERED = {
    BODY: {"type": "minecraft:model", "model": "minecraft:item/golden_shovel"},
    WHEEL: {"type": "minecraft:empty"},
}

# テクスチャを textures/man10 から読むための設定（atlases/blocks.json）。ゲームは、すべてのリソースパックのこの設定を
# 足し合わせて使う。Man10 のリソースパックには同じものがすでに入っている。
ATLAS = {"sources": [{"type": "minecraft:directory", "source": "man10", "prefix": "man10/"}]}


def definition(item, registered):
    """番号からモデルへの対応 [registered] を、[item]（BODY か WHEEL）のアイテムモデル定義にする。"""
    entries = []
    for number in sorted(registered):
        entries.append({"threshold": number, "model": registered[number]})
        # range_dispatch は「渡された数以下で、最も大きい番号」を選ぶ。登録のない次の番号で、元の見た目に戻す。
        if number + 1 not in registered:
            entries.append({"threshold": number + 1, "model": UNREGISTERED[item]})
    return {
        "model": {
            "type": "minecraft:range_dispatch",
            "property": "minecraft:custom_model_data",
            "entries": entries,
            "fallback": UNREGISTERED[item],
        }
    }
