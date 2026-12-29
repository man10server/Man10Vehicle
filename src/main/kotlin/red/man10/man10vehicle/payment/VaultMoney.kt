package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import net.milkbowl.vault.economy.Economy
import org.bukkit.Server
import org.bukkit.entity.Player

/**
 * Vault に登録された経済プラグイン（種類は問わない）が管理するお金。
 * Vault のないサーバーでは、このクラスが参照する Vault のクラスが存在しないので、どこからもこのクラスに触れてはいけない。
 */
class VaultMoney private constructor(private val economy: Economy) : Money {

    override fun has(player: Player, amount: Double): Boolean = economy.has(player, amount)

    override fun take(player: Player, amount: Double): Boolean = economy.withdrawPlayer(player, amount).transactionSuccess()

    override fun give(player: Player, amount: Double): Boolean = economy.depositPlayer(player, amount).transactionSuccess()

    override fun format(amount: Double): Component = Component.text(economy.format(amount))

    companion object {
        /** Vault に登録された経済プラグイン。どのプラグインも登録していなければ null。 */
        fun find(server: Server): Money? =
            server.servicesManager.getRegistration(Economy::class.java)?.provider?.let(::VaultMoney)
    }
}
