package red.man10.man10vehicle.model

import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.inventory.ItemStack
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.vehicle.Performance

/**
 * サーバーが販売する車種。config.yml の記述から作る。見た目はリソースパックが描く。リソースパックには、
 * 金のシャベルのアイテムモデルに、[customModelData] の番号で車を登録しておく。ゲームに元からあるアイテムモデルなので、
 * リソースパックを入れていない人には、車が金のシャベルに見える。モデルは、底面の中心で地面に立ち、前が北を向く形で作っておく。
 *
 * 車体と別に表示する部品（タイヤ・窓・ハンドル）も、同じ番号に登録しておく。どれを描くかは、フラグで伝える。
 *
 * ワールドでは、車体とタイヤをブロックのアイテムに持たせ、アイテムモデルだけを金のシャベルに差し替えて表示する。
 * クライアントは、ブロックでないアイテムの面を、不透明なものまで半透明の面と一緒に、面の中心の遠い順に描く。
 * 窓が奥の車体より先に描かれると、窓越しの車体が消えてしまう。ブロックのアイテムの面は、半透明の面より
 * 必ず先に描かれるので、車体をそちらに入れ、窓だけを金のシャベルのまま別に表示する（[glass]）。
 * 長さはワールドでのブロック単位で、ワールドでの車の大きさは、そのモデルの [scale] 倍になる。
 */
