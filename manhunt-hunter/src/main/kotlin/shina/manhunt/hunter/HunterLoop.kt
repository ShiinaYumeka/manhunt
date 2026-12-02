package shina.manhunt.hunter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import shina.manhunt.core.GlowSignal
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Rule
import shina.manhunt.core.Session
import shina.manhunt.core.warnTitle
import shina.manhunt.items.KitQuery
import shina.manhunt.items.aimCompass
import shina.manhunt.core.TeamChestHolder
import shina.manhunt.items.Gear
import java.time.Duration
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

class HunterLoop(private val session: Session, private val glow: GlowSignal, private val award: (org.bukkit.entity.Player, String) -> Unit) {
    fun beginRespawn(player: Player, opening: Boolean, immediate: Boolean = false) {
        val extra = if (opening || !session.early) 10 else 0
        val seconds = if (immediate) 0 else session.respawnSeconds + extra
        player.gameMode = GameMode.SPECTATOR
        session.respawnReadyAt[player.uniqueId] = System.currentTimeMillis() + seconds * 1000L
        val text = if (seconds == 0) "可以立刻复活，在合法位置右键确认。" else "旁观 $seconds 秒后，在合法位置右键确认复活。"
        player.sendMessage(Component.text(text).color(NamedTextColor.GRAY))
    }

    fun confirm(player: Player) {
        if (session.phase != Phase.PLAYING) return
        if (session.role(player.uniqueId) != Role.HUNTER) return
        if (player.gameMode != GameMode.SPECTATOR) return
        val ready = session.respawnReadyAt[player.uniqueId] ?: return
        val now = System.currentTimeMillis()
        if (now < ready) {
            player.warnTitle("无法复活", "还需 ${(ready - now + 999) / 1000} 秒")
            return
        }
        val reason = invalidReason(player)
        if (reason != null) {
            player.warnTitle("无法复活", reason)
            return
        }
        session.respawnReadyAt.remove(player.uniqueId)
        player.gameMode = GameMode.SURVIVAL
        val keepPack = session.huntReturn.remove(player.uniqueId)
        if (!keepPack) {
            val maxHealth = if (session.armor15.isEmpty()) 16.0 else 20.0
            player.getAttribute(Attribute.MAX_HEALTH)?.baseValue = maxHealth
            player.health = maxHealth
            player.foodLevel = 20
            giveHunterGear(player, Gear.loadout(session.toKitQuery()).toMutableList())
        }
        val runners = session.livingRunners()
        if (runners.isNotEmpty() && session.compassTarget[player.uniqueId] == null) {
            session.compassTarget[player.uniqueId] = nearest(player, runners)?.uniqueId ?: runners.first().uniqueId
        }
        player.sendMessage(Component.text("你已复活。").color(NamedTextColor.GREEN))
        glow.refreshSoon()
    }

    fun ensureHunterTools(player: Player) {
        if (player.inventory.contents.any { it != null && Gear.isTeamChest(it) }) return
        val item = Gear.teamChest()
        val storage = player.inventory.storageContents
        val index = (8 downTo 0).firstOrNull { empty(storage[it]) }
            ?: storage.indices.reversed().firstOrNull { empty(storage[it]) }
        if (index == null) player.world.dropItem(player.location, item) else storage[index] = item
        player.inventory.storageContents = storage
    }

    private fun giveHunterGear(player: Player, kit: MutableList<ItemStack>) {
        val armor = kit.filter { it.type.equipmentSlot.isArmor }
        kit.removeAll(armor.toSet())
        val displaced = mutableListOf<ItemStack>()
        for ((slot, pieces) in armor.groupBy { it.type.equipmentSlot }) {
            val chosen = pieces.firstOrNull { it.containsEnchantment(Enchantment.BINDING_CURSE) } ?: pieces.maxBy { armorTier(it.type) }
            val current = player.inventory.getItem(slot)
            if (current != null && current.type != Material.AIR) displaced += current
            player.inventory.setItem(slot, chosen)
            displaced += pieces.filter { it !== chosen }
        }
        kit += displaced
        val swords = kit.filter { it.type.name.endsWith("_SWORD") }
        val axes = kit.filter { it.type.name.endsWith("_AXE") }
        kit.removeAll(swords.toSet())
        kit.removeAll(axes.toSet())
        val storage = player.inventory.storageContents
        val reserved = mutableSetOf<Int>()
        for (item in listOf(Gear.hunterCompass(), Gear.teamChest())) {
            val index = (8 downTo 0).firstOrNull { it !in reserved && empty(storage[it]) }
                ?: storage.indices.reversed().firstOrNull { it !in reserved && empty(storage[it]) }
            if (index == null) player.world.dropItem(player.location, item) else {
                storage[index] = item
                reserved += index
            }
        }
        var cursor = 0
        for (item in swords + axes + kit) {
            while (cursor < storage.size && (cursor in reserved || !empty(storage[cursor]))) cursor++
            if (cursor >= storage.size) player.world.dropItem(player.location, item) else storage[cursor++] = item
        }
        player.inventory.storageContents = storage
    }

