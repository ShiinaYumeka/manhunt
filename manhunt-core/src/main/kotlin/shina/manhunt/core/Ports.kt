package shina.manhunt.core

import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.inventory.Inventory
import java.util.UUID

interface MatchControl {
    fun eliminate(player: Player)
    fun huntersWinIfAllDown()
    fun runnersWin()
    fun huntersWin()
}

interface GlowSignal {
    fun refreshSoon()
}

interface BoardSignal {
    fun refresh()
    fun hide()
}

interface SpawnPoint {
    fun preload()
    fun ensure(world: World)
    fun stand(world: World): Location
}

fun interface MatchStarter {
    fun start()
}

interface RosterActions {
    fun join(player: Player, team: String)
    fun leave(player: Player)
}

interface LobbySignals {
    fun afterRosterChange()
    fun refreshOpen()
}

interface BedBlast {
    fun hurts(player: Player, event: EntityDamageEvent): Boolean
}

interface FireBlessing {
    fun apply(player: Player, event: EntityDamageEvent)
}

interface MatchHooks {
    fun closeLobby()
    fun syncStars()
    fun onEnded()
    fun warmVillages(ids: List<UUID>)
    fun placeXp(inventory: Inventory, bank: Int)
    fun giveOpeningKit(player: Player)
    fun beginRespawn(player: Player, opening: Boolean)
    fun refreshGlow()
    fun routeDistances(player: Player)
}
