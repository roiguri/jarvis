"""Unit tests for the weather skill (tools/weather/weather.py)."""

from __future__ import annotations

import json
import os
from unittest.mock import MagicMock

import pytest
import requests

import config
from observability import telemetry
from tools import registry
from tools.weather import weather as weather_mod


def _mock_response(
    status_code: int = 200, payload: dict | None = None, text: str = ""
) -> MagicMock:
    resp = MagicMock()
    resp.status_code = status_code
    resp.json.return_value = payload if payload is not None else {}
    resp.text = text or json.dumps(payload or {})
    return resp


@pytest.fixture(autouse=True)
def _clean_weather_state(monkeypatch):
    """Isolate per-turn counters, geocode cache, and API key env vars per test."""
    weather_mod._TURN_CALLS.clear()
    cache_file = weather_mod._cache_path()
    if os.path.exists(cache_file):
        os.remove(cache_file)
    monkeypatch.delenv("GOOGLE_MAPS_API_KEY", raising=False)
    monkeypatch.delenv("GOOGLE_PLACES_API_KEY", raising=False)
    tok = telemetry.TURN_ID.set("test-weather-turn")
    yield
    telemetry.TURN_ID.reset(tok)
    weather_mod._TURN_CALLS.clear()
    if os.path.exists(cache_file):
        os.remove(cache_file)


def test_registered_as_tier2_skill():
    registry.import_all()
    assert "weather" in registry.skill_namespaces()
    assert registry.namespace_of("get_weather") == "weather"
    assert not registry.is_destructive("get_weather")
    # Not bound in core (empty active_skills)
    assert registry.find("get_weather", "user", set()) is None
    assert registry.find("get_weather", "user", {"weather"}) is not None
    assert registry.find("get_weather", "heartbeat", {"weather"}) is not None


def test_validation_errors():
    assert "Unknown mode" in weather_mod.get_weather.invoke(
        {"location": "Tel Aviv", "mode": "radar"}
    )
    assert "Unknown units" in weather_mod.get_weather.invoke(
        {"location": "Tel Aviv", "units": "kelvin"}
    )
    assert "both lat and lng" in weather_mod.get_weather.invoke({"lat": 32.08})
    assert "Provide a location" in weather_mod.get_weather.invoke({})
    assert "out of range" in weather_mod.get_weather.invoke({"lat": 95.0, "lng": 34.8})


def test_missing_api_key():
    out = weather_mod.get_weather.invoke({"location": "Tel Aviv"})
    assert "GOOGLE_MAPS_API_KEY" in out
    assert "GOOGLE_PLACES_API_KEY" in out


def test_api_key_prefers_maps_and_falls_back_to_places(monkeypatch):
    monkeypatch.setenv("GOOGLE_PLACES_API_KEY", "places-key")
    assert weather_mod._api_key() == "places-key"
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "maps-key")
    assert weather_mod._api_key() == "maps-key"


def test_current_weather_geocodes_and_caches(monkeypatch):
    monkeypatch.setenv("GOOGLE_PLACES_API_KEY", "test-key")
    places_calls = []
    weather_calls = []

    def fake_post(url, headers=None, json=None, timeout=None):
        places_calls.append((url, headers, json))
        return _mock_response(
            200,
            {
                "places": [
                    {
                        "displayName": {"text": "Tel Aviv-Yafo"},
                        "formattedAddress": "Tel Aviv-Yafo, Israel",
                        "location": {"latitude": 32.0853, "longitude": 34.7818},
                    }
                ]
            },
        )

    def fake_get(url, headers=None, params=None, timeout=None):
        weather_calls.append((url, headers, params))
        return _mock_response(
            200,
            {
                "currentTime": "2026-11-30T09:00:00.746117573Z",
                "timeZone": {"id": "Asia/Jerusalem"},
                "temperature": {"degrees": 21.4, "unit": "CELSIUS"},
                "feelsLikeTemperature": {"degrees": 20.8, "unit": "CELSIUS"},
                "relativeHumidity": 58,
                "uvIndex": 4,
                "cloudCover": 15,
                "weatherCondition": {"description": {"text": "Mostly sunny"}},
                "wind": {
                    "speed": {"value": 14.0, "unit": "KILOMETERS_PER_HOUR"},
                    "direction": {"cardinal": "NORTHWEST"},
                    "gust": {"value": 22.0, "unit": "KILOMETERS_PER_HOUR"},
                },
                "precipitation": {
                    "probability": {"percent": 10},
                    "qpf": {"quantity": 0.0, "unit": "MILLIMETERS"},
                },
            },
        )

    monkeypatch.setattr(weather_mod.requests, "post", fake_post)
    monkeypatch.setattr(weather_mod.requests, "get", fake_get)

    out = weather_mod.get_weather.invoke({"location": "Tel Aviv", "mode": "current"})
    assert "Tel Aviv-Yafo, Israel" in out
    assert "2026-11-30 11:00 Asia/Jerusalem" in out
    assert "Mostly sunny" in out
    assert "21.4°C (feels like 20.8°C)" in out
    assert "14 km/h NW (gusts 22 km/h)" in out
    assert "Humidity: 58%" in out
    assert "UV index: 4" in out
    assert len(places_calls) == 1
    assert places_calls[0][1]["X-Goog-Api-Key"] == "test-key"
    assert weather_calls[0][0].endswith("/currentConditions:lookup")
    assert weather_calls[0][1]["X-Goog-Api-Key"] == "test-key"
    assert weather_calls[0][2]["unitsSystem"] == "METRIC"

    # Disk cache persisted under DATA_DIR/weather/
    cache_path = os.path.join(config.DATA_DIR, "weather", "geocode_cache.json")
    assert os.path.isfile(cache_path)

    # New turn with different casing/spacing hits disk cache (no second Places POST)
    tok2 = telemetry.TURN_ID.set("test-weather-turn-2")
    try:
        out2 = weather_mod.get_weather.invoke({"location": "  tel   aviv ", "mode": "current"})
        assert "21.4°C" in out2
        assert len(places_calls) == 1
        assert len(weather_calls) == 2
    finally:
        telemetry.TURN_ID.reset(tok2)


