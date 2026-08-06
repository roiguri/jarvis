package com.jarvis.app.data.apps

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the travel app answers `tile` with. **These shapes belong to the agent, not the
 * hub** — see [MemoryEntryDto]'s own note; the same relay carries both.
 *
 * **Only the fields the trip card reads.** The full payload also carries `days`, `lodging`
 * and `wishlist`, each arriving in the slice that draws it — `ignoreUnknownKeys` on the
 * wire format means leaving them out here costs nothing today and widens later without a
 * migration on either side.
 *
 * `trip` is nullable: no trip pinned is a legitimate, empty answer, not an error.
 */
@Serializable
data class TravelTileDto(
    val trip: TravelTripDto? = null,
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
