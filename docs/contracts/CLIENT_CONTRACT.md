<!-- GENERATED FILE. Run `python hub/scripts/export_contract.py` to refresh;
     `--check` verifies it is current (used in CI). Never hand-edited. -->

# jarvis-app client wire contract (`/v1/*`)

JSON Schema plus the client endpoint list, generated from the `/v1/*` routes
and models under `hub/jarvis_app_backend`. Bot endpoints (`/bot/v1/*`) live in
`docs/contracts/BOT_CONTRACT.md`. The structural hash excludes prose-only
metadata (`description`, `title`, `examples`).

`contract_version`: `ccd5134a8f0eb92f`

## Endpoints

- `DELETE /v1/signals/{kind}` — Clear Signal
- `GET /v1/apps` — Get Apps
- `GET /v1/apps/{ns}/q/{entry_id}` — Query App
- `GET /v1/attachments/{attachment_id}` — Download Attachment
- `GET /v1/commands` — Get Commands
- `GET /v1/events` — Events
- `GET /v1/health` — Health
- `GET /v1/messages` — Get Messages
- `GET /v1/search` — Search
- `POST /v1/actions` — Post Action
- `POST /v1/apps/{ns}/q/{entry_id}` — Query App Post
- `POST /v1/attachments` — Upload Attachment
- `POST /v1/auth/login` — Login
- `POST /v1/auth/logout` — Logout
- `POST /v1/messages` — Send Message
- `POST /v1/push/register` — Register Push
- `PUT /v1/signals/{kind}` — Put Signal
- `WS /v1/live` — client_live_ws

## Models

### ActionRequest

