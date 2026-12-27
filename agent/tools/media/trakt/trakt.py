"""Trakt tools — watchlist, custom lists, watch history, show/movie status, calendar, and list edits."""

from __future__ import annotations

import asyncio
from datetime import datetime
from urllib.parse import quote as _urlquote

import httpx
from langchain_core.tools import tool

from timeutils import owner_tz
from tools.media._shared import _NETWORK_ERRORS
from tools.media.trakt import _auth
from tools.media.trakt._auth import TraktAuthError, TraktNotConfigured
from tools.media.trakt._client import format_trakt_error, trakt_get, trakt_post
from tools.registry import tool_register

_HANDLED_ERRORS = (TraktNotConfigured, TraktAuthError, *_NETWORK_ERRORS, httpx.HTTPStatusError)


def _format_label(media: dict) -> str:
    title = media.get("title") or "?"
    year = media.get("year")
    tid = (media.get("ids") or {}).get("trakt")
    parts = [title]
    if year:
        parts.append(f"({year})")
    if tid is not None:
        parts.append(f"[trakt_id: {tid}]")
    return " ".join(parts)


def _short_date(iso_ts: str | None) -> str:
    if not iso_ts:
        return "?"
    return str(iso_ts)[:10]


def _tracked_ids(candidates: list[dict], media_type: str) -> tuple[set[int], set[int]]:
    """Best-effort check of which ambiguous candidates are watched or on watchlist.

    Checks ``/sync/history/{plural}/{tid}?limit=1`` per candidate (max 5) so
    large libraries are never truncated by pagination.
    """
    plural = "movies" if media_type == "movie" else "shows"
    watched: set[int] = set()
    watchlist: set[int] = set()
    for r in candidates[:5]:
        tid = ((r.get(media_type) or {}).get("ids") or {}).get("trakt")
        if tid is None:
            continue
        try:
            hist = trakt_get(f"/sync/history/{plural}/{tid}", params={"limit": 1}, auth=True)
            if hist:
                watched.add(tid)
        except Exception:
            break  # unauthenticated or offline — skip remaining candidates
    try:
        for entry in (
            trakt_get(f"/sync/watchlist/{plural}", params={"limit": 1000}, auth=True) or []
        ):
            tid = ((entry.get(media_type) or {}).get("ids") or {}).get("trakt")
            if tid is not None:
                watchlist.add(tid)
    except Exception:
        pass
    return watched, watchlist


def _format_candidates(candidates: list[dict], media_type: str) -> str:
    watched, watchlist = _tracked_ids(candidates, media_type)
    lines = []
    for r in candidates[:5]:
        media = r[media_type]
        tid = (media.get("ids") or {}).get("trakt")
        tags = []
        if tid in watched:
            tags.append("watched")
        if tid in watchlist:
            tags.append("on watchlist")
        suffix = f" ({', '.join(tags)})" if tags else ""
        lines.append(f"- {_format_label(media)}{suffix}")
    return "\n".join(lines)


