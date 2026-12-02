package shina.manhunt.plugin

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import io.papermc.paper.event.player.PlayerTrackEntityEvent
import org.bukkit.plugin.java.JavaPlugin
import shina.manhunt.core.GlowSignal
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Session

class GlowRefresh(
    private val plugin: JavaPlugin,
    private val session: Session,
    private val glow: TeamGlow,
) : GlowSignal, Listener {
    private var queued = false

    override fun refreshSoon() {
        if (queued) return
        queued = true
        plugin.server.scheduler.runTask(plugin, Runnable {
            queued = false
            refresh()
        })
    }

    fun refresh() {
        if (session.phase == Phase.ENDED) {
            glow.clear()
            return
        }
        val pairs = mutableListOf<Pair<Player, Player>>()
        val runners = session.livingRunners()
        for (viewer in runners) for (mate in runners) if (viewer != mate) pairs += viewer to mate
        val hunters = session.hunters()
        val visibleHunters = hunters.filter { it.gameMode != GameMode.SPECTATOR }
        for (viewer in hunters) for (mate in visibleHunters) if (viewer != mate) pairs += viewer to mate
        if (session.phase != Phase.LOBBY) {
            val spectators = Bukkit.getOnlinePlayers().filter { session.role(it.uniqueId) == Role.SPECTATOR }
            for (viewer in spectators) for (other in Bukkit.getOnlinePlayers()) if (viewer != other) pairs += viewer to other
        }
        glow.apply(pairs)
    }

    fun show(viewer: Player, mate: Player) {
        if (session.phase == Phase.ENDED || viewer == mate) return
        if (session.role(viewer.uniqueId) == Role.SPECTATOR) {
            if (session.phase == Phase.LOBBY) return
            glow.show(viewer, mate)
            return
        }
        if (session.phase != Phase.PLAYING) return
        val viewerRole = session.role(viewer.uniqueId) ?: return
        val mateRole = session.role(mate.uniqueId) ?: return
        if (viewerRole != mateRole) return
        if (viewerRole == Role.RUNNER && (viewer.uniqueId in session.eliminated || mate.uniqueId in session.eliminated)) return
        if (mateRole == Role.HUNTER && mate.gameMode == GameMode.SPECTATOR) return
        glow.show(viewer, mate)
    }

    @EventHandler
    fun onTrack(event: PlayerTrackEntityEvent) {
        val mate = event.entity as? Player ?: return
        show(event.player, mate)
    }
}
