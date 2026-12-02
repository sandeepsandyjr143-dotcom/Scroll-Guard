package com.scrollguard.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.data.parental.ParentalAppRestriction
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Parental consumption flushes: atomic, idempotent per flush, never cross a day rollover. */
@RunWith(RobolectricTestRunner::class)
class ParentalFlushTest {
    private lateinit var db: ScrollGuardDatabase
    private val day = 20_000L

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, ScrollGuardDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    @Test fun flushAppliesAllPackagesForTheSameDay() = runBlocking {
        val dao = db.parentalDao()
        dao.upsertRestriction(ParentalAppRestriction("a", "A", consumedSeconds = 10, consumedEpochDay = day))
        dao.upsertRestriction(ParentalAppRestriction("b", "B", consumedSeconds = 0, consumedEpochDay = day))
        dao.incrementConsumedAll(mapOf("a" to 5L, "b" to 7L), day)
        assertEquals(15L, dao.getRestriction("a")!!.consumedSeconds)
        assertEquals(7L, dao.getRestriction("b")!!.consumedSeconds)
    }

    @Test fun secondsFromYesterdayNeverLandOnARolledOverRow() = runBlocking {
        val dao = db.parentalDao()
        dao.upsertRestriction(ParentalAppRestriction("a", "A", consumedSeconds = 0, consumedEpochDay = day + 1))
        dao.incrementConsumedAll(mapOf("a" to 300L), day) // late flush of yesterday's seconds
        assertEquals(0L, dao.getRestriction("a")!!.consumedSeconds)
    }
}
