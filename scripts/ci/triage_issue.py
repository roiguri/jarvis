#!/usr/bin/env python3
"""Automated GitHub issue triage and deterministic cross-stack labeling.

Uses pure Python stdlib so GitHub Actions needs no extra package installs.

Subcommands:
    sync-cross-stack --repo owner/name --issue N
        Deterministic: adds `cross-stack` iff the issue has >=2 `area:*` labels
        or `area:contract`; removes it otherwise.

    triage --repo owner/name --issue N
        Calls GitHub Models (`models: read` via GITHUB_TOKEN) to infer any
        missing `area:*`, `type:*`, `priority:*` labels and a Project `Topic`,
        never overwriting labels already set by a human. Syncs `cross-stack`,
        optionally adds the issue to Project v2 and sets `Topic` when
        PROJECT_TOKEN + JARVIS_PROJECT_NUMBER are provided, and posts a 1-line
        triage comment.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from typing import Any

AREA_LABELS: frozenset[str] = frozenset(
    {"area:agent", "area:hub", "area:android", "area:contract", "area:repo"}
)
TYPE_LABELS: frozenset[str] = frozenset(
    {"type:bug", "type:enhancement", "type:refactor", "type:chore"}
)
PRIORITY_LABELS: frozenset[str] = frozenset(
    {"priority:urgent", "priority:high", "priority:medium", "priority:low"}
)
CROSS_STACK_LABEL = "cross-stack"

TOPICS: tuple[str, ...] = (
    "Chat & UX",
    "Mini-Apps",
    "Memory & Dream",
    "Skills & Tools",
    "Runtime & Transport",
    "Infra & Ops",
)

TRIAGE_COMMENT_MARKER = "<!-- jarvis-auto-triage -->"
GITHUB_API_BASE = "https://api.github.com"
GITHUB_GRAPHQL_URL = "https://api.github.com/graphql"
GITHUB_MODELS_URL = "https://models.github.ai/inference/chat/completions"
DEFAULT_MODEL = "openai/gpt-4o-mini"

SYSTEM_PROMPT = """\
You triage GitHub issues for the Jarvis monorepo:
- agent/: Python LLM personal assistant runtime, gateway, skills/tools, memory, dreaming, heartbeat, triggers
- hub/: FastAPI relay hub server, SQLite DB, auth, FCM push, /v1/* and /bot/v1/* endpoints
- android/: Kotlin/Jetpack Compose Android mobile app (chat UI, mini-apps, media, notifications)
- docs/contracts/: Wire contracts between agent, hub, and android
- repo/CI/docs/skills: Monorepo infrastructure, GitHub Actions, hooks, docs, scripts

Return ONLY a JSON object with these exact keys:
{
  "areas": ["area:..."],
  "type": "type:...",
  "priority": "priority:...",
  "topic": "...",
  "reason": "short phrase (<= 12 words)"
}

Allowed values (strictly pick from these only):
- areas (1 to 3 items): "area:agent", "area:hub", "area:android", "area:contract", "area:repo"
- type (1 item): "type:bug", "type:enhancement", "type:refactor", "type:chore"
- priority (1 item): "priority:urgent", "priority:high", "priority:medium", "priority:low"
- topic (1 item):
  - "Chat & UX" (Android UI, composer, media/markdown, notifications)
  - "Mini-Apps" (Collections, Fitness UI, Memory browser, app queries)
  - "Memory & Dream" (memory store, dreaming, compaction, suggestions)
  - "Skills & Tools" (Travel, Media, Web, Fitness tools, GitHub, new skills)
  - "Runtime & Transport" (gateway, hub API, contracts, file store, reliability)
  - "Infra & Ops" (CI, staging/prod deploy, service health, backups, repo/docs)
"""


@dataclass(frozen=True)
class TriagePlan:
    labels_to_add: tuple[str, ...]
    remove_cross_stack: bool
    topic: str | None
    reason: str


def should_be_cross_stack(labels: set[str]) -> bool:
    """Return True iff the issue spans 2+ area:* labels or touches area:contract."""
    return len(labels & AREA_LABELS) >= 2 or "area:contract" in labels


def plan_cross_stack_sync(existing_labels: set[str]) -> tuple[bool, bool]:
    """Return (add_cross_stack, remove_cross_stack) for an issue's current labels."""
    want = should_be_cross_stack(existing_labels)
    has = CROSS_STACK_LABEL in existing_labels
    return (want and not has, has and not want)


def plan_triage_updates(existing_labels: set[str], ai_payload: dict[str, Any]) -> TriagePlan:
    """Validate model output against strict allowlists and never overwrite existing categories."""
    add: list[str] = []

    if not (existing_labels & AREA_LABELS):
        raw_areas = ai_payload.get("areas", [])
        if isinstance(raw_areas, str):
            raw_areas = [raw_areas]
        if isinstance(raw_areas, list):
            for area in raw_areas:
                if isinstance(area, str) and area in AREA_LABELS and area not in add:
                    add.append(area)

    if not (existing_labels & TYPE_LABELS):
        raw_type = ai_payload.get("type")
        if isinstance(raw_type, str) and raw_type in TYPE_LABELS:
            add.append(raw_type)

    if not (existing_labels & PRIORITY_LABELS):
        raw_priority = ai_payload.get("priority")
        if isinstance(raw_priority, str) and raw_priority in PRIORITY_LABELS:
            add.append(raw_priority)

    final_labels = existing_labels | set(add)
    add_cs, remove_cs = plan_cross_stack_sync(final_labels)
    if add_cs:
        add.append(CROSS_STACK_LABEL)

    raw_topic = ai_payload.get("topic")
    topic = raw_topic if isinstance(raw_topic, str) and raw_topic in TOPICS else None

    raw_reason = ai_payload.get("reason", "")
    reason = " ".join(str(raw_reason).split()).strip()[:160]

    return TriagePlan(
        labels_to_add=tuple(sorted(set(add))),
        remove_cross_stack=remove_cs,
        topic=topic,
        reason=reason,
    )


def format_triage_comment(
    plan: TriagePlan,
    *,
    topic_applied_in_project: bool,
) -> str | None:
    """Build a crisp 1-line triage comment, or None if nothing was added or suggested."""
    parts: list[str] = []
    if plan.labels_to_add:
        label_str = ", ".join(f"`{lbl}`" for lbl in plan.labels_to_add)
        parts.append(f"added {label_str}")
    if plan.topic:
        suffix = "" if topic_applied_in_project else " *(not yet synced to Project)*"
        parts.append(f"Topic: `{plan.topic}`{suffix}")

    if not parts:
        return None

    line = f"{TRIAGE_COMMENT_MARKER}\n**Auto-triage:** {' · '.join(parts)}"
    if plan.reason:
        line += f" — {plan.reason}"
    return line


def _http_json(
    url: str,
    *,
    token: str,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    extra_headers: dict[str, str] | None = None,
) -> Any:
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github+json",
        "User-Agent": "jarvis-issue-triage",
    }
    if extra_headers:
        headers.update(extra_headers)
    data = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read().decode("utf-8")
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code} for {method} {url}: {body[:400]}") from exc


def _github_get_issue(repo: str, issue_number: int, token: str) -> dict[str, Any]:
    return _http_json(f"{GITHUB_API_BASE}/repos/{repo}/issues/{issue_number}", token=token)


def _github_add_labels(repo: str, issue_number: int, labels: list[str], token: str) -> None:
    if not labels:
        return
    _http_json(
        f"{GITHUB_API_BASE}/repos/{repo}/issues/{issue_number}/labels",
        token=token,
        method="POST",
        payload={"labels": labels},
    )


def _github_remove_label(repo: str, issue_number: int, label: str, token: str) -> None:
    encoded = urllib.parse.quote(label, safe="")
    try:
        _http_json(
            f"{GITHUB_API_BASE}/repos/{repo}/issues/{issue_number}/labels/{encoded}",
            token=token,
            method="DELETE",
        )
    except RuntimeError as exc:
        if "HTTP 404" not in str(exc):
            raise


def _github_has_triage_comment(repo: str, issue_number: int, token: str) -> bool:
    comments = _http_json(
        f"{GITHUB_API_BASE}/repos/{repo}/issues/{issue_number}/comments?per_page=100",
        token=token,
    )
    return any(TRIAGE_COMMENT_MARKER in (c.get("body") or "") for c in (comments or []))


def _github_post_comment(repo: str, issue_number: int, body: str, token: str) -> None:
    _http_json(
        f"{GITHUB_API_BASE}/repos/{repo}/issues/{issue_number}/comments",
        token=token,
        method="POST",
        payload={"body": body},
    )


def _call_github_models(title: str, body: str, token: str, model: str) -> dict[str, Any]:
    user_content = f"Title: {title}\n\nBody:\n{(body or '(empty)')[:3000]}"
    resp = _http_json(
        GITHUB_MODELS_URL,
        token=token,
        method="POST",
        payload={
            "model": model,
            "temperature": 0,
            "response_format": {"type": "json_object"},
            "messages": [
                {"role": "system", "content": SYSTEM_PROMPT},
                {"role": "user", "content": user_content},
            ],
        },
        extra_headers={"Accept": "application/json"},
    )
    content = resp["choices"][0]["message"]["content"]
    return json.loads(content)


def _graphql(query: str, variables: dict[str, Any], token: str) -> dict[str, Any]:
    resp = _http_json(
        GITHUB_GRAPHQL_URL,
        token=token,
        method="POST",
        payload={"query": query, "variables": variables},
        extra_headers={"Accept": "application/json"},
    )
    if resp.get("errors"):
        raise RuntimeError(f"GraphQL errors: {resp['errors']}")
    return resp["data"]


def _sync_project_topic(
    *,
    owner: str,
    project_number: int,
    issue_node_id: str,
    topic: str,
    project_token: str,
) -> bool:
    """Add issue to User Project v2 (idempotent) and set Topic if currently unset."""
    data = _graphql(
        """
        query($owner: String!, $number: Int!) {
          user(login: $owner) {
            projectV2(number: $number) {
              id
              field(name: "Topic") {
                ... on ProjectV2SingleSelectField {
                  id
                  options { id name }
                }
              }
            }
          }
        }
        """,
        {"owner": owner, "number": project_number},
        project_token,
    )
    project = (data.get("user") or {}).get("projectV2")
    if not project:
        print(f"Project #{project_number} not found for user {owner}; skipping Topic sync.")
        return False

    field = project.get("field") or {}
    field_id = field.get("id")
    options = {opt["name"]: opt["id"] for opt in field.get("options", [])}
    option_id = options.get(topic)
    if not field_id or not option_id:
        print(f"Topic field/option {topic!r} not found in Project #{project_number}; skipping.")
        return False

    added = _graphql(
        """
        mutation($projectId: ID!, $contentId: ID!) {
          addProjectV2ItemById(input: {projectId: $projectId, contentId: $contentId}) {
            item {
              id
              fieldValueByName(name: "Topic") {
                ... on ProjectV2ItemFieldSingleSelectValue { name }
              }
            }
          }
        }
        """,
        {"projectId": project["id"], "contentId": issue_node_id},
        project_token,
    )
    item = added["addProjectV2ItemById"]["item"]
    existing_topic = (item.get("fieldValueByName") or {}).get("name")
    if existing_topic:
        print(f"Project item already has Topic={existing_topic!r}; leaving untouched.")
        return True

    _graphql(
        """
        mutation($projectId: ID!, $itemId: ID!, $fieldId: ID!, $optionId: String!) {
          updateProjectV2ItemFieldValue(
            input: {
              projectId: $projectId
              itemId: $itemId
              fieldId: $fieldId
              value: {singleSelectOptionId: $optionId}
            }
          ) {
            projectV2Item { id }
          }
        }
        """,
        {
            "projectId": project["id"],
            "itemId": item["id"],
            "fieldId": field_id,
            "optionId": option_id,
        },
        project_token,
    )
    print(f"Set Project #{project_number} Topic -> {topic!r}")
    return True


def cmd_sync_cross_stack(repo: str, issue_number: int, token: str) -> int:
    issue = _github_get_issue(repo, issue_number, token)
    if "pull_request" in issue:
        print(f"#{issue_number} is a pull request; skipping.")
        return 0
    existing = {lbl["name"] for lbl in issue.get("labels", [])}
    add_cs, remove_cs = plan_cross_stack_sync(existing)
    if add_cs:
        _github_add_labels(repo, issue_number, [CROSS_STACK_LABEL], token)
        print(f"Added `{CROSS_STACK_LABEL}` to {repo}#{issue_number}")
    elif remove_cs:
        _github_remove_label(repo, issue_number, CROSS_STACK_LABEL, token)
        print(f"Removed `{CROSS_STACK_LABEL}` from {repo}#{issue_number}")
    else:
        print(f"`{CROSS_STACK_LABEL}` already accurate on {repo}#{issue_number}")
    return 0


def cmd_triage(repo: str, issue_number: int, token: str, *, dry_run: bool) -> int:
    issue = _github_get_issue(repo, issue_number, token)
    if "pull_request" in issue:
        print(f"#{issue_number} is a pull request; skipping.")
        return 0

    existing = {lbl["name"] for lbl in issue.get("labels", [])}
    model = os.environ.get("TRIAGE_MODEL", DEFAULT_MODEL)
    ai_payload = _call_github_models(issue["title"], issue.get("body") or "", token, model)
    plan = plan_triage_updates(existing, ai_payload)

    print(f"Issue {repo}#{issue_number}: existing={sorted(existing)}")
    print(f"AI triage plan: {plan}")

    if dry_run:
        comment = format_triage_comment(plan, topic_applied_in_project=False)
        print(f"Dry-run comment:\n{comment}")
        return 0

    if plan.labels_to_add:
        _github_add_labels(repo, issue_number, list(plan.labels_to_add), token)
    if plan.remove_cross_stack:
        _github_remove_label(repo, issue_number, CROSS_STACK_LABEL, token)

    topic_applied = False
    project_token = os.environ.get("PROJECT_TOKEN", "").strip()
    project_num_raw = os.environ.get("JARVIS_PROJECT_NUMBER", "").strip()
    if plan.topic and project_token and project_num_raw.isdigit():
        owner = repo.split("/", 1)[0]
        try:
            topic_applied = _sync_project_topic(
                owner=owner,
                project_number=int(project_num_raw),
                issue_node_id=issue["node_id"],
                topic=plan.topic,
                project_token=project_token,
            )
        except Exception as exc:  # noqa: BLE001 - never fail label triage on optional Project sync
            print(f"Warning: Project Topic sync failed ({exc}); labels were still applied.")

    comment = format_triage_comment(plan, topic_applied_in_project=topic_applied)
    if comment and not _github_has_triage_comment(repo, issue_number, token):
        _github_post_comment(repo, issue_number, comment, token)
        print(f"Posted 1-line triage comment on {repo}#{issue_number}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    p_sync = sub.add_parser("sync-cross-stack")
    p_sync.add_argument("--repo", required=True)
    p_sync.add_argument("--issue", type=int, required=True)

    p_triage = sub.add_parser("triage")
    p_triage.add_argument("--repo", required=True)
    p_triage.add_argument("--issue", type=int, required=True)
    p_triage.add_argument("--dry-run", action="store_true")

    args = parser.parse_args()
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    if not token:
        print("Error: GITHUB_TOKEN environment variable is required.", file=sys.stderr)
        return 1

    if args.command == "sync-cross-stack":
        return cmd_sync_cross_stack(args.repo, args.issue, token)
    return cmd_triage(args.repo, args.issue, token, dry_run=args.dry_run)


if __name__ == "__main__":
    raise SystemExit(main())
