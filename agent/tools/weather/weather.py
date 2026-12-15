"""Google Maps Platform Weather API tool with Places-backed geocoding.

Uses ``GOOGLE_MAPS_API_KEY`` (falling back to ``GOOGLE_PLACES_API_KEY``) so a
single Google Maps Platform key can serve both Places and Weather. Location
names are resolved to coordinates via Places API (New) Text Search and cached
on disk under ``DATA_DIR/weather/geocode_cache.json`` so repeat lookups for
home or frequent cities cost zero geocoding calls.
"""

from __future__ import annotations

import json
import os
from datetime import datetime
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

import requests
from langchain_core.tools import tool

from tools.registry import tool_register

_WEATHER_BASE = "https://weather.googleapis.com/v1"
_PLACES_SEARCH_URL = "https://places.googleapis.com/v1/places:searchText"

# Minimal Pro field mask for coordinate resolution — never add Enterprise fields
# like rating/reviews, which drop the free allowance and raise the SKU price.
_GEOCODE_FIELD_MASK = "places.displayName,places.formattedAddress,places.location"

_TIMEOUT_S = 15
_GEOCODE_CACHE_MAX = 500

# Per-turn loop guards, keyed by telemetry.TURN_ID. Identical requests within a
# turn replay from memory without hitting the network; unique requests are
# capped so a confused model cannot burn quota in a retry loop.
_MAX_CALLS_PER_TURN = 6
_TURN_CALLS: dict[str, dict] = {}
_TURN_CALLS_MAX = 20

_VALID_MODES = ("current", "hourly", "daily", "alerts")
_VALID_UNITS = ("metric", "imperial")


class WeatherError(Exception):
    """Domain or upstream error surfaced back to the model as plain text."""


def _api_key() -> str:
    key = (
        os.environ.get("GOOGLE_MAPS_API_KEY", "").strip()
        or os.environ.get("GOOGLE_PLACES_API_KEY", "").strip()
    )
    if not key:
        raise WeatherError(
            "Weather is unavailable: neither GOOGLE_MAPS_API_KEY nor "
            "GOOGLE_PLACES_API_KEY is configured."
        )
    return key


def _cache_path() -> str:
    import config

    return os.path.join(config.DATA_DIR, "weather", "geocode_cache.json")


def _load_geocode_cache() -> dict[str, dict]:
    try:
        with open(_cache_path(), encoding="utf-8") as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _save_geocode_cache(cache: dict[str, dict]) -> None:
    if len(cache) > _GEOCODE_CACHE_MAX:
        # Drop oldest inserted keys to keep the file bounded.
        excess = len(cache) - _GEOCODE_CACHE_MAX
        for k in list(cache)[:excess]:
            del cache[k]
    path = _cache_path()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(cache, f, ensure_ascii=False, indent=2)
        os.replace(tmp, path)
    except OSError:
        # Cache write failure is non-fatal; the lookup already succeeded.
        pass


