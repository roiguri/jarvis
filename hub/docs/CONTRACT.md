<!-- GENERATED FILE. Run `python scripts/export_contract.py` to refresh;
     `--check` verifies it is current (used in CI). Never hand-edited. -->

# jarvis-app wire contract

JSON Schema plus the endpoint list, generated from the Pydantic models and
the mounted routes under `backend/jarvis_app_backend`.

`contract_version`: `b7106201c993ce94`

## Endpoints

- `GET /v1/health` — Health

## Models

### HealthResponse

```json
{
  "properties": {
    "contract_version": {
      "title": "Contract Version",
      "type": "string"
    },
    "service": {
      "const": "jarvis-app-hub",
      "title": "Service",
      "type": "string"
    }
  },
  "required": [
    "service",
    "contract_version"
  ],
  "title": "HealthResponse",
  "type": "object"
}
```

