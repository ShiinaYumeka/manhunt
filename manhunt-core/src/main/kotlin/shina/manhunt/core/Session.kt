package shina.manhunt.core

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import java.util.UUID

enum class Phase { LOBBY, COUNTDOWN, PLAYING, ENDED }

enum class Role { HUNTER, RUNNER, SPECTATOR }

enum class Rule(val id: String, val label: String) {
    HUNT("hunt", "狩猎诅咒"),
    COMBAT("combat", "战斗诅咒"),
    FIRE("fire", "浴火祝福"),
    LOCK("lock", "地狱封锁");

    companion object {
        fun from(raw: String?) = entries.firstOrNull { it.id.equals(raw, true) || it.label == raw }
    }
}

enum class Route(val advancement: String) {
    NETHER("route_nether"),
    TRIAL("route_trial"),
    ANCIENT("route_ancient"),
    MINESHAFT("route_mineshaft")
}

class RunnerChestHolder : InventoryHolder {
    private lateinit var backing: Inventory
    fun bind(inventory: Inventory) {
        backing = inventory
    }
    override fun getInventory(): Inventory = backing
}

class TeamChestHolder : InventoryHolder {
    private lateinit var backing: Inventory
    fun bind(inventory: Inventory) {
        backing = inventory
    }
    override fun getInventory(): Inventory = backing
}

class CompassGoal(
    val world: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val kind: String
) {
    val key: String get() = "$world:$kind:${x shr 6}:${z shr 6}"
}

class StructureMark(
    val world: String,
    val kind: String,
    val minX: Double,
    val minY: Double,
    val minZ: Double,
    val maxX: Double,
    val maxY: Double,
    val maxZ: Double
) {
    fun covers(worldName: String, kindName: String, x: Double, z: Double): Boolean {
        if (world != worldName || kind != kindName) return false
        return x in (minX - 24.0)..(maxX + 24.0) && z in (minZ - 24.0)..(maxZ + 24.0)
    }
}

class Session {
    var phase = Phase.LOBBY
    var respawnSeconds = 30
    var reserveMax = 400
    var respawnLocked = false
    var reserveLocked = false
    var runnerChestEnabled = true
    var medicineEnabled = false
    var medicines = 0
    var onMedicinesPlaced: (() -> Unit)? = null
    val healingUntil = mutableMapOf<UUID, Long>()
    val reserveInitial = mutableMapOf<UUID, Int>()
    val roles = mutableMapOf<UUID, Role>()
    val ready = mutableSetOf<UUID>()
    var readyCountdownUntil: Long? = null
    val resetAgreed = mutableSetOf<UUID>()
    val reserve = mutableMapOf<UUID, Int>()
    val eliminated = mutableSetOf<UUID>()
    val downed = mutableSetOf<UUID>()
    val downedAt = mutableMapOf<UUID, Long>()
    val rescue = mutableMapOf<UUID, Pair<UUID, Long>>()
    var rallyUsed = false
    var startedAt = 0L
    var early = false
    var mid = false
    var nether = false
    var heavyDream = false
    var wallEye = false
    var protectionBlessing = false
    var enchantSupplied = false
    var fullIron = false
    var routePrompted = false
    var route: Route? = null
    var netherLockUntil = 0L
    var netherUnlocked = false
    var lastCombat = 0L
    var combatCountdownEnd: Long? = null
    val armor15 = mutableSetOf<UUID>()
    val armor18 = mutableSetOf<UUID>()
    val suppress = mutableSetOf<UUID>()
    val huntCooldownUntil = mutableMapOf<UUID, Long>()
    val huntCountdownEnd = mutableMapOf<UUID, Long>()
    val huntReturn = mutableSetOf<UUID>()
    val damageDealt = mutableMapOf<UUID, Double>()
    val damageTaken = mutableMapOf<UUID, Double>()
    val respawnReadyAt = mutableMapOf<UUID, Long>()
    val compassTarget = mutableMapOf<UUID, UUID>()
    val currentSpot = mutableMapOf<UUID, Location>()
    val exitSpot = mutableMapOf<UUID, Location>()
    val dimensionSpot = mutableMapOf<UUID, MutableMap<String, Location>>()
    val goals = mutableMapOf<UUID, MutableMap<String, CompassGoal>>()
    val visited = mutableMapOf<UUID, MutableList<StructureMark>>()
    val rules = Rule.entries.associateWith { true }.toMutableMap()
    val vitality = mutableSetOf<UUID>()
    val wasInNether = mutableSetOf<UUID>()
    var xpBank = 0
    val chestHolder = TeamChestHolder()
    lateinit var chest: Inventory
    val runnerChestHolder = RunnerChestHolder()
    lateinit var runnerChest: Inventory

