package shina.manhunt.plugin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import shina.manhunt.core.BoardSignal
import shina.manhunt.core.GlowSignal
import shina.manhunt.core.MatchControl
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Session
import shina.manhunt.hunter.HunterLoop
import shina.manhunt.items.Gear
import shina.manhunt.lobby.SettingsMenu

class LifeListener(
    private val plugin: JavaPlugin,
    private val session: Session,
    private val lobby: SettingsMenu,
    private val hunter: HunterLoop,
    private val match: MatchControl,
    private val board: BoardSignal,
    private val glow: GlowSignal,
) : Listener {
    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        if (session.phase == Phase.LOBBY) {
            lobby.greet(player)
            lobby.afterRosterChange()
        } else if (session.role(player.uniqueId) == null) {
            player.sendMessage(Component.text("可以加入旁观。 ")
                .append(Component.text("[加入旁观]").color(NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand("/manhunt join spectator"))))
        }
        if (session.phase != Phase.LOBBY && session.role(player.uniqueId) == Role.SPECTATOR) {
            player.gameMode = GameMode.SPECTATOR
        }
        lobby.syncStar(player)
        if (session.phase == Phase.ENDED) lobby.refreshOpen()
        board.refresh()
        glow.refreshSoon()
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        session.resetAgreed.remove(id)
        lobby.forget(id)
        plugin.server.scheduler.runTask(plugin, Runnable {
            session.ready.remove(id)
            if (session.phase == Phase.LOBBY) lobby.afterRosterChange()
            if (session.phase == Phase.ENDED) lobby.afterPlayerLeft()
        })
    }

    @EventHandler
    fun onDeath(event: PlayerDeathEvent) {
        event.drops.removeIf { Gear.isLobbyStar(it) }
        val player = event.player
        if (session.phase != Phase.PLAYING) return
        when (session.role(player.uniqueId)) {
            Role.HUNTER -> {
                event.drops.removeIf { Gear.isHunterCompass(it) || Gear.isTeamChest(it) }
                val killer = player.killer
                if (killer != null && session.role(killer.uniqueId) == Role.RUNNER) {
                    killer.addPotionEffect(PotionEffect(PotionEffectType.REGENERATION, 60, 1, false, true, true))
                }
            }
            Role.RUNNER -> {
                event.drops.clear()
                match.eliminate(player)
            }
            Role.SPECTATOR, null -> Unit
        }
    }

    @EventHandler
    fun onRespawn(event: PlayerRespawnEvent) {
        val player = event.player
        plugin.server.scheduler.runTask(plugin, Runnable {
            lobby.syncStar(player)
            if (session.phase != Phase.PLAYING) return@Runnable
            if (session.role(player.uniqueId) != Role.HUNTER || player.uniqueId in session.eliminated) return@Runnable
            hunter.beginRespawn(player, opening = !session.early)
            glow.refreshSoon()
        })
    }
}
