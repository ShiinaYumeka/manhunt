package shina.manhunt.match

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.Difficulty
import org.bukkit.GameMode
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Chest
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import shina.manhunt.core.GlowSignal
import shina.manhunt.core.MatchControl
import shina.manhunt.core.MatchHooks
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Route
import shina.manhunt.core.Session
import shina.manhunt.core.SpawnPoint
import shina.manhunt.core.setCrawling
import shina.manhunt.core.warnTitle
import java.time.Duration
import java.util.Random

class MatchFlow(
    private val plugin: Plugin,
    private val session: Session,
    private val spawn: SpawnPoint,
    private val glow: GlowSignal,
) : MatchControl {
    private lateinit var hooks: MatchHooks

    fun start(hooks: MatchHooks) {
        this.hooks = hooks
        val runners = Bukkit.getOnlinePlayers().filter { session.role(it.uniqueId) == Role.RUNNER }
        val hunters = Bukkit.getOnlinePlayers().filter { session.role(it.uniqueId) == Role.HUNTER }
        if (runners.isEmpty() || hunters.isEmpty()) {
            Bukkit.broadcast(Component.text("至少需要一名猎人和一名逃生。").color(NamedTextColor.RED))
            return
        }
        session.adaptBalance(true)
        session.matchSettings().forEach { Bukkit.broadcast(Component.text(it).color(NamedTextColor.YELLOW)) }
        hooks.closeLobby()
        session.phase = Phase.COUNTDOWN
        val world = Bukkit.getWorlds().first { it.environment == World.Environment.NORMAL }
        Bukkit.getWorlds().forEach {
            it.difficulty = Difficulty.EASY
            it.setGameRule(GameRules.IMMEDIATE_RESPAWN, true)
            it.setGameRule(GameRules.LOCATOR_BAR, false)
        }
        val hut = spawn.stand(world)
        placeSupplyChest(hut)
        hooks.warmVillages(session.livingRunners().map { it.uniqueId })
        session.chest = Bukkit.createInventory(session.chestHolder, 54, Component.text("团队仓库"))
        session.chestHolder.bind(session.chest)
        hooks.placeXp(session.chest, session.xpBank)
        session.runnerChest = Bukkit.createInventory(session.runnerChestHolder, 54, Component.text("逃生仓库"))
        session.runnerChestHolder.bind(session.runnerChest)
        for (player in Bukkit.getOnlinePlayers()) {
            player.inventory.clear()
            player.absorptionAmount = 0.0
            when (session.role(player.uniqueId)) {
                Role.RUNNER -> {
                    player.gameMode = GameMode.SURVIVAL
                    player.teleport(hut)
                    player.health = 20.0
                    player.foodLevel = 20
                    player.saturation = 5f
                    session.reserve[player.uniqueId] = session.reserveMax
                    session.reserveInitial[player.uniqueId] = session.reserveMax
                    player.setRespawnLocation(hut, true)
                }
                Role.HUNTER -> player.gameMode = GameMode.SPECTATOR
                Role.SPECTATOR, null -> {
                    session.roles[player.uniqueId] = Role.SPECTATOR
                    player.gameMode = GameMode.SPECTATOR
                }
            }
        }
        hooks.syncStars()
        val overflow = if (session.medicineEnabled) session.grantMedicines(2) else 0
        if (overflow > 0) {
            Bukkit.broadcast(Component.text("金疮药超过逃生人数，每人恢复备用血量 ${25 * overflow}。").color(NamedTextColor.GOLD))
        }
        var left = 5
        Bukkit.getScheduler().runTaskTimer(plugin, { task ->
            if (left <= 0) {
                task.cancel()
                begin()
                return@runTaskTimer
            }
            Bukkit.broadcast(Component.text("游戏将在 $left 秒后开始").color(NamedTextColor.GOLD))
            left--
        }, 0L, 20L)
    }

    private fun begin() {
        session.phase = Phase.PLAYING
        session.startedAt = System.currentTimeMillis()
        session.lastCombat = session.startedAt
        for (player in session.livingRunners()) {
            player.gameMode = GameMode.SURVIVAL
            player.health = 20.0
            absorb(player)
            player.addPotionEffect(PotionEffect(PotionEffectType.RESISTANCE, 30 * 60 * 20, 0, false, true, true))
            hooks.giveOpeningKit(player)
        }
        for (hunter in session.hunters()) {
            hooks.beginRespawn(hunter, opening = true)
        }
        Bukkit.getScheduler().runTaskLater(plugin, Runnable {
            if (session.phase != Phase.PLAYING) return@Runnable
            for (runner in session.livingRunners()) clearAbsorb(runner)
        }, 5 * 60 * 20L)
        hooks.refreshGlow()
        Bukkit.broadcast(Component.text("游戏开始。").color(NamedTextColor.GREEN))
        if (session.livingIds().isEmpty()) huntersWin()
    }

    override fun eliminate(player: Player) {
        if (session.role(player.uniqueId) != Role.RUNNER) return
        if (!session.eliminated.add(player.uniqueId)) return
        session.downed.remove(player.uniqueId)
        session.downedAt.remove(player.uniqueId)
        val rescuers = session.rescue.filterValues { it.first == player.uniqueId }.keys.toList()
        session.rescue.entries.removeIf { it.key == player.uniqueId || it.value.first == player.uniqueId }
        for (id in rescuers) {
            val rescuer = Bukkit.getPlayer(id) ?: continue
            if (rescuer.uniqueId !in session.downed) rescuer.walkSpeed = 0.2f
        }
        player.removePotionEffect(PotionEffectType.RESISTANCE)
        dropBelongings(player)
        player.walkSpeed = 0.2f
        player.setCrawling(false)
        player.gameMode = GameMode.SPECTATOR
        player.warnTitle("淘汰", "你被淘汰了")
        glow.refreshSoon()
        if (session.livingIds().isEmpty() && session.phase == Phase.PLAYING) huntersWin()
    }

    override fun huntersWinIfAllDown() {
        if (session.phase != Phase.PLAYING) return
        val living = session.livingIds()
        if (living.isNotEmpty() && living.all { it in session.downed }) huntersWin()
    }

    override fun huntersWin() {
        if (session.phase == Phase.ENDED) return
        session.phase = Phase.ENDED
        if (::hooks.isInitialized) hooks.onEnded()
        Bukkit.broadcast(Component.text("猎人胜利。").color(NamedTextColor.RED))
        val title = Title.title(
            Component.text("猎人胜利", NamedTextColor.RED),
            Component.text("GG", NamedTextColor.GOLD),
            Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(4), Duration.ofMillis(800))
        )
        for (player in Bukkit.getOnlinePlayers()) {
            player.showTitle(title)
            player.playSound(player, Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 1.0f)
        }
        Bukkit.getScheduler().runTaskLater(plugin, Runnable {
            for (player in Bukkit.getOnlinePlayers()) player.playSound(player, Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 1.26f)
        }, 4L)
        showStats()
    }

    override fun runnersWin() {
        if (session.phase != Phase.PLAYING) return
        session.phase = Phase.ENDED
        if (::hooks.isInitialized) hooks.onEnded()
        Bukkit.broadcast(Component.text("逃生胜利。").color(NamedTextColor.GREEN))
        showStats()
    }

    fun promptRoute() {
        if (session.routePrompted || session.route != null || session.nether) return
        session.routePrompted = true
        val message = Component.text("选择路线： ")
            .append(link("前往地狱", "nether"))
            .append(Component.text(" "))
            .append(link("试炼密室", "trial"))
            .append(Component.text(" "))
            .append(link("古代城市", "ancient"))
            .append(Component.text(" "))
            .append(link("矿井", "mineshaft"))
        for (player in session.livingRunners()) {
            if (::hooks.isInitialized) hooks.routeDistances(player)
            player.sendMessage(message)
        }
    }

    private fun showStats() {
        Bukkit.broadcast(Component.text("伤害统计").color(NamedTextColor.GOLD))
        val rows = session.roles.map { (id, role) ->
            val name = Bukkit.getOfflinePlayer(id).name ?: "未知"
            Triple(role, name, (session.damageDealt[id] ?: 0.0) to (session.damageTaken[id] ?: 0.0))
        }.sortedByDescending { it.third.first }
        for ((role, name, pair) in rows) {
            val side = when (role) {
                Role.HUNTER -> "猎人"
                Role.RUNNER -> "逃生"
                Role.SPECTATOR -> continue
            }
            val dealt = String.format("%.1f", pair.first)
            val taken = String.format("%.1f", pair.second)
            Bukkit.broadcast(Component.text("$side $name  造成 $dealt  承受 $taken"))
        }
    }

    private fun dropBelongings(player: Player) {
        val loc = player.location
        val inventory = player.inventory
        for (stack in inventory.storageContents + inventory.armorContents + inventory.extraContents) {
            if (stack == null || stack.type == Material.AIR || isLobbyStar(stack)) continue
            player.world.dropItemNaturally(loc, stack.clone())
        }
        inventory.clear()
    }

    private fun isLobbyStar(stack: ItemStack): Boolean {
        val data = stack.itemMeta?.persistentDataContainer ?: return false
        return data.has(org.bukkit.NamespacedKey("manhunt", "lobby_star"), org.bukkit.persistence.PersistentDataType.BYTE)
    }

    private fun absorb(player: Player) {
        val max = player.getAttribute(Attribute.MAX_ABSORPTION)
        if (max != null && max.baseValue < 30.0) max.baseValue = 30.0
        player.absorptionAmount = 30.0
    }

    private fun clearAbsorb(player: Player) {
        val effect = player.getPotionEffect(PotionEffectType.ABSORPTION)
        val kept = if (effect == null) 0.0 else (effect.amplifier + 1) * 4.0
        player.absorptionAmount = kept
        val max = player.getAttribute(Attribute.MAX_ABSORPTION) ?: return
        if (effect == null && max.baseValue == 30.0) max.baseValue = 0.0
        if (effect != null && max.baseValue == 30.0) max.baseValue = kept
        if (effect != null && max.baseValue < kept) max.baseValue = kept
    }

    private fun link(label: String, route: String): Component =
        Component.text("[$label]").color(NamedTextColor.YELLOW).clickEvent(ClickEvent.runCommand("/manhunt route $route"))

    private fun placeSupplyChest(stand: Location) {
        val world = stand.world ?: return
        val block = world.getBlockAt(stand.blockX + 2, stand.blockY, stand.blockZ)
        block.type = Material.CHEST
        val chest = block.state as Chest
        chest.blockInventory.clear()
        chest.blockInventory.addItem(ItemStack(Material.STICK, Random().nextInt(2, 5)))
        chest.blockInventory.addItem(ItemStack(Material.ROTTEN_FLESH, Random().nextInt(6, 13)))
    }
}