def _resolve_media(
    title: str,
    media_type: str,
    *,
    year: int | None = None,
    trakt_id: int | None = None,
) -> tuple[dict | None, str | None]:
    """Resolve a movie or show on Trakt without silently guessing on ambiguous titles.

    Returns ``(media_dict, None)`` on an unambiguous match, or ``(None, message)``
    when nothing matched or multiple candidates require disambiguation via
    ``year`` or ``trakt_id``.
    """
    plural = "movies" if media_type == "movie" else "shows"

    if trakt_id is not None:
        data = trakt_get(f"/{plural}/{trakt_id}", auth=False)
        if not isinstance(data, dict):
            return None, f"No {media_type} found on Trakt with trakt_id {trakt_id}."
        return data, None

    query = (title or "").strip()
    if not query:
        return None, "Provide either `title` or `trakt_id`."

    raw = trakt_get(f"/search/{media_type}", params={"query": query, "limit": 5}, auth=False)
    results = [
        r
        for r in (raw or [])
        if isinstance(r, dict)
        and isinstance(r.get(media_type), dict)
        and (r[media_type].get("ids") or {}).get("trakt") is not None
    ]
    if not results:
        return None, f"No {media_type} found on Trakt for '{query}'."

    candidates = results
    if year is not None:
        year_matches = [r for r in results if r[media_type].get("year") == year]
        if not year_matches:
            listed = _format_candidates(results, media_type)
            return (
                None,
                f"No {media_type} matched '{query}' ({year}). Closest Trakt results:\n{listed}",
            )
        candidates = year_matches

    if len(candidates) == 1:
        return candidates[0][media_type], None

    norm_q = query.lower()
    exact = [r for r in candidates if (r[media_type].get("title") or "").strip().lower() == norm_q]
    if len(exact) == 1:
        return exact[0][media_type], None

    if len(exact) == 0:
        s0 = float(candidates[0].get("score") or 0)
        s1 = float(candidates[1].get("score") or 0)
        if s0 > 0 and s0 >= s1 * 2.0:
            return candidates[0][media_type], None

    listed = _format_candidates(candidates, media_type)
    return (
        None,
        f"Multiple {plural} matched '{query}'. Re-run with `year` or `trakt_id` to pick one:\n{listed}",
    )


@tool_register(namespace="media/trakt")
@tool
def trakt_get_watchlist(media_type: str = "all", limit: int = 25) -> str:
    """List items on Roi's Trakt watchlist. media_type can be 'all', 'movies', or
    'shows'. Use when the user asks what is on their Trakt watchlist."""
    if media_type not in ("all", "movies", "shows"):
        return "media_type must be 'all', 'movies', or 'shows'."
    limit = max(1, min(int(limit), 100))
    path = "/sync/watchlist" if media_type == "all" else f"/sync/watchlist/{media_type}"
    try:
        items = trakt_get(path, params={"limit": limit}, auth=True) or []
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    if not items:
        suffix = "" if media_type == "all" else f" ({media_type})"
        return f"Trakt watchlist{suffix} is empty."

    lines = []
    for entry in items[:limit]:
        mtype = entry.get("type", "?")
        media = entry.get(mtype) or {}
        listed_at = _short_date(entry.get("listed_at"))
        lines.append(f"- {_format_label(media)} [{mtype}] (added {listed_at})")
    return f"Trakt watchlist ({len(lines)} shown):\n" + "\n".join(lines)


@tool_register(namespace="media/trakt")
@tool
def trakt_get_lists(list_slug: str = "", limit: int = 25) -> str:
    """List Roi's custom Trakt lists (when list_slug is empty), or show items inside
    a specific custom list (pass its slug, e.g. 'favorites')."""
    limit = max(1, min(int(limit), 100))
    slug = (list_slug or "").strip()
    try:
        if not slug:
            lists = trakt_get("/users/me/lists", auth=True) or []
            if not lists:
                return "No custom Trakt lists found."
            lines = []
            for lst in lists[:limit]:
                name = lst.get("name", "?")
                lslug = (lst.get("ids") or {}).get("slug", "?")
                privacy = lst.get("privacy", "?")
                count = lst.get("item_count", 0)
                lines.append(f"- {name} (slug: {lslug}) — {count} items [{privacy}]")
            return f"Trakt custom lists ({len(lines)}):\n" + "\n".join(lines)

        safe_slug = _urlquote(slug, safe="")
        items = (
            trakt_get(f"/users/me/lists/{safe_slug}/items", params={"limit": limit}, auth=True)
            or []
        )
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    if not items:
        return f"Trakt list '{slug}' is empty."

    lines = []
    for entry in items[:limit]:
        mtype = entry.get("type", "?")
        media = entry.get(mtype) or {}
        if mtype == "episode":
            show = entry.get("show") or {}
            ep = entry.get("episode") or {}
            code = f"S{ep.get('season', 0):02d}E{ep.get('number', 0):02d}"
            lines.append(f'- {show.get("title", "?")} {code} "{ep.get("title", "?")}" [episode]')
        else:
            lines.append(f"- {_format_label(media)} [{mtype}]")
    return f"Trakt list '{slug}' ({len(lines)} shown):\n" + "\n".join(lines)


