# レース用 API の設計案

レースのプラグイン（以下「レース側」）が、Man10Vehicle の車を扱うための窓口。0.3.0 で足す予定で、まだ実装していない。

## 考え方

- **中心は「確保」。** レース側は、参加者の車を 1 台ずつ確保する。確保している間だけ、車をしまえない・強化できないなどの決まりが効き、解放すると元に戻る。確保の持ち主は、プレイヤーではなくプラグイン。
- **確保の入口は 2 つ。** レースは、鍵か合鍵を手に持って参加コマンドを打ったときに確保する。タイムアタックは、フリー走行中の車をそのまま確保する。
- **確保の一覧は Man10Vehicle が持つ。** レース側が止まったり解放を忘れたりしたときの後始末も、Man10Vehicle がする。
- **通知は、確保した車の分だけ届く。** Bukkit のイベントにすると、レースと関係のない車の分まで毎 tick 流れるため、確保のときに渡したリスナーを直接呼ぶ。
- コース・周回・順位・計時・記録・お金は、すべてレース側が持つ。

## 窓口

パッケージは `red.man10.man10vehicle.api`。`server.servicesManager.load(VehicleApi::class.java)` で受け取る。すべてメインスレッドから呼ぶ。

```kotlin
interface VehicleApi {
    /** 使える車種の一覧。レースの参加条件の確認と、ランキングの表示名に使う。 */
    val models: List<ModelInfo>

    /** [player] が運転している車。運転していなければ null。展示している車は含まない。 */
    fun drivenBy(player: Player): VehicleInfo?

    /** [player] が運転している車を確保する（タイムアタック用）。確保できなければ、理由を本人に伝えて null を返す。 */
    fun holdDriven(plugin: Plugin, player: Player, terms: HoldTerms, listener: HoldListener): VehicleHold?

    /**
     * [player] が手に持っている鍵か合鍵の車を確保する（レースの参加用）。車は出ていなくてよい。
     * 鍵が使えるかをデータベースで確かめてから、メインスレッドで [then] に渡す。確保できなければ、理由を本人に伝えて null を渡す。
     */
    fun holdByKey(plugin: Plugin, player: Player, terms: HoldTerms, listener: HoldListener, then: Consumer<VehicleHold?>)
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
)

/** 確保している間の決まり。レースの種類ごとに変える。 */
class HoldTerms(
    /** 操作を断るときの文に使う呼び名。「レース中」なら「レース中のため車をしまえません。」になる。 */
    val label: String,
    /** 衝突・落下・水没で傷むかどうか。 */
    val takesDamage: Boolean,
    /** 走っているほかの車とぶつかるかどうか。false なら、お互いにすり抜ける。 */
    val collides: Boolean,
    /** 確保していられる時間の上限。過ぎたら自動で解放する。 */
    val limit: Duration,
)

interface VehicleHold {
    /** 確保したときの車の状態。参加条件の確認と記録には、この車種と強化を使う。 */
    val vehicle: VehicleInfo
    val driver: UUID
    /** 確保が続いているかどうか。 */
    val isActive: Boolean
    /** 参加者がいま運転席にいるかどうか。 */
    val isDriven: Boolean
    /** 底面の中心。車が出ていなければ null。 */
    val location: Location?
    /** ブロック/tick。後退中はマイナス。 */
    val speed: Double

    /** true の間、車はその場から動かない。スタート前に使う。 */
    var isFrozen: Boolean

    /**
     * 車を [ground] に置いて止め、参加者を運転席に座らせる。グリッドに並べるときと、チェックポイントに戻すときに使う。
     * 出ていなければ出し、出ていれば動かす。置く場所が空いていないか、参加者を座らせられなければ、何もせずに false。
     */
    fun place(ground: Location, heading: Float): Boolean

    /** 確保をやめる。[putAway] なら車もしまう。そうでなければ、車はその場に残り、ふだんの決まりに戻る。 */
    fun release(putAway: Boolean)
}

interface HoldListener {
    /** 車が動いた tick ごとに届く。 */
    fun onMove(hold: VehicleHold, move: VehicleMove) {}

    /** 参加者が運転席を離れた（降りた・死んだ・ログアウトした）。確保は続く。 */
    fun onDriverLeft(hold: VehicleHold) {}

    /** 傷まない決まりの車が、水か溶岩に沈んだ。沈むたびに 1 回だけ届く。 */
    fun onSunk(hold: VehicleHold) {}

    /** [VehicleHold.release] を呼んでいないのに、確保が終わった。 */
    fun onEnded(hold: VehicleHold, reason: EndReason) {}
}

/** サーバー tick [tick] の間の動き。[from] から [to] へまっすぐ進んだ。どちらも底面の中心。 */
class VehicleMove(val tick: Int, val from: Vector, val to: Vector)

enum class EndReason {
    /** 廃車になった。 */
    WRECKED,
    /** 車がしまわれた（管理者の鍵の再発行など）。 */
    REMOVED,
    /** [HoldTerms.limit] を過ぎた。 */
    TIMED_OUT,
    /** 管理者がコマンドで解放した。 */
    BY_ADMIN,
}
```

## 使い方の流れ

**レース**