    private fun empty(item: ItemStack?) = item == null || item.type == Material.AIR

    private fun armorTier(type: Material): Int = when {
        type.name.startsWith("NETHERITE_") -> 5
        type.name.startsWith("DIAMOND_") -> 4
        type.name.startsWith("IRON_") -> 3
        type.name.startsWith("CHAINMAIL_") -> 2
        type.name.startsWith("GOLDEN_") || type.name.startsWith("COPPER_") -> 1
        else -> 0
    }

    fun openChest(player: Player) {
        if (session.phase != Phase.PLAYING || session.role(player.uniqueId) != Role.HUNTER) return
        if (session.livingRunners().any { it.world == player.world && it.location.distance(player.location) <= 20 }) {
            player.warnTitle("无法打开", "必须离逃生超过 20 格")
            return
        }
        Gear.placeXpButtons(session.chest, session.xpBank)
        player.openInventory(session.chest)
    }

    fun xp(player: Player, action: String?) {
        if (player.openInventory.topInventory.holder !is TeamChestHolder) {
            player.warnTitle("无法存取", "先打开团队仓库")
            return
        }
        when (action) {
            "deposit" -> {
                val points = player.expPoints()
                if (points <= 0) {
                    player.sendActionBar(Component.text("没有可存入的经验"))
                    return
                }
                player.clearExp()
                session.xpBank += points
                stored(player, session, points)
            }
            "deposit-some" -> {
                val points = if (player.level > 0) levelPointDelta(player.level, player.exp, -1) else player.expPoints()
                if (points <= 0) {
                    player.sendActionBar(Component.text("没有可存入的经验"))
                    return
                }
                if (player.level > 0) player.giveExpLevels(-1) else player.clearExp()
                session.xpBank += points
                stored(player, session, points)
            }
            "withdraw" -> {
                val points = session.xpBank
                if (points <= 0) {
                    player.sendActionBar(Component.text("经验池是空的"))
                    return
                }
                session.xpBank = 0
                player.giveExp(points)
                taken(player, session, points)
            }
            "withdraw-some" -> {
                if (session.xpBank <= 0) {
                    player.sendActionBar(Component.text("经验池是空的"))
                    return
                }
                val cost = levelPointDelta(player.level, player.exp, 1)
                val points = minOf(cost, session.xpBank)
                session.xpBank -= points
                if (points == cost) player.giveExpLevels(1) else player.giveExp(points)
                taken(player, session, points)
            }
            else -> player.sendMessage("/manhunt xp deposit|withdraw")
        }
    }

    private fun stored(player: Player, session: Session, points: Int) {
        Gear.placeXpButtons(session.chest, session.xpBank)
        player.sendActionBar(Component.text("已存入 $points 点，池中共 ${session.xpBank}"))
    }

    private fun taken(player: Player, session: Session, points: Int) {
        Gear.placeXpButtons(session.chest, session.xpBank)
        player.sendActionBar(Component.text("已取出 $points 点经验"))
    }

    fun cycle(player: Player) {
        val runners = session.livingRunners().sortedWith(compareBy({ it.name }, { it.uniqueId }))
        if (runners.isEmpty()) return
        val current = session.compassTarget[player.uniqueId]
        val others = runners.filter { it.uniqueId != current }
        if (others.isEmpty()) {
            player.sendActionBar(Component.text("没有其他逃生"))
            pointHunter(player)
            return
        }
        val index = runners.indexOfFirst { it.uniqueId == current }
        val stepped = runners[Math.floorMod(index + 1, runners.size)]
        val next = if (stepped.uniqueId == current) others.first() else stepped
        session.compassTarget[player.uniqueId] = next.uniqueId
        val nearest = pointHunter(player)
        val mark = if (nearest) " 【最近】" else ""
        player.sendActionBar(Component.text("追踪 ${next.name}$mark"))
    }

    fun teleportStrike() {
        val runners = session.livingRunners()
        if (runners.isEmpty()) return
        val runner = runners.random()
        val angle = Math.random() * Math.PI * 2
        val x = runner.location.blockX + (15 * cos(angle)).toInt()
        val z = runner.location.blockZ + (15 * sin(angle)).toInt()
        val y = openHeight(runner.world, x, z, runner.location.blockY)
        val dest = Location(runner.world, x + 0.5, y.toDouble(), z + 0.5)
        clearBody(dest)
        if (!runner.world.getBlockAt(x, y - 1, z).type.isSolid) platform(dest)
        for (hunter in session.hunters()) {
            if (hunter.gameMode == GameMode.SPECTATOR) continue
            hunter.teleport(dest)
            hunter.fallDistance = 0f
        }
    }