@tool_register(namespace="media/trakt")
@tool
def trakt_get_history(media_type: str = "all", limit: int = 20) -> str:
    """Get Roi's recently watched movies and/or episodes from Trakt history.
    media_type can be 'all', 'movies', or 'episodes' (alias: 'shows')."""
    normalized = "episodes" if media_type == "shows" else media_type
    if normalized not in ("all", "movies", "episodes"):
        return "media_type must be 'all', 'movies', or 'episodes'."
    limit = max(1, min(int(limit), 100))
    path = "/sync/history" if normalized == "all" else f"/sync/history/{normalized}"
    try:
        items = trakt_get(path, params={"limit": limit}, auth=True) or []
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    if not items:
        return "No Trakt watch history found."

    lines = []
    for entry in items[:limit]:
        watched = _short_date(entry.get("watched_at"))
        etype = entry.get("type")
        if etype == "episode":
            show = entry.get("show") or {}
            ep = entry.get("episode") or {}
            code = f"S{ep.get('season', 0):02d}E{ep.get('number', 0):02d}"
            ep_title = ep.get("title") or ""
            title_part = f' "{ep_title}"' if ep_title else ""
            lines.append(f"- {watched}: {show.get('title', '?')} {code}{title_part}")
        elif etype == "movie":
            movie = entry.get("movie") or {}
            lines.append(f"- {watched}: {_format_label(movie)}")
        else:
            lines.append(f"- {watched}: [{etype}]")
    return f"Trakt watch history ({len(lines)} shown):\n" + "\n".join(lines)


@tool_register(namespace="media/trakt")
@tool
def trakt_check_status(
    title: str = "",
    media_type: str = "show",
    season: int | None = None,
    episode: int | None = None,
    year: int | None = None,
    trakt_id: int | None = None,
) -> str:
    """Check Roi's watched status for a specific TV show (overall, a specific season,
    or a specific episode) or a specific movie on Trakt — without listing all shows.
    Pass `year` or `trakt_id` to disambiguate titles with remakes/duplicates."""
    if media_type not in ("show", "movie"):
        return "media_type must be 'show' or 'movie'."
    if episode is not None and season is None:
        return "Provide `season` together with `episode`."

    try:
        media, err = _resolve_media(title, media_type, year=year, trakt_id=trakt_id)
        if err:
            return err
        assert media is not None
        tid = media["ids"]["trakt"]
        label = _format_label(media)

        if media_type == "movie":
            history = trakt_get(f"/sync/history/movies/{tid}", auth=True) or []
            if not history:
                return f"{label} [movie]: Not watched yet."
            dates = [_short_date(h.get("watched_at")) for h in history]
            latest = dates[0]
            if len(dates) == 1:
                return f"{label} [movie]: Watched on {latest}."
            return f"{label} [movie]: Watched {len(dates)} times (last: {latest}; dates: {', '.join(dates[:5])})."

        progress = trakt_get(
            f"/shows/{tid}/progress/watched",
            params={"hidden": "false", "specials": "false", "count_specials": "false"},
            auth=True,
        )
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    if not isinstance(progress, dict):
        return f"No progress data returned for {label}."

    aired = progress.get("aired", 0)
    completed = progress.get("completed", 0)
    seasons = progress.get("seasons") or []

    if season is not None:
        s_obj = next((s for s in seasons if s.get("number") == season), None)
        if s_obj is None:
            avail = ", ".join(f"S{s.get('number', 0):02d}" for s in seasons) or "none"
            return f"{label}: Season {season} not found (available: {avail})."

        s_eps = s_obj.get("episodes") or []
        if episode is not None:
            ep_obj = next((e for e in s_eps if e.get("number") == episode), None)
            code = f"S{season:02d}E{episode:02d}"
            if ep_obj is None:
                return f"{label} {code}: Episode not found in aired season data."
            if ep_obj.get("completed"):
                when = _short_date(ep_obj.get("last_watched_at"))
                status_line = f"{label} {code}: Watched (last watched {when})."
            else:
                status_line = f"{label} {code}: Not watched yet."
            return f"{status_line}\nShow progress: {completed}/{aired} aired episodes watched."

        s_completed = s_obj.get("completed", 0)
        s_aired = s_obj.get("aired", 0)
        ep_lines = []
        for ep_obj in s_eps:
            num = ep_obj.get("number", 0)
            code = f"S{season:02d}E{num:02d}"
            if ep_obj.get("completed"):
                ep_lines.append(
                    f"- [x] {code} (watched {_short_date(ep_obj.get('last_watched_at'))})"
                )
            else:
                ep_lines.append(f"- [ ] {code} (unwatched)")
        header = f"{label} — Season {season}: {s_completed}/{s_aired} watched"
        return header + ("\n" + "\n".join(ep_lines) if ep_lines else "")

    lines = [f"{label} — {completed}/{aired} aired episodes watched"]
    last_watched = progress.get("last_watched_at")
    if last_watched:
        lines.append(f"Last watched: {_short_date(last_watched)}")
    nxt = progress.get("next_episode")
    if isinstance(nxt, dict):
        code = f"S{nxt.get('season', 0):02d}E{nxt.get('number', 0):02d}"
        ntitle = f' "{nxt["title"]}"' if nxt.get("title") else ""
        lines.append(f"Next up: {code}{ntitle}")
    elif aired > 0 and completed >= aired:
        lines.append("Status: Caught up!")
    if seasons:
        summary = ", ".join(
            f"S{s.get('number', 0):02d}: {s.get('completed', 0)}/{s.get('aired', 0)}"
            for s in seasons
        )
        lines.append(f"Seasons: {summary}")
    return "\n".join(lines)


