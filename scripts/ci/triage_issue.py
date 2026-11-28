#!/usr/bin/env python3
"""Deterministic GitHub issue triage (form parser + cross-stack sync + Project Topic).

Uses pure Python stdlib with zero LLM calls and zero external API keys.

Subcommands:
    sync-cross-stack --repo owner/name --issue N
        Adds `cross-stack` iff the issue has >=2 `area:*` labels or
        `area:contract`; removes it otherwise.

    triage --repo owner/name --issue N
        Parses GitHub Issue Form sections (`Affected Area(s)` /
        `Components Touched`, `Priority`, `Topic`) from the issue body,
        applies any missing `area:*` / `priority:*` labels, syncs
        `cross-stack`, adds the issue to Project v2 and sets `Topic` when
        PROJECT_TOKEN + JARVIS_PROJECT_NUMBER are provided, and posts a
        concise 1-line summary comment when anything was applied.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from typing import Any

AREA_LABELS: frozenset[str] = frozenset(
    {"area:agent", "area:hub", "area:android", "area:contract", "area:repo"}
)
PRIORITY_LABELS: frozenset[str] = frozenset(
    {"priority:urgent", "priority:high", "priority:medium", "priority:low", "priority:nit"}
)
CROSS_STACK_LABEL = "cross-stack"

TOPICS: tuple[str, ...] = (
    "Chat & UX",
    "Mini-Apps",
    "Media & Voice",
    "Notifications & OS",
    "Memory & Dream",
    "Skills & Tools",
    "Runtime & Transport",
    "Infra & Ops",
)

AREA_SECTION_HEADINGS: frozenset[str] = frozenset(
    {"affected area(s)", "components touched"}
)
TRIAGE_COMMENT_MARKER = "<!-- jarvis-auto-triage -->"
GITHUB_API_BASE = "https://api.github.com"
GITHUB_GRAPHQL_URL = "https://api.github.com/graphql"


@dataclass(frozen=True)
class FormSelection:
    areas: tuple[str, ...]
    priority: str | None
    topic: str | None


@dataclass(frozen=True)
class TriagePlan:
    labels_to_add: tuple[str, ...]
    remove_cross_stack: bool
    topic: str | None


def should_be_cross_stack(labels: set[str]) -> bool:
    """Return True iff the issue spans 2+ area:* labels or touches area:contract."""
    return len(labels & AREA_LABELS) >= 2 or "area:contract" in labels


def plan_cross_stack_sync(existing_labels: set[str]) -> tuple[bool, bool]:
    """Return (add_cross_stack, remove_cross_stack) for an issue's current labels."""
    want = should_be_cross_stack(existing_labels)
    has = CROSS_STACK_LABEL in existing_labels
    return (want and not has, has and not want)


def parse_issue_form(body: str) -> FormSelection:
    """Extract checked area:* checkboxes, Priority, and Topic from a GitHub Issue Form body."""
    sections: dict[str, list[str]] = {}
    current_heading: str | None = None

    for raw_line in (body or "").splitlines():
        heading_match = re.match(r"^###\s+(.+?)\s*$", raw_line)
        if heading_match:
            current_heading = heading_match.group(1).strip().lower()
            sections.setdefault(current_heading, [])
            continue
        if current_heading is not None:
            sections[current_heading].append(raw_line)

    areas: list[str] = []
    for heading in AREA_SECTION_HEADINGS:
        for line in sections.get(heading, []):
            if re.match(r"^\s*-\s+\[[xX]\]\s+", line):
                for m in re.finditer(r"\barea:[a-z]+\b", line):
                    lbl = m.group(0)
                    if lbl in AREA_LABELS and lbl not in areas:
                        areas.append(lbl)

    priority: str | None = None
    for line in sections.get("priority", []):
        val = line.strip().strip("`")
        if val in PRIORITY_LABELS:
            priority = val
            break

    topic: str | None = None
    for line in sections.get("topic", []):
        val = line.strip().strip("`")
        if val in TOPICS:
            topic = val
            break

    return FormSelection(areas=tuple(areas), priority=priority, topic=topic)


def plan_triage_updates(existing_labels: set[str], form: FormSelection) -> TriagePlan:
    """Build additive label + Topic updates without overwriting human-set categories."""
    add: list[str] = []

    for area in form.areas:
        if area in AREA_LABELS and area not in existing_labels and area not in add:
            add.append(area)

    if (
        form.priority
        and form.priority in PRIORITY_LABELS
        and not (existing_labels & PRIORITY_LABELS)
    ):
        add.append(form.priority)

    final_labels = existing_labels | set(add)
    add_cs, remove_cs = plan_cross_stack_sync(final_labels)
    if add_cs:
        add.append(CROSS_STACK_LABEL)

    return TriagePlan(
        labels_to_add=tuple(sorted(set(add))),
        remove_cross_stack=remove_cs,
        topic=form.topic if form.topic in TOPICS else None,
    )


