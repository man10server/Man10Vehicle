package red.man10.man10vehicle.vehicle

import org.bukkit.SoundCategory
import red.man10.man10vehicle.model.VehicleModel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 走っている車 1 台のエンジン音。車の速さとアクセルから、変速機のある車らしくエンジンの回転数を決め、それに合わせて鳴らす。
 *
 * ゲームには、鳴り始めた音の高さを変える手段がない。そこで、前後がなめらかに消える短い音を半分ずつ重ねて鳴らし続け、
 * 1 つごとに高さを変えて、つながった 1 つの音に聞かせる。音は回転数ごとに何種類かあり、いまの回転数を挟む 2 つを
 * 混ぜて鳴らす。高さを大きく変えると作り物に聞こえるので、なるべく近い回転数で録った音を使う。
 * アクセルを離している間は、離しているときの音（名前の後ろに _off が付く）に替える。
 *
 * 止まったままの空ぶかしは、回転数が一瞬で大きく変わる。短い音をつなぐと高さが階段のように聞こえるので、
 * 上がる音と下がる音を、それぞれ初めから 1 つにつながった音で鳴らす。
 */
internal class EngineSound(private val engine: VehicleModel.Engine) {

    /** 回転数 [rpm] で回るエンジンを録った長さ [seconds] 秒の音。[off] は、アクセルを離しているときの音。[due] は、次に鳴らすまでの tick 数。 */
    private class Voice(val sound: String, val off: String, val rpm: Double, val seconds: Double) {
        var due = 0

        // 最後に鳴らしたときの回転数と、そのとき決めた、次に鳴らすまでの tick 数。
        var playedAt = 0.0
        var interval = 0
    }

    // 回転数の低い順。録ったときの回転数と長さは、resourcepack/tools/engine.py と揃える。
    private val voices = listOf(
        Voice("${engine.sound}.idle", "${engine.sound}.idle", engine.idle, 0.8),
        Voice("${engine.sound}.low", "${engine.sound}.low_off", 2700.0, 0.5),
        Voice("${engine.sound}.mid", "${engine.sound}.mid_off", 4000.0, 0.5),
        Voice("${engine.sound}.high", "${engine.sound}.high_off", 5600.0, 0.5),
    )

    private var gear = 1
    private var rpm = engine.idle

    // エンジンにかかっている力。アクセルを離しているときが 0、踏んでいるときが 1。
    private var load = 0.0

    /** 空ぶかしの段階。[UP] と [DOWN] の間は、それぞれの音だけを鳴らす。[HELD] は、回しきったままアクセルを踏み続けている間。 */
    private enum class Rev { NONE, UP, HELD, DOWN }

    private var rev = Rev.NONE

    // 空ぶかしの、いまの段階の残りの tick 数。
    private var revTicks = 0

    // 車が止まっている tick 数。前進と後退が切り替わる一瞬を、空ぶかしと取り違えないために数える。
    private var standing = 0

    // アクセルを離しているときの音を鳴らすか。変速のために抜けている間は含まない。
    private var coasting = false

    // 変速のためにアクセルが抜けている、残りの tick 数。
    private var shifting = 0

    /** 1 tick 分だけエンジンを回し、鳴らす番が来た音を [vehicle] から鳴らす。だれも乗っていなければ、エンジンは止まる。 */
    fun tick(vehicle: Vehicle) {
        if (!vehicle.isValid || !vehicle.hasRiders) return stop()
        standing = if (vehicle.velocity == 0.0) standing + 1 else 0
        if (rev(vehicle)) return
        turn(vehicle.velocity / vehicle.performance.maxSpeed, vehicle.accelerating)
        val volume = engine.volume * (COASTING_VOLUME + (1 - COASTING_VOLUME) * load) * (0.55 + 0.45 * rpm / engine.redline)
        for (index in voices.indices) sound(voices[index], volume * share(index), vehicle)
    }

    /** いまの回転数で、[index] 番目の音をどれだけ混ぜるか。録ったときの回転数に近いほど大きい。 */
    private fun share(index: Int): Double {
        val own = voices[index].rpm
        val next = voices.getOrNull(if (rpm < own) index - 1 else index + 1) ?: return 1.0
        // 音の高さは、差ではなく比で聞こえる。
        val away = ((ln(rpm / own) / ln(next.rpm / own) - 0.5) / BLEND_WIDTH + 0.5).coerceIn(0.0, 1.0)
        // 音どうしの波の形は揃っていないので、2 乗の和が 1 になるように混ぜると、大きさが変わらない。
        return cos(away * PI / 2)
    }

    private fun stop() {
        gear = 1
        rpm = engine.idle
        load = 0.0
        shifting = 0
        rev = Rev.NONE
        standing = 0
        voices.forEach { it.due = 0 }
    }

    /** 空ぶかしを 1 tick 分だけ進める。その音だけを鳴らす間は true を返す。 */
    private fun rev(vehicle: Vehicle): Boolean {
        if (standing == 0) {
            rev = Rev.NONE
            return false
        }
        if (revTicks > 0) revTicks--
        when (rev) {
            Rev.NONE -> if (standing >= REV_STANDING && vehicle.accelerating && rpm < engine.idle * REV_FROM) play(vehicle, Rev.UP, "rev_up", REV_UP_TICKS)
            // 途中でアクセルを離しても、上がりきるまでは待つ。
            Rev.UP -> if (revTicks == 0) {
                if (vehicle.accelerating) rev = Rev.HELD else play(vehicle, Rev.DOWN, "rev_down", REV_DOWN_TICKS)
            }
            Rev.HELD -> if (!vehicle.accelerating) play(vehicle, Rev.DOWN, "rev_down", REV_DOWN_TICKS)
            Rev.DOWN -> if (revTicks == 0) rev = Rev.NONE
        }
        // 次に短い音へ戻ったとき、続きから始まるようにしておく。
        when (rev) {
            Rev.NONE -> return false
            Rev.UP, Rev.HELD -> {
                rpm = engine.redline * REV_RATIO
                load = 1.0
            }
            Rev.DOWN -> {
                rpm = engine.idle
                load = 0.0
            }
        }
        return rev != Rev.HELD
    }

