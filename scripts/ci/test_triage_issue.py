"""Unit tests for deterministic scripts/ci/triage_issue.py."""

from __future__ import annotations

import unittest

from scripts.ci.triage_issue import (
    CROSS_STACK_LABEL,
    FormSelection,
    format_triage_comment,
    parse_issue_form,
    plan_cross_stack_sync,
    plan_triage_updates,
    should_be_cross_stack,
    should_mark_not_planned,
)

SAMPLE_BUG_FORM = """\
### Affected Area(s)

- [ ] `area:agent` (agent/)
- [x] `area:hub` (hub/)
- [X] `area:android` (android/)
- [ ] `area:contract` (docs/contracts/)
- [ ] `area:repo` (CI, hooks, docs, skills)

### Topic

Chat & UX

### Priority

priority:high

### Environment

Production (+ Release APK)

### What happened?

Push notification badge stays stale after reply.
"""

SAMPLE_CROSS_SYSTEM_FORM = """\
### Components Touched

- [x] `area:agent` (agent/)
- [x] `area:contract` (/bot/v1/* or /v1/*)

### Topic

Runtime & Transport

### Priority

_No response_
"""


class TestTriageIssue(unittest.TestCase):
    def test_cross_stack_rules(self) -> None:
        self.assertFalse(should_be_cross_stack({"area:agent", "type:bug"}))
        self.assertTrue(should_be_cross_stack({"area:agent", "area:hub"}))
        self.assertTrue(should_be_cross_stack({"area:contract"}))
        self.assertEqual(plan_cross_stack_sync({"area:agent", "area:hub"}), (True, False))
        self.assertEqual(
            plan_cross_stack_sync({"area:agent", "area:hub", CROSS_STACK_LABEL}),
            (False, False),
        )
        self.assertEqual(plan_cross_stack_sync({"area:agent", CROSS_STACK_LABEL}), (False, True))

    def test_parse_bug_form_and_plan(self) -> None:
        form = parse_issue_form(SAMPLE_BUG_FORM)
        self.assertEqual(form.areas, ("area:hub", "area:android"))
        self.assertEqual(form.topic, "Chat & UX")
        self.assertEqual(form.priority, "priority:high")

        plan = plan_triage_updates(existing_labels={"type:bug"}, form=form)
        self.assertEqual(
            plan.labels_to_add,
            ("area:android", "area:hub", "cross-stack", "priority:high"),
        )
        self.assertFalse(plan.remove_cross_stack)
        self.assertEqual(plan.topic, "Chat & UX")

    def test_parse_cross_system_form_handles_no_response(self) -> None:
        form = parse_issue_form(SAMPLE_CROSS_SYSTEM_FORM)
        self.assertEqual(form.areas, ("area:agent", "area:contract"))
        self.assertEqual(form.topic, "Runtime & Transport")
        self.assertIsNone(form.priority)

        plan = plan_triage_updates(
            existing_labels={"type:enhancement", "area:contract"},
            form=form,
        )
        self.assertEqual(plan.labels_to_add, ("area:agent", "cross-stack"))

    def test_never_overwrites_existing_priority(self) -> None:
        form = FormSelection(areas=("area:agent",), priority="priority:urgent", topic="Infra & Ops")
        plan = plan_triage_updates(existing_labels={"priority:low"}, form=form)
        self.assertEqual(plan.labels_to_add, ("area:agent",))

    def test_freeform_issue_produces_no_comment(self) -> None:
        form = parse_issue_form("Just a plain markdown note without form headings.")
        self.assertEqual(form, FormSelection(areas=(), priority=None, topic=None))
        plan = plan_triage_updates(existing_labels={"area:agent"}, form=form)
        self.assertEqual(plan.labels_to_add, ())
        self.assertIsNone(format_triage_comment(plan, topic_applied_in_project=False))

    def test_comment_formatting(self) -> None:
        form = parse_issue_form(SAMPLE_BUG_FORM)
        plan = plan_triage_updates(existing_labels={"type:bug"}, form=form)
        synced = format_triage_comment(plan, topic_applied_in_project=True)
        assert synced is not None
        self.assertIn("`area:android`", synced)
        self.assertIn("`area:hub`", synced)
        self.assertIn("`cross-stack`", synced)
        self.assertIn("Topic: `Chat & UX`", synced)
        self.assertNotIn("not yet synced", synced)

    def test_not_planned_predicate(self) -> None:
        self.assertTrue(should_mark_not_planned({"state": "closed", "state_reason": "not_planned"}))
        self.assertFalse(should_mark_not_planned({"state": "closed", "state_reason": "completed"}))
        self.assertFalse(should_mark_not_planned({"state": "open", "state_reason": "not_planned"}))
        self.assertFalse(
            should_mark_not_planned(
                {"state": "closed", "state_reason": "not_planned", "pull_request": {}}
            )
        )

    def test_nit_priority_and_new_topics(self) -> None:
        body = "### Affected Area(s)\n\n- [x] `area:android`\n\n### Topic\n\nMedia & Voice\n\n### Priority\n\npriority:nit\n"
        form = parse_issue_form(body)
        self.assertEqual(form.topic, "Media & Voice")
        self.assertEqual(form.priority, "priority:nit")
        plan = plan_triage_updates(existing_labels={"type:bug"}, form=form)
        self.assertEqual(plan.labels_to_add, ("area:android", "priority:nit"))


if __name__ == "__main__":
    unittest.main()