def format_triage_comment(
    plan: TriagePlan,
    *,
    topic_applied_in_project: bool,
) -> str | None:
    """Build a crisp 1-line triage comment, or None if nothing was applied."""
    parts: list[str] = []
    if plan.labels_to_add:
        label_str = ", ".join(f"`{lbl}`" for lbl in plan.labels_to_add)
        parts.append(f"added {label_str}")
    if plan.topic:
        suffix = "" if topic_applied_in_project else " *(not yet synced to Project)*"
        parts.append(f"Topic: `{plan.topic}`{suffix}")

    if not parts:
        return None
    return f"{TRIAGE_COMMENT_MARKER}\n**Auto-triage:** {' · '.join(parts)}"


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


def _sync_project_single_select(
    *,
    owner: str,
    project_number: int,
    issue_node_id: str,
    field_name: str,
    option_name: str,
    project_token: str,
    overwrite_existing: bool = False,
) -> bool:
    """Add issue to User Project v2 (idempotent) and set a single-select field."""
    data = _graphql(
        """
        query($owner: String!, $number: Int!, $fieldName: String!) {
          user(login: $owner) {
            projectV2(number: $number) {
              id
              field(name: $fieldName) {
                ... on ProjectV2SingleSelectField {
                  id
                  options { id name }
                }
              }
            }
          }
        }
        """,
        {"owner": owner, "number": project_number, "fieldName": field_name},
        project_token,
    )
    project = (data.get("user") or {}).get("projectV2")
    if not project:
        print(f"Project #{project_number} not found for user {owner}; skipping {field_name} sync.")
        return False

    field = project.get("field") or {}
    field_id = field.get("id")
    options = {opt["name"]: opt["id"] for opt in field.get("options", [])}
    option_id = options.get(option_name)
    if not field_id or not option_id:
        print(
            f"{field_name} option {option_name!r} not found in Project #{project_number}; skipping."
        )
        return False

    added = _graphql(
        """
        mutation($projectId: ID!, $contentId: ID!, $fieldName: String!) {
          addProjectV2ItemById(input: {projectId: $projectId, contentId: $contentId}) {
            item {
              id
              fieldValueByName(name: $fieldName) {
                ... on ProjectV2ItemFieldSingleSelectValue { name }
              }
            }
          }
        }
        """,
        {
            "projectId": project["id"],
            "contentId": issue_node_id,
            "fieldName": field_name,
        },
        project_token,
    )
    item = added["addProjectV2ItemById"]["item"]
    existing_val = (item.get("fieldValueByName") or {}).get("name")
    if existing_val == option_name:
        print(f"Project item already has {field_name}={option_name!r}.")
        return True
    if existing_val and not overwrite_existing:
        print(f"Project item already has {field_name}={existing_val!r}; leaving untouched.")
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
    print(f"Set Project #{project_number} {field_name} -> {option_name!r}")
    return True


def _sync_project_topic(
    *,
    owner: str,
    project_number: int,
    issue_node_id: str,
    topic: str,
    project_token: str,
) -> bool:
    return _sync_project_single_select(
        owner=owner,
        project_number=project_number,
        issue_node_id=issue_node_id,
        field_name="Topic",
        option_name=topic,
        project_token=project_token,
        overwrite_existing=False,
    )


def should_mark_not_planned(issue: dict[str, Any]) -> bool:
    """Return True iff the issue is closed with GitHub state_reason == 'not_planned'."""
    return (
        "pull_request" not in issue
        and issue.get("state") == "closed"
        and issue.get("state_reason") == "not_planned"
    )


def cmd_sync_not_planned(repo: str, issue_number: int, token: str) -> int:
    issue = _github_get_issue(repo, issue_number, token)
    if not should_mark_not_planned(issue):
        print(
            f"{repo}#{issue_number} is not closed as not_planned "
            f"(state={issue.get('state')!r}, reason={issue.get('state_reason')!r}); skipping."
        )
        return 0

    project_token = os.environ.get("PROJECT_TOKEN", "").strip()
    project_num_raw = os.environ.get("JARVIS_PROJECT_NUMBER", "").strip()
    if not (project_token and project_num_raw.isdigit()):
        print("PROJECT_TOKEN or JARVIS_PROJECT_NUMBER not configured; skipping Not Planned sync.")
        return 0

    owner = repo.split("/", 1)[0]
    _sync_project_single_select(
        owner=owner,
        project_number=int(project_num_raw),
        issue_node_id=issue["node_id"],
        field_name="Status",
        option_name="Not Planned",
        project_token=project_token,
        overwrite_existing=True,
    )
    return 0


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
    form = parse_issue_form(issue.get("body") or "")
    plan = plan_triage_updates(existing, form)

    print(f"Issue {repo}#{issue_number}: existing={sorted(existing)}")
    print(f"Parsed form: {form}")
    print(f"Triage plan: {plan}")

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

    p_not_planned = sub.add_parser("sync-not-planned")
    p_not_planned.add_argument("--repo", required=True)
    p_not_planned.add_argument("--issue", type=int, required=True)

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
    if args.command == "sync-not-planned":
        return cmd_sync_not_planned(args.repo, args.issue, token)
    return cmd_triage(args.repo, args.issue, token, dry_run=args.dry_run)


if __name__ == "__main__":
    raise SystemExit(main())
