package party.orlyk.outages.core.source

/**
 * Thrown when a source document is not fully understood by its parser.
 *
 * Source data is untrusted, so a parser rejects the whole document on the first deviation
 * from the format it knows instead of guessing; the message names the offending line.
 */
class ScheduleParseException(message: String) : Exception(message)
