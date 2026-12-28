package red.man10.man10vehicle.vehicle

import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import java.lang.reflect.Method

/**
 * 人形に隠れている [rider] の一人称の画面から、本人の素手を消す。消さないと、人形の腕と二重に見える。
 *
 * ゲームは、透明な人の素手を描かない。本当に透明にすると、ほかの人の画面で名札まで消えるので、本人の画面にだけ、
 * 透明だと伝える。Bukkit の API ではできないので、ここだけはサーバーの内部のクラスを使う。
 */
internal class BareHand(private val rider: Player) {

    // 最後に伝えたときの、本人の本当の状態。まだ伝えていなければ null。
    private var told: Byte? = null
    private var ticks = 0

    /** 毎 tick 呼ぶ。 */
    fun hide() = withServer { server ->
        val state = server.stateOf(rider)
        // 本人の状態が変わると、サーバーは本当の状態を伝え直す。状態が変わらなくても伝え直すことがあるので、ときどき送り直す。
        if (state == told && ++ticks < RENEW_TICKS) return@withServer
        told = state
        ticks = 0
        server.tell(rider, (state.toInt() or INVISIBLE).toByte())
    }

    /** 本当の状態に戻す。 */
    fun show() {
        if (told == null || !rider.isOnline) return
        told = null
        withServer { it.tell(rider, it.stateOf(rider)) }
    }

    /** サーバーの内部のクラスのうち、使うもの。 */
    private class Server {
        private val entity = Class.forName("net.minecraft.world.entity.Entity")
        private val accessor = Class.forName("net.minecraft.network.syncher.EntityDataAccessor")
        private val handle: Method = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle")
        private val connection = Class.forName("net.minecraft.server.level.ServerPlayer").getField("connection")
        private val send = connection.type.getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"))
        private val data = entity.getMethod("getEntityData")
        private val read = data.returnType.getMethod("get", accessor)
        private val value = Class.forName("net.minecraft.network.syncher.SynchedEntityData\$DataValue").getMethod("create", accessor, Any::class.java)
        private val packet = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket")
            .getConstructor(Int::class.javaPrimitiveType, List::class.java)

        // 透明、しゃがんでいる、燃えているなどの状態を、1 ビットずつ表す値の置き場所。
        private val flags: Any = entity.getDeclaredField("DATA_SHARED_FLAGS_ID").apply { isAccessible = true }.get(null)

        fun stateOf(player: Player): Byte = read.invoke(data.invoke(handle.invoke(player)), flags) as Byte

        /** [player] の画面にだけ、[player] の状態は [state] だと伝える。 */
        fun tell(player: Player, state: Byte) {
            val message = packet.newInstance(player.entityId, listOf(value.invoke(null, flags, state)))
            send.invoke(connection.get(handle.invoke(player)), message)
        }
    }

    private companion object {
        // 状態のうち、透明かどうかを表すビット。
        const val INVISIBLE = 0x20

        const val RENEW_TICKS = 20

        // サーバーの内部は、版によって変わる。準備か、使っている途中で一度でも失敗したら、使うのをやめて、手が二重に見えるままにする。
        private val prepared: Server? by lazy { runCatching { Server() }.onFailure(::giveUp).getOrNull() }
        private var givenUp = false

        /** [work] に、使える状態のサーバーの内部を渡す。使えなければ何もしない。 */
        inline fun withServer(work: (Server) -> Unit) {
            val server = prepared
            if (server == null || givenUp) return
            runCatching { work(server) }.onFailure(::giveUp)
        }

        fun giveUp(cause: Throwable) {
            givenUp = true
            JavaPlugin.getProvidingPlugin(BareHand::class.java).logger
                .warning("人形の座席に座った人の素手を消せません。一人称で、人形の腕と二重に見えます: $cause")
        }
    }
}
