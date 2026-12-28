package red.man10.man10vehicle

import org.bukkit.NamespacedKey
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.TestInstanceFactoryContext
import org.junit.jupiter.api.extension.TestInstancePreConstructCallback
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.tags.TagFactory
import org.mockbukkit.mockbukkit.tags.TagRegistry

/** テスト 1 つごとに、MockBukkit の偽のサーバーを用意する。テストのクラスに `@ExtendWith` で付ける。 */
class FakeServer : TestInstancePreConstructCallback, AfterEachCallback {

    override fun preConstructTestInstance(factoryContext: TestInstanceFactoryContext, context: ExtensionContext) {
        MockBukkit.mock()
        // MockBukkit は、フォルダに入ったタグを読まない。Paper の API がアイテムを調べるときに使うので、足しておく。
        for (name in listOf("enchantable/vanishing", "enchantable/durability", "enchantable/fishing")) {
            val key = NamespacedKey.minecraft(name)
            TagRegistry.ITEMS.tags.computeIfAbsent(key) { TagFactory.createTag(TagRegistry.ITEMS, key) }
        }
    }

    override fun afterEach(context: ExtensionContext) = MockBukkit.unmock()

    companion object {
        val server: ServerMock get() = checkNotNull(MockBukkit.getMock()) { "@ExtendWith(FakeServer::class) を付けてください" }
    }
}
