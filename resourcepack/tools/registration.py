"""車種を「アイテム + 番号」でリソースパックに登録する、アイテムモデル定義を作る。

Man10 のリソースパックと同じ方式で、置き場所もそれに合わせる。プラグインは、車体を金のシャベルで、
タイヤを minecraft:air のアイテムモデルで表示し、どの車種かを custom_model_data の最初の数で伝える。
どちらもゲームに元からあるアイテムモデルなので、リソースパックを入れていない人には、車体が金のシャベルに見え、
タイヤは見えない。
"""

# モデルとテクスチャの置き場所。assets/minecraft/models と assets/minecraft/textures の下で、この後ろに車種の名前が続く。
CATEGORY = "man10/vehicle"

BODY = "golden_shovel"
WHEEL = "air"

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
