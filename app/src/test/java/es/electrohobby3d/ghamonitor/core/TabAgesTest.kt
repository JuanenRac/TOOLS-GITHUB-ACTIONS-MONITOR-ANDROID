package es.electrohobby3d.ghamonitor.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabAgesTest {
    private val tab = 1

    @Test fun aListReadHoursAgoIsOldAndIsReadAgain() {
        val ages = TabAges().read(tab, 1_000)
        assertFalse(ages.expired(tab, 1_299, 300))
        assertFalse(ages.isOld(tab, 1_299, 300))
        assertTrue(ages.expired(tab, 1_000 + 12 * 3600, 300))
        assertTrue(ages.isOld(tab, 1_300, 300))
        assertFalse(TabAges().expired(tab, 99_999, 300))      // nothing was read yet: the first load is not this
    }

    @Test fun aReadThatFailedStaysMarkedUntilAGoodOne() {
        val failed = TabAges().read(tab, 1_000).failure(tab)
        assertTrue(failed.isOld(tab, 1_001, 300))
        assertFalse(failed.isOld(2, 1_001, 300))
        assertFalse(failed.read(tab, 1_002).isOld(tab, 1_003, 300))
    }
}
