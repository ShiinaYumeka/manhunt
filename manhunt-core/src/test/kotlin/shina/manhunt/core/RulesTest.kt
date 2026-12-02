package shina.manhunt.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RulesTest {
    @Test
    fun evenSidesKeepTheBase() {
        val next = applyBalance(30, 400, respawnLocked = false, reserveLocked = false, medicineEnabled = false, hunters = 4, runners = 4)
        assertEquals(BalanceNumbers(30, 400), next)
    }

    @Test
    fun extraHuntersRaiseRespawnAndReserve() {
        val next = applyBalance(30, 300, respawnLocked = false, reserveLocked = false, medicineEnabled = true, hunters = 5, runners = 3)
        assertEquals(BalanceNumbers(45, 360), next)
    }

    @Test
    fun fewerHuntersFloorRespawnAtOne() {
        val next = applyBalance(30, 400, respawnLocked = false, reserveLocked = false, medicineEnabled = false, hunters = 1, runners = 4)
        assertEquals(1, next?.respawnSeconds)
        assertEquals(310, next?.reserveMax)
    }

    @Test
    fun lockedNumbersStay() {
        assertNull(applyBalance(12, 80, respawnLocked = true, reserveLocked = true, medicineEnabled = false, hunters = 6, runners = 2))
        val next = applyBalance(12, 80, respawnLocked = true, reserveLocked = false, medicineEnabled = false, hunters = 6, runners = 2)
        assertEquals(12, next?.respawnSeconds)
        assertEquals(400 + 30 * 4, next?.reserveMax)
    }

    @Test
    fun reserveDoesNotPassTheInitialCap() {
        assertEquals(120, cappedReserve(100, 50, 120))
        assertEquals(110, cappedReserve(100, 10, 120))
        assertEquals(130, cappedReserve(130, 10, 120))
        assertEquals(100, cappedReserve(100, 0, 120))
    }

    @Test
    fun netherLockFollowsRouteAndClock() {
        assertFalse(netherLockedOf(enabled = false, routeChosen = true, routeIsNether = false, unlocked = false, now = 0, until = 10))
        assertFalse(netherLockedOf(enabled = true, routeChosen = false, routeIsNether = false, unlocked = false, now = 0, until = 10))
        assertFalse(netherLockedOf(enabled = true, routeChosen = true, routeIsNether = true, unlocked = false, now = 0, until = 10))
        assertTrue(netherLockedOf(enabled = true, routeChosen = true, routeIsNether = false, unlocked = false, now = 9, until = 10))
        assertFalse(netherLockedOf(enabled = true, routeChosen = true, routeIsNether = false, unlocked = false, now = 10, until = 10))
        assertFalse(netherLockedOf(enabled = true, routeChosen = true, routeIsNether = false, unlocked = true, now = 0, until = 10))
    }

    @Test
    fun medicineStockStopsAtLivingRunners() {
        assertEquals(MedicineGrant(2, 0, 2), medicineGrant(2, 0, 2))
        assertEquals(MedicineGrant(1, 1, 1), medicineGrant(1, 0, 2))
        assertEquals(MedicineGrant(0, 0, 3), medicineGrant(2, 3, 0))
    }
}
