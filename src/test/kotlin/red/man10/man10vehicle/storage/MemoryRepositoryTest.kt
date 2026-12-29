package red.man10.man10vehicle.storage

class MemoryRepositoryTest : RepositoryContract() {
    override val repository = MemoryVehicleRepository()
}
