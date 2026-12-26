# サンプルのリソースパック

config.yml に最初から入っている車種を描くためのリソースパックです。2 つに分かれています。

| フォルダ | 車種（番号） | 中身 |
|---|---|---|
| `sample/` | `sample`（17） | 車モデルを作る人向けの見本。オリジナルの車 1 台と、ホイール 3 種類・エアロ 3 種類だけが入っている |
| `pack/` | `chiron`（18）、`cybertruck`（19） | Man10 のリソースパックにある車のモデルを、色やパーツを変えられる形に作り直したもの |

新しい車種は、`blockbench/` のテンプレートとプラグインで作ります。使い方は
[docs/車をテンプレートから作る.md](../docs/車をテンプレートから作る.md)、書き出されるファイルの決まりは
[docs/車モデルの作り方.md](../docs/車モデルの作り方.md) にあります。
テンプレートは `tools/template.py` が `tools/sample.py` の車から作ります。`tools/sample.py` を変えたら、これも実行し直します。
`pack/` の 2 車種は実在の車を元にしたモデルなので、新しい車種の見本にはしません。

置き場所と登録の方式は、Man10 のリソースパックに合わせています。車は金のシャベル（`items/golden_shovel.json`）に、
車種ごとの番号で登録します。番号は config.yml の `custom_model_data` です。
ゲームに元からあるアイテムなので、リソースパックを入れていない人には、車が金のシャベルに見えます。

## 使い方

- 試すとき: `./gradlew samplePack` で `build/resourcepack/Man10Vehicle-sample-pack.zip` ができます（3 車種すべて入り）。
  サーバーリソースパックとして配るか、クライアントの resourcepacks フォルダに入れます。
- 車モデルを作る人に渡すとき: `./gradlew sampleCarPack` で `build/resourcepack/Man10Vehicle-sample-car-pack.zip` ができます。
  `sample/` だけのリソースパックに、Blockbench のテンプレートとプラグイン、作り方の説明（README.md・TEMPLATE.md）を添えたものです。
- Man10 のリソースパックに入れるとき: 車種のモデルとテクスチャのフォルダ（`models/man10/vehicle/<車種>/` と
  `textures/man10/vehicle/<車種>/`）をコピーし、`items/golden_shovel.json` には、その車種の項目だけを書き足します。
  `textures/man10/common/` は、Man10 のリソースパックに初めから入っているので、コピーしません。
  このファイルをファイルごと上書きすると、ほかの乗り物の登録が消えます。番号は、空いているものに付け替えます。

このパックを Man10 のリソースパックと同時に有効にすると、`items/golden_shovel.json` はこのパックのものだけが使われ、
Man10 側の金のシャベルの乗り物は、ただの金のシャベルに見えます。

対応バージョンは 1.21.8（pack_format 64）です。

以下は `pack/` の説明です。

## 構成

```
pack/assets/minecraft/
  atlases/blocks.json            textures/man10 のテクスチャを読み込むための設定
  items/golden_shovel.json       車のアイテムモデル定義。番号で車種を選び、下のパーツを 1 つの見た目にまとめる
  models/man10/vehicle/<車種>/
    base.json                    インベントリでの見え方（display）。各パーツの親
    body.json                    車体。塗装する面は白いテクスチャ + 色番号（tintindex）
    pattern.json                 模様を貼るための、車体より少しだけ大きい重ねモデル
    wheels.json                  タイヤ 4 本と、リムの絵を貼る板
    wheel.json                   タイヤ 1 本。モデルの中心に置き、リムの板を両側に付けたもの
    glass.json                   窓。半透明のテクスチャ
    wing_<種類>.json             リアウイング（chiron のみ）
    guard.json                   グリルガード（cybertruck のみ）
    neon.json                    車体の下の光。発光する面（light_emission）で作る
    beacon.json                  屋根の回転灯。点滅はテクスチャのアニメーション
    sticker.json                 ドアに貼るステッカーの板
    lamp_brake.json              点灯したブレーキランプ。元のランプに重ねて描く、発光する面
    lamp_head.json               点灯したヘッドライト
    <パーツ>_<種類>.json         上のモデルのテクスチャだけを差し替えたもの（模様・リム・窓・ステッカー）
  textures/man10/vehicle/common/ 上のモデルが使うテクスチャ
```

## 見た目が変わる仕組み

