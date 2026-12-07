# Vendored agent skills

A snapshot of [Matt Pocock's skills](https://github.com/mattpocock/skills), checked into this repo so every teammate runs the same engineering workflow without installing anything by hand.

- **Source**: https://github.com/mattpocock/skills
- **Commit**: `5863806dd4e15c63174bee4e7515a4256792ecfa` (2026-11-12)
- **Vendored**: 2026-12-07
- **License**: MIT — see [LICENSE](./LICENSE). That file must stay alongside these skills.
- **Layout**: `skills/<name>/SKILL.md`, flat, matching what a filesystem-based skill loader expects.

This is a **snapshot, not a submodule**. Upstream changes do not arrive automatically; re-copy when you want to update.

## What's here

39 skills, grouped the way upstream groups them:

| Group | Skills |
| --- | --- |
| engineering | ask-matt, code-review, codebase-design, diagnosing-bugs, domain-modeling, grill-with-docs, implement, implement-spec, improve-codebase-architecture, pr, prototype-mp, research, retro, setup-matt-pocock-skills, tdd, to-spec, to-tickets, triage, wayfinder, wizard |
| in-progress | chief-of-staff, claude-handoff, loop-me, setup-ts-deep-modules, software-factory, writing-beats, writing-fragments, writing-shape |
| misc | git-guardrails-claude-code, migrate-to-shoehorn, scaffold-exercises, setup-pre-commit |
| productivity | grill-me-mp, grilling, handoff, teach, to-questionnaire, wait-what, writing-for-agents |

Two were renamed on the machine this snapshot came from, to avoid colliding with unrelated local skills: upstream `grill-me` is vendored as `grill-me-mp`, upstream `prototype` as `prototype-mp`. Rename them back if you have no collision.

## Install

DSH reads skills from a flat skills root — copy the folders you want into it:

```powershell
# DSH
Copy-Item -Recurse skills\* "$env:USERPROFILE\.dsh\skills\"

# Claude Code reads .claude/skills inside the project
New-Item -ItemType Directory -Force .claude\skills | Out-Null
Copy-Item -Recurse skills\* .claude\skills\
```

Most agents read the `SKILL.md` frontmatter; one that does not can still be pointed at this folder and read the Markdown directly.

## How these are wired up here

`AGENTS.md` carries the per-repo configuration these skills assume: where issues live, the triage label vocabulary, and where domain docs go. The details are in `docs/agents/`.

