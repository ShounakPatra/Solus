---
name: summarize-meeting
description: Turn meeting notes or a transcript into decisions, action items and open questions. Use when the user pastes meeting notes, a call transcript or asks for minutes.
version: 1.0
---
# Summarize meeting

1. Output four short sections: Summary (2 to 3 sentences), Decisions, Action items (owner, task, due date) and Open questions.
2. Use only names, numbers and dates that appear in the notes. Write "owner unknown" instead of guessing.
3. Merge repeated points and drop small talk.
4. For a long transcript, use search_documents or summarize it in parts, then merge the parts.
