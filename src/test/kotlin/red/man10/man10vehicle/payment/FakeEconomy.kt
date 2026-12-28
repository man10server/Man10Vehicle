package red.man10.man10vehicle.payment

import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.economy.EconomyResponse
import org.bukkit.plugin.ServicePriority
import org.mockbukkit.mockbukkit.MockBukkit
import red.man10.man10vehicle.FakeServer.Companion.server
import java.lang.reflect.Proxy

/** 全員が [balance] を分け合う経済プラグイン。[withdraws] と [deposits] で、引き落としと入金を断らせられる。 */
class FakeEconomy(var balance: Double) {

    var withdraws = true
    var deposits = true

    init {
        val vault = MockBukkit.createMockPlugin("Vault")
        val economy = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Economy::class.java)) { _, method, arguments ->
            when (method.name) {
                "has" -> balance >= arguments[1] as Double
                "withdrawPlayer" -> move(withdraws, -(arguments[1] as Double))
                "depositPlayer" -> move(deposits, arguments[1] as Double)
                "format" -> "${arguments[0]} 円"
                else -> throw UnsupportedOperationException(method.name)
            }
        } as Economy
        server.servicesManager.register(Economy::class.java, economy, vault, ServicePriority.Normal)
    }

    private fun move(allowed: Boolean, amount: Double): EconomyResponse {
        if (allowed) balance += amount
        return EconomyResponse(amount, balance, if (allowed) EconomyResponse.ResponseType.SUCCESS else EconomyResponse.ResponseType.FAILURE, null)
    }
}