    private fun openHeight(world: World, x: Int, z: Int, preferred: Int): Int {
        fun open(y: Int) = y > world.minHeight && y < world.maxHeight - 1 &&
            !world.getBlockAt(x, y, z).type.isSolid && !world.getBlockAt(x, y + 1, z).type.isSolid
        if (open(preferred)) return preferred
        for (delta in 1..16) {
            if (open(preferred + delta)) return preferred + delta
            if (open(preferred - delta)) return preferred - delta
        }
        return preferred.coerceIn(world.minHeight + 1, world.maxHeight - 2)
    }

    private fun clearBody(dest: Location) {
        val world = dest.world ?: return
        for (dx in -1..1) for (dy in 0..1) for (dz in -1..1) {
            val block = world.getBlockAt(dest.blockX + dx, dest.blockY + dy, dest.blockZ + dz)
            if (block.type == Material.OBSIDIAN || block.type.hardness < 0f) continue
            block.type = Material.AIR
        }
    }

    private fun platform(dest: Location) {
        val world = dest.world ?: return
        for (dx in -1..1) for (dz in -1..1) {
            val block = world.getBlockAt(dest.blockX + dx, dest.blockY - 1, dest.blockZ + dz)
            if (block.type == Material.OBSIDIAN || block.type.hardness < 0f || block.type.isSolid) continue
            block.type = Material.COBBLESTONE
        }
    }

    fun respawnAllowed(hunter: Player): Boolean = invalidReason(hunter) == null

    private fun invalidReason(hunter: Player): String? {
        val runners = session.livingRunners().filter { it.world == hunter.world }
        if (!session.early && hunter.location.y < 40) return "开局五分钟内不能在 Y 40 以下复活"
        if (runners.none { it.location.distance(hunter.location) in 40.0..200.0 }) return "需要至少一名逃生在 40 到 200 格内"
        if (runners.any { sees(it, hunter) }) return "你还在逃生的视线内"
        return null
    }

    private fun sees(runner: Player, hunter: Player): Boolean {
        val start = runner.eyeLocation
        val toward = hunter.eyeLocation.toVector().subtract(start.toVector())
        val distance = toward.length()
        if (distance < 0.5) return true
        val hit = runner.world.rayTraceBlocks(start, toward.normalize(), distance, FluidCollisionMode.NEVER, true)
        return hit == null || hit.hitBlock == null
    }

    private fun nearest(hunter: Player, runners: List<Player>): Player? =
        runners.filter { it.world == hunter.world }.minByOrNull { it.location.distanceSquared(hunter.location) }

    fun restoreHealth() {
        for (hunter in session.hunters()) {
            val max = hunter.getAttribute(Attribute.MAX_HEALTH) ?: continue
            if (max.baseValue >= 20.0) continue
            max.baseValue = 20.0
        }
    }

    fun tick(now: Long) {
        for (hunter in session.hunters()) {
            if (hunter.gameMode == GameMode.SPECTATOR) {
                val ready = session.respawnReadyAt[hunter.uniqueId]
                if (ready != null) {
                    val allowed = respawnAllowed(hunter)
                    val spot = Component.text(if (allowed) "可以复活" else "不可以复活", if (allowed) NamedTextColor.GREEN else NamedTextColor.RED)
                    if (now < ready) {
                        val left = ((ready - now + 999) / 1000).coerceAtLeast(0)
                        hunter.sendActionBar(Component.text("复活还需 $left 秒  ").append(spot))
                    } else {
                        hunter.sendActionBar(if (allowed) Component.text("可以复活，右键确认", NamedTextColor.GREEN) else spot)
                    }
                }
                continue
            }
            ensureHunterTools(hunter)
            val buckets = hunter.inventory.contents.filterNotNull().filter { it.type == Material.BUCKET }.sumOf { it.amount }
            if (buckets >= 5) award(hunter, "buckets")
            if (!session.enabled(Rule.HUNT)) {
                if (session.huntCountdownEnd.remove(hunter.uniqueId) != null) hunter.clearTitle()
            } else {
                val cooldown = session.huntCooldownUntil[hunter.uniqueId] ?: 0L
                if (now >= cooldown) {
                    val nearest = session.livingRunners().filter { it.world == hunter.world }.minOfOrNull { it.location.distance(hunter.location) }
                    if (nearest == null || nearest > 200) {
                        val end = session.huntCountdownEnd.getOrPut(hunter.uniqueId) { now + 10_000 }
                        if (now >= end) {
                            session.huntCountdownEnd.remove(hunter.uniqueId)
                            session.huntCooldownUntil[hunter.uniqueId] = now + 60_000
                            session.huntReturn.add(hunter.uniqueId)
                            hunter.clearTitle()
                            beginRespawn(hunter, opening = !session.early, immediate = true)
                        } else {
                            val left = ((end - now + 999) / 1000).coerceAtLeast(1)
                            hunter.warnTitle("狩猎诅咒", "$left 秒后进入待复活", Duration.ofMillis(1200))
                        }
                    } else if (session.huntCountdownEnd.remove(hunter.uniqueId) != null) {
                        hunter.clearTitle()
                    }
                }
            }
            pointHunter(hunter)
        }
        tickCombat(now)
    }

