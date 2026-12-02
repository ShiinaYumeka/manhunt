package shina.manhunt.runner

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.attribute.Attribute
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Monster
import org.bukkit.entity.Player
import org.bukkit.entity.Warden
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import shina.manhunt.core.BoardSignal
import shina.manhunt.core.MatchControl
import shina.manhunt.core.Role
import shina.manhunt.core.Session
import shina.manhunt.core.setCrawling
import shina.manhunt.core.warnTitle
import shina.manhunt.items.Gear
import java.time.Duration
import java.util.UUID

class RunnerPulse(val awards: List<String>, val removed: Boolean)

fun refreshMedicines(session: Session) {
    if (session.runnerChestReady()) Gear.placeMedicines(session.runnerChest, session.medicines)
}

class Runner(
    private val session: Session,
    private val match: MatchControl,
    private val board: BoardSignal,
    private val onFirstArmor: () -> Unit,
) {
    fun remember() {
        for (player in session.livingRunners()) session.noteSpot(player)
    }

    fun markEarly(now: Long) {
        if (!session.early && (now - session.startedAt >= 5 * 60 * 1000 || session.livingRunners().any { has(it, Material.STONE_PICKAXE) })) {
            session.early = true
        }
    }

    fun pulse(player: Player, now: Long): RunnerPulse {
        val awards = mutableListOf<String>()
        ensureRunnerChest(player)
        val resistLeft = 30 * 60 * 1000 - (now - session.startedAt)
        val resist = player.getPotionEffect(PotionEffectType.RESISTANCE)
        if (resistLeft > 0) {
            val ticks = ((resistLeft + 49) / 50).toInt().coerceAtLeast(20)
            if (resist == null || (resist.amplifier == 0 && resist.duration < ticks - 20)) {
                player.addPotionEffect(PotionEffect(PotionEffectType.RESISTANCE, ticks, 0, false, true, true))
            }
        } else if (resist != null && resist.amplifier == 0) {
            player.removePotionEffect(PotionEffectType.RESISTANCE)
        }
        if (has(player, Material.IRON_PICKAXE)) {
            session.mid = true
            awards += "iron_pick"
        }
        if (wearingArmor(player)) session.mid = true
        if (has(player, Material.WATER_BUCKET)) awards += "water"
        val armor = player.getAttribute(Attribute.ARMOR)?.value ?: 0.0
        if (armor >= 15) {
            session.fullIron = true
            awards += "full_iron"
            if (session.armor15.add(player.uniqueId) && session.armor15.size == 1) onFirstArmor()
        }
        if (armor >= 18) session.armor18.add(player.uniqueId)
        if (protection(player) > 8) {
            session.protectionBlessing = true
            match.eliminate(player)
            return RunnerPulse(awards, true)
        }
        return RunnerPulse(awards, false)
    }

    fun downAndRescue(now: Long) {
        tickDowned(now)
        tickRescue(now)
    }

    fun heal(now: Long) = tickHealing(now)

    fun protection(player: Player): Int = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET).sumOf { slot ->
        player.inventory.getItem(slot).getEnchantmentLevel(Enchantment.PROTECTION)
    }

    fun drain(player: Player, amount: Int) {
        val left = (session.reserve[player.uniqueId] ?: 0) - amount
        if (left <= 0) {
            session.reserve[player.uniqueId] = 0
            match.eliminate(player)
        } else {
            session.reserve[player.uniqueId] = left
        }
    }

    fun down(player: Player, hit: Int) {
        if (!session.downed.add(player.uniqueId)) return
        session.downedAt[player.uniqueId] = System.currentTimeMillis()
        drain(player, hit)
        board.refresh()
        if (player.uniqueId in session.eliminated) return
        val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
        player.health = max / 2.0
        player.absorptionAmount = 0.0
        player.walkSpeed = 0f
        player.setCrawling(true)
        player.world.playSound(player.location, Sound.ENTITY_PLAYER_HURT, 1f, 0.6f)
        player.warnTitle("濒死", "等待救援")
        releaseAggro()
        for (mate in session.livingRunners()) {
            if (mate == player) continue
            mate.playSound(mate, Sound.ENTITY_PLAYER_HURT, 1f, 0.6f)
            mate.warnTitle("队友倒地", player.name)
        }
        match.huntersWinIfAllDown()
    }

    private fun tickDowned(now: Long) {
        for (id in session.downed.toList()) {
            val player = Bukkit.getPlayer(id) ?: continue
            player.walkSpeed = 0f
            player.setCrawling(true)
            player.velocity = player.velocity.multiply(0)
            val since = session.downedAt[id] ?: now
            if (now - since >= 1000) drain(player, 1)
        }
        releaseAggro()
        match.huntersWinIfAllDown()
    }

    private fun releaseAggro() {
        val downed = session.downed.mapNotNull { Bukkit.getPlayer(it) }
        if (downed.isEmpty()) return
        for ((world, players) in downed.groupBy { it.world }) {
            val ids = players.map { it.uniqueId }.toSet()
            for (entity in world.livingEntities) {
                val monster = entity as? Monster ?: continue
                val target = monster.target
                if (target is Player && target.uniqueId in ids) monster.target = null
                if (monster is Warden) players.forEach { monster.clearAnger(it) }
            }
        }
    }

    fun holdingRescue(player: Player): Boolean {
        if (session.phase != shina.manhunt.core.Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) return false
        if (player.uniqueId in session.downed || player.gameMode == GameMode.SPECTATOR || player.uniqueId in session.healingUntil) return false
        if (!player.isSneaking) return false
        return rescueTarget(player) != null
    }

    private fun rescueTarget(rescuer: Player): Player? {
        return session.livingRunners().filter {
            it.uniqueId in session.downed && it.world == rescuer.world && it.location.distance(rescuer.location) <= 4
        }.minByOrNull { it.location.distanceSquared(rescuer.location) }
    }

    private fun tickRescue(now: Long) {
        val active = mutableSetOf<UUID>()
        for (rescuer in session.livingRunners()) {
            if (!holdingRescue(rescuer)) continue
            val target = rescueTarget(rescuer) ?: continue
            active.add(rescuer.uniqueId)
            val existing = session.rescue[rescuer.uniqueId]
            val start = if (existing != null && existing.first == target.uniqueId) existing.second else now
            session.rescue[rescuer.uniqueId] = target.uniqueId to start
            rescuer.walkSpeed = 0f
            rescuer.velocity = rescuer.velocity.multiply(0)
            val left = ((5000 - (now - start) + 999) / 1000).coerceAtLeast(0)
            rescuer.sendActionBar(Component.text("按住救援 $left 秒"))
            if (now - start >= 5000) {
                session.rescue.remove(rescuer.uniqueId)
                session.downed.remove(target.uniqueId)
                session.downedAt.remove(target.uniqueId)
                rescuer.walkSpeed = 0.2f
                target.walkSpeed = 0.2f
                target.setCrawling(false)
                target.sendMessage(Component.text("你被救起了。"))
            }
        }
        for (id in session.rescue.keys.toList()) {
            if (id in active) continue
            session.rescue.remove(id)
            val player = Bukkit.getPlayer(id) ?: continue
            if (player.uniqueId !in session.downed && player.uniqueId !in session.healingUntil) player.walkSpeed = 0.2f
        }
        for (runner in session.livingRunners()) {
            if (runner.uniqueId in session.downed || runner.uniqueId in session.rescue || runner.uniqueId in session.healingUntil) continue
            if (runner.walkSpeed == 0f) runner.walkSpeed = 0.2f
        }
    }

    fun useRally(player: Player): Boolean {
        if (session.phase != shina.manhunt.core.Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) return false
        if (player.uniqueId in session.downed || player.gameMode == GameMode.SPECTATOR || player.uniqueId in session.eliminated || player.uniqueId in session.healingUntil) {
            player.warnTitle("无法集结", "当前状态不能使用")
            return false
        }
        if (session.rallyUsed) {
            player.warnTitle("无法集结", "集结已经用过")
            return false
        }
        session.rallyUsed = true
        val dest = player.location.clone()
        for (mate in session.livingRunners()) {
            if (mate == player || mate.uniqueId in session.downed || mate.gameMode == GameMode.SPECTATOR) continue
            mate.teleport(dest)
            mate.fallDistance = 0f
            mate.sendMessage(Component.text("已被召回到 ${player.name} 身边。").color(NamedTextColor.GREEN))
        }
        for (online in Bukkit.getOnlinePlayers()) {
            val inventory = online.inventory
            for (slot in inventory.storageContents.indices) {
                val item = inventory.storageContents[slot] ?: continue
                if (Gear.isRally(item)) inventory.setItem(slot, null)
            }
        }
        player.sendMessage(Component.text("已召回队友。").color(NamedTextColor.GREEN))
        return true
    }

    fun openRunnerChest(player: Player) {
        if (!session.runnerChestEnabled) return
        if (session.phase != shina.manhunt.core.Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) return
        if (player.uniqueId in session.eliminated || player.gameMode == GameMode.SPECTATOR) return
        val blocked = session.hunters().any { hunter ->
            hunter.gameMode != GameMode.SPECTATOR &&
                hunter.world == player.world &&
                hunter.location.distance(player.location) <= 40.0
        }
        if (blocked) {
            player.warnTitle("无法打开", "附近 40 格内有猎人")
            return
        }
        if (session.medicineEnabled) Gear.placeMedicines(session.runnerChest, session.medicines)
        player.openInventory(session.runnerChest)
    }

    fun useMedicine(player: Player) {
        if (!session.medicineEnabled) return
        if (session.phase != shina.manhunt.core.Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) return
        if (player.uniqueId in session.eliminated || player.gameMode == GameMode.SPECTATOR || player.uniqueId in session.downed) {
            player.warnTitle("无法使用", "当前状态不能自疗")
            return
        }
        val now = System.currentTimeMillis()
        if ((session.healingUntil[player.uniqueId] ?: 0L) > now) {
            player.warnTitle("无法使用", "正在自疗")
            return
        }
        if (session.medicines <= 0) {
            player.warnTitle("无法使用", "没有金疮药")
            return
        }
        session.medicines -= 1
        session.healingUntil[player.uniqueId] = now + 10_000
        player.walkSpeed = 0f
        player.closeInventory()
        Gear.placeMedicines(session.runnerChest, session.medicines)
        player.showTitle(Title.title(
            Component.text("自疗", NamedTextColor.GREEN),
            Component.text("10 秒后恢复", NamedTextColor.GOLD),
            Title.Times.times(Duration.ZERO, Duration.ofSeconds(2), Duration.ofMillis(200))
        ))
    }

    private fun tickHealing(now: Long) {
        for ((id, until) in session.healingUntil.toList()) {
            val player = Bukkit.getPlayer(id)
            if (player == null || session.role(id) != Role.RUNNER || id in session.eliminated || id in session.downed) {
                session.healingUntil.remove(id)
                if (player != null && id !in session.downed) player.walkSpeed = 0.2f
                player?.sendMessage(Component.text("自疗中断。").color(NamedTextColor.RED))
                continue
            }
            player.walkSpeed = 0f
            player.velocity = player.velocity.multiply(0)
            if (now < until) {
                val left = ((until - now + 999) / 1000).coerceAtLeast(1)
                player.sendActionBar(Component.text("自疗还剩 $left 秒").color(NamedTextColor.GREEN))
                continue
            }
            session.healingUntil.remove(id)
            val before = session.reserve[id] ?: 0
            session.restoreReserve(id, 100)
            val gained = (session.reserve[id] ?: 0) - before
            val max = player.getAttribute(Attribute.MAX_HEALTH)?.value ?: 20.0
            player.health = (player.health + 10.0).coerceAtMost(max)
            player.walkSpeed = 0.2f
            player.showTitle(Title.title(
                Component.text("自疗完成", NamedTextColor.GREEN),
                Component.text("备用血量 +$gained，生命 +10", NamedTextColor.GOLD),
                Title.Times.times(Duration.ZERO, Duration.ofSeconds(2), Duration.ofMillis(200))
            ))
            board.refresh()
        }
    }

    private fun ensureRunnerChest(player: Player) {
        if (!session.runnerChestEnabled) return
        if (player.inventory.contents.any { it != null && Gear.isRunnerChest(it) }) return
        player.inventory.addItem(Gear.runnerChest())
    }

    private fun has(player: Player, material: Material) = player.inventory.contains(material)

    private fun wearingArmor(player: Player) = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET).any {
        player.inventory.getItem(it).type.equipmentSlot == it
    }
}
