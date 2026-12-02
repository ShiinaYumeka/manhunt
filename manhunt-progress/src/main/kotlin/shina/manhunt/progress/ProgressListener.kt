package shina.manhunt.progress

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerAdvancementDoneEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import shina.manhunt.core.GlowSignal
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Session

class ProgressListener(
    private val session: Session,
    private val progress: Progress,
    private val glow: GlowSignal,
) : Listener {
    @EventHandler
    fun onAdvancement(event: PlayerAdvancementDoneEvent) {
        progress.onAdvancement(event)
    }

    @EventHandler
    fun onWorld(event: PlayerChangedWorldEvent) {
        val player = event.player
        glow.refreshSoon()
        if (session.phase != Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) return
        val previous = session.currentSpot[player.uniqueId]
        if (previous?.world == event.from) {
            session.exitSpot[player.uniqueId] = previous
            session.dimensionSpot.getOrPut(player.uniqueId) { mutableMapOf() }[event.from.name] = previous.clone()
        }
        if (player.world.environment == World.Environment.NETHER) {
            session.nether = true
            session.wasInNether.add(player.uniqueId)
            progress.award(player, "nether")
        }
        if (player.world.environment == World.Environment.THE_END) progress.award(player, "enter_end")
        if (event.from.environment == World.Environment.NETHER && player.world.environment == World.Environment.NORMAL && count(player, Material.ENDER_EYE) >= 12) {
            progress.award(player, "return_overworld")
        }
    }

    private fun count(player: Player, material: Material): Int =
        player.inventory.contents.filterNotNull().filter { it.type == material }.sumOf { it.amount }
}
