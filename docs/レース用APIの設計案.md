# レース用 API の設計案

レースのプラグイン（以下「レース側」）が、Man10Vehicle の車を扱うための窓口。0.3.0 で足す予定で、まだ実装していない。

## 考え方

- **中心は「確保」。** レース側は、参加者が運転している車を 1 台ずつ確保する。確保している間だけ、車をしまえない・強化できないなどの決まりが効き、解放すると元に戻る。
- **通知は、確保した車の分だけ届く。** Bukkit のイベントにすると、レースと関係のない車の分まで毎 tick 流れるため、確保のときに渡したリスナーを直接呼ぶ。
- **車は、参加者が自分で出して乗っておく。** 鍵と合鍵の確認は、運転席に座るときに済んでいる。レース側は鍵を扱わない。
- コース・周回・順位・計時・記録・お金は、すべてレース側が持つ。

## 窓口

パッケージは `red.man10.man10vehicle.api`。`server.servicesManager.load(VehicleApi::class.java)` で受け取る。すべてメインスレッドから呼ぶ。

```kotlin
interface VehicleApi {
    /** 使える車種の一覧。レースの参加条件の確認と、ランキングの表示名に使う。 */
    val models: List<ModelInfo>

    /** [player] が運転している車。運転していなければ null。展示している車は含まない。 */
    fun drivenBy(player: Player): VehicleInfo?

    /**
     * [player] が運転している車を確保する。運転していないか、すでに確保されている車なら null。
     * [plugin] が無効になったら、自動で解放する。
     */
    fun hold(plugin: Plugin, player: Player, rules: HoldRules, listener: HoldListener): VehicleHold?
}

class ModelInfo(val id: String, val displayName: String)

/** 受け取った時点の車の状態。 */
class VehicleInfo(
    val id: UUID,
    val model: ModelInfo,
    /** 強化のレベル。キーは config.yml と同じ名前（speed・acceleration など）。 */
    val upgrades: Map<String, Int>,
    val durability: Int,
    val damage: Int,
    val isHeld: Boolean,
)

/** 確保している間の決まり。レースの種類ごとに変える。 */
class HoldRules(
    /** 衝突・落下・水没で傷むかどうか。 */
    val takesDamage: Boolean,
    /** 走っているほかの車とぶつかるかどうか。false なら、お互いにすり抜ける。 */
    val collides: Boolean,
)

interface VehicleHold {
    /** 確保したときの車の状態。記録には、この車種と強化を残す。 */
    val vehicle: VehicleInfo
    val driver: UUID
    /** 参加者がいま運転席にいるかどうか。 */
    val isDriven: Boolean
    /** 底面の中心。 */
    val location: Location
    /** ブロック/tick。後退中はマイナス。 */
    val speed: Double

    /** true の間、車はその場から動かない。スタート前に使う。 */
    var isFrozen: Boolean

    /** 同じワールドの [ground] へ、乗っている人ごと動かして止める。置く場所が空いていなければ、動かさずに false。 */
    fun moveTo(ground: Location, heading: Float): Boolean

    /** 降りてしまった参加者を、運転席に座らせ直す。 */
    fun seatDriver(): Boolean

    fun release()
}

interface HoldListener {
    /** 車が動いた tick ごとに届く。 */
    fun onMove(hold: VehicleHold, move: VehicleMove) {}

    /** 参加者が運転席を離れた（降りた・死んだ・ログアウトした）。確保は続く。 */
    fun onDriverLeft(hold: VehicleHold) {}

    /** 傷まない決まりの車が、水か溶岩に沈んだ。沈むたびに 1 回だけ届く。 */
    fun onSunk(hold: VehicleHold) {}

    /** 車がワールドから消えた。確保はもう終わっている。 */
    fun onLost(hold: VehicleHold, reason: LostReason) {}
}

/** サーバー tick [tick] の間の動き。[from] から [to] へまっすぐ進んだ。どちらも底面の中心。 */
class VehicleMove(val tick: Int, val from: Vector, val to: Vector)

enum class LostReason { WRECKED, REMOVED }
```

## 確保している間の決まり

| 操作・出来事 | 確保中の扱い |
|---|---|
| マスターキー・合鍵でしまう | 断る |
| 合鍵を無効にする、合鍵の期限が切れる | しまわない。解放した後、1 分以内にしまう |
| 参加者が別の車を出す、別の車の運転席に座る | 断る（今の仕様では、先に出していた車がしまわれるため） |
| 展示する | 断る |
| だれも乗らないまま時間が経つ | しまわない |
| 強化・強化の取り消し・修理 | 断る。直前に支払いが済んでいた強化は、解放したときに反映する |
| 塗装・パーツの交換 | そのまま使える |
| 参加者以外が運転席に座る | 断る |
| 管理者の鍵の再発行、使えるワールドの変更、ほかの鯖とのロックの食い違い | 今までどおりしまい、`onLost`（`REMOVED`）で知らせる |

`takesDamage = false` の車は、廃車にも爆発にもならない。水に沈んだときは `onSunk` が届くので、チェックポイントに戻すかリタイアにするかは、レース側が決める。

## 計時とチェックポイント

- 車は 1 tick の中ではまっすぐ進む。`from` と `to` を結んだ線がゲートと交わる割合を出せば、0.05 秒より細かく測れて、速い車もゲートをすり抜けない。
- タイムは、実時間ではなく tick で数える。車は tick ごとに進むので、鯖が重くなっても記録が不利にならない。
- `onMove` は、その tick にすべての車が動き終わってから届く。順番は `onMove`、`onSunk`、`onLost`。ゴールと同じ tick に廃車になった車は、ゴールしたことになる。
- `moveTo` で動かした分は `onMove` に含めない。次の `from` は、動かした先になる。

## レース側の決まり

- `paper-plugin.yml` の依存に `Man10Vehicle`（`load: BEFORE`、`required: true`、`join-classpath: true`）を書く。ビルドでは Man10Vehicle の jar を `compileOnly` で使い、自分の jar には入れない。
- Kotlin の標準ライブラリは両方の jar に別々に入る。API に Kotlin だけの型（関数型・`Pair`・`Result` など）を出すと、プラグインをまたいだときに別の型とみなされるので、Java と Bukkit の型と、このパッケージの型だけを使う。
- 速度計はアクションバーに出続ける。ラップや順位は、サイドバーかボスバーに出す。

## 実装の分け方

ブランチは `feat/vehicle-api` の 1 つ。コミットは次の順に分ける。

1. 出ている車に、強化のレベルを持たせる（いまは計算済みの性能しか持っていない）
2. 確保の仕組みと、しまう・強化するなどの操作を断る処理
3. 傷まない・すり抜ける決まり
4. 止めておく・動かす
5. `api` パッケージの公開と、動きの通知

乗ったままの長い距離の移動（`moveTo`）だけは、クライアントでの見え方が読めないので、実機で確かめる。

## 入れないもの

- 登録のない貸し出し車（参加は自分の車か合鍵の車だけなので）
- 全員の性能をそろえる機能（クラス分けは、車種と強化の上限で足りるので）
