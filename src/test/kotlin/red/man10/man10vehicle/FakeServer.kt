package red.man10.man10vehicle

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler
import org.junit.jupiter.api.extension.TestInstanceFactoryContext
import org.junit.jupiter.api.extension.TestInstancePreConstructCallback
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException
import org.mockbukkit.mockbukkit.tags.TagFactory
import org.mockbukkit.mockbukkit.tags.TagRegistry

/** テスト 1 つごとに、MockBukkit の偽のサーバーを用意する。テストのクラスに `@ExtendWith` で付ける。 */
class FakeServer : TestInstancePreConstructCallback, AfterEachCallback, TestExecutionExceptionHandler {

    override fun preConstructTestInstance(factoryContext: TestInstanceFactoryContext, context: ExtensionContext) {
        // 前のテストが、組み立ての途中で失敗すると、片付けが呼ばれない。
        if (MockBukkit.isMocked()) MockBukkit.unmock()
        MockBukkit.mock()
        // MockBukkit は、フォルダに入ったタグを読まない。Paper の API がアイテムを調べるときに使うので、足しておく。
        for (name in listOf("enchantable/vanishing", "enchantable/durability", "enchantable/fishing")) {
            val key = NamespacedKey.minecraft(name)
            TagRegistry.ITEMS.tags.computeIfAbsent(key) { TagFactory.createTag(TagRegistry.ITEMS, key) }
        }
        // 券、鍵、車。
        for (material in listOf(Material.PAPER, Material.GOLDEN_HOE, Material.GOLDEN_SHOVEL, Material.STONE)) ModelDataMeta.useFor(material)
    }

    // MockBukkit にない機能を使うと、テストは失敗ではなく「飛ばした」ことになる。気づけるように、失敗にする。
    override fun handleTestExecutionException(context: ExtensionContext, throwable: Throwable) =
        throw if (throwable is UnimplementedOperationException) AssertionError("MockBukkit にない機能を使いました", throwable) else throwable

    override fun afterEach(context: ExtensionContext) = MockBukkit.unmock()

    companion object {
        val server: ServerMock get() = checkNotNull(MockBukkit.getMock()) { "@ExtendWith(FakeServer::class) を付けてください" }
    }
}
