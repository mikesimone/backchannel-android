package net.mikesimone.backchannel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ForwardScheduleTest {

  private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
    return LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
  }

  @Test
  fun timesAreSoonestFirstWithPickLast() {
    val now = at(2026, 12, 30, 10, 15) // a Wednesday
    val times = ForwardSchedule.menuTimes(now)
    assertEquals(ForwardSchedule.PICK_TIME, times.last())
    val real = times.dropLast(1)
    assertEquals(3, real.size)
    assertEquals(real.sorted(), real)
    assertTrue(real.all { it > now })
    assertEquals(at(2026, 12, 30, 12, 0), real.first())
  }

  @Test
  fun fridayAddsMondayMorning() {
    val now = at(2027, 1, 1, 22, 0) // a Friday, after the last preset
    val real = ForwardSchedule.menuTimes(now).dropLast(1)
    assertEquals(4, real.size)
    assertEquals(at(2027, 1, 4, 8, 0), real.last())
  }
}
