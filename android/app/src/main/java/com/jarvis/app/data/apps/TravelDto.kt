package com.jarvis.app.data.apps

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the travel app answers `tile` with. **These shapes belong to the agent, not the
 * hub** — see [MemoryEntryDto]'s own note; the same relay carries both.
 *
 * **Only the fields something on this screen reads.** The full payload also carries
 * `lodging`, arriving in the slice that draws it — `ignoreUnknownKeys` on the wire format
 * means leaving it out here costs nothing today and widens later without a migration on
 * either side.
 *
 * `trip` is nullable: no trip pinned is a legitimate, empty answer, not an error.
 */
@Serializable
data class TravelTileDto(
    val trip: TravelTripDto? = null,
    val days: List<TravelDayDto> = emptyList(),
    /**
     * Stays, which are **never in `days[].items`** — the agent excludes them from day placement
     * because a stay is not a slot in a day. Same item shape, so one Kotlin type reads both.
     */
    val lodging: List<TravelItemDto> = emptyList(),
    val wishlist: List<TravelWishlistGroupDto> = emptyList(),
)

/**
 * The wishlist as the payload sends it: **grouped by category and pre-sorted**. The client
 * flattens it into one list, which is a client decision about this screen rather than anything
 * the shape asks for — see `TravelWishlist.kt`.
 */
@Serializable
data class TravelWishlistGroupDto(
    val category: String,
    val items: List<TravelWishlistItemDto> = emptyList(),
)

/**
 * One saved place. **Only what the card and the two filters read**: `place_id` draws nowhere, and
 * `priority` is deliberately absent — nothing orders by it, and a field nothing reads is not
 * carried.
 *
 * The category is the *group's*, not the item's, which is why it is not here.
 *
 * **`city` is one string standing for two different facts**, and the client cannot tell them
 * apart: the agent sends the owner's own grouping override where one was set, and Google's
 * locality for the place otherwise. It is therefore grouped on **exactly as sent** — two
 * spellings of one city are two groups, because folding them would be inventing an equivalence
 * nobody supplied, and the correction belongs where the value does.
 */
@Serializable
data class TravelWishlistItemDto(
    @SerialName("wishlist_id") val wishlistId: Int,
    val title: String,
    val city: String? = null,
    val address: String? = null,
    @SerialName("maps_url") val mapsUrl: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("type_label") val typeLabel: String? = null,
    val notes: String? = null,
)

/**
 * One day of the trip window. `dayNumber` is nullable on the wire for a day outside it —
 * `outsideWindow` is what this screen filters on, so a null number there never has to be
 * read as a fallback.
 */
@Serializable
data class TravelDayDto(
    val date: String,
    @SerialName("day_number") val dayNumber: Int? = null,
    @SerialName("outside_window") val outsideWindow: Boolean,
    @SerialName("is_today") val isToday: Boolean,
    val items: List<TravelItemDto> = emptyList(),
    /**
     * What kind of day this is, which is **never one of [items]** — a tag labels the day rather
     * than taking a slot in it, so the agent keeps it out of day placement the way it already
     * keeps stays out, and sends it here instead.
     */
    val tags: List<TravelTagDto> = emptyList(),
)

/**
 * A day-level label — a name, and a description when one was written.
 *
 * **Its own type rather than a [TravelItemDto] with most fields null**, though agent-side it is a
 * row in the same table: a tag has no time, no place and nothing to open in Maps, so reusing the
 * item shape would carry four fields that must never be filled and invite a caller to read them.
 *
 * `entryId` draws nowhere and is carried anyway, because it is the only thing that tells **one
 * tag spanning three days from three tags that happen to share a name** — each day it covers gets
 * its own copy, exactly as a multi-day item does.
 */
@Serializable
data class TravelTagDto(
    @SerialName("entry_id") val entryId: Int,
    val title: String,
    val notes: String? = null,
)

/**
 * One entry on a day. **Only what the timeline and the place card read.** `confirmationCode` is in
 * the payload and is deliberately absent here: nothing draws it, and the slice that may want it is
 * the one that draws a stay.
 *
 * `fromLocation`/`toLocation` are a transit leg's two ends, and are **independently nullable** — a
 * half route is expressible, which is a payload gap rather than a case worth drawing (`P25.22`).
 *
 * `role` decides placement, then which of [TravelTimeColumn]'s cases a timed item takes —
 * `"single" | "start" | "end" | "continuation"`. `startTime`/`endTime` are what a card is
 * ordered and drawn by; an item with neither is untimed and does not reach the timeline.
 *
 * **On a `lodging` row the two times are check-in and check-out**, and the two dates are what they
 * belong to — `startTime` to `startDate`, `endTime` to `endDate`, which may be days apart. That is
 * not a new relationship: a transit leg's `endTime` already belongs to its arrival date rather than
 * its departure date, and this is the same structure over a longer span.
 */
@Serializable
data class TravelItemDto(
    @SerialName("entry_id") val entryId: Int,
    @SerialName("item_type") val itemType: String,
    val title: String,
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("from_location") val fromLocation: String? = null,
    @SerialName("to_location") val toLocation: String? = null,
    val notes: String? = null,
    val place: TravelPlaceDto? = null,
    val role: String,
) {
    companion object {
        const val ROLE_SINGLE = "single"
        const val ROLE_START = "start"
        const val ROLE_END = "end"
        const val ROLE_CONTINUATION = "continuation"

        const val TYPE_TRANSIT = "transit"
        const val TYPE_LODGING = "lodging"
        const val TYPE_NOTE = "note"
    }
}

/**
 * The place an item or a wishlist save points at. **Only what the card and the Maps action
 * read** — `placeId` and the place's own `title` draw nowhere on this screen, since the
 * item's own title is what the card shows.
 */
@Serializable
data class TravelPlaceDto(
    val address: String? = null,
    @SerialName("maps_url") val mapsUrl: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val category: String? = null,
    @SerialName("type_label") val typeLabel: String? = null,
)

/**
 * The current trip, as much of it as the card needs.
 *
 * `destination` is never null and is the trip's own title when it has one, the
 * destination's name otherwise; `destinationName` is the destination it belongs to, which
 * may differ (a country) or may repeat `destination` verbatim (an untitled trip).
 *
 * `today` is the agent's own clock, computed in the trip's timezone — read for date
 * arithmetic instead of the device's, which is what keeps this screen honest without one.
 */
@Serializable
data class TravelTripDto(
    val destination: String,
    @SerialName("destination_name") val destinationName: String,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    val position: String,
    val today: String,
) {
    companion object {
        const val POSITION_DURING = "during"
        const val POSITION_BEFORE = "before"
        const val POSITION_AFTER = "after"
        const val POSITION_UNDATED = "undated"
    }
}