@tool_register(namespace="media/trakt")
@tool
def trakt_get_calendar(media_type: str = "shows", days: int = 7) -> str:
    """Get upcoming episodes ('shows') or movie releases ('movies') from Roi's
    personal Trakt calendar starting today (1 to 33 days)."""
    if media_type not in ("shows", "movies"):
        return "media_type must be 'shows' or 'movies'."
    days = max(1, min(int(days), 33))
    start_date = datetime.now(owner_tz()).date().isoformat()
    try:
        items = trakt_get(f"/calendars/my/{media_type}/{start_date}/{days}", auth=True) or []
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    if not items:
        return f"No upcoming {media_type} on Trakt calendar in the next {days} day(s)."

    lines = []
    for entry in items:
        if media_type == "shows":
            aired = _short_date(entry.get("first_aired"))
            show = entry.get("show") or {}
            ep = entry.get("episode") or {}
            code = f"S{ep.get('season', 0):02d}E{ep.get('number', 0):02d}"
            ep_title = f' "{ep["title"]}"' if ep.get("title") else ""
            lines.append(f"- {aired}: {show.get('title', '?')} {code}{ep_title}")
        else:
            released = _short_date(entry.get("released"))
            movie = entry.get("movie") or {}
            lines.append(f"- {released}: {_format_label(movie)}")
    return f"Trakt {media_type} calendar (next {days}d from {start_date}):\n" + "\n".join(lines)


def _list_endpoints(list_slug: str) -> tuple[str, str, str]:
    """Return (add_path, remove_path, human_target_label) for watchlist or a custom list."""
    slug = (list_slug or "watchlist").strip()
    if not slug or slug.lower() == "watchlist":
        return "/sync/watchlist", "/sync/watchlist/remove", "watchlist"
    safe = _urlquote(slug, safe="")
    return f"/users/me/lists/{safe}/items", f"/users/me/lists/{safe}/items/remove", f"list '{slug}'"


def _sync_payload(media_type: str, trakt_id: int) -> dict:
    key = "movies" if media_type == "movie" else "shows"
    return {key: [{"ids": {"trakt": trakt_id}}]}