def test_direct_coordinates_skip_geocoding(monkeypatch):
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "test-key")
    post_mock = MagicMock()
    monkeypatch.setattr(weather_mod.requests, "post", post_mock)
    monkeypatch.setattr(
        weather_mod.requests,
        "get",
        lambda *a, **kw: _mock_response(
            200,
            {
                "temperature": {"degrees": 16.0, "unit": "CELSIUS"},
                "feelsLikeTemperature": {"degrees": 15.0, "unit": "CELSIUS"},
                "weatherCondition": {"description": {"text": "Clear"}},
            },
        ),
    )

    out = weather_mod.get_weather.invoke({"lat": 38.7223, "lng": -9.1393})
    assert "38.7223, -9.1393" in out
    assert "16.0°C" in out
    post_mock.assert_not_called()


def test_hourly_forecast_and_clamping(monkeypatch):
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "test-key")
    seen_params = {}

    def fake_get(url, headers=None, params=None, timeout=None):
        seen_params.update(params or {})
        return _mock_response(
            200,
            {
                "timeZone": {"id": "Europe/Lisbon"},
                "forecastHours": [
                    {
                        "interval": {"startTime": "2026-11-30T10:00:00Z"},
                        "temperature": {"degrees": 17.5, "unit": "CELSIUS"},
                        "feelsLikeTemperature": {"degrees": 17.0, "unit": "CELSIUS"},
                        "weatherCondition": {"description": {"text": "Partly cloudy"}},
                        "precipitation": {
                            "probability": {"percent": 20},
                            "qpf": {"quantity": 0.4, "unit": "MILLIMETERS"},
                        },
                        "wind": {
                            "speed": {"value": 12.0, "unit": "KILOMETERS_PER_HOUR"},
                            "direction": {"cardinal": "WEST"},
                        },
                    }
                ],
            },
        )

    monkeypatch.setattr(weather_mod.requests, "get", fake_get)
    out = weather_mod.get_weather.invoke(
        {"lat": 38.72, "lng": -9.14, "mode": "hourly", "hours": 99}
    )
    assert seen_params["hours"] == 24
    assert seen_params["pageSize"] == 24
    assert "Hourly forecast" in out
    assert "11-30 10:00" in out
    assert "17.5°C" in out
    assert "rain 20% / 0.4 mm" in out


def test_daily_forecast_imperial_and_clamping(monkeypatch):
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "test-key")
    seen_params = {}

    def fake_get(url, headers=None, params=None, timeout=None):
        seen_params.update(params or {})
        return _mock_response(
            200,
            {
                "timeZone": {"id": "America/New_York"},
                "forecastDays": [
                    {
                        "displayDate": {"year": 2026, "month": 12, "day": 1},
                        "minTemperature": {"degrees": 38.0, "unit": "FAHRENHEIT"},
                        "maxTemperature": {"degrees": 52.0, "unit": "FAHRENHEIT"},
                        "daytimeForecast": {
                            "weatherCondition": {"description": {"text": "Light rain"}},
                            "precipitation": {
                                "probability": {"percent": 70},
                                "qpf": {"quantity": 0.3, "unit": "INCHES"},
                            },
                        },
                        "nighttimeForecast": {
                            "weatherCondition": {"description": {"text": "Cloudy"}},
                        },
                        "sunEvents": {
                            "sunriseTime": "2026-12-01T12:00:00Z",
                            "sunsetTime": "2026-12-01T21:30:00Z",
                        },
                    }
                ],
            },
        )

    monkeypatch.setattr(weather_mod.requests, "get", fake_get)
    out = weather_mod.get_weather.invoke(
        {
            "lat": 40.71,
            "lng": -74.00,
            "location": "New York",
            "mode": "daily",
            "days": 20,
            "units": "imperial",
        }
    )
    assert seen_params["days"] == 10
    assert seen_params["pageSize"] == 10
    assert seen_params["unitsSystem"] == "IMPERIAL"
    assert "2026-12-01  38.0°F–52.0°F" in out
    assert "Day: Light rain (rain 70% / 0.3 in)" in out
    assert "Night: Cloudy" in out
    assert "sun 07:00–16:30" in out


