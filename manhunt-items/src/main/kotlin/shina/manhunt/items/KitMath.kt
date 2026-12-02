package shina.manhunt.items

data class KitQuery(
    val early: Boolean,
    val mid: Boolean,
    val nether: Boolean,
    val wallEye: Boolean,
    val armor15: Int,
    val armor18: Int,
    val heavyDream: Boolean,
    val protectionBlessing: Boolean,
)

data class ArmorLayout(val iron: IntArray, val diamonds: Int, val supplyPeople: Int)

fun kitLevel(query: KitQuery): Int {
    if (!query.early) return 0
    return when {
        query.wallEye || query.armor18 > 0 -> 4
        query.nether -> 3
        query.mid -> 2
        else -> 1
    }
}

fun armorLayout(level: Int, nether: Boolean, wallEye: Boolean, armor15: Int, armor18: Int, heavyDream: Boolean): ArmorLayout {
    val ironAt = IntArray(4)
    if (nether) {
        ironAt[0] += 1
        ironAt[2] += 1
    }
    var supplyPeople = 0
    if (heavyDream || (level >= 2 && armor15 > 0)) {
        if (level >= 2 && armor15 > 0) supplyPeople = armor15
        val ironPieces = if (heavyDream) 4 else armor15.coerceAtMost(4)
        for (index in 0 until ironPieces) ironAt[index] += 1
    }
    var diamonds = (armor18 - 1).coerceAtLeast(0).coerceAtMost(4)
    if (wallEye && diamonds < 2) diamonds = 2
    var displaced = 0
    for (index in 0 until diamonds) {
        displaced += ironAt[index]
        ironAt[index] = 0
    }
    var cursor = diamonds
    while (displaced > 0 && cursor < ironAt.size) {
        if (ironAt[cursor] == 0) {
            ironAt[cursor] = 1
            displaced--
        }
        cursor++
    }
    return ArmorLayout(ironAt, diamonds, supplyPeople)
}

fun weightedIndex(weights: List<Int>, roll: Int): Int {
    var left = roll
    for ((index, weight) in weights.withIndex()) {
        left -= weight
        if (left < 0) return index
    }
    return weights.lastIndex
}
