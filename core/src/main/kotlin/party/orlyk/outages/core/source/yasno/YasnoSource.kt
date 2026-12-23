package party.orlyk.outages.core.source.yasno

import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo

/** A distribution operator YASNO publishes for, with YASNO's own numbers for its [region] and [dso]. */
class YasnoOperator(
    val info: SourceInfo,
    val region: Int,
    val dso: Int,
)

/**
 * Today's and tomorrow's schedules of one [operator] as YASNO publishes them. YASNO answers with
 * one document for both days, so a document that does not parse yields no versions.
 *
 * Sources should share one [client], which sends their requests one at a time.
 */
class YasnoSource(
    private val client: YasnoClient,
    private val operator: YasnoOperator,
) : ScheduleSource {
    override val info: SourceInfo get() = operator.info

    override suspend fun fetchCurrent(): CurrentResult {
        val document = client.plannedOutages(operator.region, operator.dso)
        return try {
            CurrentResult(YasnoScheduleParser.parse(info, document), emptyList())
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    companion object {
        val OPERATORS: List<YasnoOperator> =
            listOf(
                operator("dtek-kem", "ДТЕК Київські електромережі", "Київ", 25, 902, (1..60).map { "$it.1" }),
                operator("dtek-dnem", "ДТЕК Дніпровські електромережі", "Дніпропетровська область", 3, 301, (1..18).map { "$it.1" }),
                operator("cek", "ЦЕК", "Дніпропетровська область", 3, 303, (1..6).flatMap { listOf("$it.1", "$it.2") }),
            )

        private fun operator(
            id: String,
            name: String,
            region: String,
            yasnoRegion: Int,
            dso: Int,
            groups: List<String>,
        ) = YasnoOperator(SourceInfo(id, name, region, groups, setOf(Capability.SCHEDULE)), yasnoRegion, dso)
    }
}
