# サンプルのリソースパック

プラグインに最初から入っている車種（`plugins/Man10Vehicle/vehicles/tofu.yml`）を描くためのリソースパックです。

| フォルダ | 中身 |
|---|---|
| `sample/` | 見本の車「トフ」（車種 id `tofu`、番号 17）のリソースパック。形の違うホイール 3 種類が入っている |
| `iwagame/` | 車種「イワガメ」のエンジン音と、`sounds.json` に書き足す項目（車のモデルは入っていない） |
| `blockbench/` | 車を作るための Blockbench のテンプレートと、書き出しプラグイン |
| `tools/` | 土台のテンプレートを作るスクリプト |

新しい車種は、`blockbench/` のテンプレートとプラグインで作ります。使い方は
[docs/車をテンプレートから作る.md](../docs/車をテンプレートから作る.md)、書き出されるファイルの決まりと、
色やパーツが切り替わる仕組みは [docs/車モデルの作り方.md](../docs/車モデルの作り方.md) にあります。
見本の車の元のファイルは `blockbench/car_template.bbmodel`（完成車のテンプレート）で、`sample/` はそれを書き出したものです。

置き場所と登録の方式は、Man10 のリソースパックに合わせています。車は金のシャベル（`items/golden_shovel.json`）に、
車種ごとの番号で登録します。番号は、車種のファイルの `custom_model_data` です。
ゲームに元からあるアイテムなので、リソースパックを入れていない人には、車が金のシャベルに見えます。

## 使い方

- 試すとき: `./gradlew samplePack` で `build/resourcepack/Man10Vehicle-sample-pack.zip` ができます。
  サーバーリソースパックとして配るか、クライアントの resourcepacks フォルダに入れます。
- 車モデルを作る人に渡すとき: `./gradlew sampleCarPack` で `build/resourcepack/Man10Vehicle-sample-car-pack.zip` ができます。
  同じリソースパックに、Blockbench のテンプレートとプラグイン、作り方の説明（README.md・TEMPLATE.md）を添えたものです。
- Man10 のリソースパックに入れるとき: 車種のモデルとテクスチャのフォルダ（`models/man10/vehicle/<車種>/` と
  `textures/man10/vehicle/<車種>/`）をコピーし、`items/golden_shovel.json` には、その車種の項目だけを書き足します。
  `textures/man10/common/` は、Man10 のリソースパックに初めから入っているので、コピーしません。
  このファイルをファイルごと上書きすると、ほかの乗り物の登録が消えます。番号は、空いているものに付け替えます。
  Blockbench の書き出しプラグインで Man10 のリソースパックのフォルダを選べば、ここまでを自動で行います。
  エンジン音を使うときは、`sounds/man10/engine/<車種>/` をコピーし、`sounds.json` にその項目だけを書き足します（こちらは手作業です）。

このパックを Man10 のリソースパックと同時に有効にすると、`items/golden_shovel.json` はこのパックのものだけが使われ、
Man10 側の金のシャベルの乗り物は、ただの金のシャベルに見えます。

対応バージョンは 1.21.8（pack_format 64）です。

## 見本を作り直す

見本（`sample/`）は、スクリプトではなく Blockbench で書き出します。作り直す手順は次のとおりです。

1. Blockbench に `blockbench/man10_vehicle.js` を入れ、`blockbench/car_template.bbmodel` を開きます。
2. 「車の設定」で、車種 id を `tofu`、表示名を `トフ`、番号を `17` にします（保存はしません。テンプレートは、車種 id と表示名を空にしてあります）。
3. `sample/assets/minecraft/` の `items`・`models`・`textures` を消してから（音は残します）、「書き出し」で `sample/` を選びます。
4. 書き出された `sample/tofu.yml` の中身を、`src/main/resources/vehicles/tofu.yml` の設定の部分（先頭の説明のコメントより後ろ）に写し、ファイルは消します。
   エンジン音（`engine`）は書き出されないので、元の行を残します。

## ツール

`tools/` のスクリプトは、`engine.py` を除いて Python 3 だけで動きます。

- `template.py`: 土台だけのテンプレート（`blockbench/chassis_template.bbmodel`）を作り直します。タイヤやハンドルの形と、素材の色は `parts.py` にあります。
- `preview.py 出力.png モデル.json...`: モデルを横・上・前・斜めから描いた画像を作ります。
  ゲームを起動せずに形を確かめるためのもので、テクスチャは単色で描かれます。
- `engine.py 車種 録音を置いたフォルダ 出力フォルダ`: 実車の録音から、エンジン音（`sounds/man10/engine/<車種>/`）を作ります。
  これだけは numpy と soundfile が要ります。録音は、次のファイル名で 1 つのフォルダに置きます（Freesound のものは試聴用の ogg）。

  | 車種 | 使い道 | ファイル名 | 録音 | ライセンス |
  |---|---|---|---|---|
  | `tofu` | アイドリング | `509628.ogg` | [4A-GE Engine Starting and Loop](https://freesound.org/s/509628/)（qopsinonstudios） | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
  | `tofu` | 走行中（高回転）・空ぶかし | `F20C.ogg` | [2002-Honda-F20C.ogg](https://commons.wikimedia.org/wiki/File:2002-Honda-F20C.ogg)（Tyler Riddle） | [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) |
  | `tofu` | 響きの手本 | `509626.ogg` | [4A-GE Engine Loop 1](https://freesound.org/s/509626/)（qopsinonstudios） | CC0 |
  | `iwagame` | アイドリング | `522225.ogg` | [Vehicle_Car_Peugeot_308_Idle_Exterior_Loop_Mono_02](https://freesound.org/s/522225/)（Nox_Sound） | CC0 |
  | `iwagame`・`tofu` | 走行中（`tofu` は中低回転）・`iwagame` の空ぶかし | `183654.ogg` | [DynoJet Scion FR-S](https://freesound.org/s/183654/)（dezoris） | CC0 |

  `tofu` の音は、狙いどおりにならず見直し中なので、まだどこにも入れていません。作り方だけを `engine.py` に残しています。
  CC BY の 2 つは、音を配るときに、作者名・ライセンス・加工したことの表示が要ります。
