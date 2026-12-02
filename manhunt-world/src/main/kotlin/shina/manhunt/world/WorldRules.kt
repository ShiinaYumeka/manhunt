package shina.manhunt.world

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Difficulty
import org.bukkit.GameMode
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.damage.DamageType
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.TNTPrimed
import org.bukkit.entity.Warden
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.PiglinBarterEvent
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerPortalEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.vehicle.VehicleDestroyEvent
import org.bukkit.event.inventory.FurnaceStartSmeltEvent
import org.bukkit.event.world.LootGenerateEvent
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.loot.Lootable
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import shina.manhunt.core.BedBlast
import shina.manhunt.core.FireBlessing
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Rule
import shina.manhunt.core.Session
import shina.manhunt.core.warnTitle
import shina.manhunt.items.Gear
import java.util.UUID

class WorldRules(
    private val plugin: JavaPlugin,
    private val session: Session,
    private val hut: Hut,
    private val award: (Player, String) -> Unit,
) : Listener, BedBlast, FireBlessing {
    private val fireBlessingReady = mutableMapOf<UUID, Long>()
    private val bedBlasts = mutableListOf<Pair<Location, Long>>()
    private var strengthMisses = 0

    fun start() {
        plugin.server.scheduler.runTaskTimer(plugin, Runnable { tuneStrength() }, 1L, 1L)
        TrialCap.start(plugin)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBedClick(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        if (event.useInteractedBlock() == Event.Result.DENY) return
        val block = event.clickedBlock ?: return
        if (!block.type.name.endsWith("_BED")) return
        val env = block.world.environment
        if (env != World.Environment.NETHER && env != World.Environment.THE_END) return
        val now = System.currentTimeMillis()
        bedBlasts.removeIf { now - it.second > 1000 }
        bedBlasts += block.location.clone().add(0.5, 0.5, 0.5) to now
    }

    override fun hurts(player: Player, event: EntityDamageEvent): Boolean {
        if (event.cause != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) return false
        if (event.damageSource.damageType != DamageType.BAD_RESPAWN_POINT) return false
        val now = System.currentTimeMillis()
        bedBlasts.removeIf { now - it.second > 1000 }
        val origin = event.damageSource.damageLocation
        return bedBlasts.any { (center, _) ->
            if (center.world != player.world) return@any false
            val spot = origin ?: player.location
            if (spot.world != null && spot.world != center.world) return@any false
            val dx = center.x - spot.x
            val dy = center.y - spot.y
            val dz = center.z - spot.z
            dx * dx + dy * dy + dz * dz <= if (origin != null) 0.25 else 100.0
        }
    }

    override fun apply(player: Player, event: EntityDamageEvent) {
        if (!session.enabled(Rule.FIRE)) return
        if (player.world.environment != World.Environment.NETHER) return
        if (event.cause != EntityDamageEvent.DamageCause.FIRE && event.cause != EntityDamageEvent.DamageCause.FIRE_TICK && event.cause != EntityDamageEvent.DamageCause.LAVA) return
        if (player.hasPotionEffect(PotionEffectType.FIRE_RESISTANCE)) return
        val now = System.currentTimeMillis()
        if (now < (fireBlessingReady[player.uniqueId] ?: 0L)) return
        fireBlessingReady[player.uniqueId] = now + 45_000
        player.addPotionEffect(PotionEffect(PotionEffectType.FIRE_RESISTANCE, 15 * 20, 0, true, true))
    }

    private fun tuneStrength() {
        for (player in plugin.server.onlinePlayers) {
            val effect = player.getPotionEffect(PotionEffectType.STRENGTH) ?: continue
            val attribute = player.getAttribute(Attribute.ATTACK_DAMAGE) ?: continue
            val want = (effect.amplifier + 1).toDouble()
            val current = attribute.modifiers.firstOrNull { it.key.key == "effect.strength" }
            if (current == null) {
                strengthMisses++
                if (strengthMisses == 40) {
                    val keys = attribute.modifiers.joinToString { it.key.toString() }
                    plugin.logger.warning("没能改写力量的攻击加成，当前修饰符：$keys")
                }
                continue
            }
            strengthMisses = 0
            if (current.amount == want) continue
            attribute.removeModifier(current.key)
            attribute.addTransientModifier(AttributeModifier(current.key, want, current.operation, current.slotGroup))
        }
    }

    @EventHandler
    fun onWorldLoad(event: WorldLoadEvent) {
        event.world.setGameRule(GameRules.LOCATOR_BAR, false)
        hut.ensure(event.world)
        if (session.phase != Phase.LOBBY) {
            event.world.difficulty = Difficulty.EASY
            event.world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true)
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        if (!Gear.isFastFurnace(event.itemInHand)) return
        val state = event.blockPlaced.state as? org.bukkit.block.TileState ?: return
        Gear.markFurnace(state)
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        if (event.block.type == Material.SPAWNER) {
            event.isCancelled = true
            return
        }
        val type = event.block.type
        if ((type == Material.DIAMOND_ORE || type == Material.DEEPSLATE_DIAMOND_ORE) && hunter(event.player)) {
            event.isCancelled = true
            return
        }
        if (unopenedStructureChest(event.block) && hunter(event.player)) {
            event.isCancelled = true
            event.player.warnTitle("无法破坏", "战利品还没生成")
        }
    }

    @EventHandler
    fun onEntityExplode(event: EntityExplodeEvent) {
        val hunterBlast = causedByHunter(event.entity)
        event.blockList().removeIf { it.type == Material.SPAWNER || (hunterBlast && unopenedStructureChest(it)) }
    }

    @EventHandler
    fun onBlockExplode(event: BlockExplodeEvent) {
        event.blockList().removeIf { it.type == Material.SPAWNER }
    }

    @EventHandler
    fun onBreakFurnace(event: BlockDropItemEvent) {
        val state = event.blockState as? org.bukkit.block.TileState ?: return
        if (!Gear.isFastFurnace(state)) return
        for (drop in event.items) {
            if (drop.itemStack.type == Material.BLAST_FURNACE) drop.itemStack = Gear.fastFurnace()
        }
    }

    @EventHandler
    fun onSmelt(event: FurnaceStartSmeltEvent) {
        val state = event.block.state as? org.bukkit.block.TileState ?: return
        if (!Gear.isFastFurnace(state)) return
        val type = event.source.type
        when {
            type.name.endsWith("_ORE") || type == Material.RAW_IRON || type == Material.RAW_GOLD ||
                type == Material.RAW_COPPER || type == Material.ANCIENT_DEBRIS -> event.totalCookTime = 20
            type == Material.SAND || type == Material.RED_SAND -> event.totalCookTime = 40
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUnopenedChestClick(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val block = event.clickedBlock ?: return
        val phase = session.phase
        if ((phase == Phase.LOBBY || phase == Phase.ENDED) && Gear.isLobbyStar(event.item)) return
        if (!hunter(event.player) || !unopenedStructureChest(block)) return
        event.setUseInteractedBlock(Event.Result.DENY)
        if (event.player.gameMode != GameMode.SPECTATOR) event.player.warnTitle("无法打开", "战利品还没生成")
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onUnopenedLootEntity(event: PlayerInteractEntityEvent) {
        val loot = event.rightClicked as? Lootable ?: return
        val phase = session.phase
        val held = event.player.inventory.getItem(event.hand)
        if ((phase == Phase.LOBBY || phase == Phase.ENDED) && Gear.isLobbyStar(held)) return
        if (loot.lootTable == null || !hunter(event.player)) return
        event.isCancelled = true
        if (event.player.gameMode != GameMode.SPECTATOR) event.player.warnTitle("无法打开", "战利品还没生成")
    }

    @EventHandler
    fun onUnopenedLootVehicle(event: VehicleDestroyEvent) {
        val loot = event.vehicle as? Lootable ?: return
        if (loot.lootTable == null || !causedByHunter(event.attacker)) return
        event.isCancelled = true
        (event.attacker as? Player)?.warnTitle("无法破坏", "战利品还没生成")
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onStructureChestOpen(event: InventoryOpenEvent) {
        val player = event.player as? Player ?: return
        if (!hunter(player) || !unopenedStructureChest(event.inventory.location?.block)) return
        event.isCancelled = true
        player.warnTitle("无法打开", "战利品还没生成")
    }

    @EventHandler
    fun onPrepareHopper(event: PrepareItemCraftEvent) {
        if (event.inventory.result?.type != Material.HOPPER) return
        event.inventory.result = null
    }

    @EventHandler
    fun onCraftHopper(event: CraftItemEvent) {
        if (event.recipe.result.type == Material.HOPPER) event.isCancelled = true
    }

    @EventHandler
    fun onCrafterHopper(event: CrafterCraftEvent) {
        if (event.result.type == Material.HOPPER) event.isCancelled = true
    }

    @EventHandler
    fun onPortal(event: PlayerPortalEvent) {
        if (event.cause != PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) return
        if (!session.netherLocked()) return
        event.isCancelled = true
        event.player.warnTitle("地狱封锁", "传送门暂时无法传送")
    }

    @EventHandler
    fun onLoot(event: LootGenerateEvent) {
        val key = event.lootTable.key
        if (key.namespace != "minecraft") return
        val path = key.key
        val loot = event.loot
        when {
            path.startsWith("chests/village/") -> loot.add(ItemStack(Material.IRON_NUGGET, kotlin.random.Random.nextInt(5, 19)))
            path == "chests/shipwreck_treasure" -> loot.add(ItemStack(Material.IRON_INGOT, 7))
            path == "chests/shipwreck_supply" -> loot.add(ItemStack(Material.BREAD, 5))
            path.startsWith("chests/ruined_portal") -> {
                loot.removeIf { it.type.isArmor() || it.type.name.endsWith("_SHOVEL") || it.type.name.endsWith("_HOE") }
                loot.add(ItemStack(Material.IRON_SWORD))
                loot.add(ItemStack(Material.IRON_AXE))
                loot.add(ItemStack(Material.IRON_PICKAXE))
                loot.add(ItemStack(Material.IRON_NUGGET, 20))
            }
            path.startsWith("chests/bastion") -> {
                loot.filter { it.type == Material.IRON_INGOT || it.type == Material.DIAMOND }.forEach { it.amount = (it.amount * 2).coerceAtMost(it.maxStackSize) }
                if (loot.none { it.type == Material.DIAMOND } && Math.random() < 0.2) loot.add(ItemStack(Material.DIAMOND))
            }
            path.startsWith("chests/trial_chambers/reward_ominous") || path.startsWith("trial_chambers/reward_ominous") ->
                lootRunner(event)?.let { award(it, "trial_ominous") }
            path.startsWith("chests/trial_chambers/reward") || path.startsWith("trial_chambers/reward") ->
                lootRunner(event)?.let { award(it, "trial_vault") }
        }
    }

    @EventHandler
    fun onWarden(event: CreatureSpawnEvent) {
        val warden = event.entity as? Warden ?: return
        if (event.spawnReason != CreatureSpawnEvent.SpawnReason.NATURAL) return
        warden.getAttribute(Attribute.MAX_HEALTH)?.baseValue = 100.0
        warden.health = 100.0
    }

    @EventHandler
    fun onBarter(event: PiglinBarterEvent) {
        val outcome = event.outcome
        for (item in outcome) {
            if (item.type == Material.OBSIDIAN) item.amount = (item.amount + 2).coerceAtMost(item.maxStackSize)
        }
        if (outcome.none { it.type == Material.ENDER_PEARL } && Math.random() < 50.0 / 449.0) {
            outcome.add(ItemStack(Material.ENDER_PEARL, kotlin.random.Random.nextInt(2, 5)))
        }
        if (Math.random() < 0.5) outcome.add(ItemStack(Material.OBSIDIAN, kotlin.random.Random.nextInt(1, 4)))
    }

    private fun lootRunner(event: LootGenerateEvent): Player? {
        val direct = event.entity as? Player
        if (direct != null && session.role(direct.uniqueId) == Role.RUNNER) return direct
        val loc = event.lootContext.location
        val world = loc.world ?: return null
        return world.players
            .filter { session.role(it.uniqueId) == Role.RUNNER && it.location.distanceSquared(loc) <= 64.0 }
            .minByOrNull { it.location.distanceSquared(loc) }
    }

    private fun hunter(player: Player) = session.role(player.uniqueId) == Role.HUNTER

    private fun causedByHunter(entity: org.bukkit.entity.Entity?): Boolean {
        val player = when (entity) {
            is Player -> entity
            is Projectile -> entity.shooter as? Player
            is TNTPrimed -> entity.source as? Player
            else -> null
        } ?: return false
        return hunter(player)
    }

    private fun unopenedStructureChest(block: Block?): Boolean {
        if (block == null) return false
        if (unopenedChestBlock(block)) return true
        val data = block.blockData as? org.bukkit.block.data.type.Chest ?: return false
        if (data.type == org.bukkit.block.data.type.Chest.Type.SINGLE) return false
        val side = if (data.type == org.bukkit.block.data.type.Chest.Type.LEFT) leftOf(data.facing) else rightOf(data.facing)
        return unopenedChestBlock(block.getRelative(side))
    }

    private fun unopenedChestBlock(block: Block): Boolean =
        (block.state as? Lootable)?.lootTable != null

    private fun leftOf(facing: BlockFace) = when (facing) {
        BlockFace.NORTH -> BlockFace.WEST
        BlockFace.WEST -> BlockFace.SOUTH
        BlockFace.SOUTH -> BlockFace.EAST
        BlockFace.EAST -> BlockFace.NORTH
        else -> facing
    }

    private fun rightOf(facing: BlockFace) = when (facing) {
        BlockFace.NORTH -> BlockFace.EAST
        BlockFace.EAST -> BlockFace.SOUTH
        BlockFace.SOUTH -> BlockFace.WEST
        BlockFace.WEST -> BlockFace.NORTH
        else -> facing
    }
}

private fun Material.isArmor(): Boolean = equipmentSlot.name in setOf("HEAD", "CHEST", "LEGS", "FEET")
