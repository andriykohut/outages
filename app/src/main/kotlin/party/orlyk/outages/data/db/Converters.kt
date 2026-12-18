package party.orlyk.outages.data.db

import androidx.room3.ColumnTypeConverter
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.builtins.ListSerializer
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.model.TimeRange
import kotlin.time.Instant

/**
 * Column representations of the types the entities use: dates and date-times as ISO-8601 strings, which sort
 * chronologically as text, instants as epoch milliseconds, and ranges as the server API's JSON.
 */
class Converters {
    @ColumnTypeConverter
    fun fromDate(value: LocalDate?): String? = value?.toString()

    @ColumnTypeConverter
    fun toDate(value: String?): LocalDate? = value?.let(LocalDate::parse)

    @ColumnTypeConverter
    fun fromDateTime(value: LocalDateTime?): String? = value?.toString()

    @ColumnTypeConverter
    fun toDateTime(value: String?): LocalDateTime? = value?.let(LocalDateTime::parse)

    @ColumnTypeConverter
    fun fromInstant(value: Instant?): Long? = value?.toEpochMilliseconds()

    @ColumnTypeConverter
    fun toInstant(value: Long?): Instant? = value?.let(Instant::fromEpochMilliseconds)

    @ColumnTypeConverter
    fun fromRanges(value: List<TimeRange>): String = ApiJson.json.encodeToString(rangesSerializer, value)

    @ColumnTypeConverter
    fun toRanges(value: String): List<TimeRange> = ApiJson.json.decodeFromString(rangesSerializer, value)
}

private val rangesSerializer = ListSerializer(TimeRange.serializer())
