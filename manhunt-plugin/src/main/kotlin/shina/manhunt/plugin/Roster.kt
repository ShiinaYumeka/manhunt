package shina.manhunt.plugin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player
import org.bukkit.potion.PotionEffectType
import shina.manhunt.core.BoardSignal
import shina.manhunt.core.GlowSignal
import shina.manhunt.core.LobbySignals
import shina.manhunt.core.MatchControl
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.RosterActions
import shina.manhunt.core.Session
import shina.manhunt.core.setCrawling
import shina.manhunt.hunter.HunterLoop
import shina.manhunt.items.Gear
import shina.manhunt.progress.Progress

class Roster(
    private val session: Session,
    private val match: MatchControl,
    private val hunter: HunterLoop,
    private val progress: Progress,
    private val glow: GlowSignal,
    private val board: BoardSignal,
    private val lobby: () -> LobbySignals,
) : RosterActions {
    override fun join(player: Player, team: String) {
        val role = when (team) {
            "hunter" -> Role.HUNTER
            "runner" -> Role.RUNNER
            "spectator" -> Role.SPECTATOR
            else -> {
                player.sendMessage("/manhunt join hunter|runner|spectator")
                return
            }
        }
        if (session.phase != Phase.LOBBY && role != Role.SPECTATOR) {
            player.sendMessage(Component.text("现在不能加入猎人或逃生。").color(NamedTextColor.RED))
            return
        }
        assign(player, role)
        val text = when (role) {
            Role.HUNTER -> "你加入了猎人。"
            Role.RUNNER -> "你加入了逃生。"
            Role.SPECTATOR -> "你加入了旁观。"
        }
        player.sendMessage(Component.text(text).color(NamedTextColor.GREEN))
    }

    override fun leave(player: Player) {
        if (session.phase != Phase.LOBBY) {
            player.sendMessage(Component.text("现在不能离队。").color(NamedTextColor.RED))
            return
        }
        session.roles.remove(player.uniqueId)
        session.ready.remove(player.uniqueId)
        board.refresh()
        glow.refreshSoon()
        publishBalance(false)
        lobby().afterRosterChange()
        player.sendMessage("你退出了阵营。")
    }

    fun assign(player: Player, role: Role) {
        val previous = session.role(player.uniqueId)
        val wasLivingRunner = previous == Role.RUNNER && player.uniqueId !in session.eliminated
        if (previous == Role.RUNNER && role != Role.RUNNER) releaseRunner(player)
        if (previous == Role.HUNTER && role != Role.HUNTER) releaseHunter(player)
        session.roles[player.uniqueId] = role
        if (session.phase != Phase.LOBBY) {
            when (role) {
                Role.SPECTATOR -> player.gameMode = GameMode.SPECTATOR
                Role.HUNTER -> enterHunter(player, previous)
                Role.RUNNER -> enterRunner(player, previous)
            }
        }
        if (wasLivingRunner && role != Role.RUNNER && session.phase == Phase.PLAYING) {
            if (session.livingIds().isEmpty()) match.huntersWin()
            else match.huntersWinIfAllDown()
        }
        if (session.phase == Phase.LOBBY && previous != role) session.ready.remove(player.uniqueId)
        board.refresh()
        glow.refreshSoon()
        if (session.phase == Phase.LOBBY) {
            publishBalance(false)
            lobby().afterRosterChange()
        } else lobby().refreshOpen()
    }

    private fun releaseRunner(player: Player) {
        val id = player.uniqueId
        session.downed.remove(id)
        session.downedAt.remove(id)
        val rescuers = session.rescue.filterValues { it.first == id }.keys.toList()
        session.rescue.entries.removeIf { it.key == id || it.value.first == id }
        for (rescuerId in rescuers) {
            val rescuer = Bukkit.getPlayer(rescuerId) ?: continue
            if (rescuer.uniqueId !in session.downed) rescuer.walkSpeed = 0.2f
        }
        player.walkSpeed = 0.2f
        player.setCrawling(false)
        player.removePotionEffect(PotionEffectType.RESISTANCE)
    }

    private fun releaseHunter(player: Player) {
        session.respawnReadyAt.remove(player.uniqueId)
        session.huntReturn.remove(player.uniqueId)
    }

    private fun enterHunter(player: Player, previous: Role?) {
        if (previous == Role.HUNTER) return
        player.inventory.clear()
        player.absorptionAmount = 0.0
        player.gameMode = GameMode.SPECTATOR
        if (session.phase == Phase.PLAYING) hunter.beginRespawn(player, opening = !session.early)
    }

    private fun enterRunner(player: Player, previous: Role?) {
        val id = player.uniqueId
        val eliminated = id in session.eliminated
        val fresh = previous != Role.RUNNER || eliminated
        session.eliminated.remove(id)
        session.downed.remove(id)
        session.downedAt.remove(id)
        player.walkSpeed = 0.2f
        player.setCrawling(false)
        if (!fresh || session.phase == Phase.ENDED) {
            if (fresh && session.phase == Phase.ENDED) player.gameMode = GameMode.SURVIVAL
            return
        }
        if (id !in session.reserve || eliminated) {
            session.reserve[id] = session.reserveMax
            session.reserveInitial[id] = session.reserveMax
        }
        player.gameMode = GameMode.SURVIVAL
        if (session.phase == Phase.COUNTDOWN) return
        val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
        player.health = max
        player.foodLevel = 20
        if (player.inventory.contents.none { it != null && Gear.isRunnerCompass(it) }) {
            player.inventory.addItem(Gear.runnerCompass())
            progress.retargetCompass(player, "village", skipCurrent = false, announce = false)
        }
        if (!session.rallyUsed && player.inventory.contents.none { it != null && Gear.isRally(it) }) {
            Gear.giveToBackpack(player, Gear.rallyItem())
        }
        if (session.runnerChestEnabled && player.inventory.contents.none { it != null && Gear.isRunnerChest(it) }) {
            player.inventory.addItem(Gear.runnerChest())
        }
    }

    private fun publishBalance(atStart: Boolean) {
        val text = session.adaptBalance(atStart) ?: return
        Bukkit.broadcast(Component.text(text).color(NamedTextColor.YELLOW))
    }
}
