package red.man10.man10vehicle.api

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.function.Consumer

/**
 * レースのような、ほかのプラグインが車を扱うための窓口。`server.servicesManager.load(VehicleApi::class.java)` で受け取る。
 *
 * 車は、1 台ずつ確保して扱う。確保している間は、車の持ち主も含めて、だれも車をしまったり強化したりできない。
 * 確保の持ち主は、プレイヤーではなくプラグイン。プラグインが無効になったら、その確保はすべて解放する。
 *
 * すべてサーバースレッドから呼ぶ。渡したリスナーなども、サーバースレッドで呼ばれる。
 *
 * このパッケージには、Kotlin だけの型（関数型や Pair など）を出さない。Kotlin の標準ライブラリはプラグインごとに入っているので、
 * プラグインをまたぐと別の型とみなされる。
 */
interface VehicleApi {

    /** 使える車種。設定を読み直すと変わる。 */
    val models: List<ModelInfo>

    /** [player] が運転している車。運転していなければ null。展示している車は含まない。 */
    fun drivenBy(player: Player): VehicleInfo?

    /** [player] が運転している車を、[plugin] のものとして確保する。確保できなければ、理由を [player] に伝えて null を返す。 */
    fun holdDriven(plugin: Plugin, player: Player, terms: HoldTerms, listener: HoldListener): VehicleHold?

    /**
     * [player] が利き手に持っている鍵か合鍵の車を、[plugin] のものとして確保する。車は出ていなくてよく、出ていればしまう。
     * 鍵が使えるかをデータベースで確かめてから、確保したものを [then] に渡す。
     * 確保できなければ、理由を [player] に伝えて null を渡す。
     */
    fun holdByKey(plugin: Plugin, player: Player, terms: HoldTerms, listener: HoldListener, then: Consumer<VehicleHold?>)
}

/** 車種。[id] は車種のファイルの名前、[displayName] はプレイヤーに見せる名前。 */
class ModelInfo(val id: String, val displayName: String)

/** 受け取った時点の車の状態。 */
class VehicleInfo(
    val id: UUID,
    val model: ModelInfo,
    /** 強化のレベル。すべての項目が入っている。キーは config.yml と同じ名前（speed、acceleration など）。 */
    val upgrades: Map<String, Int>,
    val durability: Int,
    /** 受けているダメージ。[durability] に届いた車は廃車になっている。 */
    val damage: Int,
)
