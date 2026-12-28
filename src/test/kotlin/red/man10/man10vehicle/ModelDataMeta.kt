package red.man10.man10vehicle

import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.inventory.meta.components.CustomModelDataComponent
import org.mockbukkit.mockbukkit.inventory.ItemTypeMock
import org.mockbukkit.mockbukkit.inventory.meta.ItemMetaMock
import java.util.Objects

/**
 * リソースパックでの見た目（番号とモデルの名前）を持てるアイテムの情報。MockBukkit のものは、読み書きすると例外になる。
 * MockBukkit が、アイテムの種類に合わせてリフレクションで作る。
 */
class ModelDataMeta : ItemMetaMock {

    private var data: ModelData? = null
    private var model: NamespacedKey? = null

    constructor() : super()

    constructor(meta: ItemMeta) : super(meta) {
        if (meta !is ModelDataMeta) return
        data = meta.data?.copy()
        model = meta.model
    }

    override fun hasCustomModelDataComponent(): Boolean = data != null

    override fun getCustomModelDataComponent(): CustomModelDataComponent = data?.copy() ?: ModelData()

    override fun setCustomModelDataComponent(component: CustomModelDataComponent?) {
        data = component?.let { ModelData(it.floats, it.flags, it.strings, it.colors) }
    }

    override fun hasItemModel(): Boolean = model != null

    override fun getItemModel(): NamespacedKey? = model

    override fun setItemModel(model: NamespacedKey?) {
        this.model = model
    }

    override fun clone(): ModelDataMeta = ModelDataMeta(this)

    override fun equals(other: Any?): Boolean = super.equals(other) && other is ModelDataMeta && data == other.data && model == other.model

    override fun hashCode(): Int = Objects.hash(super.hashCode(), data, model)

    private data class ModelData(
        private var floats: List<Float> = emptyList(),
        private var flags: List<Boolean> = emptyList(),
        private var strings: List<String> = emptyList(),
        private var colors: List<Color> = emptyList(),
    ) : CustomModelDataComponent {
        override fun getFloats(): List<Float> = floats
        override fun setFloats(floats: List<Float>) { this.floats = floats.toList() }
        override fun getFlags(): List<Boolean> = flags
        override fun setFlags(flags: List<Boolean>) { this.flags = flags.toList() }
        override fun getStrings(): List<String> = strings
        override fun setStrings(strings: List<String>) { this.strings = strings.toList() }
        override fun getColors(): List<Color> = colors
        override fun setColors(colors: List<Color>) { this.colors = colors.toList() }
        override fun serialize(): Map<String, Any> = mapOf("floats" to floats, "flags" to flags, "strings" to strings, "colors" to colors)
    }

    companion object {
        /** これから作る [material] のアイテムに、このクラスを使わせる。 */
        fun useFor(material: Material) {
            val type = checkNotNull(material.asItemType()) as ItemTypeMock<*>
            ItemTypeMock::class.java.getDeclaredField("metaClass").apply { isAccessible = true }.set(type, ModelDataMeta::class.java)
        }
    }
}