def _geocode_location(location: str, key: str) -> tuple[float, float, str]:
    """Resolve a free-text location to (lat, lng, label), using the disk cache first."""
    norm = " ".join(location.strip().lower().split())
    cache = _load_geocode_cache()
    cached = cache.get(norm)
    if (
        isinstance(cached, dict)
        and isinstance(cached.get("lat"), (int, float))
        and isinstance(cached.get("lng"), (int, float))
    ):
        return (
            float(cached["lat"]),
            float(cached["lng"]),
            str(cached.get("label") or location.strip()),
        )

    try:
        resp = requests.post(
            _PLACES_SEARCH_URL,
            headers={
                "Content-Type": "application/json",
                "X-Goog-Api-Key": key,
                "X-Goog-FieldMask": _GEOCODE_FIELD_MASK,
            },
            json={"textQuery": location.strip(), "maxResultCount": 1},
            timeout=_TIMEOUT_S,
        )
    except requests.RequestException as e:
        raise WeatherError(
            f"Location lookup failed to reach Google ({type(e).__name__}: {e})."
        ) from e
    if resp.status_code != 200:
        raise WeatherError(
            f"Location lookup rejected by Google (HTTP {resp.status_code}): {resp.text[:400]}"
        )
    places = (resp.json() or {}).get("places") or []
    if not places:
        raise WeatherError(
            f"Could not find location {location.strip()!r}. Try a more specific city or address."
        )
    top = places[0]
    loc = top.get("location") or {}
    lat, lng = loc.get("latitude"), loc.get("longitude")
    if lat is None or lng is None:
        raise WeatherError(f"Google returned no coordinates for {location.strip()!r}.")
    display = ((top.get("displayName") or {}).get("text") or "").strip()
    addr = (top.get("formattedAddress") or "").strip()
    label = addr or display or location.strip()
    if display and addr and display.lower() not in addr.lower():
        label = f"{display}, {addr}"

    cache[norm] = {"lat": float(lat), "lng": float(lng), "label": label}
    _save_geocode_cache(cache)
    return float(lat), float(lng), label


def _weather_get(endpoint: str, params: dict, key: str) -> dict:
    url = f"{_WEATHER_BASE}/{endpoint}"
    try:
        resp = requests.get(
            url,
            headers={"X-Goog-Api-Key": key},
            params=params,
            timeout=_TIMEOUT_S,
        )
    except requests.RequestException as e:
        raise WeatherError(
            f"Weather lookup failed to reach Google ({type(e).__name__}: {e})."
        ) from e
    if resp.status_code == 403:
        raise WeatherError(
            f"Weather API access denied (HTTP 403): {resp.text[:300]}. "
            "Make sure the Google Maps Weather API (weather.googleapis.com) is "
            "enabled on the GCP project and allowed by the API key."
        )
    if resp.status_code != 200:
        raise WeatherError(
            f"Weather lookup rejected by Google (HTTP {resp.status_code}): {resp.text[:400]}"
        )
    return resp.json() or {}


def _turn_state() -> dict:
    from observability import telemetry

    turn = telemetry.TURN_ID.get() or "no-turn"
    if turn not in _TURN_CALLS and len(_TURN_CALLS) >= _TURN_CALLS_MAX:
        _TURN_CALLS.clear()
    return _TURN_CALLS.setdefault(turn, {"n": 0, "results": {}})


def _tz_of(data: dict) -> tuple[ZoneInfo | None, str]:
    tz_id = ((data.get("timeZone") or {}).get("id") or "").strip()
    if not tz_id:
        return None, ""
    try:
        return ZoneInfo(tz_id), tz_id
    except (ZoneInfoNotFoundError, ValueError):
        return None, tz_id


_CARDINAL_SHORT = {
    "NORTH": "N",
    "NORTH_NORTHEAST": "NNE",
    "NORTHEAST": "NE",
    "EAST_NORTHEAST": "ENE",
    "EAST": "E",
    "EAST_SOUTHEAST": "ESE",
    "SOUTHEAST": "SE",
    "SOUTH_SOUTHEAST": "SSE",
    "SOUTH": "S",
    "SOUTH_SOUTHWEST": "SSW",
    "SOUTHWEST": "SW",
    "WEST_SOUTHWEST": "WSW",
    "WEST": "W",
    "WEST_NORTHWEST": "WNW",
    "NORTHWEST": "NW",
    "NORTH_NORTHWEST": "NNW",
}


def _fmt_iso(ts: str | None, tz: ZoneInfo | None, fmt: str) -> str:
    if not ts:
        return ""
    s = ts.strip()
    # Python <3.11 and some strict parsers reject >6 fractional second digits
    # (Google Weather returns nanoseconds like .746117573Z). Truncate to 6.
    if "." in s:
        head, rest = s.split(".", 1)
        i = 0
        while i < len(rest) and rest[i].isdigit():
            i += 1
        s = f"{head}.{rest[: min(i, 6)]}{rest[i:]}"
    try:
        dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
        if tz is not None:
            dt = dt.astimezone(tz)
        return dt.strftime(fmt)
    except ValueError:
        return ts


