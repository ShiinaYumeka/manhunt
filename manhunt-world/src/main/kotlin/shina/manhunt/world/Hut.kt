package shina.manhunt.world

import org.bukkit.Bukkit
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.structure.Mirror
import org.bukkit.block.structure.StructureRotation
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.structure.Structure
import shina.manhunt.core.SpawnPoint
import java.util.Random

class Hut(private val plugin: JavaPlugin) : SpawnPoint {
    private var hutStructure: Structure? = null

    override fun preload() {
        if (hutStructure != null) return
        val input = plugin.getResource("hut.nbt") ?: return
        hutStructure = input.use { Bukkit.getStructureManager().loadStructure(it) }
    }

    override fun ensure(world: World) {
        if (world.environment != World.Environment.NORMAL) return
        if (marker(world).isFile) return
        val origin = buildHut(world)
        marker(world).writeText("${origin.blockX} ${origin.blockY} ${origin.blockZ}")
    }

    override fun stand(world: World): Location {
        ensure(world)
        val origin = readOrigin(world) ?: world.spawnLocation
        return origin.clone().add(HUT_STAND_X + 0.5, 1.0, HUT_STAND_Z + 0.5)
    }

    private fun buildHut(world: World): Location {
        preload()
        val structure = hutStructure
        val spawn = world.spawnLocation
        return if (structure == null) plankHut(world, spawn) else placeHut(world, structure, spawn)
    }

    private fun marker(world: World) = java.io.File(world.worldFolder, "manhunt-hut.txt")

    private fun readOrigin(world: World): Location? {
        val file = marker(world)
        if (!file.isFile) return null
        val parts = file.readText().trim().split(" ")
        if (parts.size != 3) return null
        val x = parts[0].toIntOrNull() ?: return null
        val y = parts[1].toIntOrNull() ?: return null
        val z = parts[2].toIntOrNull() ?: return null
        return Location(world, x.toDouble(), y.toDouble(), z.toDouble())
    }

    private fun placeHut(world: World, structure: Structure, spawn: Location): Location {
        val size = structure.size
        val width = size.blockX.coerceAtLeast(1)
        val depth = size.blockZ.coerceAtLeast(1)
        var bestX = spawn.blockX - HUT_STAND_X
        var bestZ = spawn.blockZ - HUT_STAND_Z
        var bestScore = Int.MAX_VALUE
        var bestGround = surface(world, spawn.blockX, spawn.blockZ)
        for (radius in intArrayOf(0, 16, 32)) {
            val offsets = if (radius == 0) listOf(0 to 0) else ring(radius)
            for ((dx, dz) in offsets) {
                val ox = spawn.blockX + dx - HUT_STAND_X
                val oz = spawn.blockZ + dz - HUT_STAND_Z
                val heights = listOf(
                    surface(world, ox, oz),
                    surface(world, ox + width - 1, oz),
                    surface(world, ox, oz + depth - 1),
                    surface(world, ox + width - 1, oz + depth - 1),
                    surface(world, ox + width / 2, oz + depth / 2)
                )
                val score = heights.max() - heights.min()
                if (score < bestScore) {
                    bestScore = score
                    bestX = ox
                    bestZ = oz
                    bestGround = heights.max()
                }
            }
            if (bestScore <= 2) break
        }
        val origin = Location(world, bestX.toDouble(), bestGround.toDouble(), bestZ.toDouble())
        structure.place(origin, false, StructureRotation.NONE, Mirror.NONE, 0, 1f, Random())
        return origin
    }

    private fun plankHut(world: World, spawn: Location): Location {
        val x = spawn.blockX - HUT_STAND_X
        val z = spawn.blockZ - HUT_STAND_Z
        val y = surface(world, spawn.blockX, spawn.blockZ)
        for (dx in -2..2) for (dz in -2..2) for (dy in 0..3) {
            val block = world.getBlockAt(x + dx, y + dy, z + dz)
            val edge = dx == -2 || dx == 2 || dz == -2 || dz == 2 || dy == 0 || dy == 3
            block.type = if (edge) Material.OAK_PLANKS else Material.AIR
        }
        world.getBlockAt(x, y + 1, z + 2).type = Material.AIR
        world.getBlockAt(x, y + 2, z + 2).type = Material.AIR
        return Location(world, x.toDouble(), y.toDouble(), z.toDouble())
    }

    private fun surface(world: World, x: Int, z: Int): Int =
        world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES).coerceAtLeast(world.minHeight + 1)

    private fun ring(radius: Int): List<Pair<Int, Int>> {
        val points = mutableListOf<Pair<Int, Int>>()
        var n = -radius
        while (n <= radius) {
            points += n to -radius
            points += n to radius
            points += -radius to n
            points += radius to n
            n += 16
        }
        return points.distinct()
    }

    private companion object {
        const val HUT_STAND_X = 8
        const val HUT_STAND_Z = 8
    }
}