def test_alerts_active_and_empty(monkeypatch):
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "test-key")

    monkeypatch.setattr(
        weather_mod.requests,
        "get",
        lambda *a, **kw: _mock_response(200, {"weatherAlerts": []}),
    )
    out_empty = weather_mod.get_weather.invoke(
        {"lat": 32.08, "lng": 34.78, "location": "Tel Aviv", "mode": "alerts"}
    )
    assert "No active weather alerts for Tel Aviv" in out_empty

    long_desc = "A" * 500
    monkeypatch.setattr(
        weather_mod.requests,
        "get",
        lambda *a, **kw: _mock_response(
            200,
            {
                "timeZone": {"id": "Asia/Jerusalem"},
                "weatherAlerts": [
                    {
                        "alertTitle": {"text": "Flash Flood Warning"},
                        "severity": "SEVERE",
                        "effectiveTime": "2026-11-30T10:00:00Z",
                        "expireTime": "2026-11-30T18:00:00Z",
                        "description": long_desc,
                    }
                ],
            },
        ),
    )
    out = weather_mod.get_weather.invoke(
        {"lat": 31.5, "lng": 35.4, "location": "Dead Sea", "mode": "alerts"}
    )
    assert "Flash Flood Warning" in out
    assert "SEVERE" in out
    assert "2026-11-30 12:00 → 2026-11-30 20:00" in out
    assert "…" in out


def test_per_turn_dedupe_and_cap(monkeypatch):
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "test-key")
    call_count = 0

    def fake_get(*a, **kw):
        nonlocal call_count
        call_count += 1
        return _mock_response(
            200,
            {
                "temperature": {"degrees": 20.0, "unit": "CELSIUS"},
                "feelsLikeTemperature": {"degrees": 20.0, "unit": "CELSIUS"},
                "weatherCondition": {"description": {"text": "Clear"}},
            },
        )

    monkeypatch.setattr(weather_mod.requests, "get", fake_get)

    # Identical call replays from memory without hitting requests.get again
    r1 = weather_mod.get_weather.invoke({"lat": 32.08, "lng": 34.78, "mode": "current"})
    r2 = weather_mod.get_weather.invoke({"lat": 32.08, "lng": 34.78, "mode": "current"})
    assert r1 == r2
    assert call_count == 1

    # Distinct coordinates hit the per-turn cap
    for i in range(1, weather_mod._MAX_CALLS_PER_TURN):
        weather_mod.get_weather.invoke({"lat": 32.08 + i * 0.1, "lng": 34.78, "mode": "current"})
    assert call_count == weather_mod._MAX_CALLS_PER_TURN

    capped = weather_mod.get_weather.invoke({"lat": 35.0, "lng": 35.0, "mode": "current"})
    assert "limit" in capped
    assert call_count == weather_mod._MAX_CALLS_PER_TURN


def test_http_and_network_errors(monkeypatch):
    monkeypatch.setenv("GOOGLE_MAPS_API_KEY", "test-key")

    monkeypatch.setattr(
        weather_mod.requests,
        "get",
        lambda *a, **kw: _mock_response(403, text="API not enabled"),
    )
    out_403 = weather_mod.get_weather.invoke({"lat": 32.08, "lng": 34.78})
    assert "HTTP 403" in out_403
    assert "weather.googleapis.com" in out_403

    monkeypatch.setattr(
        weather_mod.requests,
        "get",
        lambda *a, **kw: (_ for _ in ()).throw(requests.ConnectionError("boom")),
    )
    out_net = weather_mod.get_weather.invoke({"lat": 32.09, "lng": 34.78})
    assert "failed to reach Google" in out_net

    monkeypatch.setattr(
        weather_mod.requests,
        "post",
        lambda *a, **kw: _mock_response(200, {"places": []}),
    )
    out_not_found = weather_mod.get_weather.invoke({"location": "Nowhereville12345"})
    assert "Could not find location" in out_not_found
