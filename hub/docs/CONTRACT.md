<!-- GENERATED FILE. Run `python scripts/export_contract.py` to refresh;
     `--check` verifies it is current (used in CI). Never hand-edited. -->

# jarvis-app wire contract

JSON Schema plus the endpoint list, generated from the Pydantic models and
the mounted routes under `backend/jarvis_app_backend`.

`contract_version`: `8100a3ba33ddba8c`

## Endpoints

- `GET /v1/health` — Health
- `POST /v1/auth/login` — Login
- `POST /v1/auth/logout` — Logout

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

### LoginRequest

```json
{
  "additionalProperties": false,
  "properties": {
    "device_name": {
      "title": "Device Name",
      "type": "string"
    },
    "password": {
      "title": "Password",
      "type": "string"
    },
    "username": {
      "title": "Username",
      "type": "string"
    }
  },
  "required": [
    "username",
    "password",
    "device_name"
  ],
  "title": "LoginRequest",
  "type": "object"
}
```

### LoginResponse

```json
{
  "$defs": {
    "UserInfo": {
      "properties": {
        "display_name": {
          "title": "Display Name",
          "type": "string"
        },
        "user_id": {
          "title": "User Id",
          "type": "string"
        }
      },
      "required": [
        "user_id",
        "display_name"
      ],
      "title": "UserInfo",
      "type": "object"
    }
  },
  "properties": {
    "device_id": {
      "pattern": "^d_[0-9A-HJKMNP-TV-Z]{26}$",
      "title": "Device Id",
      "type": "string"
    },
    "device_token": {
      "title": "Device Token",
      "type": "string"
    },
    "user": {
      "$ref": "#/$defs/UserInfo"
    }
  },
  "required": [
    "device_id",
    "device_token",
    "user"
  ],
  "title": "LoginResponse",
  "type": "object"
}
```

### UserInfo

```json
{
  "properties": {
    "display_name": {
      "title": "Display Name",
      "type": "string"
    },
    "user_id": {
      "title": "User Id",
      "type": "string"
    }
  },
  "required": [
    "user_id",
    "display_name"
  ],
  "title": "UserInfo",
  "type": "object"
}
```

