package red.man10.man10vehicle

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Input
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.attribute.AttributeModifier
import org.bukkit.block.BlockFace
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import org.bukkit.event.block.Action
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginDescriptionFile
import org.mockbukkit.mockbukkit.attribute.AttributeInstanceMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.inventory.SimpleInventoryViewMock
import red.man10.man10vehicle.FakeServer.Companion.server
import red.man10.man10vehicle.config.MysqlSettings
import red.man10.man10vehicle.config.Settings
import red.man10.man10vehicle.garage.Garage
import red.man10.man10vehicle.garage.KeyData
import red.man10.man10vehicle.garage.SpareKeys
import red.man10.man10vehicle.garage.TuningMenus
import red.man10.man10vehicle.garage.VehicleKeys
import red.man10.man10vehicle.garage.Workshop
import red.man10.man10vehicle.payment.Tickets
import red.man10.man10vehicle.storage.MemoryVehicleRepository
import red.man10.man10vehicle.storage.VehicleRepository
import red.man10.man10vehicle.vehicle.ActiveVehicle
import red.man10.man10vehicle.vehicle.Vehicle
import red.man10.man10vehicle.vehicle.VehicleManager
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.UUID

/**
 * プラグイン全体を、偽のサーバー（[FakeServer]）で有効にしたもの。車種は [TestModels] の `test` だけで、[extra] を足せる。
 * 車は [repository] に保存する。[changeConfig] で config.yml の内容を変えられる。
 */
class PluginHarness(
    val repository: VehicleRepository = MemoryVehicleRepository(),
    extra: String = "",
    changeConfig: (YamlConfiguration) -> Unit = {},
) {

    /** プラグインが保存先を使う直前に、サーバースレッドの外で呼ぶ。操作の名前を渡す。待たせたり、例外を投げて失敗させたりできる。 */
    @Volatile
    var beforeStorage: (operation: String) -> Unit = {}

    val world = FlatWorld("world").also(server::addWorld)

    private val loaded: TestPlugin = server.pluginManager.loadPlugin(
        TestPlugin::class.java,
        PluginDescriptionFile("Man10Vehicle", "1.0", TestPlugin::class.java.name),
        emptyArray(),
    ) as TestPlugin

    val plugin: Man10Vehicle get() = loaded

    private val settings: Settings

    init {
        loaded.storage = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(VehicleRepository::class.java)) { _, method, arguments ->
            beforeStorage(method.name)
            try {
                method.invoke(repository, *arguments.orEmpty())
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as VehicleRepository
        val config = TestModels.yaml(checkNotNull(javaClass.getResource("/config.yml")).readText())
        config.set("mysql.enabled", false)
        config.set("allowed_worlds", listOf(world.name))
        // MockBukkit のワールドには、水や溶岩の深さがない。
        config.set("crash.sink_depth", 0)
        // お金には経済プラグインが要るので、修理の費用はカーチケット 1 枚にしておく。
        config.set("repair.cost.money", 0)
        config.set("repair.cost.ticket", 1)
        changeConfig(config)
        config.save(File(plugin.dataFolder, "config.yml"))
        File(plugin.dataFolder, "vehicles").mkdirs()
        File(plugin.dataFolder, "vehicles/test.yml").writeText("${TestModels.YAML}\n$extra")
        settings = Settings.parse(config, mapOf("test" to TestModels.model(extra)))
        server.pluginManager.enablePlugin(plugin)
    }

    val model = checkNotNull(settings.model("test"))
    val keys = VehicleKeys(plugin) { settings.key }
    val tickets = Tickets(plugin) { settings.ticket }

    /** [model] の納車券。Vouchers.create は、MockBukkit にないアイテムの書き込み方を使うので、同じ印を付けて作る。 */
    fun voucher(amount: Int = 1): ItemStack = ItemStack(settings.voucher.material, amount).also { item ->
        item.editMeta { it.persistentDataContainer.set(NamespacedKey(plugin, "voucher_model"), PersistentDataType.STRING, model.id) }
    }

    /** [item] を利き手に持って、何もない所を右クリックする。 */
    fun use(player: Player, item: ItemStack) {
        player.inventory.setItemInMainHand(item)
        // 右クリックの連打よけに引っかからない間を空ける。
        tick(20)
        click(player)
    }

    /** 利き手に持っているもので、何もない所を右クリックする。 */
    fun click(player: Player) {
        server.pluginManager.callEvent(PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, player.inventory.itemInMainHand, null, BlockFace.SELF, EquipmentSlot.HAND))
    }

    fun tick(times: Int = 1) = server.scheduler.performTicks(times.toLong())

    /** サーバーを進めながら、[condition] が成り立つまで待つ。成り立たなければ失敗する。 */
    fun until(what: String, condition: () -> Boolean) {
        val limit = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < limit) { "$what: 5 秒待っても成り立ちません。届いた文: ${server.onlinePlayers.map(::messages)}" }
            tick()
            Thread.sleep(5)
        }
    }

    /** [player] が持っている、最初の鍵。なければ null。 */
    fun keyOf(player: Player): KeyData? = player.inventory.contents.firstNotNullOfOrNull { keys.read(it) }

    /** [player] に、納車券で車を 1 台渡す。その車の鍵を返す。 */
    fun deliver(player: Player): KeyData {
        use(player, voucher())
        until("納車") { keyOf(player) != null }
        return keyOf(player)!!
    }

    /** 持ち物のうち、[key] の鍵のアイテム。 */
    fun keyItem(player: Player, key: KeyData): ItemStack = player.inventory.contents.first { keys.read(it) == key }!!

    val vehicles: VehicleManager get() = part(plugin, Man10Vehicle::class.java, "vehicles")

    // プラグインは名前だけで比べられるので、前のテストのものが混ざらないように、同じものかどうかを確かめる。
    val workshop: Workshop = HandlerList.getRegisteredListeners(plugin).first { it.plugin === plugin && it.listener is TuningMenus }
        .let { part(it.listener, TuningMenus::class.java, "workshop") }

    val garage: Garage = HandlerList.getRegisteredListeners(plugin).first { it.plugin === plugin && it.listener is Garage }.listener as Garage

    val spares: SpareKeys = part(garage, Garage::class.java, "spares")

    /** 出ている、[key] の車。出ていなければ null。 */
    fun vehicle(key: KeyData): Vehicle? = vehicles.vehicleOf(key.vehicleId)

    /** [player] に、[key] の車を出させる。 */
    fun bringOut(player: Player, key: KeyData) {
        use(player, keyItem(player, key))
        until("車が出る") { vehicle(key) != null }
    }

    /** 出ている [key] の車が、ダメージを受ける強さでぶつかったことにする。 */
    fun crash(key: KeyData, amount: Int = 1) {
        val active = vehicles.activeOf(checkNotNull(vehicle(key)).hitbox)
        VehicleManager::class.java.getDeclaredMethod("crashed", ActiveVehicle::class.java, Int::class.java, String::class.java, Boolean::class.java)
            .apply { isAccessible = true }.invoke(vehicles, active, amount, "", false)
    }

    /** 出ている [key] の車が受けているダメージ。 */
    fun damageOf(key: KeyData): Int = checkNotNull(vehicles.activeOf(checkNotNull(vehicle(key)).hitbox)).condition.damage

    @Suppress("UNCHECKED_CAST")
    private fun <T> part(owner: Any, type: Class<*>, field: String): T = type.getDeclaredField(field).apply { isAccessible = true }.get(owner) as T

    /** [player] に届いた文を、届いた順に取り出す。先頭のプレフィックスは外す。 */
    fun messages(player: PlayerMock): List<String> =
        generateSequence { player.nextComponentMessage() }.map { PlainTextComponentSerializer.plainText().serialize(it).removePrefix("[MVehicle]\u00a0") }.toList()
}

