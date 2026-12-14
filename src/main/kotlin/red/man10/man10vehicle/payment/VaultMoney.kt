package red.man10.man10vehicle.payment

import net.kyori.adventure.text.Component
import net.milkbowl.vault.economy.Economy
import org.bukkit.Server
import org.bukkit.entity.Player

/**
 * Money kept by whatever economy plugin registered itself with Vault.
 * Nothing may touch this class on a server without Vault, where the Vault classes it names do not exist.
 */
class VaultMoney private constructor(private val economy: Economy) : Money {

    override fun has(player: Player, amount: Double): Boolean = economy.has(player, amount)

    override fun take(player: Player, amount: Double): Boolean = economy.withdrawPlayer(player, amount).transactionSuccess()

    override fun give(player: Player, amount: Double) {
        economy.depositPlayer(player, amount)
    }

    override fun format(amount: Double): Component = Component.text(economy.format(amount))

    companion object {
        /** The economy registered with Vault, or null when no plugin provides one. */
        fun find(server: Server): Money? =
            server.servicesManager.getRegistration(Economy::class.java)?.provider?.let(::VaultMoney)
    }
}
