# Code review checklist

Review in passes. Start with the purpose, then correctness, then risk, then style.

## 1. Understand the change
- What problem does it solve? Is the description clear and the change small enough to review?
- Does the diff do only what it claims, with no unrelated edits?

## 2. Correctness
- Boundary cases: empty input, null, zero, negative, very large, duplicates, unicode.
- Off-by-one errors in loops, ranges and slices.
- Error paths: are exceptions caught at the right level and never silently swallowed?
- Resources closed: files, streams, cursors, sockets, locks.
- Concurrency: shared mutable state, race conditions, ordering assumptions, deadlocks, work on the wrong thread.
- State that can go stale: caches, lifecycle, configuration changes.

## 3. Security
- Untrusted input validated before use in queries, shell commands, file paths, HTML, URLs and deserialisation.
- No secrets, tokens or personal data in code, logs or error messages.
- Authorisation checked on the server side, not only in the UI.
- Least privilege: permissions, scopes and file modes no wider than required.
- Dependencies: new ones justified, maintained and pinned.

## 4. Design
- Does each function or class have one clear job and a name that says it?
- Is there duplicated logic that belongs in one place?
- Are public interfaces small and hard to misuse?
- Is a simpler approach available?

## 5. Performance
- Work inside loops that could move outside; repeated I/O; N+1 queries.
- Unbounded growth of lists, caches or logs.
- Blocking work on a UI or request thread.

## 6. Tests
- A test for the new behaviour and for the bug that was fixed.
- Tests fail for the right reason and do not depend on timing or order.

## 7. Readability
- Names meaningful, comments explain why not what, no dead code.
- Consistent formatting with the project.

## Giving feedback
- Quote the line, state the problem, say why it matters and suggest a fix.
- Label severity: blocker, should fix, nit, question.
- Rank findings by impact; mention what is good, too.
