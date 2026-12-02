package shina.manhunt.plugin

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import shina.manhunt.core.Phase
import shina.manhunt.core.Session
import shina.manhunt.hunter.HunterLoop
import shina.manhunt.items.Gear
import shina.manhunt.lobby.SettingsMenu
import shina.manhunt.progress.Progress
import shina.manhunt.runner.Runner

class UseListener(
    private val session: Session,
    private val lobby: SettingsMenu,
    private val hunter: HunterLoop,
    private val runner: Runner,
    private val progress: Progress,
) : Listener {
    @EventHandler
    fun onInteract(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val player = event.player
        if (event.hand == org.bukkit.inventory.EquipmentSlot.HAND && Gear.isLobbyStar(event.item)) {
            val phase = session.phase
            if (phase == Phase.LOBBY || phase == Phase.ENDED) {
                event.isCancelled = true
                event.setUseInteractedBlock(Event.Result.DENY)
                event.setUseItemInHand(Event.Result.DENY)
                lobby.open(player)
                return
            }
        }
        if (event.hand == org.bukkit.inventory.EquipmentSlot.OFF_HAND) {
            val off = event.item
            if (off != null && !trackingCompass(player.inventory.itemInMainHand) && trackingCompass(off)) {
                event.isCancelled = true
                resetCompass(player, off)
            }
            return
        }
        if (player.gameMode == GameMode.SPECTATOR) {
            hunter.confirm(player)
            return
        }
        if (player.uniqueId in session.healingUntil) {
            event.isCancelled = true
            return
        }
        val item = event.item ?: return
        if (Gear.isRally(item)) {
            event.isCancelled = true
            runner.useRally(player)
            return
        }
        if (Gear.isGift(item)) {
            event.isCancelled = true
            val hand = event.hand ?: return
            val loot = Gear.openGift(item)
            val stack = player.inventory.getItem(hand)
            if (stack != null && Gear.isGift(stack)) {
                stack.amount -= 1
                if (stack.amount <= 0) player.inventory.setItem(hand, null)
            }
            val left = player.inventory.addItem(*loot.toTypedArray())
            left.values.forEach { player.world.dropItem(player.location, it) }
            return
        }
        if (Gear.isTeamChest(item)) {
            event.isCancelled = true
            hunter.openChest(player)
            return
        }
        if (Gear.isRunnerChest(item)) {
            event.isCancelled = true
            if (session.runnerChestEnabled) runner.openRunnerChest(player)
            return
        }
        if (trackingCompass(item)) {
            event.isCancelled = true
            resetCompass(player, item)
        }
    }

    private fun trackingCompass(item: ItemStack?): Boolean =
        item != null && (Gear.isHunterCompass(item) || Gear.compassKind(item) != null)

    private fun resetCompass(player: Player, item: ItemStack) {
        if (Gear.isHunterCompass(item)) {
            hunter.cycle(player)
            return
        }
        val kind = Gear.compassKind(item) ?: return
        progress.retargetCompass(player, kind, skipCurrent = true, announce = true)
    }
}