@tool_register(namespace="media/trakt")
@tool
def trakt_add_item(
    title: str = "",
    media_type: str = "movie",
    list_slug: str = "watchlist",
    year: int | None = None,
    trakt_id: int | None = None,
) -> str:
    """Add a movie or TV show to Roi's Trakt watchlist (default) or a custom list
    (pass `list_slug`). Pass `year` or `trakt_id` to disambiguate titles."""
    if media_type not in ("movie", "show"):
        return "media_type must be 'movie' or 'show'."
    try:
        media, err = _resolve_media(title, media_type, year=year, trakt_id=trakt_id)
        if err:
            return err
        assert media is not None
        tid = media["ids"]["trakt"]
        label = _format_label(media)
        add_path, _, target_desc = _list_endpoints(list_slug)
        res = trakt_post(add_path, _sync_payload(media_type, tid), auth=True) or {}
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    key = "movies" if media_type == "movie" else "shows"
    added = (res.get("added") or {}).get(key, 0)
    existing = (res.get("existing") or {}).get(key, 0)
    if added:
        return f"Added {label} to Trakt {target_desc}."
    if existing:
        return f"{label} is already on Trakt {target_desc}."
    return f"Trakt did not add {label} to {target_desc} (response: {res})."


def _exec_trakt_remove(
    remove_path: str, media_type: str, trakt_id: int, label: str, target_desc: str
) -> str:
    res = trakt_post(remove_path, _sync_payload(media_type, trakt_id), auth=True) or {}
    key = "movies" if media_type == "movie" else "shows"
    deleted = (res.get("deleted") or {}).get(key, 0)
    if deleted:
        return f"Removed {label} from Trakt {target_desc}."
    return f"{label} was not found on Trakt {target_desc}."


@tool_register(namespace="media/trakt", destructive=True)
@tool
def trakt_remove_item(
    title: str = "",
    media_type: str = "movie",
    list_slug: str = "watchlist",
    year: int | None = None,
    trakt_id: int | None = None,
) -> str:
    """Remove a movie or TV show from Roi's Trakt watchlist (default) or a custom
    list (pass `list_slug`). Sends a confirmation request before executing. Pass
    `year` or `trakt_id` to disambiguate titles."""
    from gateway.factory import get_confirmation

    if media_type not in ("movie", "show"):
        return "media_type must be 'movie' or 'show'."
    try:
        media, err = _resolve_media(title, media_type, year=year, trakt_id=trakt_id)
        if err:
            return err
        assert media is not None
        tid = media["ids"]["trakt"]
        label = _format_label(media)
        _, remove_path, target_desc = _list_endpoints(list_slug)

        async def _do_remove() -> str:
            return await asyncio.to_thread(
                _exec_trakt_remove, remove_path, media_type, tid, label, target_desc
            )

        return get_confirmation().request_confirmation_sync(
            description=f"Remove {label} ({media_type}) from Trakt {target_desc}",
            action_fn=_do_remove,
            result_ok_text=f"Removed {label} from Trakt {target_desc}.",
            result_cancel_text=f"Removal of {label} from Trakt {target_desc} cancelled.",
        )
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)


@tool_register(namespace="media/trakt", owner_only=True)
@tool
def trakt_authorize() -> str:
    """Start Trakt OAuth Device Code authorization from chat. Returns the
    activation URL and short code for Roi to approve on any device, then polls
    in the background and notifies here when connected. Use when Trakt is not
    yet authorized or when its token expired/was revoked."""
    outbox = None
    outbox_mod = None
    try:
        from gateway import outbox as _outbox_mod
        from gateway.factory import origin_outbox

        outbox = origin_outbox()
        outbox_mod = _outbox_mod
    except Exception:
        pass

    def _notify(_ok: bool, msg: str) -> None:
        if outbox is not None and outbox_mod is not None:
            outbox_mod.submit(outbox.notify_owner(msg))

    try:
        info = _auth.start_background_device_auth(on_complete=_notify)
    except _HANDLED_ERRORS as exc:
        return format_trakt_error(exc)

    minutes = max(1, info["expires_in"] // 60)
    return (
        "To connect Trakt:\n"
        f"1. Open: {info['verification_url']}\n"
        f"2. Enter code: {info['user_code']}\n\n"
        f"Waiting up to {minutes} minute(s) — I'll notify you here as soon as you approve."
    )