    private fun tickCombat(now: Long) {
        if (!session.enabled(Rule.COMBAT)) {
            session.combatCountdownEnd = null
            return
        }
        val countdown = session.combatCountdownEnd
        if (countdown != null) {
            if (now >= countdown) {
                session.combatCountdownEnd = null
                session.lastCombat = now
                teleportStrike()
                Bukkit.broadcast(Component.text("战斗诅咒把猎人拉到了逃生身边。"))
            }
            return
        }
        if (now - session.lastCombat >= 4 * 60 * 1000) {
            session.combatCountdownEnd = now + 10_000
            for (player in Bukkit.getOnlinePlayers()) {
                if (session.role(player.uniqueId) != null) player.warnTitle("战斗诅咒", "10 秒后传送")
            }
        }
    }

    private fun pointHunter(hunter: Player): Boolean {
        val living = session.livingRunners()
        var targetId = session.compassTarget[hunter.uniqueId]
        if (targetId == null || living.none { it.uniqueId == targetId }) {
            targetId = living.filter { it.world == hunter.world }.minByOrNull { it.location.distanceSquared(hunter.location) }?.uniqueId
                ?: living.firstOrNull()?.uniqueId
        }
        if (targetId == null) return false
        session.compassTarget[hunter.uniqueId] = targetId
        val target = Bukkit.getPlayer(targetId)
        val name = target?.name ?: Bukkit.getOfflinePlayer(targetId).name ?: "未知"
        val nearest = target != null && closestHunter(hunter, target)
        for (item in hunter.inventory.contents) {
            if (item != null && Gear.isHunterCompass(item)) Gear.labelHunterCompass(item, name, nearest)
        }
        val spot = when {
            target != null && target.world == hunter.world -> target.location
            else -> session.lastIn(targetId, hunter.world.name) ?: session.exitSpot[targetId]?.takeIf { it.world == hunter.world }
        } ?: return nearest
        aimCompass(hunter, Gear::isHunterCompass, spot)
        return nearest
    }

    private fun closestHunter(hunter: Player, target: Player): Boolean {
        if (hunter.world != target.world || hunter.gameMode == GameMode.SPECTATOR) return false
        val distance = hunter.location.distanceSquared(target.location)
        return session.hunters().none { other ->
            other != hunter && other.gameMode != GameMode.SPECTATOR && other.world == target.world &&
                other.location.distanceSquared(target.location) < distance
        }
    }
}

fun Session.toKitQuery() = KitQuery(
    early = early,
    mid = mid,
    nether = nether,
    wallEye = wallEye,
    armor15 = armor15.size,
    armor18 = armor18.size,
    heavyDream = heavyDream,
    protectionBlessing = protectionBlessing,
)

fun Player.expPoints(): Int = pointsAt(level, exp)

private fun levelPointDelta(level: Int, exp: Float, direction: Int): Int {
    val next = (level + direction).coerceAtLeast(0)
    return kotlin.math.abs(pointsAt(next, exp) - pointsAt(level, exp))
}

private fun pointsAt(level: Int, exp: Float): Int {
    fun toReach(value: Int): Int = when {
        value <= 16 -> value * value + 6 * value
        value <= 31 -> (2.5 * value * value - 40.5 * value + 360).toInt()
        else -> (4.5 * value * value - 162.5 * value + 2220).toInt()
    }
    fun toNext(value: Int): Int = when {
        value >= 31 -> 9 * value - 158
        value >= 16 -> 5 * value - 38
        else -> 2 * value + 7
    }
    val safe = level.coerceAtLeast(0)
    return toReach(safe) + ceil(exp.coerceIn(0f, 1f) * toNext(safe)).toInt()
}

fun Player.clearExp() {
    level = 0
    exp = 0f
    totalExperience = 0
}