def _fmt_temp(obj: dict | None) -> str:
    if not isinstance(obj, dict):
        return "?"
    val = obj.get("degrees")
    if val is None:
        val = obj.get("value")
    if val is None:
        return "?"
    unit = (obj.get("unit") or obj.get("units") or "").upper()
    suffix = "°F" if "FAHRENHEIT" in unit else "°C"
    return f"{val:.1f}{suffix}" if isinstance(val, (int, float)) else f"{val}{suffix}"


def _fmt_wind(wind: dict | None) -> str:
    if not isinstance(wind, dict):
        return ""
    speed_obj = wind.get("speed") or {}
    val = speed_obj.get("value")
    if val is None:
        return ""
    unit_raw = (speed_obj.get("unit") or speed_obj.get("units") or "").upper()
    unit = "mph" if "MILE" in unit_raw else "km/h"
    cardinal_raw = ((wind.get("direction") or {}).get("cardinal") or "").strip().upper()
    cardinal = _CARDINAL_SHORT.get(cardinal_raw, cardinal_raw)
    parts = [f"{val:.0f} {unit}" if isinstance(val, (int, float)) else f"{val} {unit}"]
    if cardinal:
        parts.append(cardinal)
    gust_val = (wind.get("gust") or {}).get("value")
    if isinstance(gust_val, (int, float)) and gust_val > 0:
        parts.append(f"(gusts {gust_val:.0f} {unit})")
    return " ".join(parts)


def _fmt_precip(precip: dict | None) -> str:
    if not isinstance(precip, dict):
        return ""
    prob = (precip.get("probability") or {}).get("percent")
    qpf = precip.get("qpf") or {}
    qty = qpf.get("quantity")
    qpf_unit_raw = (qpf.get("unit") or qpf.get("units") or "").upper()
    qpf_unit = "in" if "INCH" in qpf_unit_raw else "mm"
    bits = []
    if prob is not None:
        bits.append(f"{prob}%")
    if isinstance(qty, (int, float)) and qty > 0:
        bits.append(f"{qty:.1f} {qpf_unit}")
    return " / ".join(bits)


def _cond_text(obj: dict | None) -> str:
    if not isinstance(obj, dict):
        return ""
    wc = obj.get("weatherCondition") or {}
    return ((wc.get("description") or {}).get("text") or "").strip()


def _format_current(label: str, data: dict) -> str:
    tz, tz_id = _tz_of(data)
    when = _fmt_iso(data.get("currentTime"), tz, "%Y-%m-%d %H:%M")
    header = f"Current weather — {label}"
    if when:
        header += f" ({when}" + (f" {tz_id}" if tz_id else "") + ")"

    cond = _cond_text(data) or "Unknown"
    temp = _fmt_temp(data.get("temperature"))
    feels = _fmt_temp(data.get("feelsLikeTemperature"))
    lines = [header, f"- Condition: {cond}", f"- Temperature: {temp} (feels like {feels})"]

    humidity = data.get("relativeHumidity")
    if humidity is not None:
        lines.append(f"- Humidity: {humidity}%")
    wind = _fmt_wind(data.get("wind"))
    if wind:
        lines.append(f"- Wind: {wind}")
    precip = _fmt_precip(data.get("precipitation"))
    if precip:
        lines.append(f"- Precipitation: {precip}")
    uv = data.get("uvIndex")
    if uv is not None:
        lines.append(f"- UV index: {uv}")
    cloud = data.get("cloudCover")
    if cloud is not None:
        lines.append(f"- Cloud cover: {cloud}%")
    return "\n".join(lines)


