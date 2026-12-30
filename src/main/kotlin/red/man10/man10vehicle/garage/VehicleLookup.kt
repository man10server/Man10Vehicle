package red.man10.man10vehicle.garage

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.isCurrent
import red.man10.man10vehicle.message.Messages
import red.man10.man10vehicle.model.VehicleModel
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.SpareKey
import red.man10.man10vehicle.storage.VehicleRecord
import red.man10.man10vehicle.storage.VehicleRepository
import java.util.UUID
import java.util.logging.Level

/** 鍵に対応する車を探す。対応する車がなければ、問い合わせたプレイヤーにその理由を伝える。 */
class VehicleLookup(
    private val plugin: Plugin,
    private val repository: VehicleRepository,
    private val background: Background,
    private val keys: VehicleKeys,
    private val settings: SettingsStore,
) {

    /** [player] が利き手に持っている鍵。持っていないか、持っているのが合鍵なら、鍵を持つように伝えて null を返す。 */
    fun heldKey(player: Player): KeyData? {
        val item = player.inventory.itemInMainHand
        val key = keys.read(item)
        if (key == null) {
            val isSpare = keys.readSpare(item) != null
            player.sendMessage(Messages.error(if (isSpare) "合鍵ではできません。マスターキーを手に持って実行してください。" else "車の鍵を手に持って実行してください。"))
        }
        return key
    }

    /**
     * [key] の車を読み込んで [then] に渡す。鍵で開けられる車がなければ、その理由を [player] に伝えて null を渡す。
     * その間に [player] がログアウトしたか（入り直した場合も含む）、プラグインが無効になったときも null を渡す。呼び出し側は車に処理中の印を付けているので、
     * 印を外すために必ず結果を受け取る必要がある。
     */
    fun lookUp(player: Player, key: KeyData, then: (VehicleRecord?) -> Unit) {
        load(player, key.vehicleId, { repository.find(key.vehicleId) }, then) { record ->
            when {
                record == null -> "この鍵の車は登録されていません。"
                record.keyVersion != key.version -> "この鍵は無効になっています。"
                else -> null
            }
        }
    }

    /** 合鍵 [spare] で使える車と、その合鍵の登録情報を読み込んで [then] に渡す。使えないときのことは [lookUp] と同じ。 */
    fun lookUpSpare(player: Player, spare: SpareData, then: (Borrowed?) -> Unit) {
        val read = {
            repository.findSpare(spare.spareId)?.let { key -> repository.find(key.vehicleId)?.let { Borrowed(it, key) } }
        }
        load(player, spare.vehicleId, read, then) { found ->
            when {
                found == null || !found.key.enabled -> "この合鍵は無効になっています。"
                found.key.isExpired -> "この合鍵は期限が切れています。"
                else -> null
            }
        }
    }

    /** 合鍵 [key] と、それで使える車 [record]。 */
    class Borrowed(val record: VehicleRecord, val key: SpareKey)

    /** 車 [vehicle] について [read] で読んだものを [then] に渡す。[problemOf] が理由を返したら、それを [player] に伝えて null を渡す。 */
    private fun <T> load(player: Player, vehicle: UUID, read: () -> T?, then: (T?) -> Unit, problemOf: (T?) -> String?) {
        background.run(vehicle, read) { result ->
            // 無効になる途中で、新しい支払いを始めたり、車を出したりしない。
            if (!player.isCurrent || !plugin.isEnabled) return@run then(null)
            val found = result.getOrNull()
            result.exceptionOrNull()?.let { plugin.logger.log(Level.SEVERE, "車 $vehicle を読み込めませんでした", it) }
            val problem = if (result.isFailure) Messages.DATABASE_DOWN else problemOf(found)
            if (problem != null) player.sendMessage(Messages.error(problem))
            then(if (problem == null) found else null)
        }
    }

    /** [record] の車種。その車種のファイルがなくなっているか、誤りがあって使えなければ、[player] にそう伝えて null を返す。 */
    fun modelOf(player: Player, record: VehicleRecord): VehicleModel? {
        val model = settings.current.model(record.model)
        if (model == null) {
            plugin.logger.warning("車 ${record.id} の車種 ${record.model} は使えません。vehicles フォルダにファイルがないか、ファイルに誤りがあります")
            player.sendMessage(Messages.error("この車の車種は現在このサーバーで使えません。"))
        }
        return model
    }

    /** [record] の車種の名前。config.yml にその車種がもうなければ、config.yml で使っていた名前を返す。 */
    fun modelName(record: VehicleRecord): String = modelName(record.model)

    fun modelName(model: String): String = settings.current.model(model)?.displayName ?: model
}
