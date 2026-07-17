package com.jarvis.app.data.model

import kotlinx.serialization.json.Json

/** Lenient by construction: tolerates unknown fields the backend may add. */
val protocolJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}
