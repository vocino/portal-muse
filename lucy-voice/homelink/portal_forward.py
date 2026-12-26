"""Narrow device commands for the kitchen Portal.

The homelink executor imports this module: PORTAL_SPECS extends COMMAND_SPECS
and forward() relays one command to lucyd's localhost card port, which owns
the USB link to the Portal. No shell, no file access, no arbitrary intents —
Lucy can show cards, set volume/brightness, and ask the Portal for health.

Stdlib only, so the portal-muse test suite can load it without the gadget SDK.
"""

from __future__ import annotations

import json
import socket

CARD_HOST = "127.0.0.1"
CARD_PORT = 18701
CARD_TIMEOUT_S = 12

PORTAL_COMMANDS = (
    "portal.show_timer",
    "portal.show_recipe",
    "portal.show_list",
    "portal.show_photo",
    "portal.set_volume",
    "portal.set_brightness",
    "portal.clear_card",
    "portal.health",
)

PORTAL_SPECS = {
    "portal.show_timer": {
        "description": "Show a countdown timer card on the kitchen Portal screen.",
        "required": {
            "seconds": {"type": "integer", "description": "Countdown length, 1 to 86400."},
        },
        "optional": {
            "label": {"type": "string", "description": "Timer name shown on the card."},
        },
    },
    "portal.show_recipe": {
        "description": "Show a recipe card on the kitchen Portal screen.",
        "required": {
            "title": {"type": "string", "description": "Recipe name."},
            "step": {"type": "string", "description": "The current step, shown large."},
        },
        "optional": {
            "steplabel": {"type": "string", "description": "Small label above the step, e.g. Step 2 of 5."},
            "next": {"type": "string", "description": "Upcoming step, shown as Next: ...."},
            "takeaway": {"type": "string", "description": "One-line summary under the title."},
            "ingredients": {"type": "string", "description": "Checkable rows as qty|name pairs separated by ;."},
            "timersec": {"type": "integer", "description": "Step timer chip length in seconds, 0 to hide."},
            "timerlabel": {"type": "string", "description": "Name for the step timer."},
        },
    },
    "portal.show_list": {
        "description": "Show a facts or shopping-list card on the kitchen Portal screen.",
        "required": {
            "title": {"type": "string", "description": "Card heading."},
        },
        "optional": {
            "kv": {"type": "string", "description": "Label|value rows separated by ;."},
            "items": {"type": "string", "description": "Plain items, one per line."},
            "score": {"type": "string", "description": "Sports rows as Team|q1,q2,q3,q4 separated by ;."},
            "source": {"type": "string", "description": "Small source line under the rows."},
        },
    },
    "portal.show_photo": {
        "description": "Show a photo card on the kitchen Portal screen.",
        "required": {
            "url": {"type": "string", "description": "http(s) image URL, fetched by the Portal."},
        },
        "optional": {
            "caption": {"type": "string", "description": "Caption under the photo."},
        },
    },
    "portal.set_volume": {
        "description": "Set the kitchen Portal media volume.",
        "required": {
            "volume": {"type": "number", "description": "Fraction from 0 (mute) to 1 (max)."},
        },
        "optional": {},
    },
    "portal.set_brightness": {
        "description": "Set the kitchen Portal screen brightness.",
        "required": {
            "brightness": {"type": "number", "description": "Fraction from 0.05 (dim) to 1 (full)."},
        },
        "optional": {},
    },
    "portal.clear_card": {
        "description": "Clear the current card from the kitchen Portal screen.",
        "required": {},
        "optional": {},
    },
    "portal.health": {
        "description": "Kitchen Portal status: battery, app version, mute and call state.",
        "required": {},
        "optional": {},
    },
}


def forward(command: str, params: dict) -> dict:
    """Relay one portal.* command to lucyd's card port."""
    if command not in PORTAL_SPECS:
        return {"ok": False, "error": f"unsupported command: {command}"}
    request = json.dumps({"cmd": command, **params}) + "\n"
    try:
        with socket.create_connection((CARD_HOST, CARD_PORT), CARD_TIMEOUT_S) as sock:
            sock.settimeout(CARD_TIMEOUT_S)
            sock.sendall(request.encode())
            with sock.makefile() as lines:
                reply = lines.readline()
    except OSError as exc:
        return {"ok": False, "error": f"lucyd card port unreachable: {exc}"}
    try:
        parsed = json.loads(reply)
    except ValueError:
        return {"ok": False, "error": "lucyd card port gave a bad reply"}
    if not isinstance(parsed, dict):
        return {"ok": False, "error": "lucyd card port gave a bad reply"}
    if parsed.get("ok"):
        return {"ok": True, "payload": {k: v for k, v in parsed.items() if k != "ok"}}
    return {"ok": False, "error": str(parsed.get("error", "portal command failed"))}
