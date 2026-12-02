package shina.manhunt.items

import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.CompassMeta

fun aimCompass(player: Player, match: (ItemStack) -> Boolean, spot: Location) {
    if (spot.world != player.world) return
    val inventory = player.inventory
    for (slot in 0 until inventory.size) {
        val item = inventory.getItem(slot) ?: continue
        if (!match(item)) continue
        val meta = item.itemMeta as? CompassMeta ?: continue
        val current = meta.lodestone
        val same = current != null && current.world == spot.world &&
            current.blockX == spot.blockX && current.blockY == spot.blockY && current.blockZ == spot.blockZ
        if (same && !meta.isLodestoneTracked) continue
        meta.lodestone = spot
        meta.isLodestoneTracked = false
        item.itemMeta = meta
    }
}