/** 車の保存先を [storage] に差し替えたプラグイン。 */
open class TestPlugin : Man10Vehicle() {

    internal lateinit var storage: VehicleRepository

    override fun storage(mysql: MysqlSettings): VehicleRepository = storage
}

/**
 * サーバーに入っている人。MockBukkit のものに足りない所を補う。
 * 押しているキー（[input] で決める）、体の大きさとカメラの距離、画面を開いていないときの画面、この人にだけ見せているエンティティとパーティクル。
 */
class TestPlayer(name: String = "tester", id: UUID = UUID.randomUUID()) : PlayerMock(server, name, id) {

    var input = Keys()

    init {
        server.addPlayer(this)
    }

    private val scale = PlainAttribute(Attribute.SCALE)
    private val cameraDistance = PlainAttribute(Attribute.CAMERA_DISTANCE)

    override fun getAttribute(attribute: Attribute): AttributeInstance? = when (attribute) {
        Attribute.SCALE -> scale
        Attribute.CAMERA_DISTANCE -> cameraDistance
        else -> super.getAttribute(attribute)
    }

    // 本物のサーバーでは、画面を開いていない人は、自分のクラフトの画面を開いていることになる。
    private val crafting by lazy { SimpleInventoryViewMock(this, server.createInventory(null, 9), inventory, InventoryType.CRAFTING) }

    override fun getOpenInventory(): InventoryView =
        super.getOpenInventory().takeUnless { it.type == InventoryType.CRAFTING } ?: crafting

    override fun getCurrentInput(): Input = input

    private val shown = HashSet<UUID>()

    override fun showEntity(plugin: Plugin, entity: Entity) {
        shown += entity.uniqueId
    }

    override fun canSee(entity: Entity): Boolean = entity.isVisibleByDefault || entity.uniqueId in shown

    /** この人に見せたパーティクルの種類。古い順。 */
    val particles = ArrayList<Particle>()

    override fun spawnParticle(particle: Particle, location: Location, count: Int, offsetX: Double, offsetY: Double, offsetZ: Double, extra: Double) {
        particles += particle
    }

    /** 抜けて、入り直す。入り直した後の Player を返す。持ち物は、抜けたときのものを引き継ぐ。 */
    fun rejoin(): TestPlayer {
        val items = inventory.contents
        disconnect()
        return TestPlayer(name, uniqueId).also { it.inventory.contents = items }
    }

    private class PlainAttribute(attribute: Attribute) : AttributeInstanceMock(attribute, 1.0) {
        override fun addTransientModifier(modifier: AttributeModifier) = addModifier(modifier)
        override fun removeModifier(key: Key) = modifiers.filter { it.key == key }.forEach(::removeModifier)
    }

    data class Keys(
        private val forward: Boolean = false,
        private val backward: Boolean = false,
        private val jump: Boolean = false,
        private val right: Boolean = false,
    ) : Input {
        override fun isForward(): Boolean = forward
        override fun isBackward(): Boolean = backward
        override fun isLeft(): Boolean = false
        override fun isRight(): Boolean = right
        override fun isJump(): Boolean = jump
        override fun isSneak(): Boolean = false
        override fun isSprint(): Boolean = false
    }
}