    fun noteSpot(player: Player) {
        currentSpot[player.uniqueId] = player.location.clone()
        dimensionSpot.getOrPut(player.uniqueId) { mutableMapOf() }[player.world.name] = player.location.clone()
    }

    fun lastIn(id: UUID, worldName: String): Location? = dimensionSpot[id]?.get(worldName)

    fun role(id: UUID): Role? = roles[id]

    fun adaptBalance(atStart: Boolean): String? {
        val hunters = Bukkit.getOnlinePlayers().count { role(it.uniqueId) == Role.HUNTER }
        val runners = Bukkit.getOnlinePlayers().count { role(it.uniqueId) == Role.RUNNER }
        val next = applyBalance(respawnSeconds, reserveMax, respawnLocked, reserveLocked, medicineEnabled, hunters, runners) ?: return null
        respawnSeconds = next.respawnSeconds
        reserveMax = next.reserveMax
        val title = if (atStart) "开局设置" else "自动设置"
        val respawnMark = if (respawnLocked) "（手动）" else ""
        val reserveMark = if (reserveLocked) "（手动）" else ""
        return "$title：猎人 $hunters，逃生 $runners。复活时间 $respawnSeconds 秒$respawnMark，备用血量 $reserveMax$reserveMark。"
    }

    fun matchSettings(): List<String> {
        val hunters = Bukkit.getOnlinePlayers().count { role(it.uniqueId) == Role.HUNTER }
        val runners = Bukkit.getOnlinePlayers().count { role(it.uniqueId) == Role.RUNNER }
        val respawnMark = if (respawnLocked) "（手动）" else ""
        val reserveMark = if (reserveLocked) "（手动）" else ""
        return listOf(
            "本局设置：猎人 $hunters，逃生 $runners。",
            "复活时间 $respawnSeconds 秒$respawnMark，备用血量 $reserveMax$reserveMark。",
            "逃生仓库${if (runnerChestEnabled) "开启" else "关闭"}，金疮药${if (medicineEnabled) "开启" else "关闭"}。",
            Rule.entries.joinToString("，") { "${it.label}${if (enabled(it)) "开启" else "关闭"}" } + "。"
        )
    }

    fun reserveBase(): Int = reserveBaseOf(medicineEnabled)

    fun livingIds(): Set<UUID> = roles.filter { it.value == Role.RUNNER && it.key !in eliminated }.keys

    fun runnerChestReady(): Boolean = ::runnerChest.isInitialized

    fun restoreReserve(id: UUID, amount: Int) {
        val current = reserve[id] ?: 0
        reserve[id] = cappedReserve(current, amount, reserveInitial[id])
    }

    fun grantMedicines(count: Int): Int {
        val grant = medicineGrant(livingIds().size, medicines, count)
        if (count <= 0) return 0
        medicines = grant.stock
        if (::runnerChest.isInitialized) onMedicinesPlaced?.invoke()
        if (grant.overflow > 0) livingIds().forEach { restoreReserve(it, 25 * grant.overflow) }
        return grant.overflow
    }

    fun livingRunners(): List<Player> = livingIds().mapNotNull { Bukkit.getPlayer(it) }

    fun hunters(): List<Player> = Bukkit.getOnlinePlayers().filter { role(it.uniqueId) == Role.HUNTER }

    fun enabled(rule: Rule): Boolean = rules[rule] != false

    fun netherLocked(now: Long = System.currentTimeMillis()): Boolean {
        val chosen = route
        return netherLockedOf(enabled(Rule.LOCK), chosen != null, chosen == Route.NETHER, netherUnlocked, now, netherLockUntil)
    }
}
