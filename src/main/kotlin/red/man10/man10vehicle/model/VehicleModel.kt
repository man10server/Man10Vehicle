package red.man10.man10vehicle.model

import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.inventory.ItemStack
import red.man10.man10vehicle.payment.Cost
import red.man10.man10vehicle.vehicle.Performance

/**
 * サーバーが販売する車種。config.yml の記述から作る。見た目はリソースパックが描く。[itemModel] はリソースパックの
 * アイテムモデルの名前で、そのモデルは、底面の中心で地面に立ち、前が北を向く形で作っておく。
 * 長さはワールドでのブロック単位で、ワールドでの車の大きさは、そのモデルの [scale] 倍になる。
 */
class VehicleModel(
    /** config.yml・コマンド・データベースで使う名前。 */
    val id: String,
    val displayName: String,
    val itemModel: NamespacedKey,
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
    /** 1 台買う費用。 */
    val price: Cost,
    /** トランクのスロット数。なし（0）か、チェストの行単位の数。 */
    val trunk: Int,
    /** 塗装できる色の枠。アイテムモデルが色を受け取る順に並べる。 */
    val colors: List<ColorSlot>,
    /** 付け替えられるパーツ。アイテムモデルが選択肢を受け取る順に並べる。 */
    val options: List<Option>,
    /** 回転させるために車体と別に表示するタイヤ。なければ、タイヤは車体のアイテムモデルが自分で描く。 */
    val wheels: Wheels?,
) {

    /** プレイヤーが座る位置。底面の中心から右・地面から上・前へのそれぞれの距離（ブロック）で表す。 */
    class Seat(val right: Double, val up: Double, val forward: Double)

    /** 車の塗装できる部分（色の枠）。プレイヤーに見せる名前と、塗装するまでの色（RGB）。 */
    class ColorSlot(val name: String, val default: Int)

    /** タイヤのように、いくつかの選択肢から選べる車のパーツ。[choices] の最初が、買ったときの状態。 */
    class Option(val name: String, val icon: Material, val choices: List<Choice>)

    /**
     * [Option] の選択肢の 1 つ。アイテムモデルは [id] でこれを見分け、これに付け替える費用は [cost]。
     * [sound] のある選択肢はクラクションで、[sound] はその音。ゲームかリソースパックにある音を、そこでの名前で書く。
     */
    class Choice(val id: String, val name: String, val cost: Cost, val sound: String?)

    /** 見た目が [appearance] の車のクラクションの音。クラクションがなければ null。 */
    fun hornOf(appearance: Appearance): String? = options.indices.firstNotNullOfOrNull { choiceOf(appearance, it).sound }

    /** 見た目が [appearance] の車の、色の枠 [slot] の色（RGB）。 */
    fun colorOf(appearance: Appearance, slot: Int): Int = appearance.color(slot) ?: colors[slot].default

    /** 見た目が [appearance] の車で、パーツ [option] に選ばれている選択肢。車種がもう扱っていない選択肢は、選ばれていないものとして扱う。 */
    fun choiceOf(appearance: Appearance, option: Int): Choice {
        val choices = options[option].choices
        return choices.find { it.id == appearance.choice(option) } ?: choices.first()
    }

    /**
     * 車体と別に表示するタイヤ。[itemModel] はタイヤ 1 本分のアイテムモデルで、タイヤの中心を基準に、車軸を左右に向けて描く。
     * [radius] はその中心の地面からの高さ（ブロック）、[places] は各タイヤの位置。
     */
    class Wheels(val itemModel: NamespacedKey, val radius: Double, val places: List<Wheel>)

    /** タイヤの位置（底面の中心からのブロック数）と、ハンドルに合わせて向きを変えるか。 */
    class Wheel(val right: Double, val forward: Double, val steers: Boolean)

    /** ワールドでの車の表示。車体と、タイヤを車体と別に表示するときはタイヤ 1 本分。 */
    class Look(val body: ItemStack, val wheel: ItemStack?)

    /**
     * この車種で見た目が [appearance] の車を、タイヤまで含めてかたどったアイテム。画面のスロットに表示するためのもの。
     * [number]（登録された車のナンバー）を渡すと、ナンバープレートにその番号が付く。
     */
    fun item(appearance: Appearance, number: Int?): ItemStack = dressed(itemModel, appearance, number)

    /**
     * この車種で見た目が [appearance] の車を、ワールドでどう表示するか。
     * [number] があれば、ナンバープレートにその番号を付ける。
     */
    fun look(appearance: Appearance, number: Int?): Look =
        // タイヤには車体と同じ情報をすべて渡し、タイヤのモデルがそこからタイヤに関わるものだけを使う。
        Look(item(appearance, number), wheels?.let { dressed(it.itemModel, appearance, number) })

    private fun dressed(itemModel: NamespacedKey, appearance: Appearance, number: Int?): ItemStack {
        val item = ItemStack(ITEM)
        item.editMeta { meta ->
            meta.itemModel = itemModel
            // アイテムモデルは、これらの値をもとに自分の色を塗り分け、形を組み立てる。
            val data = meta.customModelDataComponent
            data.colors = colors.indices.map { Color.fromRGB(colorOf(appearance, it)) }
            data.strings = options.indices.map { choiceOf(appearance, it).id }
            // アイテムモデルが「0」と「ナンバーなし」を見分けられるように、各桁は 1 を足して渡す。
            if (number != null) data.floats = number.toString().padStart(PLATE_DIGITS, '0').map { it.digitToInt() + 1f }
            meta.setCustomModelDataComponent(data)
        }
        return item
    }

    companion object {
        /**
         * config.yml の [path] にある [section] から、[id] という名前の車種を読む。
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

            val name = section.getString("name", null)
            require(!name.isNullOrBlank()) { "$path.name を書いてください" }
            val itemModel = section.getString("item_model", null)?.let(NamespacedKey::fromString)
            requireNotNull(itemModel) { "$path.item_model には、リソースパックのアイテムモデルを書いてください（例: man10vehicle:chiron）" }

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
                    Choice(id, text(choice["name"], "$here.name"), cost ?: Cost.FREE, choice["sound"]?.toString())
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
                val model = wheels.getString("item_model", null)?.let(NamespacedKey::fromString)
                requireNotNull(model) { "$at.item_model には、タイヤのアイテムモデルを書いてください（例: man10vehicle:chiron_wheel）" }
                val radius = (wheels.get("radius", null) as? Number)?.toDouble()
                require(radius != null && radius > 0.0) { "$at.radius には 0 より大きい数を書いてください" }
                val places = wheels.getMapList("places").mapIndexed { index, place ->
                    fun at(key: String): Double =
                        requireNotNull((place[key] as? Number)?.toDouble()) { "$at.places[$index].$key には数を書いてください" }
                    Wheel(at("right"), at("forward"), place["steers"] == true)
                }
                require(places.isNotEmpty()) { "$at.places にタイヤの位置を書いてください" }
                Wheels(model, radius, places)
            }

            val durability = number("durability").toInt()
            require(durability >= 1) { "$path.durability は 1 以上にしてください（現在の値: $durability）" }
            val price = requireNotNull(section.get("price", null) as? ConfigurationSection) { "$path.price がありません" }
            val trunk = section.get("trunk", null)?.let { slots ->
                require(slots is Int && slots in 0..MAX_TRUNK && slots % TRUNK_ROW == 0) {
                    "$path.trunk は 0 か、$TRUNK_ROW の倍数で $MAX_TRUNK までにしてください（現在の値: $slots）"
                }
                slots
            } ?: 0
            return VehicleModel(
                id = id,
                displayName = name,
                itemModel = itemModel,
                scale = positive("scale").toFloat(),
                width = positive("size.width"),
                length = positive("size.length"),
                height = positive("size.height"),
                seats = seats,
                riderScale = positive("rider_scale"),
                performance = Performance(
                    maxSpeed = positive("performance.max_speed"),
                    acceleration = positive("performance.acceleration"),
                    turnRate = positive("performance.turn_rate"),
                    braking = positive("performance.braking"),
                    // ニトロは後から付けるもので、最初から付いていることはない。
                    boost = 1.0,
                ),
                durability = durability,
                priceMultiplier = positive("price_multiplier"),
                price = Cost.parse(price.getValues(false), "$path.price"),
                trunk = trunk,
                colors = colors,
                options = options,
                wheels = wheels,
            )
        }

        private fun text(value: Any?, path: String): String {
            val text = value?.toString()
            require(!text.isNullOrBlank()) { "$path を書いてください" }
            return text
        }

        // データベースに入る長さまで。
        private const val MAX_ID_LENGTH = 32
        private val ID = Regex("[a-z0-9_]{1,$MAX_ID_LENGTH}")

        // アイテムの種類は見た目に出ない。見た目はアイテムモデルで置き換わる。
        private val ITEM = Material.GOLDEN_SHOVEL

        private val DEFAULT_ICON = Material.ITEM_FRAME

        private const val PLATE_DIGITS = 4

        // 色の枠は、それを並べる画面の 1 行に入る数まで。パーツは 2 行に入る数まで。
        private const val MAX_COLORS = 7
        private const val MAX_OPTIONS = 14

        // トランクはチェストの画面で、1 行 9 スロット、最大 6 行。
        private const val TRUNK_ROW = 9
        private const val MAX_TRUNK = 54
    }
}