class VehicleModel(
    /** config.yml・コマンド・データベースで使う名前。 */
    val id: String,
    val displayName: String,
    /** リソースパックがこの車種を見分ける番号。custom_model_data の最初の数として渡す。 */
    val customModelData: Int,
    val scale: Float,
    /** 車が占める空間。何かにぶつかる範囲であり、プレイヤーが乗るときにクリックする範囲でもある。 */
    val width: Double,
    val length: Double,
    val height: Double,
    /** プレイヤーが座る座席。最初が運転席。 */
    val seats: List<Seat>,
    /** 乗っている人の大きさ。1 で元の大きさ。 */
    val riderScale: Double,
    /** 何も強化していないときの走行性能。 */
    val performance: Performance,
    /** 車体の耐久力。ダメージを受ける衝突に何回まで耐えるか。 */
    val durability: Int,
    /** この車種の強化の費用は、基本の費用のこの倍数になる。 */
    val priceMultiplier: Double,
    /** 1 台買う費用。売らない車種でも、廃車の修理の費用の計算に使う。 */
    val price: Cost,
    /** /vehicle buy で売るか。売らない車種は、納車券か管理者からしか手に入らない。 */
    val forSale: Boolean,
    /** この車種の納車券の説明文に足す一言（MiniMessage）。なければ null。 */
    val voucherNote: String?,
    /** 廃車になったこの車種の車を修理する費用。決めていなければ null で、車の価格から計算する。 */
    val scrapRepair: Cost?,
    /** この車種の車を 1 か所塗装する費用。決めていなければ null で、全車種共通の費用になる。 */
    val paintCost: Cost?,
    /** 塗装できる色の枠。アイテムモデルが色を受け取る順に並べる。 */
    val colors: List<ColorSlot>,
    /** 付け替えられるパーツ。アイテムモデルが選択肢を受け取る順に並べる。 */
    val options: List<Option>,
    /** 回転させるために車体と別に表示するタイヤ。なければ、タイヤは車体のアイテムモデルが自分で描く。 */
    val wheels: Wheels?,
    /** 半透明の窓があるか。あれば、ワールドでは窓を車体と別に表示する。 */
    val glass: Boolean,
    /** 前輪と一緒に回すために車体と別に表示するハンドル。なければ、ハンドルは車体のアイテムモデルが自分で描いて、回らない。 */
    val steering: Steering?,
    /** エンジン音。なければ、走っても音はしない。 */
    val engine: Engine?,
) {

    /** プレイヤーが座る位置。底面の中心から右・地面から上・前へのそれぞれの距離（ブロック）で表す。 */
    class Seat(val right: Double, val up: Double, val forward: Double)

    /** 車の塗装できる部分（色の枠）。プレイヤーに見せる名前と、塗装するまでの色（RGB）。 */
    class ColorSlot(val name: String, val default: Int)

    /** タイヤのように、いくつかの選択肢から選べる車のパーツ。[choices] の最初が、買ったときの状態。 */
    class Option(val name: String, val icon: Material, val choices: List<Choice>)

    /**
     * [Option] の選択肢の 1 つ。アイテムモデルは [id] でこれを見分け、これに付け替える費用は [cost]。
     * [horn] のある選択肢はクラクションで、[horn] はその音。
     */
    class Choice(val id: String, val name: String, val cost: Cost, val horn: Horn?)

    /**
     * クラクションの音。[sound] は、ゲームかリソースパックにある音の、そこでの名前。
     * [volume] は音の大きさ。1 までは近くで聞こえる大きさが変わり、1 を超えると、その分だけ遠くまで聞こえる。
     */
    class Horn(val sound: String, val volume: Float)

    /**
     * エンジン音。[sound] は、リソースパックにある音の名前の、「.idle」「.low」「.rev_up」などより前の部分。
     * [gears] は変速機の段数、[idle] は止まっているときの回転数、[redline] は加速中に変速するまで回す回転数、[volume] は音の大きさで、数え方は [Horn] と同じ。
     */
    class Engine(val sound: String, val gears: Int, val idle: Double, val redline: Double, val volume: Float)

    /** 見た目が [appearance] の車のクラクション。クラクションがなければ null。 */
    fun hornOf(appearance: Appearance): Horn? = options.indices.firstNotNullOfOrNull { choiceOf(appearance, it).horn }

    /** 見た目が [appearance] の車の、色の枠 [slot] の色（RGB）。 */
    fun colorOf(appearance: Appearance, slot: Int): Int = appearance.color(slot) ?: colors[slot].default

    /** 見た目が [appearance] の車で、パーツ [option] に選ばれている選択肢。車種がもう扱っていない選択肢は、選ばれていないものとして扱う。 */
    fun choiceOf(appearance: Appearance, option: Int): Choice {
        val choices = options[option].choices
        return choices.find { it.id == appearance.choice(option) } ?: choices.first()
    }

    /**
     * 車体と別に表示するタイヤ。タイヤ 1 本分のモデルは、タイヤの中心を基準に、車軸を左右に向けて描く。
     * [radius] はその中心の地面からの高さ（ブロック）、[places] は各タイヤの位置。
     */
    class Wheels(val radius: Double, val places: List<Wheel>)

    /** タイヤの位置（底面の中心からのブロック数）と、ハンドルに合わせて向きを変えるか。 */
    class Wheel(val right: Double, val forward: Double, val steers: Boolean)

    /**
     * 車体と別に表示するハンドル。ハンドルだけのモデルは、ハンドルの中心を基準に描く。
     * [right]・[up]・[forward] はその中心の位置（底面の中心からのブロック数）。
     * [tilt] は、モデルでハンドルを x 軸のまわりに傾けた角度（度）。ハンドルは、前後の向きの軸をそれだけ傾けた軸で回る。
     * [turn] は、前輪をいっぱいに切ったときにハンドルが回る角度（度）。
     */
    class Steering(val right: Double, val up: Double, val forward: Double, val tilt: Double, val turn: Double)

    /**
     * ワールドでの車の表示。車体と、タイヤを車体と別に表示するときはタイヤ 1 本分、窓があるときは窓、
     * ハンドルを車体と別に表示するときはハンドル。車体には、表示する側が [BRAKING] などのフラグを付ける。
     */
    class Look(val body: ItemStack, val wheel: ItemStack?, val glass: ItemStack?, val steering: ItemStack?)

    /** この車種で見た目が [appearance] の車を、タイヤまで含めてかたどったアイテム。画面のスロットに表示するためのもの。 */
    fun item(appearance: Appearance): ItemStack = dressed(appearance, ITEM, itemModel = null)

    /** この車種で見た目が [appearance] の車を、ワールドでどう表示するか。 */
    fun look(appearance: Appearance): Look = Look(
        dressed(appearance, SOLID_ITEM, ITEM.key),
        // タイヤには車体と同じ情報をすべて渡し、タイヤのモデルがそこからタイヤに関わるものだけを使う。
        wheels?.let { dressed(appearance, SOLID_ITEM, ITEM.key, flags = only(WHEEL_ONLY)) },
        if (glass) dressed(appearance, ITEM, itemModel = null, flags = only(GLASS_ONLY)) else null,
        steering?.let { dressed(appearance, SOLID_ITEM, ITEM.key, flags = only(STEERING_ONLY)) },
    )

    /** [flag] だけが立っているフラグ。 */
    private fun only(flag: Int): List<Boolean> = List(flag + 1) { it == flag }

    /**
     * 見た目が [appearance] のこの車種を描く、[material] のアイテム。[itemModel] が null なら、アイテム自身の
     * アイテムモデルが描く。[flags] は、アイテムモデルに渡すフラグ。
     */
    private fun dressed(appearance: Appearance, material: Material, itemModel: NamespacedKey?, flags: List<Boolean> = emptyList()): ItemStack {
        val item = ItemStack(material)
        item.editMeta { meta ->
            if (itemModel != null) meta.itemModel = itemModel
            // アイテムモデルは、番号で車種を選び、残りの値をもとに自分の色を塗り分け、形を組み立てる。
            val data = meta.customModelDataComponent
            data.floats = listOf(customModelData.toFloat())
            data.colors = colors.indices.map { Color.fromRGB(colorOf(appearance, it)) }
            data.strings = options.indices.map { choiceOf(appearance, it).id }
            data.flags = flags
            meta.setCustomModelDataComponent(data)
        }
        return item
    }

    companion object {
        /**
         * 車種のファイルの中身 [section] から、[id] という名前の車種を読む。[path] は、誤りを知らせるときに項目の名前の前に付ける。
         * 車種として読めないときは、どこの何が悪いかを示す [IllegalArgumentException] を投げる。
         */
        fun parse(id: String, section: ConfigurationSection, path: String): VehicleModel {
            require(ID.matches(id)) { "$path: 車種の名前は、半角の a-z・0-9・_ で $MAX_ID_LENGTH 文字までにしてください" }

            // 毎回、自前のデフォルトを付けて読む。付けないと、ファイルに書かれていない値が、
            // プラグインに同梱の同じ名前の車種から読まれてしまう。
            fun number(key: String): Double {
                val value = section.get(key, null)
                require(value is Number) { "$path.$key には数を書いてください" }
                return value.toDouble()
            }

            fun positive(key: String): Double = number(key).also { require(it > 0.0) { "$path.$key は 0 より大きくしてください（現在の値: $it）" } }

            // 以前は、ゲームの中の単位（ブロック/tick）で書いていた。同じ名前のまま読むと、桁の違う値になってしまう。
            for ((old, now) in RENAMED_PERFORMANCE) {
                require(!section.isSet("performance.$old")) { "$path.performance.$old は使えなくなりました。$now で書いてください" }
            }
            val performance = Performance.ofCatalog(
                maxSpeedKmh = positive("performance.max_speed_kmh"),
                zeroTo100Seconds = positive("performance.zero_to_100_seconds"),
                turningRadius = positive("performance.turning_radius"),
                brakingDistance = positive("performance.braking_distance"),
                engineBraking = if (section.isSet("performance.engine_braking")) positive("performance.engine_braking") else ENGINE_BRAKING,
            )

            val name = section.getString("name", null)
            require(!name.isNullOrBlank()) { "$path.name を書いてください" }
            val customModelData = section.get("custom_model_data", null)
            require(customModelData is Int && customModelData >= 1) {
                "$path.custom_model_data には、リソースパックにこの車種を登録した番号（1 以上の整数）を書いてください"
            }

            val seats = section.getMapList("seats").mapIndexed { index, seat ->
                fun at(key: String): Double =
                    requireNotNull((seat[key] as? Number)?.toDouble()) { "$path.seats[$index].$key には数を書いてください" }
                Seat(at("right"), at("up"), at("forward"))
            }
            require(seats.isNotEmpty()) { "$path.seats には、少なくとも運転席を書いてください" }

            val colors = section.getMapList("colors").mapIndexed { index, slot ->
                val at = "$path.colors[$index]"
                ColorSlot(text(slot["name"], "$at.name"), PaintSpec.parseColor(slot["default"], "$at.default"))
            }
            require(colors.size <= MAX_COLORS) { "$path.colors は $MAX_COLORS 個までです（現在 ${colors.size} 個）" }
            val options = section.getMapList("options").mapIndexed { index, option ->
                val at = "$path.options[$index]"
                val icon = option["icon"]?.let { name ->
                    requireNotNull(Material.matchMaterial(name.toString())?.takeIf { it.isItem && !it.isAir }) { "$at.icon: $name というアイテムはありません" }
                }
                val choices = (option["choices"] as? List<*>).orEmpty().mapIndexed { number, choice ->
                    val here = "$at.choices[$number]"
                    require(choice is Map<*, *>) { "$here には id と name を書いてください" }
                    val id = text(choice["id"], "$here.id")
                    require(ID.matches(id)) { "$here.id: 選択肢の id は、半角の a-z・0-9・_ で $MAX_ID_LENGTH 文字までにしてください" }
                    val cost = choice["cost"]?.let { Cost.parse(requireNotNull(it as? Map<*, *>) { "$here.cost には費用を書いてください" }, "$here.cost") }
                    val sound = choice["sound"]?.toString()
                    val volume = choice["volume"]
                    require(volume == null || sound != null) { "$here.volume は、sound を書いた選択肢にだけ書けます" }
                    require(volume == null || (volume is Number && volume.toDouble() > 0.0 && volume.toDouble() <= MAX_HORN_VOLUME)) {
                        "$here.volume は、0 より大きく $MAX_HORN_VOLUME 以下の数にしてください（現在の値: $volume）"
                    }
                    val horn = sound?.let { Horn(it, (volume as? Number)?.toFloat() ?: DEFAULT_HORN_VOLUME) }
                    Choice(id, text(choice["name"], "$here.name"), cost ?: Cost.FREE, horn)
                }
                require(choices.size in 1..PaintSpec.MAX_COLORS) {
                    "$at.choices の選択肢は 1〜${PaintSpec.MAX_COLORS} 個にしてください（最初の 1 つが、買ったときの状態です）"
                }
                require(choices.distinctBy { it.id }.size == choices.size) { "$at.choices に同じ id の選択肢が 2 つあります" }
                Option(text(option["name"], "$at.name"), icon ?: DEFAULT_ICON, choices)
            }
            require(options.size <= MAX_OPTIONS) { "$path.options は $MAX_OPTIONS 個までです（現在 ${options.size} 個）" }

            val wheels = (section.get("wheels", null) as? ConfigurationSection)?.let { wheels ->
                val at = "$path.wheels"
                val radius = (wheels.get("radius", null) as? Number)?.toDouble()
                require(radius != null && radius > 0.0) { "$at.radius には 0 より大きい数を書いてください" }
                val places = wheels.getMapList("places").mapIndexed { index, place ->
                    fun at(key: String): Double =
                        requireNotNull((place[key] as? Number)?.toDouble()) { "$at.places[$index].$key には数を書いてください" }
                    Wheel(at("right"), at("forward"), place["steers"] == true)
                }
                require(places.isNotEmpty()) { "$at.places にタイヤの位置を書いてください" }
                Wheels(radius, places)
            }

            val glass = section.get("glass", false)
            require(glass is Boolean) { "$path.glass には true か false を書いてください" }

            val steering = (section.get("steering", null) as? ConfigurationSection)?.let { part ->
                val at = "$path.steering"
                fun at(key: String, default: Double? = null): Double {
                    val value = part.get(key, default)
                    require(value is Number) { "$at.$key には数を書いてください" }
                    return value.toDouble()
                }
                val turn = at("turn", DEFAULT_STEERING_TURN)
                require(turn > 0.0 && turn <= MAX_STEERING_TURN) { "$at.turn は 0 より大きく、$MAX_STEERING_TURN 以下にしてください（現在の値: $turn）" }
                Steering(at("right"), at("up"), at("forward"), at("tilt", 0.0), turn)
            }

            val engine = (section.get("engine", null) as? ConfigurationSection)?.let { part ->
                val at = "$path.engine"
                val gears = part.get("gears", DEFAULT_GEARS)
                require(gears is Int && gears in 1..MAX_GEARS) { "$at.gears には 1〜$MAX_GEARS の整数を書いてください（現在の値: $gears）" }
                val idle = part.get("idle", DEFAULT_IDLE)
                require(idle is Number && idle.toDouble() in MIN_IDLE..MAX_IDLE) {
                    "$at.idle には、${MIN_IDLE.toInt()}〜${MAX_IDLE.toInt()} の数を書いてください（現在の値: $idle）"
                }
                val redline = part.get("redline", DEFAULT_REDLINE)
                require(redline is Number && redline.toDouble() in MIN_REDLINE..MAX_REDLINE) {
                    "$at.redline には、${MIN_REDLINE.toInt()}〜${MAX_REDLINE.toInt()} の数を書いてください（現在の値: $redline）"
                }
                val volume = part.get("volume", DEFAULT_ENGINE_VOLUME)
                require(volume is Number && volume.toDouble() > 0.0 && volume.toDouble() <= MAX_ENGINE_VOLUME) {
                    "$at.volume は、0 より大きく $MAX_ENGINE_VOLUME 以下の数にしてください（現在の値: $volume）"
                }
                Engine(text(part.get("sound", null), "$at.sound"), gears, idle.toDouble(), redline.toDouble(), volume.toFloat())
            }

            val forSale = section.get("for_sale", true)
            require(forSale is Boolean) { "$path.for_sale には true か false を書いてください" }

            val durability = number("durability").toInt()
            require(durability >= 1) { "$path.durability は 1 以上にしてください（現在の値: $durability）" }
            val price = requireNotNull(section.get("price", null) as? ConfigurationSection) { "$path.price がありません" }
            return VehicleModel(
                id = id,
                displayName = name,
                customModelData = customModelData,
                scale = positive("scale").toFloat(),
                width = positive("size.width"),
                length = positive("size.length"),
                height = positive("size.height"),
                seats = seats,
                riderScale = positive("rider_scale"),
                performance = performance,
                durability = durability,
                priceMultiplier = if (section.isSet("price_multiplier")) positive("price_multiplier") else 1.0,
                price = Cost.parse(price.getValues(false), "$path.price"),
                forSale = forSale,
                voucherNote = section.getString("voucher_note", null)?.takeIf { it.isNotBlank() },
                scrapRepair = section.get("scrap_repair")?.let {
                    require(it is ConfigurationSection) { "$path.scrap_repair は、price と同じ書き方で書いてください" }
                    Cost.parse(it.getValues(false), "$path.scrap_repair")
                },
                paintCost = section.get("paint_cost", null)?.let {
                    require(it is ConfigurationSection) { "$path.paint_cost は、price と同じ書き方で書いてください" }
                    Cost.parse(it.getValues(false), "$path.paint_cost")
                },
                colors = colors,
                options = options,
                wheels = wheels,
                glass = glass,
                steering = steering,
                engine = engine,
            )
        }

        private fun text(value: Any?, path: String): String {
            val text = value?.toString()
            require(!text.isNullOrBlank()) { "$path を書いてください" }
            return text
        }

        // データベースに入る長さまで。
        private const val MAX_ID_LENGTH = 32

        // クラクションの音の大きさ。書かなかったときの値と、書ける上限。
        private const val DEFAULT_HORN_VOLUME = 0.4f
        private const val MAX_HORN_VOLUME = 10.0

        // エンジン音の、書かなかったときの段数・回転数・大きさと、書ける範囲。
        private const val DEFAULT_GEARS = 4
        private const val MAX_GEARS = 10
        private const val DEFAULT_IDLE = 850.0
        private const val MIN_IDLE = 500.0
        private const val MAX_IDLE = 2000.0
        private const val DEFAULT_REDLINE = 6300.0
        private const val MIN_REDLINE = 3000.0
        private const val MAX_REDLINE = 11000.0
        private const val DEFAULT_ENGINE_VOLUME = 0.5
        private const val MAX_ENGINE_VOLUME = 10.0
        private val ID = Regex("[a-z0-9_]{1,$MAX_ID_LENGTH}")

        // 車体は、このアイテム自身のアイテムモデルが描く。Man10 のリソースパックでは、金のシャベルが乗り物の分類になっている。
        private val ITEM = Material.GOLDEN_SHOVEL

        // ワールドで車体とタイヤを持たせるアイテム。半透明でないブロックなら何でもよい。アイテムモデルを差し替えるので、
        // このアイテムの見た目はだれにも見えない。
        private val SOLID_ITEM = Material.STONE

        /**
         * アイテムモデルに渡すフラグ（custom_model_data の flags の番号）。順に、ブレーキランプとヘッドライト
         * （立っているものを描く）、タイヤの別表示と窓の別表示（立っていると、車体のモデルからそれを外す）、
         * 窓だけの表示（立っていると、窓だけを描く）、ハンドルの別表示とハンドルだけの表示（窓と同じ）、
         * タイヤ 1 本だけの表示。
         */
        const val BRAKING = 0
        const val HEADLIGHTS = 1
        const val WHEELS_APART = 2
        const val GLASS_APART = 3
        const val GLASS_ONLY = 4
        const val STEERING_APART = 5
        const val STEERING_ONLY = 6
        const val WHEEL_ONLY = 7

        // ハンドルが回る角度（度）の、書かなかったときの値と上限。半回転を超えると、クライアントは近いほう（逆回り）でつないでしまう。
        private const val DEFAULT_STEERING_TURN = 90.0
        private const val MAX_STEERING_TURN = 170.0

        private val DEFAULT_ICON = Material.ITEM_FRAME

        // 色の枠は、それを並べる画面の 1 行に入る数まで。パーツは 2 行に入る数まで。
        private const val MAX_COLORS = 7
        private const val MAX_OPTIONS = 14

        // アクセルを離したときの減速（m/s²）の、書かなかったときの値。実車で、ギアを入れたままアクセルを離したときの程度。
        private const val ENGINE_BRAKING = 0.8

        // 走行性能の、以前の項目の名前と、代わりに書く項目。
        private val RENAMED_PERFORMANCE = mapOf(
            "max_speed" to "max_speed_kmh（最高速度、km/h）",
            "acceleration" to "zero_to_100_seconds（0→100 km/h にかかる秒数）",
            "turn_rate" to "turning_radius（最小回転半径、m）",
            "braking" to "braking_distance（100 km/h からの制動距離、m）",
        )
    }
}
