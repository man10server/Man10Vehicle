package red.man10.man10vehicle

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import red.man10.man10vehicle.garage.RekeyTest
import red.man10.man10vehicle.garage.RepairTest
import red.man10.man10vehicle.garage.SpareKeyTest
import red.man10.man10vehicle.storage.MysqlVehicleRepository
import red.man10.man10vehicle.storage.TestMysql
import red.man10.man10vehicle.storage.VehicleRepository

// 保存の順番や時間が結果を変える試験は、本物の MySQL にも流す。

private fun mysql(): VehicleRepository = MysqlVehicleRepository(TestMysql.database)

@EnabledIfEnvironmentVariable(named = TestMysql.VARIABLE, matches = ".+")
class RepairOnMysqlTest : RepairTest() {
    override fun repository() = mysql()
}

@EnabledIfEnvironmentVariable(named = TestMysql.VARIABLE, matches = ".+")
class RekeyOnMysqlTest : RekeyTest() {
    override fun repository() = mysql()
}

@EnabledIfEnvironmentVariable(named = TestMysql.VARIABLE, matches = ".+")
class DisableOnMysqlTest : DisableTest() {
    override fun repository() = mysql()
}

@EnabledIfEnvironmentVariable(named = TestMysql.VARIABLE, matches = ".+")
class SpareKeyOnMysqlTest : SpareKeyTest() {
    override fun repository() = mysql()
}
