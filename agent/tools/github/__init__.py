"""GitHub project-management skill — repos, issues, pull requests.

Importing this package imports the submodules, running their
``@tool_register`` side-effects and exposing every public tool name.
"""

from tools.github.issues import (
    add_issue_comment,
    draft_github_issue,
    list_repo_issues,
    read_issue_details,
    update_issue_status,
)
from tools.github.repos import (
    list_github_repositories,
    list_repo_pulls,
    read_pr_details,
)