プラグインは、車体を表示するアイテムに 3 種類の値を付けます。どれも `custom_model_data` コンポーネントです。

- **番号**（`floats` の最初の数）: アイテムモデル定義の `range_dispatch` が読み、その番号に登録された車種を選びます。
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
| colors[3] | ホイール | トリム（ガードも同じ色） |
| colors[4] | トリム | ネオン |
| colors[5] | ネオン | - |
| strings[0] | 模様: `stripe` / `flame` / `checker` | 同じ |
| strings[1] | ホイール: `sport` / `dish`（それ以外は標準） | 同じ |
| strings[2] | リアウイング: `sport` / `gt` | 窓: `smoke` / `dark`（それ以外は標準） |
| strings[3] | 窓: `smoke` / `dark`（それ以外は標準） | ネオン: `on` |
| strings[4] | ネオン: `on` | 回転灯: `red` / `blue` / `amber` |
| strings[5] | 回転灯: `red` / `blue` / `amber` | ステッカー: `number` / `star` |
| strings[6] | ステッカー: `number` / `star` | グリルガード: `guard` |

走行中に変わる状態は `custom_model_data` の `flags` で渡ります。`flags[0]` がブレーキランプ、`flags[1]` がヘッドライトで、
立っている間だけ、アイテムモデル定義の `condition` が光っているランプのモデルを重ねます。

config.yml の車種に `wheels` を書くと、プラグインはタイヤ 4 本を車体とは別に表示して、回転・操舵させます。
このとき車体のアイテムには `flags[2]` が立つので、車体側のアイテムモデル定義はそれを見て `wheels.json` を外します。
タイヤのアイテムには車体と同じ番号・`colors`・`strings` が渡り、`flags[7]` が立ちます。同じ番号の定義は、それを見て
タイヤ 1 本（`wheel.json`）だけを描き、リムの種類と色を読みます。

config.yml の車種に `glass: true` を書くと、プラグインは窓も車体とは別に表示します。ゲームが車体を窓より先に描くようになり、
窓越しの車体が消えて見えるのを防げます。車体のアイテムには `flags[3]` が立つので、車体側の定義はそれを見て `glass.json` を外します。
窓のアイテムには `flags[4]` が立ち、同じ番号の定義が窓だけを描きます（[車モデルの作り方](../docs/車モデルの作り方.md) の 5 章）。

config.yml の車種に `steering` を書くと、プラグインはハンドルも車体とは別に表示して、前輪と一緒に回します。
車体のアイテムには `flags[5]` が立って `steering.json` が外れ、ハンドルのアイテムには `flags[6]` が立って `steering_turn.json` だけが描かれます。

どれにも一致しない値のときは、そのパーツは付きません（ホイールと窓は標準のものになります）。

色の付け方は 3 通り使っています。プレイヤーが選んだ色で塗るもの（ボディ・トリム・ネオンなど）、
パックの側で決めた色で塗るもの（回転灯の赤・青・黄。同じモデルを色だけ変えて使い回す）、
テクスチャの色をそのまま出すもの（ステッカー）です。

config.yml では、車種ごとの `colors` と `options` がこの並びに対応します。`colors` の 1 番目が colors[0]、
`options` の 1 番目で選ばれている選択肢の `id` が strings[0] です。

## ツール

`tools/` は、このサンプルを作るのに使ったスクリプトです。Python 3 だけで動きます。

- `sample.py`: `sample/` を作り直します。車の形は、ファイルの中の寸法と箱の並びで決まっています。
  1 色のテクスチャは、Man10 のリソースパックの共通のもの（`textures/man10/common/`）を指し、使う分だけを `sample/` にも入れます。
- `convert.py <man10_resource_pack の場所>`: Man10 のリソースパックのモデルから `pack/` を作り直します。
  車種ごとの設定（番号、ホイールの位置、塗装するテクスチャ、窓）は、ファイル冒頭の `CARS` にあります。
  `pack/` の番号の登録には見本の車の分も入れるので、`sample.py` で登録を変えたら、これも実行し直します。
- `registration.py`: 番号での登録（`items/golden_shovel.json`）を組み立てる部分です。上の 2 つが使います。
- `preview.py 出力.png モデル.json...`: モデルを横・上・前・斜めから描いた画像を作ります。
  ゲームを起動せずに形を確かめるためのもので、テクスチャは単色で描かれます。
