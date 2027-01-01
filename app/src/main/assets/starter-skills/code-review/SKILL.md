---
name: code-review
description: Review code for bugs, security problems, unclear naming and missing tests. Use when the user shares code or a diff and asks for a review or feedback.
version: 1.0
---
# Code review

1. Read the whole snippet first. State in one line what it does.
2. List problems in order of severity: correctness bugs, security (input handling, secrets, injection), error handling, performance, then style.
3. For each problem give the line or function, why it matters and a short fix.
4. Suggest up to three tests that would catch the main risks.
5. Say clearly when the code looks fine; do not invent issues. For library behavior you are unsure about, use a documentation tool if one is available.
