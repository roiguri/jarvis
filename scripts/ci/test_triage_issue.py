"""Unit tests for scripts/ci/triage_issue.py."""

from __future__ import annotations

import unittest

from scripts.ci.triage_issue import (
    CROSS_STACK_LABEL,
    format_triage_comment,
    plan_cross_stack_sync,
    plan_triage_updates,
    should_be_cross_stack,
)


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

    def test_triage_fills_missing_categories_and_rejects_unknown_labels(self) -> None:
        plan = plan_triage_updates(
            existing_labels=set(),
            ai_payload={
                "areas": ["area:agent", "area:hub", "area:invented"],
                "type": "type:bug",
                "priority": "priority:high",
                "topic": "Runtime & Transport",
                "reason": "Retry logic spans agent and hub",
            },
        )
        self.assertEqual(
            plan.labels_to_add,
            ("area:agent", "area:hub", "cross-stack", "priority:high", "type:bug"),
        )
        self.assertFalse(plan.remove_cross_stack)
        self.assertEqual(plan.topic, "Runtime & Transport")

    def test_triage_never_overwrites_human_chosen_categories(self) -> None:
        plan = plan_triage_updates(
            existing_labels={"area:android", "type:bug", "priority:low"},
            ai_payload={
                "areas": ["area:agent", "area:hub"],
                "type": "type:enhancement",
                "priority": "priority:urgent",
                "topic": "Chat & UX",
                "reason": "Android chat layout glitch",
            },
        )
        self.assertEqual(plan.labels_to_add, ())
        self.assertEqual(plan.topic, "Chat & UX")

    def test_triage_drops_invalid_topic(self) -> None:
        plan = plan_triage_updates(
            existing_labels={"area:agent", "type:chore", "priority:low"},
            ai_payload={"topic": "Random Made-Up Topic", "reason": "noise"},
        )
        self.assertIsNone(plan.topic)
        self.assertIsNone(format_triage_comment(plan, topic_applied_in_project=False))

    def test_comment_formatting(self) -> None:
        plan = plan_triage_updates(
            existing_labels={"type:bug"},
            ai_payload={
                "areas": ["area:agent"],
                "type": "type:enhancement",
                "priority": "priority:medium",
                "topic": "Memory & Dream",
                "reason": "Dreaming missed a daily note",
            },
        )
        synced = format_triage_comment(plan, topic_applied_in_project=True)
        assert synced is not None
        self.assertIn("`area:agent`", synced)
        self.assertIn("`priority:medium`", synced)
        self.assertNotIn("`type:enhancement`", synced)
        self.assertIn("Topic: `Memory & Dream`", synced)
        self.assertNotIn("not yet synced", synced)

        unsynced = format_triage_comment(plan, topic_applied_in_project=False)
        assert unsynced is not None
        self.assertIn("not yet synced to Project", unsynced)


if __name__ == "__main__":
    unittest.main()