1. 鍵か合鍵を手に持って参加コマンドを打つ。レース側が `holdByKey` を呼び、受け取った `vehicle` が参加条件に合わなければ `release` して断る。
2. 参加を取り消したら `release` する。
3. スタート前に `place` でグリッドに並べ、`isFrozen` を true にする。スタートで false に戻す。
4. ゴールかリタイアで `release(putAway = true)` を呼ぶ。

参加した時点で確保するので、スタートを待つ間、その車は使えない。賭けを受け付けた後に、車が出られなくなったり、性能を変えられたりするのを防ぐため。

**タイムアタック**

1. フリー走行中に、運転手がコマンドを打つ。レース側が `holdDriven` を、`collides = false` で呼ぶ。
2. 終わったとき、やめたとき、降りたときに `release(putAway = false)` を呼ぶ。車はその場に残り、フリー走行に戻る。

## 確保している間の決まり

車の持ち主も含めて、どのプレイヤーの操作も同じように断る。参加者ができるのは、運転・ライト・クラクション・乗り降りだけ。

| 操作・出来事 | 確保中の扱い |
|---|---|
| マスターキー・合鍵で出す、しまう | 断る |
| 合鍵を無効にする、合鍵の期限が切れる | そのまま走れる。解放した後、1 分以内にしまう |
| 参加者が別の車を出す、別の車の運転席に座る | 断る（今の仕様では、先に出していた車がしまわれるため） |
| 展示する | 断る |
| だれも乗らないまま時間が経つ | しまわない |
| 強化・強化の取り消し・修理・塗装・パーツの交換 | 断る。支払いの処理中の車は、確保のほうを断る |
| 参加者以外が運転席に座る | 断る |
| 別のプラグインが確保する、参加者が 2 台目を確保する | 断る |
| 管理者の鍵の再発行、使えるワールドの変更、ほかの鯖とのロックの食い違い | 今までどおりしまい、`onEnded`（`REMOVED`）で知らせる |

ほかの鯖では、確保中の車を出せない（今の鯖間のロックが効く）。マスターキーを使った強化や塗装は、ほかの鯖では断れないが、レースは確保したときの性能のまま走り、次に車を出したときから反映される。

`takesDamage = false` の車は、廃車にも爆発にもならない。水に沈んだときは `onSunk` が届くので、チェックポイントに戻すかリタイアにするかは、レース側が決める。

## 確保したままにしない仕組み

どれも Man10Vehicle が見る。

| 起きること | 後始末 |
|---|---|
| レース側のプラグインが無効になった | そのプラグインの確保をすべて解放する |
| レース側が解放を忘れた、途中で止まった | `limit` を過ぎたら解放し、ログに警告を出して `onEnded`（`TIMED_OUT`）で知らせる |
| それでも困ったとき | `/vehicle admin release <プレイヤー>` で解放する |
| レース側のリスナーで例外が出た | ログに出して、車は走らせ続ける。ほかの車にも影響させない |
| 鯖が落ちた | 確保はメモリーにだけ置くので、残らない。鯖間のロックは、今までどおり 5 分で切れる |

参加者が降りたりログアウトしたりしたときは、`onDriverLeft` で知らせるだけで、解放はしない。リタイアにするか待つかは、レースの決まりなので、レース側が決める。

## 計時とチェックポイント

- 車は 1 tick の中ではまっすぐ進む。`from` と `to` を結んだ線がゲートと交わる割合を出せば、0.05 秒より細かく測れて、速い車もゲートをすり抜けない。
- タイムは、実時間ではなく tick で数える。車は tick ごとに進むので、鯖が重くなっても記録が不利にならない。
- `onMove` は、その tick にすべての車が動き終わってから届く。順番は `onMove`、`onSunk`、`onEnded`。ゴールと同じ tick に廃車になった車は、ゴールしたことになる。
- `place` で動かした分は `onMove` に含めない。次の `from` は、動かした先になる。

## レース側の決まり

- `paper-plugin.yml` の依存に `Man10Vehicle`（`load: BEFORE`、`required: true`、`join-classpath: true`）を書く。ビルドでは Man10Vehicle の jar を `compileOnly` で使い、自分の jar には入れない。
- Kotlin の標準ライブラリは両方の jar に別々に入る。API に Kotlin だけの型（関数型・`Pair`・`Result` など）を出すと、プラグインをまたいだときに別の型とみなされるので、Java と Bukkit の型と、このパッケージの型だけを使う。
- 速度計はアクションバーに出続ける。ラップや順位は、サイドバーかボスバーに出す。

## 実装の分け方

ブランチは `feat/vehicle-api` の 1 つ。コミットは次の順に分ける。

1. 出ている車に、強化のレベルを持たせる（いまは計算済みの性能しか持っていない）
2. 確保の仕組みと、しまう・強化するなどの操作を断る処理、確保したままにしない仕組み
3. 傷まない・すり抜ける決まり
4. 止めておく・置く
5. `api` パッケージの公開と、動きの通知

乗ったままの長い距離の移動（出ている車の `place`）だけは、クライアントでの見え方が読めないので、実機で確かめる。おかしければ、出し直す形にする。

## 入れないもの

- 登録のない貸し出し車（参加は自分の車か合鍵の車だけなので）
- 全員の性能をそろえる機能（クラス分けは、車種と強化の上限で足りるので）
