package shina.manhunt.core

data class BalanceNumbers(val respawnSeconds: Int, val reserveMax: Int)

data class MedicineGrant(val added: Int, val overflow: Int, val stock: Int)

fun reserveBaseOf(medicineEnabled: Boolean): Int = if (medicineEnabled) 300 else 400

fun applyBalance(
    respawnSeconds: Int,
    reserveMax: Int,
    respawnLocked: Boolean,
    reserveLocked: Boolean,
    medicineEnabled: Boolean,
    hunters: Int,
    runners: Int,
): BalanceNumbers? {
    if (respawnLocked && reserveLocked) return null
    val respawn = if (respawnLocked) respawnSeconds else (30 + 5 * (hunters - 4) + 5 * (hunters - runners)).coerceAtLeast(1)
    val reserve = if (reserveLocked) reserveMax else (reserveBaseOf(medicineEnabled) + 30 * (hunters - runners)).coerceAtLeast(1)
    return BalanceNumbers(respawn, reserve)
}

fun cappedReserve(current: Int, amount: Int, initial: Int?): Int {
    if (amount <= 0) return current
    val cap = initial ?: current
    return (current + amount).coerceAtMost(maxOf(cap, current))
}

fun netherLockedOf(enabled: Boolean, routeChosen: Boolean, routeIsNether: Boolean, unlocked: Boolean, now: Long, until: Long): Boolean {
    if (!enabled) return false
    return routeChosen && !routeIsNether && !unlocked && now < until
}

fun medicineGrant(living: Int, stock: Int, count: Int): MedicineGrant {
    if (count <= 0) return MedicineGrant(0, 0, stock)
    val room = (living - stock).coerceAtLeast(0)
    val added = minOf(count, room)
    return MedicineGrant(added, count - added, stock + added)
}
