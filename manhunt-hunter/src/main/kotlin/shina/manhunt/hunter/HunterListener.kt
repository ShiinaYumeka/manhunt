package shina.manhunt.hunter

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerDropItemEvent
import shina.manhunt.core.TeamChestHolder
import shina.manhunt.items.Gear

class HunterListener(private val hunter: HunterLoop) : Listener {
    @EventHandler
    fun onDrop(event: PlayerDropItemEvent) {
        if (Gear.isHunterCompass(event.itemDrop.itemStack)) event.isCancelled = true
    }

    @EventHandler
    fun onCompassClick(event: InventoryClickEvent) {
        if (event.click != ClickType.DROP && event.click != ClickType.CONTROL_DROP) return
        val item = event.currentItem ?: return
        if (Gear.isHunterCompass(item)) event.isCancelled = true
    }

    @EventHandler
    fun onChestClick(event: InventoryClickEvent) {
        val top = event.view.topInventory
        if (top.holder !is TeamChestHolder) return
        val onButton = event.rawSlot == Gear.XP_SLOT || Gear.isXpButton(event.currentItem)
        if (!onButton && !Gear.isXpButton(event.cursor)) return
        event.isCancelled = true
        if (!onButton) return
        val player = event.whoClicked as? Player ?: return
        when (event.click) {
            ClickType.SHIFT_LEFT -> hunter.xp(player, "deposit-some")
            ClickType.SHIFT_RIGHT -> hunter.xp(player, "withdraw-some")
            ClickType.LEFT -> hunter.xp(player, "deposit")
            ClickType.RIGHT -> hunter.xp(player, "withdraw")
            else -> player.sendActionBar(Component.text("左键存入全部，右键取出全部，Shift 为 1 级"))
        }
    }

    @EventHandler
    fun onChestDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder !is TeamChestHolder) return
        if (event.rawSlots.any { it == Gear.XP_SLOT } || Gear.isXpButton(event.oldCursor)) event.isCancelled = true
    }
}
