<!-- GENERATED FILE. Run `python packages/bot-contract/scripts/export_bot_contract.py` to refresh;
     `--check` verifies it is current (used in CI). Never hand-edited. -->

# Jarvis Bot API Wire Contract (`/bot/v1/*`)

Agent-facing HTTP JSON contract shared by `hub/` and `agent/` via `packages/bot-contract`.
The structural hash excludes prose-only schema metadata (`description`, `title`, `examples`).

`bot_contract_version`: `1066e1ca91da090d`

## Endpoints

- `GET /bot/v1/attachments/{attachment_id}`
- `GET /bot/v1/signals`
- `GET /bot/v1/updates`
- `PATCH /bot/v1/messages/{message_id}`
- `POST /bot/v1/apps`
- `POST /bot/v1/apps/{query_id}/results`
- `POST /bot/v1/attachments`
- `POST /bot/v1/commands`
- `POST /bot/v1/events`
- `POST /bot/v1/messages`
- `WS /bot/v1/live/{session_id}`

## Models

### ActionUpdate

```json
{
  "description": "A tap validated by the hub against its target block.",
  "properties": {
    "action_id": {
      "title": "Action Id",
      "type": "string"
    },
    "block_kind": {
      "title": "Block Kind",
      "type": "string"
    },
    "callback_id": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Callback Id"
    },
    "message_id": {
      "title": "Message Id",
      "type": "integer"
    },
    "type": {
      "const": "action",
      "title": "Type",
      "type": "string"
    },
    "update_id": {
      "title": "Update Id",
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
    "update_id",
    "type",
    "message_id",
    "action_id",
    "block_kind"
  ],
  "title": "ActionUpdate",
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

### AppQueryError

```json
{
  "additionalProperties": false,
  "description": "An app-level failure reported by the agent for a parked query.",
  "properties": {
    "code": {
      "title": "Code",
      "type": "string"
    },
    "message": {
      "title": "Message",
      "type": "string"
    }
  },
  "required": [
    "code",
    "message"
  ],
  "title": "AppQueryError",
  "type": "object"
}
```

### AppQueryResult

```json
{
  "$defs": {
    "AppQueryError": {
      "additionalProperties": false,
      "description": "An app-level failure reported by the agent for a parked query.",
      "properties": {
        "code": {
          "title": "Code",
          "type": "string"
        },
        "message": {
          "title": "Message",
          "type": "string"
        }
      },
      "required": [
        "code",
        "message"
      ],
      "title": "AppQueryError",
      "type": "object"
    }
  },
  "additionalProperties": false,
  "description": "Answer posted to `POST /bot/v1/apps/{query_id}/results`: exactly one of `data` or `error`.",
  "properties": {
    "data": {
      "anyOf": [
        {},
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Data"
    },
    "error": {
      "anyOf": [
        {
          "$ref": "#/$defs/AppQueryError"
        },
        {
          "type": "null"
        }
      ],
      "default": null
    }
  },
  "title": "AppQueryResult",
  "type": "object"
}
```

### AppQueryUpdate

```json
{
  "description": "A client mini-app query relayed to the owning agent.",
  "properties": {
    "entry_id": {
      "title": "Entry Id",
      "type": "string"
    },
    "ns": {
      "title": "Ns",
      "type": "string"
    },
    "params": {
      "additionalProperties": {
        "type": "string"
      },
      "title": "Params",
      "type": "object"
    },
    "query_id": {
      "title": "Query Id",
      "type": "string"
    },
    "type": {
      "const": "app_query",
      "title": "Type",
      "type": "string"
    },
    "update_id": {
      "title": "Update Id",
      "type": "integer"
    }
  },
  "required": [
    "update_id",
    "type",
    "query_id",
    "ns",
    "entry_id",
    "params"
  ],
  "title": "AppQueryUpdate",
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

### BotEvent

```json
{
  "additionalProperties": false,
  "description": "Ephemeral event relayed by the agent to connected client SSE streams.",
  "properties": {
    "data": {
      "additionalProperties": true,
      "title": "Data",
      "type": "object"
    },
    "type": {
      "enum": [
        "tool_call_started",
        "tool_call_result",
        "agent_stream_delta",
        "agent_message_final",
        "agent_thinking"
      ],
      "title": "Type",
      "type": "string"
    }
  },
  "required": [
    "type",
    "data"
  ],
  "title": "BotEvent",
  "type": "object"
}
```

### BotMessageMeta

```json
{
  "additionalProperties": false,
  "description": "Metadata on an agent-authored message (`source` can never be `\"user\"`).",
  "properties": {
    "source": {
      "default": "agent",
      "enum": [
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
  "title": "BotMessageMeta",
  "type": "object"
}
```

### BotPatchRequest

```json
{
  "additionalProperties": false,
  "description": "Resolves a message's single interactive block by setting its `state`.",
  "properties": {
    "state": {
      "title": "State",
      "type": "string"
    }
  },
  "required": [
    "state"
  ],
  "title": "BotPatchRequest",
  "type": "object"
}
```

### BotSendRequest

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
    "BotMessageMeta": {
      "additionalProperties": false,
      "description": "Metadata on an agent-authored message (`source` can never be `\"user\"`).",
      "properties": {
        "source": {
          "default": "agent",
          "enum": [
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
      "title": "BotMessageMeta",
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
      "anyOf": [
        {
          "pattern": "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Client Msg Id"
    },
    "meta": {
      "$ref": "#/$defs/BotMessageMeta"
    },
    "role": {
      "default": "assistant",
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
      "default": null,
      "title": "Text"
    }
  },
  "title": "BotSendRequest",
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

### DeviceSignalUpdate

```json
{
  "$defs": {
    "DeviceSignal": {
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
    },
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
  "description": "A device signal publish (`signal` populated) or clear (`signal=None`).",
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
    "signal": {
      "anyOf": [
        {
          "$ref": "#/$defs/DeviceSignal"
        },
        {
          "type": "null"
        }
      ],
      "default": null
    },
    "type": {
      "const": "device_signal",
      "title": "Type",
      "type": "string"
    },
    "update_id": {
      "title": "Update Id",
      "type": "integer"
    }
  },
  "required": [
    "update_id",
    "type",
    "device_id",
    "kind"
  ],
  "title": "DeviceSignalUpdate",
  "type": "object"
}
```

### DeviceSignalsResponse

```json
{
  "$defs": {
    "DeviceSignal": {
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
    },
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
  "description": "Response body of `GET /bot/v1/signals`: all active devices' latest signals.",
  "properties": {
    "signals": {
      "items": {
        "$ref": "#/$defs/DeviceSignal"
      },
      "title": "Signals",
      "type": "array"
    }
  },
  "required": [
    "signals"
  ],
  "title": "DeviceSignalsResponse",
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

### LiveSessionRequestedUpdate

```json
{
  "description": "A client Live voice session waiting for the agent to attach via WS.",
  "properties": {
    "call_id": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Call Id"
    },
    "mode": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Mode"
    },
    "session_id": {
      "title": "Session Id",
      "type": "string"
    },
    "type": {
      "const": "live_session_requested",
      "title": "Type",
      "type": "string"
    },
    "update_id": {
      "title": "Update Id",
      "type": "integer"
    },
    "voice": {
      "anyOf": [
        {
          "type": "string"
        },
        {
          "type": "null"
        }
      ],
      "default": null,
      "title": "Voice"
    }
  },
  "required": [
    "update_id",
    "type",
    "session_id"
  ],
  "title": "LiveSessionRequestedUpdate",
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

### MessageUpdate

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
  "properties": {
    "message": {
      "$ref": "#/$defs/Message"
    },
    "reply_to_message": {
      "anyOf": [
        {
          "$ref": "#/$defs/Message"
        },
        {
          "type": "null"
        }
      ],
      "default": null
    },
    "type": {
      "const": "message",
      "title": "Type",
      "type": "string"
    },
    "update_id": {
      "title": "Update Id",
      "type": "integer"
    }
  },
  "required": [
    "update_id",
    "type",
    "message"
  ],
  "title": "MessageUpdate",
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