```json
{
  "additionalProperties": false,
  "description": "`POST /v1/actions`'s body \u2014 a tap on a live block. `action_id` names\none of the block's declared affordances, or, for `confirmation`, the\nreserved `\"confirm\"`/`\"cancel\"` (architecture \u00a75).",
  "properties": {
    "action_id": {
      "title": "Action Id",
      "type": "string"
    },
    "message_id": {
      "title": "Message Id",
      "type": "integer"
    },
    "values": {
      "anyOf": [
        {
          "additionalProperties": {
            "anyOf": [
              {
                "type": "string"
              },
              {
                "type": "integer"
              },
              {
                "type": "number"
              },
              {
                "type": "null"
              }
            ]
          },
          "type": "object"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Values"
    }
  },
  "required": [
    "message_id",
    "action_id"
  ],
  "title": "ActionRequest",
  "type": "object"
}
```

### ApiError

```json
{
  "$defs": {
    "ApiErrorBody": {
      "description": "Structured error object nested under `{\"error\": ...}`.",
      "properties": {
        "code": {
          "title": "Code",
          "type": "string"
        },
        "detail": {
          "anyOf": [
            {
              "additionalProperties": true,
              "type": "object"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Detail"
        },
        "message": {
          "title": "Message",
          "type": "string"
        },
        "retry_after_s": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Retry After S"
        }
      },
      "required": [
        "code",
        "message"
      ],
      "title": "ApiErrorBody",
      "type": "object"
    }
  },
  "description": "Uniform envelope returned for non-2xx responses.",
  "properties": {
    "error": {
      "$ref": "#/$defs/ApiErrorBody"
    }
  },
  "required": [
    "error"
  ],
  "title": "ApiError",
  "type": "object"
}
```

### AppEntry

```json
{
  "additionalProperties": false,
  "description": "One callable entry point on a published app.",
  "properties": {
    "id": {
      "pattern": "^[a-z][a-z0-9_]{0,31}$",
      "title": "Id",
      "type": "string"
    },
    "method": {
      "enum": [
        "GET",
        "POST"
      ],
      "title": "Method",
      "type": "string"
    },
    "params": {
      "items": {
        "pattern": "^[a-z][a-z0-9_]{0,31}$",
        "type": "string"
      },
      "title": "Params",
      "type": "array"
    }
  },
  "required": [
    "id",
    "method"
  ],
  "title": "AppEntry",
  "type": "object"
}
```

### AppManifest

```json
{
  "$defs": {
    "AppEntry": {
      "additionalProperties": false,
      "description": "One callable entry point on a published app.",
      "properties": {
        "id": {
          "pattern": "^[a-z][a-z0-9_]{0,31}$",
          "title": "Id",
          "type": "string"
        },
        "method": {
          "enum": [
            "GET",
            "POST"
          ],
          "title": "Method",
          "type": "string"
        },
        "params": {
          "items": {
            "pattern": "^[a-z][a-z0-9_]{0,31}$",
            "type": "string"
          },
          "title": "Params",
          "type": "array"
        }
      },
      "required": [
        "id",
        "method"
      ],
      "title": "AppEntry",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "One mini-app as published by an agent.",
  "properties": {
    "entries": {
      "items": {
        "$ref": "#/$defs/AppEntry"
      },
      "minItems": 1,
      "title": "Entries",
      "type": "array"
    },
    "name": {
      "maxLength": 64,
      "minLength": 1,
      "title": "Name",
      "type": "string"
    },
    "ns": {
      "pattern": "^[a-z][a-z0-9_]{0,31}$",
      "title": "Ns",
      "type": "string"
    }
  },
  "required": [
    "ns",
    "name",
    "entries"
  ],
  "title": "AppManifest",
  "type": "object"
}
```

### Attachment

```json
{
  "additionalProperties": false,
  "description": "One uploaded blob, as it rides `attachments[]` on a `Message` or upload response.",
  "properties": {
    "blur_preview": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Blur Preview"
    },
    "duration_ms": {
      "anyOf": [
        {
          "type": "integer"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Duration Ms"
    },
    "filename": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Filename"
    },
    "height": {
      "anyOf": [
        {
          "type": "integer"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Height"
    },
    "id": {
      "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
      "title": "Id",
      "type": "string"
    },
    "kind": {
      "enum": [
        "image",
        "audio",
        "file"
      ],
      "title": "Kind",
      "type": "string"
    },
    "mime_type": {
      "title": "Mime Type",
      "type": "string"
    },
    "size": {
      "title": "Size",
      "type": "integer"
    },
    "width": {
      "anyOf": [
        {
          "type": "integer"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Width"
    }
  },
  "required": [
    "id",
    "kind",
    "mime_type",
    "size"
  ],
  "title": "Attachment",
  "type": "object"
}
```

### ButtonsBlock

```json
{
  "$defs": {
    "Action": {
      "additionalProperties": false,
      "description": "A tappable option on a card or buttons block.",
      "properties": {
        "action_id": {
          "title": "Action Id",
          "type": "string"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "action_id",
        "label"
      ],
      "title": "Action",
      "type": "object"
    },
    "ButtonsPayload": {
      "additionalProperties": false,
      "properties": {
        "options": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Options",
          "type": "array"
        }
      },
      "required": [
        "options"
      ],
      "title": "ButtonsPayload",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "properties": {
    "kind": {
      "const": "buttons",
      "default": "buttons",
      "title": "Kind",
      "type": "string"
    },
    "payload": {
      "$ref": "#/$defs/ButtonsPayload"
    },
    "state": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "State"
    },
    "summary": {
      "title": "Summary",
      "type": "string"
    }
  },
  "required": [
    "summary",
    "payload"
  ],
  "title": "ButtonsBlock",
  "type": "object"
}
```

### CardBlock

```json
{
  "$defs": {
    "Action": {
      "additionalProperties": false,
      "description": "A tappable option on a card or buttons block.",
      "properties": {
        "action_id": {
          "title": "Action Id",
          "type": "string"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "action_id",
        "label"
      ],
      "title": "Action",
      "type": "object"
    },
    "CardPayload": {
      "additionalProperties": false,
      "properties": {
        "actions": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Actions",
          "type": "array"
        },
        "body": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Body"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "title"
      ],
      "title": "CardPayload",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "properties": {
    "kind": {
      "const": "card",
      "default": "card",
      "title": "Kind",
      "type": "string"
    },
    "payload": {
      "$ref": "#/$defs/CardPayload"
    },
    "state": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "State"
    },
    "summary": {
      "title": "Summary",
      "type": "string"
    }
  },
  "required": [
    "summary",
    "payload"
  ],
  "title": "CardBlock",
  "type": "object"
}
```

### Command

```json
{
  "additionalProperties": false,
  "properties": {
    "description": {
      "title": "Description",
      "type": "string"
    },
    "name": {
      "title": "Name",
      "type": "string"
    }
  },
  "required": [
    "name",
    "description"
  ],
  "title": "Command",
  "type": "object"
}
```

### ConfirmationBlock

```json
{
  "$defs": {
    "ConfirmationPayload": {
      "additionalProperties": false,
      "properties": {
        "body": {
          "title": "Body",
          "type": "string"
        },
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "cancel_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Cancel Label"
        },
        "confirm_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Confirm Label"
        },
        "title": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Title"
        }
      },
      "required": [
        "callback_id",
        "body"
      ],
      "title": "ConfirmationPayload",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "properties": {
    "kind": {
      "const": "confirmation",
      "default": "confirmation",
      "title": "Kind",
      "type": "string"
    },
    "payload": {
      "$ref": "#/$defs/ConfirmationPayload"
    },
    "state": {
      "anyOf": [
        {
          "enum": [
            "confirmed",
            "cancelled",
            "expired"
          ],
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "State"
    },
    "summary": {
      "title": "Summary",
      "type": "string"
    }
  },
  "required": [
    "summary",
    "payload"
  ],
  "title": "ConfirmationBlock",
  "type": "object"
}
```

### DeviceSignal

```json
{
  "$defs": {
    "NextAlarmPayload": {
      "additionalProperties": false,
      "description": "Next scheduled system alarm reported by a device (`next_alarm_at=None` means no alarm set).",
      "properties": {
        "next_alarm_at": {
          "anyOf": [
            {
              "format": "date-time",
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Next Alarm At"
        },
        "timezone": {
          "minLength": 1,
          "title": "Timezone",
          "type": "string"
        }
      },
      "required": [
        "timezone"
      ],
      "title": "NextAlarmPayload",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "Latest stored signal snapshot for one `(device_id, kind)` pair.",
  "properties": {
    "device_id": {
      "title": "Device Id",
      "type": "string"
    },
    "kind": {
      "const": "next_alarm",
      "title": "Kind",
      "type": "string"
    },
    "observed_at": {
      "format": "date-time",
      "title": "Observed At",
      "type": "string"
    },
    "payload": {
      "$ref": "#/$defs/NextAlarmPayload"
    },
    "updated_at": {
      "format": "date-time",
      "title": "Updated At",
      "type": "string"
    }
  },
  "required": [
    "device_id",
    "kind",
    "payload",
    "observed_at",
    "updated_at"
  ],
  "title": "DeviceSignal",
  "type": "object"
}
```

### FormBlock

```json
{
  "$defs": {
    "FormPayload": {
      "additionalProperties": false,
      "properties": {
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "rows": {
          "items": {
            "$ref": "#/$defs/FormRow"
          },
          "title": "Rows",
          "type": "array"
        },
        "submit_label": {
          "default": "Submit",
          "title": "Submit Label",
          "type": "string"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "callback_id",
        "title",
        "rows"
      ],
      "title": "FormPayload",
      "type": "object"
    },
    "FormRow": {
      "additionalProperties": false,
      "properties": {
        "fields": {
          "items": {
            "discriminator": {
              "mapping": {
                "number": "#/$defs/NumberField",
                "text": "#/$defs/TextField"
              },
              "propertyName": "type"
            },
            "oneOf": [
              {
                "$ref": "#/$defs/TextField"
              },
              {
                "$ref": "#/$defs/NumberField"
              }
            ]
          },
          "minItems": 1,
          "title": "Fields",
          "type": "array"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "label",
        "fields"
      ],
      "title": "FormRow",
      "type": "object"
    },
    "NumberField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "number"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "number",
          "default": "number",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "NumberField",
      "type": "object"
    },
    "TextField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "text",
          "default": "text",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "TextField",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "properties": {
    "kind": {
      "const": "form",
      "default": "form",
      "title": "Kind",
      "type": "string"
    },
    "payload": {
      "$ref": "#/$defs/FormPayload"
    },
    "state": {
      "anyOf": [
        {
          "enum": [
            "logged",
            "expired"
          ],
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "State"
    },
    "summary": {
      "title": "Summary",
      "type": "string"
    },
    "values": {
      "anyOf": [
        {
          "additionalProperties": {
            "anyOf": [
              {
                "type": "string"
              },
              {
                "type": "integer"
              },
              {
                "type": "number"
              },
              {
                "type": "null"
              }
            ]
          },
          "type": "object"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Values"
    }
  },
  "required": [
    "summary",
    "payload"
  ],
  "title": "FormBlock",
  "type": "object"
}
```

### HealthResponse

```json
{
  "properties": {
    "bot_contract_version": {
      "title": "Bot Contract Version",
      "type": "string"
    },
    "contract_version": {
      "title": "Contract Version",
      "type": "string"
    },
    "history_epoch": {
      "title": "History Epoch",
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
    "contract_version",
    "bot_contract_version",
    "history_epoch"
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

### Message

```json
{
  "$defs": {
    "Action": {
      "additionalProperties": false,
      "description": "A tappable option on a card or buttons block.",
      "properties": {
        "action_id": {
          "title": "Action Id",
          "type": "string"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "action_id",
        "label"
      ],
      "title": "Action",
      "type": "object"
    },
    "Attachment": {
      "additionalProperties": false,
      "description": "One uploaded blob, as it rides `attachments[]` on a `Message` or upload response.",
      "properties": {
        "blur_preview": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Blur Preview"
        },
        "duration_ms": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Duration Ms"
        },
        "filename": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Filename"
        },
        "height": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Height"
        },
        "id": {
          "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
          "title": "Id",
          "type": "string"
        },
        "kind": {
          "enum": [
            "image",
            "audio",
            "file"
          ],
          "title": "Kind",
          "type": "string"
        },
        "mime_type": {
          "title": "Mime Type",
          "type": "string"
        },
        "size": {
          "title": "Size",
          "type": "integer"
        },
        "width": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Width"
        }
      },
      "required": [
        "id",
        "kind",
        "mime_type",
        "size"
      ],
      "title": "Attachment",
      "type": "object"
    },
    "ButtonsBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "buttons",
          "default": "buttons",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/ButtonsPayload"
        },
        "state": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "ButtonsBlock",
      "type": "object"
    },
    "ButtonsPayload": {
      "additionalProperties": false,
      "properties": {
        "options": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Options",
          "type": "array"
        }
      },
      "required": [
        "options"
      ],
      "title": "ButtonsPayload",
      "type": "object"
    },
    "CardBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "card",
          "default": "card",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/CardPayload"
        },
        "state": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "CardBlock",
      "type": "object"
    },
    "CardPayload": {
      "additionalProperties": false,
      "properties": {
        "actions": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Actions",
          "type": "array"
        },
        "body": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Body"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "title"
      ],
      "title": "CardPayload",
      "type": "object"
    },
    "ConfirmationBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "confirmation",
          "default": "confirmation",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/ConfirmationPayload"
        },
        "state": {
          "anyOf": [
            {
              "enum": [
                "confirmed",
                "cancelled",
                "expired"
              ],
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "ConfirmationBlock",
      "type": "object"
    },
    "ConfirmationPayload": {
      "additionalProperties": false,
      "properties": {
        "body": {
          "title": "Body",
          "type": "string"
        },
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "cancel_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Cancel Label"
        },
        "confirm_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Confirm Label"
        },
        "title": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Title"
        }
      },
      "required": [
        "callback_id",
        "body"
      ],
      "title": "ConfirmationPayload",
      "type": "object"
    },
    "FormBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "form",
          "default": "form",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/FormPayload"
        },
        "state": {
          "anyOf": [
            {
              "enum": [
                "logged",
                "expired"
              ],
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        },
        "values": {
          "anyOf": [
            {
              "additionalProperties": {
                "anyOf": [
                  {
                    "type": "string"
                  },
                  {
                    "type": "integer"
                  },
                  {
                    "type": "number"
                  },
                  {
                    "type": "null"
                  }
                ]
              },
              "type": "object"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Values"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "FormBlock",
      "type": "object"
    },
    "FormPayload": {
      "additionalProperties": false,
      "properties": {
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "rows": {
          "items": {
            "$ref": "#/$defs/FormRow"
          },
          "title": "Rows",
          "type": "array"
        },
        "submit_label": {
          "default": "Submit",
          "title": "Submit Label",
          "type": "string"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "callback_id",
        "title",
        "rows"
      ],
      "title": "FormPayload",
      "type": "object"
    },
    "FormRow": {
      "additionalProperties": false,
      "properties": {
        "fields": {
          "items": {
            "discriminator": {
              "mapping": {
                "number": "#/$defs/NumberField",
                "text": "#/$defs/TextField"
              },
              "propertyName": "type"
            },
            "oneOf": [
              {
                "$ref": "#/$defs/TextField"
              },
              {
                "$ref": "#/$defs/NumberField"
              }
            ]
          },
          "minItems": 1,
          "title": "Fields",
          "type": "array"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "label",
        "fields"
      ],
      "title": "FormRow",
      "type": "object"
    },
    "MessageMeta": {
      "additionalProperties": false,
      "description": "Message metadata; `reply_to` is omitted when absent.",
      "properties": {
        "reply_to": {
          "anyOf": [
            {
              "$ref": "#/$defs/ReplyQuote"
            },
            {
              "type": "null"
            }
          ],
          "default": null
        },
        "source": {
          "enum": [
            "user",
            "agent",
            "heartbeat",
            "reminder",
            "notifier",
            "live"
          ],
          "title": "Source",
          "type": "string"
        }
      },
      "required": [
        "source"
      ],
      "title": "MessageMeta",
      "type": "object"
    },
    "NumberField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "number"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "number",
          "default": "number",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "NumberField",
      "type": "object"
    },
    "ReplyQuote": {
      "additionalProperties": false,
      "description": "Frozen snapshot of the message a reply answers.",
      "properties": {
        "excerpt": {
          "minLength": 1,
          "title": "Excerpt",
          "type": "string"
        },
        "id": {
          "title": "Id",
          "type": "integer"
        },
        "role": {
          "enum": [
            "user",
            "assistant"
          ],
          "title": "Role",
          "type": "string"
        },
        "thumbnail": {
          "anyOf": [
            {
              "$ref": "#/$defs/ReplyThumbnail"
            },
            {
              "type": "null"
            }
          ],
          "default": null
        }
      },
      "required": [
        "id",
        "role",
        "excerpt"
      ],
      "title": "ReplyQuote",
      "type": "object"
    },
    "ReplyThumbnail": {
      "additionalProperties": false,
      "description": "Picture thumbnail drawn on a reply quote.",
      "properties": {
        "attachment_id": {
          "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
          "title": "Attachment Id",
          "type": "string"
        },
        "blur_preview": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Blur Preview"
        },
        "kind": {
          "enum": [
            "image",
            "video"
          ],
          "title": "Kind",
          "type": "string"
        }
      },
      "required": [
        "attachment_id",
        "kind"
      ],
      "title": "ReplyThumbnail",
      "type": "object"
    },
    "TextField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "text",
          "default": "text",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "TextField",
      "type": "object"
    }
  },
  "description": "Persistent message unit; `id` is the monotonic sync cursor.",
  "properties": {
    "attachments": {
      "items": {
        "$ref": "#/$defs/Attachment"
      },
      "title": "Attachments",
      "type": "array"
    },
    "blocks": {
      "anyOf": [
        {
          "items": {
            "discriminator": {
              "mapping": {
                "buttons": "#/$defs/ButtonsBlock",
                "card": "#/$defs/CardBlock",
                "confirmation": "#/$defs/ConfirmationBlock",
                "form": "#/$defs/FormBlock"
              },
              "propertyName": "kind"
            },
            "oneOf": [
              {
                "$ref": "#/$defs/CardBlock"
              },
              {
                "$ref": "#/$defs/FormBlock"
              },
              {
                "$ref": "#/$defs/ButtonsBlock"
              },
              {
                "$ref": "#/$defs/ConfirmationBlock"
              }
            ]
          },
          "type": "array"
        },
        {
          "type": "null"
        }
      ],
      "title": "Blocks"
    },
    "client_msg_id": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "title": "Client Msg Id"
    },
    "client_ts": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "title": "Client Ts"
    },
    "created_at": {
      "title": "Created At",
      "type": "string"
    },
    "delivered_at": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "title": "Delivered At"
    },
    "id": {
      "title": "Id",
      "type": "integer"
    },
    "meta": {
      "$ref": "#/$defs/MessageMeta"
    },
    "role": {
      "enum": [
        "user",
        "assistant"
      ],
      "title": "Role",
      "type": "string"
    },
    "text": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "title": "Text"
    },
    "updated_at": {
      "title": "Updated At",
      "type": "string"
    }
  },
  "required": [
    "id",
    "client_msg_id",
    "role",
    "text",
    "blocks",
    "attachments",
    "meta",
    "client_ts",
    "delivered_at",
    "created_at",
    "updated_at"
  ],
  "title": "Message",
  "type": "object"
}
```

### MessageMeta

```json
{
  "$defs": {
    "ReplyQuote": {
      "additionalProperties": false,
      "description": "Frozen snapshot of the message a reply answers.",
      "properties": {
        "excerpt": {
          "minLength": 1,
          "title": "Excerpt",
          "type": "string"
        },
        "id": {
          "title": "Id",
          "type": "integer"
        },
        "role": {
          "enum": [
            "user",
            "assistant"
          ],
          "title": "Role",
          "type": "string"
        },
        "thumbnail": {
          "anyOf": [
            {
              "$ref": "#/$defs/ReplyThumbnail"
            },
            {
              "type": "null"
            }
          ],
          "default": null
        }
      },
      "required": [
        "id",
        "role",
        "excerpt"
      ],
      "title": "ReplyQuote",
      "type": "object"
    },
    "ReplyThumbnail": {
      "additionalProperties": false,
      "description": "Picture thumbnail drawn on a reply quote.",
      "properties": {
        "attachment_id": {
          "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
          "title": "Attachment Id",
          "type": "string"
        },
        "blur_preview": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Blur Preview"
        },
        "kind": {
          "enum": [
            "image",
            "video"
          ],
          "title": "Kind",
          "type": "string"
        }
      },
      "required": [
        "attachment_id",
        "kind"
      ],
      "title": "ReplyThumbnail",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "Message metadata; `reply_to` is omitted when absent.",
  "properties": {
    "reply_to": {
      "anyOf": [
        {
          "$ref": "#/$defs/ReplyQuote"
        },
        {
          "type": "null"
        }
      ],
      "default": null
    },
    "source": {
      "enum": [
        "user",
        "agent",
        "heartbeat",
        "reminder",
        "notifier",
        "live"
      ],
      "title": "Source",
      "type": "string"
    }
  },
  "required": [
    "source"
  ],
  "title": "MessageMeta",
  "type": "object"
}
```

### MessagesPage

```json
{
  "$defs": {
    "Action": {
      "additionalProperties": false,
      "description": "A tappable option on a card or buttons block.",
      "properties": {
        "action_id": {
          "title": "Action Id",
          "type": "string"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "action_id",
        "label"
      ],
      "title": "Action",
      "type": "object"
    },
    "Attachment": {
      "additionalProperties": false,
      "description": "One uploaded blob, as it rides `attachments[]` on a `Message` or upload response.",
      "properties": {
        "blur_preview": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Blur Preview"
        },
        "duration_ms": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Duration Ms"
        },
        "filename": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Filename"
        },
        "height": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Height"
        },
        "id": {
          "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
          "title": "Id",
          "type": "string"
        },
        "kind": {
          "enum": [
            "image",
            "audio",
            "file"
          ],
          "title": "Kind",
          "type": "string"
        },
        "mime_type": {
          "title": "Mime Type",
          "type": "string"
        },
        "size": {
          "title": "Size",
          "type": "integer"
        },
        "width": {
          "anyOf": [
            {
              "type": "integer"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Width"
        }
      },
      "required": [
        "id",
        "kind",
        "mime_type",
        "size"
      ],
      "title": "Attachment",
      "type": "object"
    },
    "ButtonsBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "buttons",
          "default": "buttons",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/ButtonsPayload"
        },
        "state": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "ButtonsBlock",
      "type": "object"
    },
    "ButtonsPayload": {
      "additionalProperties": false,
      "properties": {
        "options": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Options",
          "type": "array"
        }
      },
      "required": [
        "options"
      ],
      "title": "ButtonsPayload",
      "type": "object"
    },
    "CardBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "card",
          "default": "card",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/CardPayload"
        },
        "state": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "CardBlock",
      "type": "object"
    },
    "CardPayload": {
      "additionalProperties": false,
      "properties": {
        "actions": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Actions",
          "type": "array"
        },
        "body": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Body"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "title"
      ],
      "title": "CardPayload",
      "type": "object"
    },
    "ConfirmationBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "confirmation",
          "default": "confirmation",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/ConfirmationPayload"
        },
        "state": {
          "anyOf": [
            {
              "enum": [
                "confirmed",
                "cancelled",
                "expired"
              ],
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "ConfirmationBlock",
      "type": "object"
    },
    "ConfirmationPayload": {
      "additionalProperties": false,
      "properties": {
        "body": {
          "title": "Body",
          "type": "string"
        },
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "cancel_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Cancel Label"
        },
        "confirm_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Confirm Label"
        },
        "title": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Title"
        }
      },
      "required": [
        "callback_id",
        "body"
      ],
      "title": "ConfirmationPayload",
      "type": "object"
    },
    "FormBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "form",
          "default": "form",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/FormPayload"
        },
        "state": {
          "anyOf": [
            {
              "enum": [
                "logged",
                "expired"
              ],
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        },
        "values": {
          "anyOf": [
            {
              "additionalProperties": {
                "anyOf": [
                  {
                    "type": "string"
                  },
                  {
                    "type": "integer"
                  },
                  {
                    "type": "number"
                  },
                  {
                    "type": "null"
                  }
                ]
              },
              "type": "object"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Values"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "FormBlock",
      "type": "object"
    },
    "FormPayload": {
      "additionalProperties": false,
      "properties": {
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "rows": {
          "items": {
            "$ref": "#/$defs/FormRow"
          },
          "title": "Rows",
          "type": "array"
        },
        "submit_label": {
          "default": "Submit",
          "title": "Submit Label",
          "type": "string"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "callback_id",
        "title",
        "rows"
      ],
      "title": "FormPayload",
      "type": "object"
    },
    "FormRow": {
      "additionalProperties": false,
      "properties": {
        "fields": {
          "items": {
            "discriminator": {
              "mapping": {
                "number": "#/$defs/NumberField",
                "text": "#/$defs/TextField"
              },
              "propertyName": "type"
            },
            "oneOf": [
              {
                "$ref": "#/$defs/TextField"
              },
              {
                "$ref": "#/$defs/NumberField"
              }
            ]
          },
          "minItems": 1,
          "title": "Fields",
          "type": "array"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "label",
        "fields"
      ],
      "title": "FormRow",
      "type": "object"
    },
    "Message": {
      "description": "Persistent message unit; `id` is the monotonic sync cursor.",
      "properties": {
        "attachments": {
          "items": {
            "$ref": "#/$defs/Attachment"
          },
          "title": "Attachments",
          "type": "array"
        },
        "blocks": {
          "anyOf": [
            {
              "items": {
                "discriminator": {
                  "mapping": {
                    "buttons": "#/$defs/ButtonsBlock",
                    "card": "#/$defs/CardBlock",
                    "confirmation": "#/$defs/ConfirmationBlock",
                    "form": "#/$defs/FormBlock"
                  },
                  "propertyName": "kind"
                },
                "oneOf": [
                  {
                    "$ref": "#/$defs/CardBlock"
                  },
                  {
                    "$ref": "#/$defs/FormBlock"
                  },
                  {
                    "$ref": "#/$defs/ButtonsBlock"
                  },
                  {
                    "$ref": "#/$defs/ConfirmationBlock"
                  }
                ]
              },
              "type": "array"
            },
            {
              "type": "null"
            }
          ],
          "title": "Blocks"
        },
        "client_msg_id": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "title": "Client Msg Id"
        },
        "client_ts": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "title": "Client Ts"
        },
        "created_at": {
          "title": "Created At",
          "type": "string"
        },
        "delivered_at": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "title": "Delivered At"
        },
        "id": {
          "title": "Id",
          "type": "integer"
        },
        "meta": {
          "$ref": "#/$defs/MessageMeta"
        },
        "role": {
          "enum": [
            "user",
            "assistant"
          ],
          "title": "Role",
          "type": "string"
        },
        "text": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "title": "Text"
        },
        "updated_at": {
          "title": "Updated At",
          "type": "string"
        }
      },
      "required": [
        "id",
        "client_msg_id",
        "role",
        "text",
        "blocks",
        "attachments",
        "meta",
        "client_ts",
        "delivered_at",
        "created_at",
        "updated_at"
      ],
      "title": "Message",
      "type": "object"
    },
    "MessageMeta": {
      "additionalProperties": false,
      "description": "Message metadata; `reply_to` is omitted when absent.",
      "properties": {
        "reply_to": {
          "anyOf": [
            {
              "$ref": "#/$defs/ReplyQuote"
            },
            {
              "type": "null"
            }
          ],
          "default": null
        },
        "source": {
          "enum": [
            "user",
            "agent",
            "heartbeat",
            "reminder",
            "notifier",
            "live"
          ],
          "title": "Source",
          "type": "string"
        }
      },
      "required": [
        "source"
      ],
      "title": "MessageMeta",
      "type": "object"
    },
    "NumberField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "number"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "number",
          "default": "number",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "NumberField",
      "type": "object"
    },
    "ReplyQuote": {
      "additionalProperties": false,
      "description": "Frozen snapshot of the message a reply answers.",
      "properties": {
        "excerpt": {
          "minLength": 1,
          "title": "Excerpt",
          "type": "string"
        },
        "id": {
          "title": "Id",
          "type": "integer"
        },
        "role": {
          "enum": [
            "user",
            "assistant"
          ],
          "title": "Role",
          "type": "string"
        },
        "thumbnail": {
          "anyOf": [
            {
              "$ref": "#/$defs/ReplyThumbnail"
            },
            {
              "type": "null"
            }
          ],
          "default": null
        }
      },
      "required": [
        "id",
        "role",
        "excerpt"
      ],
      "title": "ReplyQuote",
      "type": "object"
    },
    "ReplyThumbnail": {
      "additionalProperties": false,
      "description": "Picture thumbnail drawn on a reply quote.",
      "properties": {
        "attachment_id": {
          "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
          "title": "Attachment Id",
          "type": "string"
        },
        "blur_preview": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Blur Preview"
        },
        "kind": {
          "enum": [
            "image",
            "video"
          ],
          "title": "Kind",
          "type": "string"
        }
      },
      "required": [
        "attachment_id",
        "kind"
      ],
      "title": "ReplyThumbnail",
      "type": "object"
    },
    "TextField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "text",
          "default": "text",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "TextField",
      "type": "object"
    }
  },
  "description": "`GET /v1/messages`'s response shape. Cursors are plain integers \u2014 the\nmessage `id` itself \u2014 so there is no separate anchor id to carry\nalongside the page; a caller pages on from `items[0].id` /\n`items[-1].id` directly.",
  "properties": {
    "has_more": {
      "title": "Has More",
      "type": "boolean"
    },
    "items": {
      "items": {
        "$ref": "#/$defs/Message"
      },
      "title": "Items",
      "type": "array"
    }
  },
  "required": [
    "items",
    "has_more"
  ],
  "title": "MessagesPage",
  "type": "object"
}
```

### NextAlarmPayload

```json
{
  "additionalProperties": false,
  "description": "Next scheduled system alarm reported by a device (`next_alarm_at=None` means no alarm set).",
  "properties": {
    "next_alarm_at": {
      "anyOf": [
        {
          "format": "date-time",
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Next Alarm At"
    },
    "timezone": {
      "minLength": 1,
      "title": "Timezone",
      "type": "string"
    }
  },
  "required": [
    "timezone"
  ],
  "title": "NextAlarmPayload",
  "type": "object"
}
```

### PushRegisterRequest

```json
{
  "additionalProperties": false,
  "description": "`POST /v1/push/register`'s body. The device is never named on the\nwire \u2014 it comes from the caller's own bearer token, so a device may only\nregister itself.",
  "properties": {
    "platform": {
      "const": "android",
      "title": "Platform",
      "type": "string"
    },
    "token_or_topic": {
      "title": "Token Or Topic",
      "type": "string"
    }
  },
  "required": [
    "platform",
    "token_or_topic"
  ],
  "title": "PushRegisterRequest",
  "type": "object"
}
```

### PutSignalRequest

```json
{
  "$defs": {
    "NextAlarmPayload": {
      "additionalProperties": false,
      "description": "Next scheduled system alarm reported by a device (`next_alarm_at=None` means no alarm set).",
      "properties": {
        "next_alarm_at": {
          "anyOf": [
            {
              "format": "date-time",
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Next Alarm At"
        },
        "timezone": {
          "minLength": 1,
          "title": "Timezone",
          "type": "string"
        }
      },
      "required": [
        "timezone"
      ],
      "title": "NextAlarmPayload",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "Body of `PUT /v1/signals/{kind}`. The device comes from the bearer token.",
  "properties": {
    "observed_at": {
      "format": "date-time",
      "title": "Observed At",
      "type": "string"
    },
    "payload": {
      "$ref": "#/$defs/NextAlarmPayload"
    }
  },
  "required": [
    "payload",
    "observed_at"
  ],
  "title": "PutSignalRequest",
  "type": "object"
}
```

### ReplyQuote

```json
{
  "$defs": {
    "ReplyThumbnail": {
      "additionalProperties": false,
      "description": "Picture thumbnail drawn on a reply quote.",
      "properties": {
        "attachment_id": {
          "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
          "title": "Attachment Id",
          "type": "string"
        },
        "blur_preview": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Blur Preview"
        },
        "kind": {
          "enum": [
            "image",
            "video"
          ],
          "title": "Kind",
          "type": "string"
        }
      },
      "required": [
        "attachment_id",
        "kind"
      ],
      "title": "ReplyThumbnail",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "Frozen snapshot of the message a reply answers.",
  "properties": {
    "excerpt": {
      "minLength": 1,
      "title": "Excerpt",
      "type": "string"
    },
    "id": {
      "title": "Id",
      "type": "integer"
    },
    "role": {
      "enum": [
        "user",
        "assistant"
      ],
      "title": "Role",
      "type": "string"
    },
    "thumbnail": {
      "anyOf": [
        {
          "$ref": "#/$defs/ReplyThumbnail"
        },
        {
          "type": "null"
        }
      ],
      "default": null
    }
  },
  "required": [
    "id",
    "role",
    "excerpt"
  ],
  "title": "ReplyQuote",
  "type": "object"
}
```

### ReplyThumbnail

```json
{
  "additionalProperties": false,
  "description": "Picture thumbnail drawn on a reply quote.",
  "properties": {
    "attachment_id": {
      "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
      "title": "Attachment Id",
      "type": "string"
    },
    "blur_preview": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Blur Preview"
    },
    "kind": {
      "enum": [
        "image",
        "video"
      ],
      "title": "Kind",
      "type": "string"
    }
  },
  "required": [
    "attachment_id",
    "kind"
  ],
  "title": "ReplyThumbnail",
  "type": "object"
}
```

### SendMessageRequest

```json
{
  "$defs": {
    "Action": {
      "additionalProperties": false,
      "description": "A tappable option on a card or buttons block.",
      "properties": {
        "action_id": {
          "title": "Action Id",
          "type": "string"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "action_id",
        "label"
      ],
      "title": "Action",
      "type": "object"
    },
    "ButtonsBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "buttons",
          "default": "buttons",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/ButtonsPayload"
        },
        "state": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "ButtonsBlock",
      "type": "object"
    },
    "ButtonsPayload": {
      "additionalProperties": false,
      "properties": {
        "options": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Options",
          "type": "array"
        }
      },
      "required": [
        "options"
      ],
      "title": "ButtonsPayload",
      "type": "object"
    },
    "CardBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "card",
          "default": "card",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/CardPayload"
        },
        "state": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "CardBlock",
      "type": "object"
    },
    "CardPayload": {
      "additionalProperties": false,
      "properties": {
        "actions": {
          "items": {
            "$ref": "#/$defs/Action"
          },
          "title": "Actions",
          "type": "array"
        },
        "body": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Body"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "title"
      ],
      "title": "CardPayload",
      "type": "object"
    },
    "ConfirmationBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "confirmation",
          "default": "confirmation",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/ConfirmationPayload"
        },
        "state": {
          "anyOf": [
            {
              "enum": [
                "confirmed",
                "cancelled",
                "expired"
              ],
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "ConfirmationBlock",
      "type": "object"
    },
    "ConfirmationPayload": {
      "additionalProperties": false,
      "properties": {
        "body": {
          "title": "Body",
          "type": "string"
        },
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "cancel_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Cancel Label"
        },
        "confirm_label": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Confirm Label"
        },
        "title": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Title"
        }
      },
      "required": [
        "callback_id",
        "body"
      ],
      "title": "ConfirmationPayload",
      "type": "object"
    },
    "FormBlock": {
      "additionalProperties": false,
      "properties": {
        "kind": {
          "const": "form",
          "default": "form",
          "title": "Kind",
          "type": "string"
        },
        "payload": {
          "$ref": "#/$defs/FormPayload"
        },
        "state": {
          "anyOf": [
            {
              "enum": [
                "logged",
                "expired"
              ],
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "State"
        },
        "summary": {
          "title": "Summary",
          "type": "string"
        },
        "values": {
          "anyOf": [
            {
              "additionalProperties": {
                "anyOf": [
                  {
                    "type": "string"
                  },
                  {
                    "type": "integer"
                  },
                  {
                    "type": "number"
                  },
                  {
                    "type": "null"
                  }
                ]
              },
              "type": "object"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Values"
        }
      },
      "required": [
        "summary",
        "payload"
      ],
      "title": "FormBlock",
      "type": "object"
    },
    "FormPayload": {
      "additionalProperties": false,
      "properties": {
        "callback_id": {
          "title": "Callback Id",
          "type": "string"
        },
        "rows": {
          "items": {
            "$ref": "#/$defs/FormRow"
          },
          "title": "Rows",
          "type": "array"
        },
        "submit_label": {
          "default": "Submit",
          "title": "Submit Label",
          "type": "string"
        },
        "subtitle": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Subtitle"
        },
        "title": {
          "title": "Title",
          "type": "string"
        }
      },
      "required": [
        "callback_id",
        "title",
        "rows"
      ],
      "title": "FormPayload",
      "type": "object"
    },
    "FormRow": {
      "additionalProperties": false,
      "properties": {
        "fields": {
          "items": {
            "discriminator": {
              "mapping": {
                "number": "#/$defs/NumberField",
                "text": "#/$defs/TextField"
              },
              "propertyName": "type"
            },
            "oneOf": [
              {
                "$ref": "#/$defs/TextField"
              },
              {
                "$ref": "#/$defs/NumberField"
              }
            ]
          },
          "minItems": 1,
          "title": "Fields",
          "type": "array"
        },
        "label": {
          "title": "Label",
          "type": "string"
        }
      },
      "required": [
        "label",
        "fields"
      ],
      "title": "FormRow",
      "type": "object"
    },
    "NumberField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "number"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "number",
          "default": "number",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "NumberField",
      "type": "object"
    },
    "TextField": {
      "additionalProperties": false,
      "properties": {
        "default": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Default"
        },
        "field_id": {
          "title": "Field Id",
          "type": "string"
        },
        "type": {
          "const": "text",
          "default": "text",
          "title": "Type",
          "type": "string"
        },
        "unit": {
          "anyOf": [
            {
              "type": "string"
            },
            {
              "type": "null"
            }
          ],
          "default": null,
          "title": "Unit"
        }
      },
      "required": [
        "field_id"
      ],
      "title": "TextField",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "`POST /v1/messages`'s body. `client_msg_id` is the idempotency key \u2014\na replay returns the row it already produced rather than a new one.\n\n`blocks` carries at most one entry \u2014 every kind is interactive\n(architecture \u00a75), and `{message_id, action_id}` is only an unambiguous\naddress for a tap when a message carries at most one block. A second\nblock goes out as a second message.",
  "properties": {
    "attachment_ids": {
      "items": {
        "pattern": "^att_[0-9A-HJKMNP-TV-Z]{26}$",
        "type": "string"
      },
      "title": "Attachment Ids",
      "type": "array"
    },
    "blocks": {
      "anyOf": [
        {
          "items": {
            "discriminator": {
              "mapping": {
                "buttons": "#/$defs/ButtonsBlock",
                "card": "#/$defs/CardBlock",
                "confirmation": "#/$defs/ConfirmationBlock",
                "form": "#/$defs/FormBlock"
              },
              "propertyName": "kind"
            },
            "oneOf": [
              {
                "$ref": "#/$defs/CardBlock"
              },
              {
                "$ref": "#/$defs/FormBlock"
              },
              {
                "$ref": "#/$defs/ButtonsBlock"
              },
              {
                "$ref": "#/$defs/ConfirmationBlock"
              }
            ]
          },
          "type": "array"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Blocks"
    },
    "client_msg_id": {
      "pattern": "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
      "title": "Client Msg Id",
      "type": "string"
    },
    "client_ts": {
      "title": "Client Ts",
      "type": "string"
    },
    "reply_to": {
      "anyOf": [
        {
          "type": "integer"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Reply To"
    },
    "text": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Text"
    }
  },
  "required": [
    "client_msg_id",
    "client_ts"
  ],
  "title": "SendMessageRequest",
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

