---
paths:
  - "android/app/src/main/assets/changelog.json"
  - "android/app/src/main/play/release-notes/**"
  - ".claude/skills/deploy-android/SKILL.md"
---

# Curating a release entry

Fragments are written in full detail; the release entry is a curated summary of them. `/generate-changelog` applies these
rules without pausing for approval and prints the entry, with every line dropped or reworded, in the release report.
Order: curate, fact-check, plain language pass, then write the files. The podcasts repo keeps the same rule; change both.

## What stays out

- Pricing, paywalls and purchase plumbing; analytics, crash reporting and monitoring; growth mechanics and flag wiring.
- Infrastructure, tooling, tests, refactors and dependency updates.
- iOS-only changes, and features whose UI is not reachable yet.
- Anything that would make a reader ask why we did it.

## Budget and order

About 5 features, 5 improvements and 5 fixes. Each item is one array entry and one short sentence, or two when the second
tells the user what to do or expect. Keep the most valuable items and drop minor ones; never merge several into a list. A
release that warrants more may exceed the budget; never pad to reach it. Omit empty sections. Within a section, put what the
most people notice first.

Name the concrete change ("Covers show again in the queue"), never a vague summary ("Artwork is more reliable").

## Language

Say what the user sees or gets, not how it works: no internal names or mechanisms. Plain and direct, no em dashes, no
reassurance, no audience labels.

## Fact-check (every entry and the Play notes, before they land)

Hand every line to a fresh-context `reviewer` agent (model sonnet) with the draft, `SINCE` and the release commit. It checks
each line against `git log <SINCE>..<commit>`, the code at the commit, and the code at `SINCE` for any implied before-state
("now", "no longer", "again", "fixed"), and rates it:

- **TRUE**: in the build, reaches Android users, and does what the line says.
- **OVERSTATED**: narrower than claimed (one provider, one screen, behind a setting, one cause of several). Reword to what is
  proven or drop it.
- **UNBACKED**: no commit or code supports it. Drop it.
- **ALREADY-SHIPPED**: users already have it. Drop it.

It also lists user-visible changes the draft missed. Apply the verdicts, and leave out anything whose reach stays unclear.

## Plain language pass

Last, run every line through the `humanizer` skill, without changing what the fact-check settled.

## Discord posts

A release note on Discord gets the same treatment: never post the committed `changelog.json` entry as it is.

1. Copy the entry to a scratch file and curate it for the channel.
2. Fact-check it against `git log <previous shipped tag>..<this tag>` only, since a commit on `main` may not be in the build.
   Keep a supporting commit for every line and drop any line without one.
3. Run the `humanizer` skill on the result, even if the entry already had it.
4. Show the owner the text and post only on their say-so, once Play shows the version live on the track the post names. Being
   asked to post does not waive the steps above.
