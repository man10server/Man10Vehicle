# サンプルのリソースパック

config.yml に最初から入っている 2 車種（`chiron`、`cybertruck`）を描くためのリソースパックです。
Man10 のリソースパックにある車のモデルを、色やパーツを変えられる形に作り直したもので、
新しい車種を作るときの見本にもなります。

## 使い方

- 試すとき: `./gradlew samplePack` で `build/resourcepack/Man10Vehicle-sample-pack.zip` ができます。
  サーバーリソースパックとして配るか、クライアントの resourcepacks フォルダに入れます。
- 本番のパックに入れるとき: `pack/assets/man10vehicle` を、そのパックの `assets` にコピーします。
  ほかの名前空間のファイルには触れません。

対応バージョンは 1.21.8（pack_format 64）です。

## 構成

```
pack/assets/man10vehicle/
  items/<車種>.json              アイテムモデル定義。下のパーツを 1 つの見た目にまとめる
  models/<車種>/
    base.json                    インベントリでの見え方（display）。各パーツの親
    body.json                    車体。塗装する面は白いテクスチャ + 色番号（tintindex）
    pattern.json                 模様を貼るための、車体より少しだけ大きい重ねモデル
    pattern_<模様>.json          pattern.json のテクスチャを差し替えたもの
    wheels.json                  タイヤ 4 本と、リムの絵を貼る板
    wheels_<リム>.json           wheels.json のリムのテクスチャを差し替えたもの
    wing.json                    リアウイング（chiron のみ）
    glass.json                   窓。半透明のテクスチャ
  textures/item/vehicle/         上のモデルが使うテクスチャ
```

## 見た目が変わる仕組み

プラグインは、車体を表示するアイテムに 2 種類の値を付けます。どちらも `custom_model_data` コンポーネントです。

- **色**（`colors`）: モデルの `tints` が読み、同じ番号の `tintindex` を持つ面をその色で塗ります。
  テクスチャの色に掛け算されるので、塗る面のテクスチャは白（濃淡を付けるならグレー）で描きます。
- **パーツ**（`strings`）: アイテムモデル定義の `select` が読み、名前が一致したモデルに切り替えます。
  どれにも一致しなければ `fallback` のモデルになります。

サンプルの割り当ては次のとおりです。

| | chiron | cybertruck |
|---|---|---|
| colors[0] | ボディ | ボディ |
| colors[1] | サブカラー（後ろ半分とウイング） | 模様 |
| colors[2] | 模様 | ホイール |
| colors[3] | ホイール | - |
| strings[0] | 模様: `stripe` / `flame` / `checker`（それ以外は模様なし） | 同じ |
| strings[1] | ホイール: `sport` / `dish`（それ以外は標準） | 同じ |
| strings[2] | `wing` でリアウイングあり | - |

config.yml では、車種ごとの `colors` と `options` がこの並びに対応します。`colors` の 1 番目が colors[0]、
`options` の 1 番目で選ばれている選択肢の `id` が strings[0] です。

## 車種を作るときの決まり

- **位置と向き**: 車体の底面の中心を (8, 0, 8) に置き、前を北（-Z）に向けます。
  プラグインはこの点を地面に置き、北を進行方向として扱います。
- **大きさ**: 1 つのモデルは -16〜32 の範囲（3 ブロック立方）に収めます。
  実際の大きさは config.yml の `scale` で拡大します。
- **テクスチャの場所**: `textures/item/` か `textures/block/` の下に置きます。それ以外の場所は、
  アトラスの設定を足さないと読み込まれません。
- **窓**: 運転席からの視界になるので、透けるテクスチャにします。ほかのパーツより後に描かれるよう、
  アイテムモデル定義の `models` の最後に置きます。
- **パーツの display**: `composite` でまとめるモデルは、それぞれが自分の `display` で変形されます。
  ずれないように、全パーツで同じ `display` を使います（サンプルでは `base.json` を親にしています）。

## ツール

`tools/` は、このサンプルを作るのに使ったスクリプトです。Python 3 だけで動きます。

- `convert.py <man10_resource_pack の場所>`: Man10 のリソースパックのモデルから `pack/` を作り直します。
  車種ごとの設定（ホイールの位置、塗装するテクスチャ、窓）は、ファイル冒頭の `CARS` にあります。
- `preview.py 出力.png モデル.json...`: モデルを横・上・前・斜めから描いた画像を作ります。
  ゲームを起動せずに形を確かめるためのもので、テクスチャは単色で描かれます。
