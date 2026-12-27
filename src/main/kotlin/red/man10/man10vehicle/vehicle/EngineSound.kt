package red.man10.man10vehicle.vehicle

import org.bukkit.SoundCategory
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 走っている車 1 台のエンジン音。車の速さとアクセルから、変速機のある車らしくエンジンの回転数を決め、それに合わせて鳴らす。
 *
 * ゲームには、鳴り始めた音の高さを変える手段がない。そこで、前後がなめらかに消える短い音を半分ずつ重ねて鳴らし続け、
 * 1 つごとに高さを変えて、つながった 1 つの音に聞かせる。音は低い回転用と高い回転用の 2 種類で、その間は混ぜて鳴らす。
 */
internal class EngineSound(private val engine: VehicleModel.Engine) {

    /** 回転数 [rpm] で回るエンジンを録った長さ [seconds] 秒の音。[due] は、次に鳴らすまでの tick 数。 */
    private class Voice(val sound: String, val rpm: Double, val seconds: Double) {
        var due = 0

        // 最後に鳴らしたときの回転数と、そのとき決めた、次に鳴らすまでの tick 数。
        var playedAt = 0.0
        var interval = 0
    }

    private val low = Voice("${engine.sound}.low", LOW_RPM, LOW_SECONDS)
    private val high = Voice("${engine.sound}.high", HIGH_RPM, HIGH_SECONDS)

    private var gear = 1
    private var rpm = IDLE_RPM

    // エンジンにかかっている力。アクセルを離しているときが 0、踏んでいるときが 1。
    private var load = 0.0

    // 変速のためにアクセルが抜けている、残りの tick 数。
    private var shifting = 0

    /** 1 tick 分だけエンジンを回し、鳴らす番が来た音を [vehicle] から鳴らす。だれも乗っていなければ、エンジンは止まる。 */
    fun tick(vehicle: Vehicle) {
        if (!vehicle.isValid || !vehicle.hasRiders) return stop()
        turn(vehicle.velocity / vehicle.performance.maxSpeed, vehicle.accelerating)
        val blend = ((rpm - BLEND_FROM) / (BLEND_TO - BLEND_FROM)).coerceIn(0.0, 1.0)
        val volume = engine.volume * (COASTING_VOLUME + (1 - COASTING_VOLUME) * load) * (0.55 + 0.45 * rpm / RED_RPM)
        // 2 種類の音は波の形が揃っていないので、2 乗の和が 1 になるように混ぜると、大きさが変わらない。
        sound(low, volume * sqrt(1 - blend), vehicle)
        sound(high, volume * sqrt(blend), vehicle)
    }

    private fun stop() {
        gear = 1
        rpm = IDLE_RPM
        load = 0.0
        shifting = 0
        low.due = 0
        high.due = 0
    }

    /** 速さ [ratio]（最高速度に対する割合。後退はマイナス）に合わせて、ギアと回転数を決める。[accelerating] はアクセルが効いているか。 */
    private fun turn(ratio: Double, accelerating: Boolean) {
        val speed = abs(ratio)
        if (shifting > 0) shifting--
        when {
            ratio <= 0.0 -> gear = 1
            gear < engine.gears && speed > topSpeed(gear) * SHIFT_UP -> {
                gear++
                shifting = SHIFT_TICKS
            }
            gear > 1 && speed < topSpeed(gear - 1) * SHIFT_DOWN -> gear--
        }
        val pulling = accelerating && shifting == 0
        val target = when {
            // ブレーキを踏んだままか、壁に当たっていて、車は進まない。
            accelerating && speed == 0.0 -> FREE_REV_RPM
            // 動き出しは、クラッチを滑らせながらつなぐ。
            accelerating && gear == 1 -> max(rpmAt(ratio), LAUNCH_RPM)
            else -> max(rpmAt(ratio), IDLE_RPM)
        }
        rpm += (target - rpm) * if (shifting > 0) SHIFT_RESPONSE else if (target > rpm) RISE_RESPONSE else FALL_RESPONSE
        load += ((if (pulling) 1.0 else 0.0) - load) * LOAD_RESPONSE
    }

