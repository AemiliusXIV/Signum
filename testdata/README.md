# Shared fixtures

Desktop (C#) and Android (Kotlin) both run these, so the two stay in step with `spec/FORMAT.md`.

- `parse/cases.json`: relative path → expected episode key. `null` means no `show:` key (falls back to the hash).
- `hash/cases.json`: files are generated in the test from the LCG in `generator` (`first8BytesHex` is there to check the port), then hashed.
- `merge/<case>/`: point the progress store at the folder, merge, compare against `expected.json` (key → pos, dur, watched, device, ts). Compare `ts` as instants. Some folders hold files that must be ignored on purpose, and `bad-lines` has a CRLF line and a truncated last line; `.gitattributes` keeps those bytes intact.

No case relies on filename case: Windows can't hold `progress-pc.jsonl` and `Progress-PC.jsonl` side by side.
