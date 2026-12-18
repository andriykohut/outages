package party.orlyk.outages.testing

import party.orlyk.outages.core.model.TimeRange

/** Group 3.1 on the mockups' day, 16 December 2026: without power 06:00–09:30 and 16:30–20:00. */
val HOME_TODAY = listOf(TimeRange(360, 570), TimeRange(990, 1200))

/** Group 2.1 on the same day: without power 09:30–12:30 and 18:30–20:30. */
val WORK_TODAY = listOf(TimeRange(570, 750), TimeRange(1110, 1230))

/** Group 3.1 on 17 December 2026: without power 03:30–07:00 and 14:00–17:30. */
val HOME_TOMORROW = listOf(TimeRange(210, 420), TimeRange(840, 1050))
