package shina.manhunt.items

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals

class KitMathTest {
    @Test
    fun oneIronRunnerAddsOneChestplate() {
        val layout = armorLayout(level = 2, nether = false, wallEye = false, armor15 = 1, armor18 = 0, heavyDream = false)
        assertContentEquals(intArrayOf(1, 0, 0, 0), layout.iron)
        assertEquals(0, layout.diamonds)
        assertEquals(1, layout.supplyPeople)
    }

    @Test
    fun netherIronSlidesBackWhenADiamondTakesTheChest() {
        val layout = armorLayout(level = 4, nether = true, wallEye = false, armor15 = 2, armor18 = 2, heavyDream = false)
        assertEquals(1, layout.diamonds)
        assertContentEquals(intArrayOf(0, 1, 1, 1), layout.iron)
        assertEquals(2, layout.supplyPeople)
    }

    @Test
    fun heavyDreamFillsIronWithoutSuppliesBeforeMidgame() {
        val layout = armorLayout(level = 1, nether = false, wallEye = false, armor15 = 0, armor18 = 0, heavyDream = true)
        assertContentEquals(intArrayOf(1, 1, 1, 1), layout.iron)
        assertEquals(0, layout.supplyPeople)
    }

    @Test
    fun wallEyePromisesTwoDiamonds() {
        val layout = armorLayout(level = 4, nether = false, wallEye = true, armor15 = 0, armor18 = 0, heavyDream = false)
        assertEquals(2, layout.diamonds)
        assertContentEquals(intArrayOf(0, 0, 0, 0), layout.iron)
    }

    @Test
    fun kitLevelFollowsTheStageFlags() {
        assertEquals(0, kitLevel(KitQuery(false, true, true, true, 1, 1, true, false)))
        assertEquals(1, kitLevel(KitQuery(true, false, false, false, 0, 0, false, false)))
        assertEquals(2, kitLevel(KitQuery(true, true, false, false, 0, 0, false, false)))
        assertEquals(3, kitLevel(KitQuery(true, true, true, false, 0, 0, false, false)))
        assertEquals(4, kitLevel(KitQuery(true, false, false, false, 0, 1, false, false)))
    }

    @Test
    fun weightedRollWalksTheWeightsInOrder() {
        val weights = listOf(5, 10, 10)
        assertEquals(0, weightedIndex(weights, 0))
        assertEquals(0, weightedIndex(weights, 4))
        assertEquals(1, weightedIndex(weights, 5))
        assertEquals(1, weightedIndex(weights, 14))
        assertEquals(2, weightedIndex(weights, 15))
    }
}
