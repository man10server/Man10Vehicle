# レース用 API

レースのプラグイン（以下「レース側」）が、Man10Vehicle の車を扱うための窓口。パッケージは `red.man10.man10vehicle.api`。
個々のメソッドの説明は、[VehicleApi.kt](../src/main/kotlin/red/man10/man10vehicle/api/VehicleApi.kt) と [VehicleHold.kt](../src/main/kotlin/red/man10/man10vehicle/api/VehicleHold.kt) にある。

## 考え方

- **中心は「確保」。** レース側は、参加者の車を 1 台ずつ確保する。確保している間だけ、車をしまえない・強化できないなどの決まりが効き、解放すると元に戻る。確保の持ち主は、プレイヤーではなくプラグイン。
- **確保の入口は 2 つ。** レースは、鍵か合鍵を手に持って参加コマンドを打ったときに確保する（`holdByKey`）。タイムアタックは、フリー走行中の車をそのまま確保する（`holdDriven`）。
- **確保の一覧は Man10Vehicle が持つ。** レース側が止まったり解放を忘れたりしたときの後始末も、Man10Vehicle がする。
- **知らせは、確保した車の分だけ届く。** Bukkit のイベントではなく、確保のときに渡した `HoldListener` を直接呼ぶ。レースと関係のない車の分まで、毎 tick 流さないため。
- コース・周回・順位・計時・記録・お金は、すべてレース側が持つ。

## 準備

`paper-plugin.yml` に依存を書く。

```yaml
dependencies:
  server:
    Man10Vehicle:
      load: BEFORE
      required: true
      join-classpath: true
```

ビルドでは Man10Vehicle の jar を `compileOnly` で使い、自分の jar には入れない。窓口は、有効化のときに受け取る。

```kotlin
val api = checkNotNull(server.servicesManager.load(VehicleApi::class.java))
```

## 使い方

**レース**

```kotlin
// 参加コマンド。鍵は利き手に持っている。確保できなければ、理由は Man10Vehicle が本人に伝えている。
val terms = HoldTerms("レース中", takesDamage = true, collides = true, limit = Duration.ofMinutes(30))
api.holdByKey(this, player, terms, listener) { hold ->
    if (hold == null) return@holdByKey
    // 車種や強化が参加条件に合わなければ、解放して断る。
    if (hold.vehicle.model.id !in allowedModels) return@holdByKey hold.release(false)
    entries += hold
}

// スタート前。グリッドに並べて、合図まで止めておく。
hold.isFrozen = true
if (!hold.place(grid, yaw)) { /* ログアウトした、塞がれている、など */ }

// スタート。
hold.isFrozen = false

// ゴールかリタイア。
hold.release(putAway = true)
```

参加した時点で確保するので、スタートを待つ間、その車は使えない。賭けを受け付けた後に、車が出られなくなったり、性能を変えられたりするのを防ぐため。

**タイムアタック**

```kotlin
// フリー走行中のコマンド。ほかの車をすり抜ける。
val hold = api.holdDriven(this, player, HoldTerms("タイムアタック中", false, collides = false, Duration.ofMinutes(10)), listener) ?: return

// 終わったとき、やめたとき、降りたとき。車はその場に残り、フリー走行に戻る。
hold.release(putAway = false)
```

## 計時とチェックポイント

- 車は 1 tick の中ではまっすぐ進む。`VehicleMove` の `from` と `to` を結んだ線がゲートと交わる割合を足せば、0.05 秒より細かく測れて、速い車もゲートをすり抜けない。
- タイムは、実時間ではなく tick で数える。車は tick ごとに進むので、鯖が重くなっても記録が不利にならない。
- 知らせは、その tick にすべての車が動き終わってから、`onDriverLeft`、`onMove`、`onSunk`、`onEnded` の順に届く。ゴールと同じ tick に廃車になった車は、ゴールしたことになる。
- `place` で動かした分は `onMove` に含まない。次の `from` は、置いた先になる。

## 確保している間の決まり

車の持ち主も含めて、どのプレイヤーの操作も同じように断る。参加者ができるのは、運転・ライト・クラクション・乗り降りだけ。

| 操作・出来事 | 確保中の扱い |
|---|---|
| マスターキー・合鍵で出す、しまう | 断る |
| 合鍵を無効にする、合鍵の期限が切れる | そのまま走れる。解放した後、1 分以内にしまう |
| 参加者が別の車を出す、別の車の運転席に座る | 断る |
| 展示する | 断る |
| だれも乗らないまま時間が経つ | しまわない |
| 強化・強化の取り消し・修理・塗装・パーツの交換 | 断る。支払いの処理中の車は、確保のほうを断る |
| 参加者以外が運転席に座る | 断る。助手席には、だれでも座れる |
| 別のプラグインが確保する、参加者が 2 台目を確保する | 断る |
| 管理者の鍵の再発行、使えるワールドの変更、ほかの鯖とのロックの食い違い | 今までどおりしまい、`onEnded`（`REMOVED`）で知らせる |

ほかの鯖では、確保中の車を出せない（鯖間のロックが効く）。マスターキーを使った強化や塗装は、ほかの鯖では断れないが、レースは確保したときの性能のまま走り、次に車を出したときから反映される。

`takesDamage = false` の車は、廃車にも爆発にもならない。水や溶岩に沈んだときは `onSunk` が届くので、チェックポイントに戻すかリタイアにするかは、レース側が決める。

参加者が降りたりログアウトしたりしたときは、`onDriverLeft` で知らせるだけで、解放はしない。

## 確保したままにしない仕組み

| 起きること | 後始末 |
|---|---|
| レース側のプラグインが無効になった | そのプラグインの確保をすべて解放する |
| レース側が解放を忘れた、途中で止まった | `limit` を過ぎたら解放し、ログに警告を出して `onEnded`（`TIMED_OUT`）で知らせる |
| それでも困ったとき | `/vehicle admin release <プレイヤー>` で解放する |
| レース側のリスナーで例外が出た | ログに出して、車は走らせ続ける |
| 鯖が落ちた | 確保はメモリーにだけ置くので、残らない。鯖間のロックは、今までどおり 5 分で切れる |

## 注意

- すべてサーバースレッドから呼ぶ。
- API に Kotlin だけの型（関数型・`Pair`・`Result` など）を足さない。Kotlin の標準ライブラリは両方の jar に別々に入るので、プラグインをまたぐと別の型とみなされる。
- 速度計はアクションバーに出続ける。ラップや順位は、サイドバーかボスバーに出す。
- 出ている車を `place` で動かせるのは、同じワールドの中だけ。`holdByKey` は出ている車を先にしまうので、最初の `place` では、車を使えるワールドならどこにでも置ける。