    /** いまのギアで、速さ [ratio] のときの回転数。 */
    private fun rpmAt(ratio: Double): Double = RED_RPM * abs(ratio) / if (ratio < 0) REVERSE_TOP else topSpeed(gear)

    /** [gear] 速で回転数がいっぱいになる速さ（最高速度に対する割合）。最後のギアは、最高速度でも回しきらない。 */
    private fun topSpeed(gear: Int): Double =
        if (gear == engine.gears) LAST_GEAR_TOP else (gear.toDouble() / engine.gears).pow(GEAR_SPREAD)

    /** [voice] を鳴らす番なら、いまの回転数に合わせた高さと、大きさ [volume] で鳴らす。 */
    private fun sound(voice: Voice, volume: Double, vehicle: Vehicle) {
        voice.due--
        if (volume < engine.volume * SILENCE) {
            voice.due = 0
            return
        }
        // 変速や空ぶかしで回転数が大きく変わったら、番が来るのを待たずに次を鳴らす。
        val jumped = abs(rpm / voice.playedAt - 1) > JUMP && voice.interval - voice.due >= MIN_INTERVAL
        if (voice.due > 0 && !jumped) return
        val pitch = (rpm / voice.rpm).coerceIn(MIN_PITCH, MAX_PITCH)
        // 高く鳴らした音は、その分だけ早く終わる。
        voice.interval = max(MIN_INTERVAL, (voice.seconds / pitch / 2 * TICKS_PER_SECOND).roundToInt())
        voice.due = voice.interval
        voice.playedAt = rpm
        // 車に付けて鳴らすので、鳴っている間も音は車と一緒に動く。
        vehicle.hitbox.world.playSound(vehicle.hitbox, voice.sound, SoundCategory.PLAYERS, volume.toFloat(), pitch.toFloat())
    }

    private companion object {
        const val TICKS_PER_SECOND = 20

        // 音のファイルの、録ったときの回転数と長さ。resourcepack/tools/engine.mjs と揃える。
        const val LOW_RPM = 1800.0
        const val LOW_SECONDS = 0.3
        const val HIGH_RPM = 4600.0
        const val HIGH_SECONDS = 0.4

        // 低い回転用の音から高い回転用の音へ移る、回転数の範囲。
        const val BLEND_FROM = 2400.0
        const val BLEND_TO = 3500.0

        const val IDLE_RPM = 900.0
        const val LAUNCH_RPM = 2600.0
        const val FREE_REV_RPM = 6800.0
        const val RED_RPM = 7800.0

        // 変速する速さ。シフトアップはそのギアの、シフトダウンは 1 つ下のギアの、回しきる速さに対する割合。
        const val SHIFT_UP = 0.95
        const val SHIFT_DOWN = 0.62
        const val SHIFT_TICKS = 3

        // ギアごとの速さの間隔。1 で等間隔になり、小さいほど低いギアが広い。
        const val GEAR_SPREAD = 0.8
        const val LAST_GEAR_TOP = 1.35
        const val REVERSE_TOP = 0.45

        // 1 tick で、目標との差のどれだけを詰めるか。
        const val RISE_RESPONSE = 0.35
        const val FALL_RESPONSE = 0.25
        const val SHIFT_RESPONSE = 0.5
        const val LOAD_RESPONSE = 0.4

        // アクセルを離しているときの音の大きさ。踏んでいるときに対する割合。
        const val COASTING_VOLUME = 0.45

        // これより小さい音は鳴らさない。設定した大きさに対する割合。
        const val SILENCE = 0.03

        const val JUMP = 0.12
        const val MIN_INTERVAL = 2

        // ゲームが変えられる音の高さの範囲。
        const val MIN_PITCH = 0.5
        const val MAX_PITCH = 2.0
    }
}
