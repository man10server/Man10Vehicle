package red.man10.man10vehicle

import org.bukkit.configuration.file.YamlConfiguration
import red.man10.man10vehicle.model.VehicleModel

/** テストで使う車種。1 か所だけ変えた車種を作れるように、YAML の文で持つ。 */
object TestModels {

    val YAML = """
        name: テスト車
        custom_model_data: 5
        scale: 1.0
        size: { width: 2, length: 4, height: 1.5 }
        seats:
          - { right: 0.4, up: 0.2, forward: 0 }
        rider_scale: 0.7
        performance:
          max_speed_kmh: 72
          zero_to_100_seconds: 10
          turning_radius: 5
          braking_distance: 40
        durability: 10
        price: { ticket: 16 }
    """.trimIndent()

    /** バイクのように、真ん中に前後に並ぶタイヤ。[YAML] の後ろに足して使う。 */
    const val BIKE_WHEELS = "wheels: { radius: 0.3, places: [{ right: 0, forward: 1, steers: true }, { right: 0, forward: -1 }] }"

    fun yaml(text: String): YamlConfiguration = YamlConfiguration().apply { loadFromString(text) }

    /** [YAML] の後ろに [extra] を足した車種。 */
    fun model(extra: String = "", id: String = "test"): VehicleModel = VehicleModel.parse(id, yaml("$YAML\n$extra"), id)
}
