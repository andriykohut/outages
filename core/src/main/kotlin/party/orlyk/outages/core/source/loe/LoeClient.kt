package party.orlyk.outages.core.source.loe

import io.ktor.client.HttpClient
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceRateLimitedException
import party.orlyk.outages.core.source.getBounded

internal const val TODAY_ITEM_NAME = "Today"
internal const val TOMORROW_ITEM_NAME = "Tomorrow"
internal const val ARCHIVE_ITEM_NAME = "Arhiv"

/**
 * A menu item of the LOE website API. Today's and tomorrow's schedules are items whose [rawHtml]
 * holds the schedule document (empty while unpublished); the archive item's [children] hold one
 * published version each.
 */
@Serializable
data class LoeItem(
    val id: Int,
    val name: String,
    val rawHtml: String? = null,
    val children: List<LoeItem> = emptyList(),
)

/**
 * Numeric ids of the menu items [LoeClient] reads. The defaults are the ids LOE used when this
 * client was written; LOE has no stable contract for them, so [LoeClient.resolveItemIds] looks
 * them up by name.
 */
data class LoeItemIds(
    val today: Int = 238,
    val tomorrow: Int = 256,
    val archive: Int = 241,
)

/** Thrown when LOE answers HTTP 404, which for a menu item means it was renumbered or removed. */
internal class LoeNotFoundException(
    message: String,
) : SourceFetchException(message)

/**
 * Thin HTTP client for the LOE website API, sending one request per call with [userAgent].
 *
 * Responses are untrusted: every body is read through a byte cap, which counts decoded bytes when
 * [http] decodes compressed responses, and anything that is not the expected JSON is a
 * [SourceFetchException]. So is any failure to perform the request or read
 * the body, such as a connection error or a timeout, with the original exception as its cause;
 * only coroutine cancellation passes through unchanged. The caller supplies the [http] client
 * and its engine, and decides when to retry; this class never does.
 */
class LoeClient(
    private val http: HttpClient,
    private val userAgent: String,
    private val baseUrl: String = "https://api.loe.lviv.ua/api",
) {
    /**
     * Fetches the menu item [id] and returns it with its children.
     *
     * @param maxBytes largest accepted response body.
     * @throws SourceRateLimitedException when LOE answers 429.
     * @throws SourceFetchException for any other non-2xx status (a 404 means the item was
     * renumbered or removed), a transport failure, a body over [maxBytes], or a body that is not
     * a menu item as JSON.
     */
    suspend fun fetchItem(
        id: Int,
        maxBytes: Long = 1L shl 20,
    ): LoeItem = decode(LoeItem.serializer(), get("/menu_items/$id", maxBytes))

    /**
     * Looks up the ids of the Today, Tomorrow and Arhiv items in the website's menu, which is
     * several megabytes because it embeds the archive.
     *
     * @throws SourceFetchException as for [fetchItem], or when the menu lacks one of the three items.
     */
    suspend fun resolveItemIds(): LoeItemIds {
        val menu = decode(MenuPage.serializer(), get("/menus?page=1&type=photo-grafic", MENU_MAX_BYTES))
        val items =
            menu.members.firstOrNull()?.menuItems
                ?: throw SourceFetchException("LOE menu response has no menu")

        fun idOf(name: String) =
            items.firstOrNull { it.name == name }?.id
                ?: throw SourceFetchException("LOE menu has no item named \"$name\"")
        return LoeItemIds(idOf(TODAY_ITEM_NAME), idOf(TOMORROW_ITEM_NAME), idOf(ARCHIVE_ITEM_NAME))
    }

    private suspend fun get(
        path: String,
        maxBytes: Long,
    ): String = http.getBounded("LOE", baseUrl + path, userAgent, maxBytes, ::LoeNotFoundException)

    private fun <T> decode(
        deserializer: DeserializationStrategy<T>,
        body: String,
    ): T =
        try {
            json.decodeFromString(deserializer, body)
        } catch (e: SerializationException) {
            throw SourceFetchException("LOE answered with a body that is not the expected JSON", e)
        }

    @Serializable
    private class MenuPage(
        @SerialName("hydra:member") val members: List<MenuEntry>,
    )

    @Serializable
    private class MenuEntry(
        val menuItems: List<MenuItemRef>,
    )

    @Serializable
    private class MenuItemRef(
        val id: Int,
        val name: String,
    )

    private companion object {
        const val MENU_MAX_BYTES = 16L shl 20
        val json = Json { ignoreUnknownKeys = true }
    }
}