def _format_hourly(label: str, data: dict) -> str:
    tz, tz_id = _tz_of(data)
    hours = data.get("forecastHours") or []
    if not hours:
        return f"No hourly forecast available for {label}."
    header = f"Hourly forecast — {label}" + (f" ({tz_id})" if tz_id else "")
    lines = [header]
    for h in hours:
        start = _fmt_iso((h.get("interval") or {}).get("startTime"), tz, "%m-%d %H:%M")
        temp = _fmt_temp(h.get("temperature"))
        feels = _fmt_temp(h.get("feelsLikeTemperature"))
        cond = _cond_text(h) or "Unknown"
        bits = [f"{start or '?'}  {temp} (feels {feels}) · {cond}"]
        precip = _fmt_precip(h.get("precipitation"))
        if precip:
            bits.append(f"rain {precip}")
        wind = _fmt_wind(h.get("wind"))
        if wind:
            bits.append(f"wind {wind}")
        lines.append("- " + " · ".join(bits))
    return "\n".join(lines)


def _format_daily(label: str, data: dict) -> str:
    tz, tz_id = _tz_of(data)
    days = data.get("forecastDays") or []
    if not days:
        return f"No daily forecast available for {label}."
    header = f"Daily forecast — {label}" + (f" ({tz_id})" if tz_id else "")
    lines = [header]
    for d in days:
        dd = d.get("displayDate") or {}
        if dd.get("year") and dd.get("month") and dd.get("day"):
            date_str = f"{dd['year']:04d}-{dd['month']:02d}-{dd['day']:02d}"
        else:
            date_str = _fmt_iso((d.get("interval") or {}).get("startTime"), tz, "%Y-%m-%d") or "?"
        lo = _fmt_temp(d.get("minTemperature"))
        hi = _fmt_temp(d.get("maxTemperature"))
        day_f = d.get("daytimeForecast") or {}
        night_f = d.get("nighttimeForecast") or {}
        day_cond = _cond_text(day_f)
        night_cond = _cond_text(night_f)
        day_precip = _fmt_precip(day_f.get("precipitation"))

        parts = [f"{date_str}  {lo}–{hi}"]
        if day_cond:
            parts.append(f"Day: {day_cond}" + (f" (rain {day_precip})" if day_precip else ""))
        if night_cond:
            parts.append(f"Night: {night_cond}")
        sun = d.get("sunEvents") or {}
        sr = _fmt_iso(sun.get("sunriseTime"), tz, "%H:%M")
        ss = _fmt_iso(sun.get("sunsetTime"), tz, "%H:%M")
        if sr and ss:
            parts.append(f"sun {sr}–{ss}")
        lines.append("- " + " · ".join(parts))
    return "\n".join(lines)


def _format_alerts(label: str, data: dict) -> str:
    tz, tz_id = _tz_of(data)
    alerts = data.get("weatherAlerts") or []
    if not alerts:
        return f"No active weather alerts for {label}."
    header = f"Weather alerts — {label}" + (f" ({tz_id})" if tz_id else "")
    lines = [header]
    for a in alerts:
        title = ((a.get("alertTitle") or {}).get("text") or "Weather alert").strip()
        sev = (a.get("severity") or "").strip()
        eff = _fmt_iso(a.get("effectiveTime"), tz, "%Y-%m-%d %H:%M")
        exp = _fmt_iso(a.get("expireTime"), tz, "%Y-%m-%d %H:%M")
        meta = [x for x in (sev, f"{eff} → {exp}" if eff or exp else "") if x]
        line = f"- {title}" + (f" ({' · '.join(meta)})" if meta else "")
        desc = (a.get("description") or "").strip()
        if desc:
            if len(desc) > 400:
                desc = desc[:399].rstrip() + "…"
            line += f"\n  {desc}"
        lines.append(line)
    return "\n".join(lines)


