package red.man10.man10vehicle

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent

/** 押すと処理が動く、チャットのボタン。MockBukkit にはないので、サーバーの代わりに処理を覚えておく。 */
class FakeClickCallbacks : ClickCallback.Provider {

    override fun create(callback: ClickCallback<Audience>, options: ClickCallback.Options): ClickEvent {
        val command = "/callback ${callbacks.size}"
        callbacks[command] = callback
        return ClickEvent.runCommand(command)
    }

    companion object {
        private val callbacks = HashMap<String, ClickCallback<Audience>>()

        /** [clicker] が、[event] の付いたボタンを押す。 */
        fun click(clicker: Audience, event: ClickEvent) =
            callbacks.entries.single { ClickEvent.runCommand(it.key) == event }.value.accept(clicker)
    }
}
