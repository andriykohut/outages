package party.orlyk.outages.core.source

import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion

/**
 * A message of an operator, published [at] that time, that emergency shutdowns start, or that they are over if not
 * [starts]. Shutdowns of different [kind]s can be in force side by side and end separately. The end of a kind is also the
 * end of those whose names begin with its name.
 */
internal class EmergencyAnnouncement(
    val at: LocalDateTime,
    val starts: Boolean,
    val kind: String = "",
)

/**
 * Returns this version with the notice that those of the [announcements] made on its date add up to. The notice has the
 * time of the first of them after which shutdowns were in force without a break.
 *
 * The version is then as new as the newest message that changed it, so that a phone takes it for an update.
 */
internal fun ScheduleVersion.withNotice(announcements: List<EmergencyAnnouncement>): ScheduleVersion {
    val inForce = mutableSetOf<String>()
    var since: LocalDateTime? = null
    var changedAt = publishedAt
    for (announcement in announcements.filter { it.at.date == date }.sortedBy { it.at }) {
        if (announcement.starts) inForce += announcement.kind else inForce.removeAll { it.startsWith(announcement.kind) }
        if (inForce.isNotEmpty() == (since != null)) continue
        since = announcement.at.takeIf { inForce.isNotEmpty() }
        changedAt = announcement.at
    }
    return copy(publishedAt = maxOf(publishedAt, changedAt), emergencyNoticeAt = since)
}