    /** 空ぶかしの段階 [next] に移り、その音 [name] を鳴らす。[ticks] は、その段階が続く tick 数。 */
    private fun play(vehicle: Vehicle, next: Rev, name: String, ticks: Int) {
        rev = next
        revTicks = ticks
        voices.forEach { it.due = 0 }
        vehicle.hitbox.world.playSound(vehicle.hitbox, "${engine.sound}.$name", SoundCategory.PLAYERS, engine.volume, 1f)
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
        val released = !accelerating && shifting == 0
        if (released != coasting) {
            coasting = released
            // 番が来るのを待たずに、すぐ替える。
            voices.forEach { it.due = 0 }
        }
        val target = when {
            // 空ぶかしで回しきったまま。
            accelerating && rev == Rev.HELD -> engine.redline * REV_RATIO
            // 動き出しは、クラッチを滑らせながらつなぐ。
            accelerating && gear == 1 -> max(rpmAt(ratio), engine.idle + LAUNCH_RPM)
            else -> max(rpmAt(ratio), engine.idle)
        }
        rpm += (target - rpm) * if (shifting > 0) SHIFT_RESPONSE else if (target > rpm) RISE_RESPONSE else FALL_RESPONSE
        // 最高速度に達したら、アクセルは速さを保つ分だけでよい。
        val wanted = if (!pulling) 0.0 else if (speed >= CRUISING) CRUISING_LOAD else 1.0
        load += (wanted - load) * LOAD_RESPONSE
    }

    /** いまのギアで、速さ [ratio] のときの回転数。 */
    private fun rpmAt(ratio: Double): Double = engine.redline * abs(ratio) / if (ratio < 0) REVERSE_TOP else topSpeed(gear)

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
        // 加速して回転数が大きく変わったら、番が来るのを待たずに次を鳴らす。変速の間は待つ。
        // 回転数が一気に落ちるので、細かく鳴らすと高さの違う音が重なって濁る。
        val jumped = shifting == 0 && abs(rpm / voice.playedAt - 1) > JUMP && voice.interval - voice.due >= MIN_INTERVAL
        if (voice.due > 0 && !jumped) return
        val pitch = (rpm / voice.rpm).coerceIn(MIN_PITCH, MAX_PITCH)
        // 高く鳴らした音は、その分だけ早く終わる。
        voice.interval = max(MIN_INTERVAL, (voice.seconds / pitch / 2 * TICKS_PER_SECOND).roundToInt())
        voice.due = voice.interval
        voice.playedAt = rpm
        // 車に付けて鳴らすので、鳴っている間も音は車と一緒に動く。
        vehicle.hitbox.world.playSound(vehicle.hitbox, if (coasting) voice.off else voice.sound, SoundCategory.PLAYERS, volume.toFloat(), pitch.toFloat())
    }

    private companion object {
        const val TICKS_PER_SECOND = 20

        // 隣り合う 2 つの音を混ぜる範囲。2 つの間隔に対する割合。広いと、[MIN_PITCH]〜[MAX_PITCH] では
        // 合わせきれない回転数の音まで混ざって、調子が外れて聞こえる。
        const val BLEND_WIDTH = 0.3

        // 動き出しで、アイドリングよりどれだけ高く回すか。
        const val LAUNCH_RPM = 1350.0

        // 空ぶかしで回す回転数（上限の回転数に対する割合）と、上がる・下がる音の長さ。resourcepack/tools/engine.py と揃える。
        const val REV_RATIO = 0.85
        const val REV_UP_TICKS = 8
        const val REV_DOWN_TICKS = 20

        // 回転数がここまで下がっていれば、次の空ぶかしを始められる（アイドリングの回転数に対する割合）。
        const val REV_FROM = 1.3
        const val REV_STANDING = 2

        // 変速する速さ。シフトアップはそのギアの、シフトダウンは 1 つ下のギアの、回しきる速さに対する割合。
        const val SHIFT_UP = 0.95
        const val SHIFT_DOWN = 0.62
        const val SHIFT_TICKS = 5

        // ギアごとの速さの間隔。1 で等間隔になり、小さいほど低いギアが広い。
        const val GEAR_SPREAD = 0.8
        const val LAST_GEAR_TOP = 1.5
        const val REVERSE_TOP = 0.45

        // 1 tick で、目標との差のどれだけを詰めるか。
        const val RISE_RESPONSE = 0.25
        const val FALL_RESPONSE = 0.15
        const val SHIFT_RESPONSE = 0.3
        const val LOAD_RESPONSE = 0.4

        // アクセルを離しているときの音の大きさ。踏んでいるときに対する割合。
        const val COASTING_VOLUME = 0.45

        // 最高速度のこの割合を超えたら、速さを保って走っているとみなす。
        const val CRUISING = 0.98
        const val CRUISING_LOAD = 0.6

        // これより小さい音は鳴らさない。設定した大きさに対する割合。
        const val SILENCE = 0.03

        const val JUMP = 0.07
        const val MIN_INTERVAL = 2

        // ゲームが変えられる音の高さの範囲。
        const val MIN_PITCH = 0.5
        const val MAX_PITCH = 2.0
    }
}
