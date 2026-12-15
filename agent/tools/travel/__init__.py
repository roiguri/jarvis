"""Travel skill — trips, saved places, per-trip wishlists, dated itineraries.

One module per table, so a tool and the rows it owns stay together; `_db.py`
holds the schema and the helpers they share. Importing this package imports each
module, running its ``@tool_register`` side-effects.
"""

from tools.travel.destinations import manage_destination
from tools.travel.itinerary import manage_itinerary
from tools.travel.places import manage_place
from tools.travel.query import query_travel_db
from tools.travel.trips import manage_trip
from tools.travel.wishlist import manage_wishlist

__all__ = [
    "manage_destination",
    "manage_itinerary",
    "manage_place",
    "manage_trip",
    "manage_wishlist",
    "query_travel_db",
]
