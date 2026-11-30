---
name: weather
description: current weather conditions, hourly and daily forecasts, and severe weather alerts
---
- When the owner asks about the weather without naming a place, pass their home city from `USER.md` (or their current trip city if away).
- Pick the narrowest mode that answers the question: `current` for right now, `hourly` for the next few hours, `daily` for multi-day planning, and `alerts` for severe weather warnings.
- Never invent temperatures, rain chances, or forecasts if `get_weather` fails — report the error plainly.
