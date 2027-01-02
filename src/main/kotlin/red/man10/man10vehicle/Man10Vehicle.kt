package red.man10.man10vehicle

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.ServicePriority
import org.bukkit.plugin.java.JavaPlugin
import red.man10.man10vehicle.api.VehicleApi
import red.man10.man10vehicle.command.VehicleCommand
import red.man10.man10vehicle.config.MysqlSettings
import red.man10.man10vehicle.config.SettingsStore
import red.man10.man10vehicle.garage.AppearanceMenus
import red.man10.man10vehicle.garage.Dealer
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.HistoryRecorder
import red.man10.man10vehicle.garage.Menu
import red.man10.man10vehicle.garage.MenuClicks
import red.man10.man10vehicle.garage.Parking
import red.man10.man10vehicle.garage.SpareKeys
import red.man10.man10vehicle.garage.TuningMenus
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.garage.VehicleLookup
import red.man10.man10vehicle.garage.VehicleLocks
import red.man10.man10vehicle.garage.Vouchers
import red.man10.man10vehicle.garage.Workshop
import red.man10.man10vehicle.hold.HoldDesk
import red.man10.man10vehicle.storage.Background
import red.man10.man10vehicle.storage.Database
import red.man10.man10vehicle.storage.MemoryVehicleRepository
import red.man10.man10vehicle.storage.MysqlVehicleRepository
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.payment.Payments
import red.man10.man10vehicle.payment.Tickets
import red.man10.man10vehicle.vehicle.DrivingAreas
import red.man10.man10vehicle.vehicle.VehicleManager
import java.util.logging.Level

/** プラグインの入口。設定を読み、各クラスを組み立てて、イベントとコマンドを登録する。 */
// open は、テストで継承するため（MockBukkit は、プラグインを継承したクラスを作って読み込む）。storage も、テストで差し替える。
open class Man10Vehicle : JavaPlugin() {

    private val database = Database(logger)

    // 有効化のときに作る。作るとタスクを開始するが、プラグインは有効になる前にタスクを開始できない。
    private var background: Background? = null
    private var vehicles: VehicleManager? = null
    private var history: HistoryRecorder? = null
    private var parking: Parking? = null

    // 車が走れる場所。WorldGuard がなければ null で、どこでも走れる。
    private var areas: DrivingAreas? = null

    override fun onLoad() {
        // WorldGuard は、有効になった後ではフラグを受け付けない。
        if (server.pluginManager.getPlugin("WorldGuard") == null) return
        areas = try {
            WorldGuardAreas.register()
        } catch (e: IllegalStateException) {
            logger.log(Level.WARNING, "WorldGuard にフラグを登録できませんでした。車で入れない場所の設定は効きません", e)
            null
        }
    }

    override fun onEnable() {
        val initial = try {
            SettingsStore.read(this)
        } catch (e: IllegalArgumentException) {
            logger.severe("設定に誤りがあるため、プラグインを無効にします: ${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }

        val repository = storage(initial.mysql)
        val settings = SettingsStore(this, initial)

        val keys = VehicleKeys(this) { settings.current.key }
        val vehicles = VehicleManager(this, keys, settings, areas).also { vehicles = it }
        val tickets = Tickets(this) { settings.current.ticket }
        val payments = Payments(this, tickets)
        val background = Background(this).also { background = it }
        if (initial.mysql.enabled && !database.isConnected) reconnect(initial.mysql, background)
        val lookup = VehicleLookup(this, repository, background, keys, settings)
        val spares = SpareKeys(this, repository, background, keys, lookup, vehicles, settings)
        val vouchers = Vouchers(this) { settings.current.voucher }
        val dealer = Dealer(this, repository, background, keys, vouchers, payments, settings)
        val locks = VehicleLocks(this, repository, background, vehicles)
        val history = HistoryRecorder(this, repository, background, payments, settings, vehicles).also { history = it }
        val parking = Parking(this, repository, background, keys, lookup, vehicles, locks, history, settings).also { parking = it }
        val garage = Garage(this, repository, keys, background, lookup, vehicles, locks, parking, spares, payments, settings)
        val workshop = Workshop(this, repository, background, lookup, keys, vehicles, payments, history, parking, settings)
        val appearance = AppearanceMenus(this, workshop, lookup, keys, payments, settings)
        val menus = TuningMenus(this, workshop, lookup, keys, payments, settings, appearance, history)
        garage.onScrappedKey = menus::open
        val holdDesk = HoldDesk(lookup, keys, garage, workshop, locks, vehicles, settings)
        for (listener in listOf(dealer, garage, menus, parking, holdDesk, MenuClicks())) {
            server.pluginManager.registerEvents(listener, this)
        }
        server.servicesManager.register(VehicleApi::class.java, holdDesk, this, ServicePriority.Normal)

        val command = VehicleCommand(dealer, garage, lookup, workshop, menus, parking, spares, tickets, vehicles, settings)
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            event.registrar().register(command.build(), VehicleCommand.DESCRIPTION)
        }
    }

    /** 車の保存先。設定でデータベースを使わないことにしていれば、サーバーのメモリー。 */
    internal open fun storage(mysql: MysqlSettings): VehicleRepository {
        if (!mysql.enabled) {
            logger.warning("データベースを使わない設定です（config.yml の mysql.enabled: false）。")
            logger.warning("車の情報はサーバーのメモリーに置かれ、サーバーを止めるとすべて消えます。")
            return MemoryVehicleRepository()
        }
        if (!database.connect(mysql)) {
            logger.warning("接続できるまで、裏で試し続けます。それまで車は使えません。")
            logger.warning("データベースなしで車を試すには、config.yml の mysql.enabled を false にして、サーバーを再起動してください。")
        }
        return MysqlVehicleRepository(database)
    }

    /** データベースにつながるまで、[RECONNECT_TICKS] ごとに裏で試し続ける。 */
    private fun reconnect(mysql: MysqlSettings, background: Background) {
        if (!isEnabled) return
        val attempt = Runnable {
            background.run({ database.connect(mysql) }) { result -> if (!result.getOrDefault(false)) reconnect(mysql, background) }
        }
        server.scheduler.runTaskLater(this, attempt, RECONNECT_TICKS)
    }

    override fun onDisable() {
        // 車をしまうと、最後に走った分が伝わってきて、ロックも外される。
        vehicles?.removeAll()
        // 確保されているだけで、まだ出ていない車のロックも外す。
        vehicles?.holds?.endAll()
        history?.save()
        // ここまでに頼まれた保存や支払いを、最後まで片付ける。終わらないものは、接続を閉じて失敗させる（代金は返る）。
        background?.finish(giveUp = database::close)
        parking?.close()
        vehicles?.restoreRiders()
        Menu.closeAll(server)
        database.close()
    }

    private companion object {
        const val RECONNECT_TICKS = 20L * 30
    }
}
