package red.man10.man10vehicle.storage

import red.man10.man10vehicle.payment.Cost
import java.time.LocalDateTime
import java.util.UUID

/** 車 1 台に対する 1 回の支払い。[paidBy] は払った人で、車の登録者とは限らない。 */
class Payment(val kind: PaymentKind, val cost: Cost, val paidBy: UUID, val paidAt: LocalDateTime)

/** 何に対する支払いか。データベースには [key] で保存するので、[key] は変えない。 */
enum class PaymentKind(val key: String) {
    PURCHASE("purchase"),
    UPGRADE("upgrade"),
    DOWNGRADE("downgrade"),
    REPAIR("repair"),
    PAINT("paint"),
    PART("part"),
}