@tool_register(namespace="weather", destructive=False)
@tool
def get_weather(
    location: str = "",
    mode: str = "current",
    days: int = 5,
    hours: int = 24,
    lat: float | None = None,
    lng: float | None = None,
    units: str = "metric",
) -> str:
    """Look up current weather, hourly/daily forecasts, or severe weather alerts.

    Backed by the Google Maps Platform Weather API. Pass a city/address in
    `location` (resolved to coordinates and cached) or pass `lat` and `lng`
    directly when coordinates are already known.

    Args:
        location: City, address, or landmark, e.g. "Tel Aviv" or "Lisbon".
            Required unless both `lat` and `lng` are supplied.
        mode: One of:
            - "current": right-now temperature, feels-like, wind, humidity, UV, rain.
            - "hourly": next `hours` (1–24) of hourly forecast.
            - "daily": next `days` (1–10) of daily forecast with highs/lows and sun times.
            - "alerts": active severe weather alerts for the area.
        days: Number of days for mode="daily" (1–10, default 5).
        hours: Number of hours for mode="hourly" (1–24, default 24).
        lat: Optional latitude (-90 to 90) to skip location lookup.
        lng: Optional longitude (-180 to 180) to skip location lookup.
        units: "metric" (°C, km/h, mm; default) or "imperial" (°F, mph, in).
    """
    m = (mode or "current").strip().lower()
    if m not in _VALID_MODES:
        return f"Error: Unknown mode {mode!r}. Use one of: {', '.join(_VALID_MODES)}."

    u = (units or "metric").strip().lower()
    if u not in _VALID_UNITS:
        return f"Error: Unknown units {units!r}. Use 'metric' or 'imperial'."

    if (lat is None) != (lng is None):
        return "Error: Pass both lat and lng together, or omit both and pass location."

    if lat is None and not (location or "").strip():
        return "Error: Provide a location name (e.g. 'Tel Aviv') or both lat and lng."

    if lat is not None and lng is not None:
        if not (-90.0 <= lat <= 90.0 and -180.0 <= lng <= 180.0):
            return f"Error: Coordinates out of range (lat={lat}, lng={lng})."

    days_clamped = max(1, min(10, int(days)))
    hours_clamped = max(1, min(24, int(hours)))

    try:
        key = _api_key()
        if lat is not None and lng is not None:
            resolved_lat, resolved_lng = float(lat), float(lng)
            label = (location or "").strip() or f"{resolved_lat:.4f}, {resolved_lng:.4f}"
        else:
            resolved_lat, resolved_lng, label = _geocode_location(location, key)

        state = _turn_state()
        call_key = (
            m,
            round(resolved_lat, 4),
            round(resolved_lng, 4),
            days_clamped if m == "daily" else 0,
            hours_clamped if m == "hourly" else 0,
            u if m != "alerts" else "",
        )
        if call_key in state["results"]:
            return state["results"][call_key]
        if state["n"] >= _MAX_CALLS_PER_TURN:
            return (
                f"Error: Already made {state['n']} weather lookups in this turn, which is the limit. "
                "Answer with what you already fetched."
            )
        state["n"] += 1

        params: dict[str, object] = {
            "location.latitude": resolved_lat,
            "location.longitude": resolved_lng,
            "languageCode": "en",
        }
        units_param = "IMPERIAL" if u == "imperial" else "METRIC"

        if m == "current":
            params["unitsSystem"] = units_param
            data = _weather_get("currentConditions:lookup", params, key)
            out = _format_current(label, data)
        elif m == "hourly":
            params["unitsSystem"] = units_param
            params["hours"] = hours_clamped
            params["pageSize"] = hours_clamped
            data = _weather_get("forecast/hours:lookup", params, key)
            out = _format_hourly(label, data)
        elif m == "daily":
            params["unitsSystem"] = units_param
            params["days"] = days_clamped
            params["pageSize"] = days_clamped
            data = _weather_get("forecast/days:lookup", params, key)
            out = _format_daily(label, data)
        else:
            data = _weather_get("publicAlerts:lookup", params, key)
            out = _format_alerts(label, data)

        state["results"][call_key] = out
        return out
    except WeatherError as e:
        return f"Error: {e}"
