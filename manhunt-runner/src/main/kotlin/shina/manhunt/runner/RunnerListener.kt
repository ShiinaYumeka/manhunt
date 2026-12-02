package shina.manhunt.runner

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Monster
import org.bukkit.entity.Player
import org.bukkit.entity.Warden
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityRegainHealthEvent
import org.bukkit.event.entity.EntityTargetLivingEntityEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.plugin.java.JavaPlugin
import shina.manhunt.core.BedBlast
import shina.manhunt.core.FireBlessing
import shina.manhunt.core.MatchControl
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.RunnerChestHolder
import shina.manhunt.core.Session
import shina.manhunt.items.Gear
import kotlin.math.ceil

class DamageListener(
    private val session: Session,
    private val runner: Runner,
    private val match: MatchControl,
    private val bed: BedBlast,
    private val fire: FireBlessing,
) : Listener {
    @EventHandler
    fun onDamage(event: EntityDamageEvent) {
        val player = event.entity as? Player ?: return
        if (bed.hurts(player, event)) {
            event.isCancelled = true
            return
        }
        if (session.phase == Phase.COUNTDOWN) {
            event.isCancelled = true
            return
        }
        if (session.phase != Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) {
            fire.apply(player, event)
            return
        }
        fire.apply(player, event)
        if (player.uniqueId in session.eliminated) {
            event.isCancelled = true
            return
        }
        if (player.uniqueId in session.downed) {
            event.isCancelled = true
            return
        }
        val lethal = event.finalDamage >= player.health + player.absorptionAmount
        if (!lethal) return
        event.isCancelled = true
        noteHit(event)
        if (runner.protection(player) > 8) {
            session.protectionBlessing = true
            match.eliminate(player)
            return
        }
        val source = event.damageSource
        val attacked = event is EntityDamageByEntityEvent || source.causingEntity != null || source.directEntity != null
        val cost = if (attacked) 20 else ceil(event.finalDamage).toInt().coerceAtLeast(1)
        runner.down(player, cost)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDamageRecord(event: EntityDamageEvent) {
        noteHit(event)
    }

    @EventHandler
    fun onHit(event: EntityDamageByEntityEvent) {
        val attacker = attacker(event)
        if (attacker != null && (attacker.uniqueId in session.downed || attacker.uniqueId in session.healingUntil)) {
            event.isCancelled = true
            return
        }
        if (session.phase != Phase.PLAYING) return
        val victim = event.entity as? Player ?: return
        if (victim.uniqueId in session.downed) {
            event.isCancelled = true
            return
        }
        if (attacker == null) return
        val roles = setOf(session.role(victim.uniqueId), session.role(attacker.uniqueId))
        if (roles == setOf(Role.HUNTER, Role.RUNNER) && event.finalDamage > 3) {
            session.lastCombat = System.currentTimeMillis()
        }
    }

    private fun noteHit(event: EntityDamageEvent) {
        if (session.phase != Phase.PLAYING) return
        val victim = event.entity as? Player ?: return
        val victimRole = session.role(victim.uniqueId)
        if (victimRole != Role.HUNTER && victimRole != Role.RUNNER) return
        val amount = event.finalDamage
        if (amount <= 0.0) return
        session.damageTaken[victim.uniqueId] = (session.damageTaken[victim.uniqueId] ?: 0.0) + amount
        if (event is EntityDamageByEntityEvent) {
            val attacker = attacker(event)
            val attackerRole = attacker?.let { session.role(it.uniqueId) }
            if (attacker != null && attacker != victim && (attackerRole == Role.HUNTER || attackerRole == Role.RUNNER)) {
                session.damageDealt[attacker.uniqueId] = (session.damageDealt[attacker.uniqueId] ?: 0.0) + amount
            }
        }
    }

    private fun attacker(event: EntityDamageByEntityEvent): Player? {
        val damager = event.damager
        if (damager is Player) return damager
        if (damager is org.bukkit.entity.Projectile) return damager.shooter as? Player
        return null
    }
}

class RunnerListener(
    private val plugin: JavaPlugin,
    private val session: Session,
    private val runner: Runner,
) : Listener {
    @EventHandler
    fun onRegen(event: EntityRegainHealthEvent) {
        val player = event.entity as? Player ?: return
        if (session.phase != Phase.PLAYING || session.role(player.uniqueId) != Role.RUNNER) return
        if (event.regainReason != EntityRegainHealthEvent.RegainReason.SATIATED) return
        val reserve = session.reserve[player.uniqueId] ?: 0
        if (reserve <= 0 || player.uniqueId in session.downed) {
            event.isCancelled = true
            return
        }
        val cost = ceil(event.amount).toInt().coerceAtLeast(1)
        if (reserve <= cost) {
            event.amount = reserve.toDouble()
            session.reserve[player.uniqueId] = 0
        } else {
            session.reserve[player.uniqueId] = reserve - cost
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onPlace(event: BlockPlaceEvent) {
        if (event.player.uniqueId in session.downed || event.player.uniqueId in session.healingUntil) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onBreak(event: BlockBreakEvent) {
        if (event.player.uniqueId in session.healingUntil) event.isCancelled = true
    }

    @EventHandler
    fun onMove(event: PlayerMoveEvent) {
        val to = event.to
        val from = event.from
        if (from.blockX == to.blockX && from.blockY == to.blockY && from.blockZ == to.blockZ) return
        if (session.phase == Phase.COUNTDOWN || event.player.uniqueId in session.downed || event.player.uniqueId in session.healingUntil) {
            event.isCancelled = true
            return
        }
        if (event.player.uniqueId in session.rescue || runner.holdingRescue(event.player)) {
            to.x = from.x
            to.y = from.y
            to.z = from.z
        }
    }

    @EventHandler
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (event.isSneaking) return
        val id = event.player.uniqueId
        if (session.rescue.remove(id) != null && id !in session.downed) event.player.walkSpeed = 0.2f
    }

    @EventHandler
    fun onMonsterTarget(event: EntityTargetLivingEntityEvent) {
        if (event.entity !is Monster) return
        val player = event.target as? Player ?: return
        if (player.uniqueId !in session.downed) return
        event.isCancelled = true
        val monster = event.entity as Monster
        plugin.server.scheduler.runTask(plugin, Runnable {
            if (monster.target?.uniqueId == player.uniqueId) monster.target = null
            if (monster is Warden) monster.clearAnger(player)
        })
    }

    @EventHandler
    fun onRunnerChestClick(event: InventoryClickEvent) {
        if (!session.medicineEnabled) return
        val top = event.view.topInventory
        if (top.holder !is RunnerChestHolder) return
        val onMedicine = event.rawSlot == Gear.XP_SLOT || Gear.isMedicine(event.currentItem)
        if (event.click.isShiftClick && event.clickedInventory != top) {
            val player = event.whoClicked as? Player ?: return
            plugin.server.scheduler.runTask(plugin, Runnable { restoreMedicine(top, player) })
            return
        }
        if (!onMedicine && !Gear.isMedicine(event.cursor)) return
        event.isCancelled = true
        if (!onMedicine) return
        val player = event.whoClicked as? Player ?: return
        if (event.click == ClickType.LEFT) runner.useMedicine(player)
        else player.sendActionBar(net.kyori.adventure.text.Component.text("左键使用金疮药"))
    }

    @EventHandler
    fun onRunnerChestDrag(event: InventoryDragEvent) {
        if (!session.medicineEnabled) return
        if (event.view.topInventory.holder !is RunnerChestHolder) return
        if (event.rawSlots.any { it == Gear.XP_SLOT } || Gear.isMedicine(event.oldCursor)) event.isCancelled = true
    }

    private fun restoreMedicine(top: org.bukkit.inventory.Inventory, player: Player) {
        val current = top.getItem(Gear.XP_SLOT)
        if (Gear.isMedicine(current)) return
        if (current != null && current.type != Material.AIR) {
            val left = player.inventory.addItem(current)
            left.values.forEach { player.world.dropItem(player.location, it) }
        }
        Gear.placeMedicines(top, session.medicines)
    }
}
