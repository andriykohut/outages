package party.orlyk.outages.core.source

import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

/** The most bytes that the sources read of a page. */
private const val PAGE_BYTES = 1 shl 20

/**
 * Returns what [read] makes of a page of the largest size that repeats [fragment] between [before] and [after]. Fails if it
 * takes more than ten seconds, as it does when the time grows with the square of the size.
 */
internal fun <T> readMalformed(
    fragment: String,
    before: String = "",
    after: String = "",
    read: (String) -> T,
): T {
    val times = (PAGE_BYTES - (before + after).encodeToByteArray().size) / fragment.encodeToByteArray().size
    val page = before + fragment.repeat(times) + after
    return assertTimeoutPreemptively(Duration.ofSeconds(10)) { read(page) }
}
